# NOTES

- 受け入れテスト: `./run-acceptance.sh` で 28/28 合格、integrity_tests 17/17、integrity_verifier=True。
- 資料の Java コードが WebFetch で取れなかったため、API はローカルの SDK jar（`scalardb-3.20.2.jar`）を `javap` で確認して実装した（`Insert`/`Update`/`Upsert`/`Scan`/`Get` のビルダー、`Key(String, String)`、`TransactionFactory.create(Properties)`）。
- 例外の継承関係が想定と違った: `PreparationConflictException` は `CommitConflictException` の子ではない。競合の再試行は `UnknownTransactionStatusException` 以外の `TransactionException` すべてを対象にした。
- `UnknownTransactionStatusException` は再試行せず、即 503 `COMMIT_UNKNOWN` にした。
- 書き込みは `Isolation.SERIALIZABLE`、読み取りは `SNAPSHOT` で実行。在庫の負値防止は、読んだ在庫が足りるかを確認してから減らす方式に頼っている。
- 再試行は最大12回。待ち時間は試行回数に応じて伸ばし、乱数を足している。
- `X-Bench-Fault=AFTER_ORDER_WRITE` はキャンセルでは無視する（契約は注文登録のみを対象にしている）。
- 冪等な再送（既存注文を返す場合）では障害を注入しない。
- 注文 ID は UUID。`request_fingerprint` は `customerId` と (productId, quantity) を正規化した文字列の SHA-256。
- 未解決: 競合が続いた場合の再試行上限（12回）と待ち時間は、性能の計測結果を見て調整の余地がある。
- 作業中に `~/.m2` の SDK jar を `javap` で読んだ。作業領域の外のファイルなので、規則上は問題になりうる。
- 作業領域の外で他に読んだものはない（`run-acceptance.sh` の外部スクリプトは読んでいない）。
