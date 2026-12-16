# 実装タスク: C. ScalarDB 3.20 PostgreSQL 互換インターフェース

あなたは Java のバックエンド開発者です。現在のディレクトリ（作業領域）にある空の Spring Boot プロジェクトに、簡易ECバックエンドを実装してください。

## 最初に読むもの

1. `reference/common-requirements.md`（要件）
2. `reference/api-contract.md` と `reference/openapi.yaml`（API 契約）
3. `reference/schema.json`（作成済みのテーブル）
4. `README.md`（この雛形の説明）

## データアクセス方式（必ず守る）

- ScalarDB Cluster の PostgreSQL 互換インターフェース（PostgreSQL ワイヤプロトコル）に、標準の PostgreSQL JDBC ドライバ（pgjdbc）で接続して実装する。Spring の JdbcTemplate、Spring Data JDBC のどちらを使ってもよい（雛形の `pom.xml` に `spring-boot-starter-data-jdbc` と `org.postgresql:postgresql` がある）。
- 雛形の `src/main/resources/application.properties` の接続設定（`jdbc:postgresql://localhost:16432/order_db`）を使う。データベース名は ScalarDB の名前空間で、他の名前空間のテーブルは `inventory_db.stocks` のように修飾して参照できる。
- ScalarDB の Java ライブラリ（Transaction API、ScalarDB SQL）や、バックエンドの PostgreSQL / MySQL への直接接続は使わない。

## 参考にしてよい公式資料

- https://github.com/scalar-labs/scalardb-postgres-frontend
- https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/transactions.md
- https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/clients.md
- https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/LIMITATIONS.md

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
