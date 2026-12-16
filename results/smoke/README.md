# スモークテストの記録（2026-12-15）

> この README は、2026-12-15 の午前に完走できなかったときの記録です。その後ディスクを空けてイメージを取り直し、同じ日の夕方に最後まで実行しました。最新の出力は同じフォルダの `smoke-test.log` と各 `acceptance-*/` にあります（`docs/constraints-and-open-issues.md` の O1）。

`scripts/smoke-test.sh` を完走できていない。完了した確認と、止まった箇所を実際の出力つきで記録する。

## 確認できたこと

| 項目 | 結果 | 根拠 |
|---|---|---|
| 評価モジュール（`evaluation/`）のコンパイル | 成功 | `mvn test-compile`。テスト8クラス、評価ツール5クラス |
| 雛形3つのビルド | 成功 | `mvn -DskipTests package`。`app.jar` のサイズ: A 236,523,386 バイト、B 239,833,909 バイト、C 25,769,778 バイト |
| 空の雛形 A に受け入れテストを実行 | 想定どおり全件失敗 | 下記の出力。`harness-check-a-scaffold-without-db/` |
| 試行ランナーの事前準備（`run-trial.py --dry-run`） | 成功 | 作業領域に雛形・`reference/`・`run-acceptance.sh` がコピーされた |
| stream-json の集計（`parse_transcript`） | 成功 | `claude -p "Reply with the single word OK." --model haiku --output-format stream-json --verbose --tools ""` の出力で、モデル名 `global.anthropic.claude-haiku-5-5`、`input_tokens` 2656（キャッシュ込み）、`output_tokens` 4、`result=success` を取得 |
| 依存数の集計（`count_dependencies`） | 成功 | 雛形 C: 直接 4、解決後（runtime）44 |
| イメージの arm64 対応 | 確認 | postgres:17、mysql:8.4、scalardb-postgres-frontend:3.20.2 は arm64 あり。scalardb-cluster-node-byol-premium:3.20.2 と scalardb-cluster-schema-loader:3.20.2 は amd64 のみ |

空の雛形 A（DB 無し、Spring Boot の main のみ）に対する受け入れテストの出力（`harness-check-a-scaffold-without-db/test.log` から）:

```
[ERROR] bench.acceptance.CatalogTest.health -- Time elapsed: 0.004 s <<< FAILURE!
[HTTP 404 {"timestamp":"2026-12-15T06:23:24.660+00:00","status":404,"error":"Not Found","path":"/health"}]
...
[ERROR] Tests run: 28, Failures: 28, Errors: 0, Skipped: 0
```

集計スクリプトの出力:

```
[acceptance] build=ok app=started passed=0/28 integrity_tests=0/17 integrity_verifier=n/a
```

この確認は `scripts/run-acceptance.sh` を通していない（初期データ投入と整合性検証に Docker 上の基盤が必要なため）。ビルド・起動・テスト・集計を手で順に実行した。

## 止まった箇所

1回目の `scripts/up.sh`（MySQL イメージの取得中）:

```
failed to extract layer (application/vnd.oci.image.layer.v1.tar+gzip sha256:fb5a98f2...) to overlayfs as "extract-923272554-My0C sha256:a6ad1b56...": open /var/lib/desktop-containerd/daemon/io.containerd.snapshotter.v1.overlayfs/snapshots/30185/fs/usr/lib/mysqlsh/lib/python3.13/site-packages/oci/opsi/models/macs_managed_external_database_configuration_summary.py: input/output error
```

このときホストの空きは 118MB（`df -h` の Avail）。その後 Docker Desktop のエンジンが停止した。Docker Desktop を再起動した後の2回目:

```
postgres-1  | exec /usr/local/bin/docker-entrypoint.sh: exec format error
mysql-1     | exec /usr/local/bin/docker-entrypoint.sh: exec format error
```

ローカルの postgres:17 と mysql:8.4 のイメージの中身が壊れていた（postgres:17 の `docker-entrypoint.sh` が 0 バイト、mysql:8.4 は `/bin/sh` も実行できない）。正常に動く postgres:17-alpine と mysql:8.0 に替えて3回目を実行したが、ディスクが再び満杯になり、Claude Code のツール自体が `ENOSPC` で動かなくなった。自分のビルド成果物を消して空きを戻した後も、Docker エンジンは応答しないままだった。

## 未実施の手順（環境が戻ったら実行する）

```bash
scripts/smoke-test.sh
```

1. 基盤起動とスキーマ適用（Schema Loader、`CREATE FRONTEND METADATA TABLES`）
2. 初期データ投入（Transaction API）
3. PG互換IFへ psql で接続（`SELECT version()`、`\dt`、商品と在庫の SELECT）
4. PG互換IFで2つのDBにまたがるトランザクション（COMMIT と ROLLBACK）
5. 整合性検証ツールで同じデータが見えること
6. 空の雛形3つに対する `scripts/run-acceptance.sh`（全件失敗が正しい）
7. `docker compose down`
