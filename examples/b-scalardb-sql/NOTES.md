# NOTES（B: ScalarDB SQL）

- 結果: 受け入れテスト 28/28 合格、整合性検証 17/17、`integrity_verifier=True`（最終実行 `.bench/acceptance-runs/20261216-110649`）。
- 実装: `ShopService` に全トランザクションを集約（ScalarDB JDBC `SqlJdbcDriver`、cluster モード、autoCommit=false）。読み取りは autoCommit のまま。
- つまずき1: `UPDATE ... SET` はリテラーのみ（`col = col - ?` 不可）。在庫はトランザクション内で読んで計算し `SET quantity = ?` で書いた。
- つまずき2: 競合は資料の SQLSTATE 40001 ではなく、実測で `SQLTransactionRollbackException`（SQLSTATE 40000, code 401, `TransactionConflictException`）。判定は両方＋例外クラス名で行う。
- 資料に SQLSTATE・エラーコードの一覧が無く、判定ロジックは実測と資料の組み合わせ。
- 未検証: コミット結果不明（error code 301 / SQLSTATE 40003）の経路は受け入れテストで発生せず、判定は資料ベースのみ。
- 未検証: 再試行（12回）を使い切った場合の 503 `TRANSACTION_CONFLICT`。
- 契約外の拡張: 想定外の SQL エラーは 500 `INTERNAL_ERROR`（契約 enum に無いコード）。
- 冪等性: `order_requests.request_fingerprint` = customerId と (productId, quantity) 集合の SHA-256。
- 障害注入 `AFTER_ORDER_WRITE` は `POST /orders` のみ適用（キャンセルでは無視）。`X-Bench-Fault` の不明値は注入有効時のみ 400。
- 商品一覧は WHERE なしの SELECT で動作（cross-partition scan の追加設定は不要だった）。並べ替えは Java 側で実施。
- 警告: Hikari が `SqlJdbcDriver` を直接生成した旨の WARN を出すが、動作に影響なし。
