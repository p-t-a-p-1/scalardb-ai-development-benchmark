# NOTES（C: PostgreSQL 互換インターフェース）

- 結果: `./run-acceptance.sh` を2回実行し、いずれも 28/28 合格、integrity_verifier=True。
- 実装: JdbcTemplate ではなく pgjdbc の Connection を直接使い、`autocommit=false` で BEGIN〜COMMIT を自前で制御（`ShopService`）。
- 資料どおり、同一トランザクション内では全ての読み取りを書き込みより前に行う（DB-CORE-10106 の回避）。
- 競合は SQLSTATE 40001（と並行挿入の 23505）で、トランザクション全体を最初から再試行（最大 12 試行、待ち時間を伸ばす）。尽きたら 503 TRANSACTION_CONFLICT。
- コミット時の 40003、または 40001 以外のコミット失敗は 503 COMMIT_UNKNOWN として扱う。後者は資料に明記がなく、保守的に判断した。
- 資料から分からなかった点: `inventory_db.stocks` のような名前空間修飾のテーブルを INSERT/UPDATE で使えるかは、資料に例がない。受け入れテストで動作は確認した。
- 未確認: 高負荷時に 23505 が実際に発生するか（同時注文と重複のテストは通過）。
- 契約との小さな差: customerId は空文字のみ拒否（空白のみは許可）。quantity は Jackson の型強制により `2.0` や `"2"` を受理する可能性がある。
- 想定外の例外は 500 `INTERNAL_ERROR` を返す（契約のエラーコード一覧にはない）。Spring の 404/405 は `HTTP_<status>` を返す。
- 注文の読み取りは、注文と明細を1つの読み取りトランザクションで行う（SNAPSHOT 下の一貫性は ScalarDB の既定に依存）。
- 障害注入: `AFTER_ORDER_WRITE` はキャンセルでは無視する（契約は POST /orders のみ）。
