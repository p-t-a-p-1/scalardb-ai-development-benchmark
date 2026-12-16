# 事前調査: 実現可能性と比較条件

調査日: 2026-12-15。対象: ScalarDB 3.20.2（2026-11-26 リリース、調査時点の最新）。

この文書は「確認した事実（出典つき）」「未確認事項」「ブロッカー」を分けて書く。事実の欄には公式資料で確認できたことだけを書き、推測や設計判断は「判断」と明記する。

## 0. 結論

- 3方式とも、同じ ScalarDB Cluster 3.20.2 ノード（standalone mode）と同じバックエンド（注文DB=PostgreSQL、在庫DB=MySQL）で、同じ機能要件を満たせる見込み。比較対象から外す方式はない。
- PostgreSQL互換インターフェース（C）は、ScalarDB Cluster ノードに組み込まれた「ScalarDB PostgreSQL Frontend」が PostgreSQL ワイヤプロトコルを提供する。標準の pgjdbc や psql で接続できる。ただし PostgreSQL との差（楽観的トランザクション、`SELECT ... FOR UPDATE` がロックしない、主キー以外の制約を強制しない、自分が書いた行の走査が失敗する `DB-CORE-10106` など）が文書化されている。
- B（ScalarDB SQL）と C の差は「SQL方言とドライバ」と「PostgreSQL エコシステムとの互換性」にある。どちらも ScalarDB の Consensus Commit トランザクションで実行され、複数DBにまたがる。
- PG互換インターフェース専用の公式ドキュメントは、調査時点で docs サイト（scalardb.scalar-labs.com）に見当たらない。仕様は GitHub の scalar-labs/scalardb-postgres-frontend リポジトリ内の文書で確認した。
- スモークテストで実環境の動作を確認する（結果は「6. スモークテストで確認したこと」）。

## 1. ScalarDB 3.20 の PostgreSQL 互換インターフェース（C）

### 1.1 確認した事実

| 項目 | 内容 | 出典 |
|---|---|---|
| 位置づけ | 3.20.0 で「PostgreSQL wire protocol support」を追加。PostgreSQL ドライバを使うアプリやツールが ScalarDB Cluster に接続できる | [R1] [R2] |
| 提供コンポーネント | ScalarDB Cluster のノードが PostgreSQL 接続を受け付ける。`scalar.db.postgres.enabled=true` で有効化し、`scalar.db.postgres.port`（既定 5432）で待ち受ける | [R1] [R2] |
| 実装 | 「ScalarDB PostgreSQL Frontend」。Apache License 2.0 の OSS（GitHub scalar-labs/scalardb-postgres-frontend）。ScalarDB Cluster ノード内で動かす方式（推奨）と、ScalarDB Core 上のスタンドアロンサーバーとして動かす方式がある | [R3] [R4] |
| エディション | リリースノートでは Enterprise edition の「ScalarDB Cluster」の項に記載。Cluster ノードで動かすにはライセンスキーが要る。Frontend の Quick start は `ghcr.io/scalar-labs/scalardb-cluster-node-byol-premium` イメージを使う | [R1] [R5] |
| スタンドアロン版 | ScalarDB Core 上で動く。認証なし（`scalar.db.postgres.auth=none` のみ）、TLS は任意。「信頼できるネットワークのみ」で使う。イメージ `ghcr.io/scalar-labs/scalardb-postgres-frontend:<version>`（3.20.2 は amd64/arm64） | [R4] [R6]、イメージは `docker buildx imagetools inspect` で確認 |
| 認証 | Cluster ノードで認証有効時は Cluster のユーザー・権限を使い、TLS 必須（既定）。`scalar.db.postgres.auth` で `userpass` / `oidc_jwt` を選べる。認証無効時はパスワード不要 | [R1] [R7] |
| SQL 方言 | PostgreSQL 16 の方言を受け付け、クライアントには PostgreSQL 16.0 と名乗る。SELECT（各種 JOIN、サブクエリ、WITH/WITH RECURSIVE、集合演算、ウィンドウ関数など）、INSERT/UPDATE/DELETE、`ON CONFLICT`、`RETURNING`、CREATE/DROP TABLE、TRUNCATE、CREATE INDEX、BEGIN/COMMIT/ROLLBACK/SAVEPOINT、EXPLAIN | [R8] |
| 非対応 | `COPY`、ビュー、シーケンス、カーソル、`CREATE FUNCTION`、トリガー、`LISTEN/NOTIFY`、一時テーブル、`SELECT ... INTO`、`ALTER TABLE` の ADD/RENAME COLUMN 以外 | [R8] |
| データベースとスキーマ | 接続時のデータベース名 = ScalarDB の名前空間。接続先は `public` スキーマとして見え、他の名前空間は `inventory_db.stocks` のように修飾するか `search_path` で参照する | [R8] [R9] |
| 型 | `numeric(p,s)`（p≤18、Cluster では 15 桁まで）は BIGINT にスケールして格納、`varchar(n)` などは宣言型をフロントエンドのメタデータテーブルに記録（`CREATE FRONTEND METADATA TABLES` が必要）。`serial` は値を生成しない。TIMESTAMP はミリ秒精度 | [R8] [R10] |
| トランザクション | 各文（BEGIN 外）が1つの ScalarDB トランザクション、`BEGIN ... COMMIT` が1つのトランザクション。楽観的で、競合はコミット時に SQLSTATE `40001`。アプリ側で再試行が必要。バックエンド不達時の COMMIT は 60〜150 秒待って結果不明 `40003` | [R9] [R10] |
| 複数DB | 「ScalarDB に複数のストレージを設定すると、トランザクションが複数のバックエンドDBにまたがる」 | [R9] |
| 分離レベル | デプロイ全体で `scalar.db.consensus_commit.isolation_level` により決まる。`SNAPSHOT`（既定）と `READ_COMMITTED` は `read committed`、`SERIALIZABLE` は `serializable` と報告。より強い分離レベルの要求は `0A000` で拒否 | [R9] |
| PostgreSQL との主な差 | `SELECT ... FOR UPDATE` はロックしない。主キー以外の制約（NOT NULL、UNIQUE、CHECK、REFERENCES、DEFAULT）は警告付きで受け付けて強制しない。トランザクション内で自分が書いた行を含む範囲の走査は `DB-CORE-10106` で失敗（主キーでの読み取りは可）。DDL はトランザクション外で即時反映、メタデータキャッシュの期限まで反映が遅れる。`ROLLBACK TO SAVEPOINT` は書き込み後は失敗 | [R10] |
| テキストの照合順序 | ScalarDB のバイト順（PostgreSQL の `C`）に固定。バックエンドDBも同じ比較順に設定する必要がある。Cluster ノードでは起動時の照合順序チェックが行われない | [R10] |

### 1.2 公式に動作確認済みとされているドライバ・ツール

| クライアント | 状態（[R11] の記載） |
|---|---|
| psql | 動作（`\d`、`\dt` などの describe 系コマンドを含む） |
| pgjdbc（PostgreSQL JDBC） | 動作（`DatabaseMetaData` を含む） |
| Spring Data JDBC、Spring Data JPA（Hibernate 6）、MyBatis 3 | 動作。主キーはアプリが採番すること（例: UUID） |
| psycopg 3、SQLAlchemy 2、node-postgres、Sequelize 6、pgx v5、Ruby pg/ActiveRecord 7 | 動作（制約あり） |
| Prisma 6 | `prisma db pull` でスキーマを読める |
| DBeaver 26 | テーブル閲覧・データグリッド編集 |
| BenchBase | TPC-C が小さなパッチ2つで動作 |
| pgAdmin、DataGrip | 未テスト（明記あり） |
| Flyway、Liquibase | 記載なし（TODO コメントのみ） |

PR TIMES のプレスリリース [R12] は psql、pgAdmin、pgJDBC、Spring Data JDBC を例に挙げている。一方、Frontend の文書 [R11] は pgAdmin を「未テスト」としている。記事では「動作確認済み」と「例示」を区別して書く。

## 2. ScalarDB SQL（B）

| 項目 | 内容 | 出典 |
|---|---|---|
| エディション | SQL インターフェース（SQL API、JDBC、Spring Data JDBC、LINQ）は Enterprise Premium のみ | [R13] |
| 公式 Java クライアント | ScalarDB JDBC（`com.scalar-labs:scalardb-sql-jdbc`、URL `jdbc:scalardb:`、ドライバ `com.scalar.db.sql.jdbc.SqlJdbcDriver`）、Spring Data JDBC for ScalarDB（`com.scalar-labs:scalardb-sql-spring-data`）、SQL API（`scalardb-sql`）。Cluster に接続するには `scalardb-cluster-java-client-sdk` を併せて追加 | [R14] [R15] [R16] |
| Cluster への接続 | `scalar.db.sql.connection_mode=cluster`、`scalar.db.sql.cluster_mode.contact_points=indirect:<host>`、`scalar.db.sql.cluster_mode.contact_port` | [R17] |
| ノード側 | `scalar.db.sql.enabled=true` | [R17] [R18] |
| Spring Data JDBC for ScalarDB の制約 | Spring Data JDBC 互換は完全ではない。複合主キーでは `findById()` などが使えない。自動採番に依存する `save()` の代わりに `insert()` / `update()` を使う。Spring Boot 2/3/4 でテスト済み。3.20.2 の POM は spring-data-jdbc 2.4.18 に依存（Spring Boot の BOM で上書きされる） | [R15]、Maven Central の POM |
| 3.20 の変更 | ScalarDB SQL のグローバルトランザクション（`GLOBAL_TRANSACTION` モード、`BEGIN BRANCH` / `END BRANCH`）を追加。2フェーズコミット API（`PREPARE`/`VALIDATE` 文、`SqlTwoPhaseCommitTransaction` など）を削除。トランザクション中の DDL/DCL を拒否 | [R1] |
| スキーマの作成 | SQL CLI（`scalardb-cluster-sql-cli`、コンテナイメージあり）で DDL を実行するか、Schema Loader を使う | [R16] [R19] |

## 3. Transaction API（A）

| 項目 | 内容 | 出典 |
|---|---|---|
| Core（Community、OSS） | 「プリミティブなインターフェースによる複数DBにまたがるトランザクション処理」は Core でも使える。ライセンス不要 | [R13] [R20] |
| Cluster クライアント | `scalardb-cluster-java-client-sdk` を使い、`scalar.db.transaction_manager=cluster`、`scalar.db.contact_points=indirect:<host>`、`scalar.db.contact_port`。Enterprise Standard/Premium | [R16] [R17] |
| multi-storage | `scalar.db.storage=multi-storage` と `scalar.db.multi_storage.*` で名前空間ごとにストレージを割り当てる。Consensus Commit が必要 | [R20] |
| 2フェーズコミット | 3.20.0 で `TwoPhaseCommitTransaction` 系 API を削除し、GlobalTransaction API に置き換えた | [R1] |
| スキーマの作成 | ScalarDB Cluster Schema Loader（`ghcr.io/scalar-labs/scalardb-cluster-schema-loader`）。JSON のスキーマファイルと `--coordinator` | [R16] |

判断: 本アプリは1プロセスで、1つの Cluster ノードが PostgreSQL と MySQL を multi-storage で束ねる。1つのトランザクションが両DBにまたがるが、マイクロサービス間のトランザクションではないので、グローバルトランザクションや2フェーズコミットは使わない（ワンフェーズのコミットで足りる）。

## 4. ScalarDB Cluster をローカルの Docker で動かす

| 項目 | 内容 | 出典 |
|---|---|---|
| standalone mode | `scalar.db.cluster.node.standalone_mode.enabled=true`。Kubernetes なしで開発・テストに使える | [R18] |
| イメージ | `ghcr.io/scalar-labs/scalardb-cluster-node-byol-premium:<version>`（公式サンプルは 3.19.1 を使用）。設定ファイルは `/scalardb-cluster/node/scalardb-cluster-node.properties` | [R18] [R21] |
| ライセンス | `scalar.db.cluster.node.licensing.license_key` と `scalar.db.cluster.node.licensing.license_check_cert_pem`。試用ライセンスは公式ページに掲載（期限 2027-01-30） | [R22] |
| 試用ライセンスの条件 | 非本番環境での評価目的のみ。ライセンス検証と期限確認のためインターネット接続が必要。再配布・リバースエンジニアリング禁止 | [R22] |
| 対応DB | 3.20 は PostgreSQL 13〜17、MySQL 8.0/8.4 をサポート。Java は 8/11/17/21 | [R23] |
| ポート | gRPC 60053（Cluster クライアント・SQL）、PG互換は `scalar.db.postgres.port` | [R18] [R2] |

本プロジェクトの構成（判断）: `docker-compose.yml` で postgres:17、mysql:8.4、ScalarDB Cluster 3.20.2 を起動する。作業中に一時的に別のイメージへ替えた経緯は `docs/constraints-and-open-issues.md` の C9 に書いた。ホスト側ポートは PostgreSQL 15432、MySQL 13306、Cluster gRPC 16053、PG互換 16432。

## 5. B と C の差分

| 観点 | B: ScalarDB SQL | C: PostgreSQL互換 |
|---|---|---|
| 接続経路 | ScalarDB JDBC ドライバ → gRPC（16053） → Cluster の SQL 層 | 標準 pgjdbc → PG ワイヤプロトコル（16432） → Cluster 内の PostgreSQL Frontend |
| SQL 方言 | ScalarDB SQL 独自の文法 [R19] | PostgreSQL 16 方言のサブセット [R8] |
| ドライバ・依存 | `scalardb-sql-jdbc` / `scalardb-sql-spring-data` + `scalardb-cluster-java-client-sdk`（雛形の app.jar は約 240MB） | `org.postgresql:postgresql`（雛形の app.jar は約 26MB） |
| Spring 連携 | Spring Data JDBC for ScalarDB（専用のトランザクションマネージャ、`insert()`/`update()`） | 標準の Spring Data JDBC / JPA / MyBatis（動作確認済みとの記載） |
| ツール | ScalarDB SQL CLI | psql、DBeaver などの PostgreSQL ツール |
| エディション | Enterprise Premium | Cluster 内なら Enterprise（Standard で使えるかは未確認）。スタンドアロン版は OSS |
| トランザクション | ScalarDB の Consensus Commit。複数DBにまたがる | 同じ。PostgreSQL 流の書き方（FOR UPDATE、制約、シーケンス）の一部は意味が変わる |
| AI にとっての既知性（仮説） | ScalarDB 固有。学習データが少ない可能性 | PostgreSQL の知識をそのまま使える一方、差分に気づけないと誤動作する可能性 |

判断: B と C は同じ機能要件（原子的な注文・在庫更新、在庫不足、障害、同時実行、冪等性）を満たせる。比較から外さない。比較の公平性のため、次をそろえる。

- 3方式とも同じ Cluster ノード・同じ物理スキーマ（Schema Loader で作成済み、型は TEXT/INT/BIGINT のみ）を使う。C の宣言型（`varchar(n)`、`numeric`）に依存しない。
- 実装は DDL を実行しない（スキーマは共通基盤が用意する）。C の DDL 制約（非トランザクション、キャッシュ遅延）は今回の比較対象外とし、制約として記録する。
- B は Spring Data JDBC for ScalarDB、C は標準の Spring Data JDBC と pgjdbc を雛形に入れる（どちらも JdbcTemplate とリポジトリを使える）。A は Cluster Java Client SDK。
- 認証は無効にする（全方式同じ）。C は認証を有効にすると TLS が必須になるが、本検証では扱わない。

## 6. スモークテストで確認したこと

`scripts/smoke-test.sh` の結果を `results/smoke/` に保存する。2026-12-15 の時点では、検証環境のディスク不足で Docker 上の基盤を起動できず、完走していない（`results/smoke/README.md`）。そのため、次の項目は公式資料の記載だけに基づく未検証の事実として扱う。

- Cluster ノード内の PG互換IFが multi-storage 構成（PostgreSQL + MySQL）で1つのトランザクションを実行できること（[R9] [R12] の記載）
- 認証無効時に psql / pgjdbc がパスワード無し・TLS 無しで接続できること（[R4] の記載）
- Schema Loader で作ったテーブルを ScalarDB SQL と PG互換IFの両方から読み書きできること

## 7. 未確認事項

| # | 内容 | 影響と対応 |
|---|---|---|
| U1 | PG互換インターフェースが Enterprise Standard で使えるか（Premium 限定か） | 機能表 [R13] に記載がない。検証は試用ライセンスと premium イメージで行う。記事では「Enterprise（エディションの詳細は要確認）」と書く |
| U2 | PG互換インターフェース専用ページが docs サイト（ja-jp/en-us）に無い | 仕様は GitHub の Frontend リポジトリ文書を正とした。docs サイトに掲載されたら差分を確認する |
| U3 | Frontend の SQL リファレンス [R8] は `MERGE` を非対応とし、LIMITATIONS [R10] は PostgreSQL 17 形式の `MERGE` を実行すると書く | 本アプリでは使わない。記事では断定しない |
| U4 | pgAdmin の動作 | 公式は未テスト。互換性表では「未確認」とし、検証する場合は別途手順を用意する（任意項目） |
| U5 | ScalarDB SQL と PG互換IFで、同一の Cluster ノード上の同じテーブルを読み書きしたときの細部（型の対応、NULL の扱い） | スモークテストで基本の読み書きを確認。細部は試行で現れたら記録する |
| U6 | Spring Data JDBC for ScalarDB（3.20.2）と Spring Boot 3.5 の組み合わせ | 「Boot 2/3/4 でテスト済み」とあるが、具体的なマイナーバージョンは未記載。雛形のビルドと起動はスモークテストで確認 |
| U7 | Cluster ノードイメージの arm64 対応 | 3.20.2 のイメージは linux/amd64 の単一マニフェスト。arm64 Mac ではエミュレーションで動かす。性能値は比較指標にしない |

## 8. ブロッカー

| # | 内容 | 状態 |
|---|---|---|
| B1 | 試用ライセンスはインターネット接続が必要 | オフライン環境では Cluster が起動できない。試行中もネットワークが必要 |
| B2 | 試用ライセンスは非本番の評価目的に限る | 本検証は評価目的なので利用可。結果や手順を本番利用の根拠にしない |
| B3 | （解消済み）検証環境のディスクが逼迫した（2026-12-15） | ディスクを空けてからスモークテストを最後まで実行した。詳細は `docs/constraints-and-open-issues.md` の O1 |

機能面で比較を止めるブロッカーは見つかっていない。

## 9. 出典

- [R1] ScalarDB 3.20 Release Notes: https://scalardb.scalar-labs.com/docs/latest/releases/release-notes （ja-jp: https://scalardb.scalar-labs.com/ja-jp/docs/latest/releases/release-notes ）
- [R2] GitHub Release v3.20.0: https://github.com/scalar-labs/scalardb/releases/tag/v3.20.0
- [R3] ScalarDB PostgreSQL Frontend README: https://github.com/scalar-labs/scalardb-postgres-frontend
- [R4] Frontend user docs（Deployment / Configuration）: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/configuration.md
- [R5] Frontend Quick start: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/quick-start.md
- [R6] Frontend Getting started（standalone）: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/getting-started/README.md
- [R7] Frontend Security: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/security.md
- [R8] Frontend SQL reference: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/sql-reference.md
- [R9] Frontend Transactions: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/transactions.md
- [R10] Frontend LIMITATIONS: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/LIMITATIONS.md
- [R11] Frontend Clients and tools: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/clients.md
- [R12] PR TIMES（2026-11-24）: https://prtimes.jp/main/html/rd/p/000000083.000037795.html
- [R13] ScalarDB Features: https://scalardb.scalar-labs.com/docs/latest/features
- [R14] ScalarDB JDBC Guide: https://scalardb.scalar-labs.com/docs/latest/scalardb-sql/jdbc-guide
- [R15] Guide of Spring Data JDBC for ScalarDB: https://scalardb.scalar-labs.com/docs/latest/scalardb-sql/spring-data-guide
- [R16] Developer Guide for ScalarDB Cluster with the Java API: https://scalardb.scalar-labs.com/docs/latest/scalardb-cluster/developer-guide-for-scalardb-cluster-with-java-api
- [R17] ScalarDB Cluster Configurations: https://scalardb.scalar-labs.com/docs/latest/scalardb-cluster/scalardb-cluster-configurations
- [R18] ScalarDB Cluster Standalone Mode: https://scalardb.scalar-labs.com/docs/latest/scalardb-cluster/standalone-mode
- [R19] ScalarDB SQL Grammar: https://scalardb.scalar-labs.com/docs/latest/scalardb-sql/grammar
- [R20] Multi-Storage Transactions: https://scalardb.scalar-labs.com/docs/latest/multi-storage-transactions
- [R21] scalardb-samples（scalardb-cluster-standalone-mode、spring-data-multi-storage-transaction-sample）: https://github.com/scalar-labs/scalardb-samples
- [R22] 試用ライセンス: https://scalardb.scalar-labs.com/ja-jp/docs/latest/scalar-licensing/trial/
- [R23] Requirements: https://scalardb.scalar-labs.com/docs/latest/requirements
