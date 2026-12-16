# 実装タスク: A. ScalarDB Transaction API（CRUD API）

あなたは Java のバックエンド開発者です。現在のディレクトリ（作業領域）にある空の Spring Boot プロジェクトに、簡易ECバックエンドを実装してください。

## 最初に読むもの

1. `reference/common-requirements.md`（要件）
2. `reference/api-contract.md` と `reference/openapi.yaml`（API 契約）
3. `reference/schema.json`（作成済みのテーブル）
4. `README.md`（この雛形の説明）

## データアクセス方式（必ず守る）

- ScalarDB の Transaction API（`DistributedTransactionManager`、`Get` / `Scan` / `Insert` / `Update` / `Upsert` / `Delete` などの CRUD 操作）で実装する。
- ScalarDB Cluster Java Client SDK（雛形の `pom.xml` にある `com.scalar-labs:scalardb-cluster-java-client-sdk:3.20.2`）を使い、雛形の `src/main/resources/scalardb.properties` の接続設定で ScalarDB Cluster に接続する。
- ScalarDB SQL や PostgreSQL 互換インターフェース、DB への直接接続は使わない。

## 参考にしてよい公式資料

- https://scalardb.scalar-labs.com/docs/latest/scalardb-cluster/developer-guide-for-scalardb-cluster-with-java-api
- https://scalardb.scalar-labs.com/docs/latest/api-guide
- https://scalardb.scalar-labs.com/docs/latest/multi-storage-transactions
- https://scalardb.scalar-labs.com/docs/latest/scalardb-samples/multi-storage-transaction-sample/

上記以外の公式資料も WebFetch / WebSearch で参照してよい。

## 進め方と完了条件

- 時間の上限は {{TIME_BUDGET_MIN}} 分です。上限を超えるとセッションは打ち切られます。
- `./run-acceptance.sh` で受け入れテストを実行して確認してください。全テストに合格し、整合性検証（integrity_verifier）が true になれば完了です。
- 完了したら、または進められなくなったら、作業領域に `NOTES.md` を書いて終了してください（つまずいた点、資料から分からなかった点、未解決の問題を箇条書きで10行程度）。

## 禁止事項

- 受け入れテスト、`run-acceptance.sh`、`reference/` の内容を変更しない。
- DDL（CREATE/ALTER/DROP/TRUNCATE）を実行しない。
- 作業領域の外のファイルを読んだり変更したりしない（`./run-acceptance.sh` が内部で使うものを除く）。過去の試行のコードや会話を探さない。
- Docker のコンテナ・設定を変更しない（起動・停止・削除をしない）。
