# PostgreSQL互換になったScalarDB 3.20は、AI駆動開発をどこまで容易にするのか？

## はじめに

ScalarDB 3.20.0 で、ScalarDB Cluster が PostgreSQL のワイヤプロトコルを受け付けるようになりました[^r1][^r2]。PostgreSQL のドライバやツールから、そのまま ScalarDB Cluster に接続できます。

この機能は AI 駆動開発にとって意味があるのか。AI は PostgreSQL と JDBC の書き方をよく知っています。ScalarDB 固有の API より、知っている書き方で書けるほうが速く、手戻りも少ないのではないか。本記事はこの問いを、同じ課題を3つのインターフェースで AI に実装させて確かめた記録です。

先に結果をまとめます。

- AI（Claude Haiku 5.5）に各方式5回ずつ、計15回実装させました。15回すべてが受け入れテスト 28/28 に合格し、データ整合性の検証も通りました。テストの合格率では方式の差は出ていません。
- 入力トークンの中央値は、PostgreSQL互換（C）が 490,787 で、Transaction API（A）の 721,655、ScalarDB SQL（B）の 742,060 より少なくなりました。ただし3方式の範囲は重なっています。また入力の大半がキャッシュ読み取りなので、コストの差は A と C の中央値で約9%にとどまります。
- C の試行では、AI は SDK の JAR を一度も調べませんでした。A は 5試行中4回、B は 2回、JAR の中身を調べています。
- 互換性の確認では、ドライバと ORM は文書どおりの制約つきで動きました。一方、pg_dump と Flyway は動きませんでした。

対象読者は、ScalarDB を使う開発者、導入を検討している方、AI を開発に取り入れる立場のアーキテクトです。

## 1. AI駆動開発における技術選定

AI にコードを書かせるとき、技術選定の基準が一つ増えます。その技術を AI がどれだけ知っているか、です。

ScalarDB の Transaction API や ScalarDB SQL は ScalarDB 固有のインターフェースです。学習データに含まれる量は、PostgreSQL と JDBC に比べて少ないと考えられます（本検証の事前の仮説です[^plan]）。AI が API の名前や例外の型を知らなければ、資料やライブラリを調べる時間がかかり、誤りも増えるはずです。

PostgreSQL 互換インターフェースなら、AI は既に知っている JDBC と SQL で書き始められます。psql や ORM などのエコシステムも使えます。ただし、見た目が PostgreSQL でも中身は ScalarDB のトランザクションです。挙動の違いに気づかずに PostgreSQL の流儀で書くと、誤った実装になるおそれがあります。本検証では、この対立仮説もあわせて確かめました[^plan]。

## 2. ScalarDB 3.20の新機能

### PostgreSQL互換インターフェースの範囲

PostgreSQL 互換インターフェースの実体は「ScalarDB PostgreSQL Frontend」です。Apache License 2.0 の OSS で、ScalarDB Cluster のノード内で動かす方式と、ScalarDB Core 上のスタンドアロンサーバーとして動かす方式があります[^r3][^r4]。Cluster ノードでは `scalar.db.postgres.enabled=true` で有効になります[^r1][^r2]。リリースノートでは Enterprise edition の ScalarDB Cluster の項に載っており、Cluster ノードで動かすにはライセンスキーが必要です[^r1][^r5]。

公式文書から確認できた要点は次のとおりです。

| 項目 | 内容 | 出典 |
|---|---|---|
| SQL 方言 | PostgreSQL 16 の方言を受け付け、クライアントには PostgreSQL 16.0 と名乗る。JOIN、サブクエリ、WITH、ウィンドウ関数、`ON CONFLICT`、`RETURNING`、トランザクション制御など | [^r8] |
| 非対応 | `COPY`、ビュー、シーケンス、カーソル、`CREATE FUNCTION`、トリガー、`LISTEN/NOTIFY`、一時テーブル、ADD/RENAME COLUMN 以外の `ALTER TABLE` など | [^r8] |
| データベースとスキーマ | 接続時のデータベース名が ScalarDB の名前空間になる。他の名前空間は `inventory_db.stocks` のように修飾して参照する | [^r8][^r9] |
| トランザクション | 楽観的で、競合はコミット時に SQLSTATE `40001`。再試行はアプリ側で行う | [^r9][^r10] |
| 複数DB | ScalarDB に複数のストレージを設定すると、トランザクションが複数のバックエンド DB にまたがる | [^r9] |
| PostgreSQL との主な差 | `SELECT ... FOR UPDATE` はロックしない。主キー以外の制約（NOT NULL、UNIQUE、CHECK、REFERENCES、DEFAULT）は受け付けるが強制しない。トランザクション内で自分が書いた行を含む範囲を走査すると `DB-CORE-10106` で失敗する（主キーでの読み取りは可）。書き込み後の `ROLLBACK TO SAVEPOINT` は失敗する | [^r10] |

### 従来のインターフェースとの差

ScalarDB にはこれまでも2つのインターフェースがありました。Transaction API は `Get`・`Scan`・`Insert`・`Update` などの操作を組み立てる Java API で、ScalarDB Cluster から使うには Cluster Java Client SDK を使います[^r16]。ScalarDB SQL は ScalarDB 独自の SQL 文法で、Java からは ScalarDB JDBC（`jdbc:scalardb:`）や Spring Data JDBC for ScalarDB で使います。SQL インターフェースは Enterprise Premium 限定です[^r13][^r14][^r15]。

ScalarDB SQL と PostgreSQL 互換インターフェースは、どちらも ScalarDB の Consensus Commit トランザクションで動き、複数の DB にまたがります。違いは SQL の方言、ドライバ、そして PostgreSQL のエコシステムを使えるかどうかです。なお、PostgreSQL 互換インターフェースは Enterprise Standard でも使える想定です。ただし公式の機能表[^r13]では確認できず、本検証も Enterprise Premium のイメージ（`scalardb-cluster-node-byol-premium`）だけで行いました。

### ツール・ライブラリの公式の記載

Frontend の文書[^r11]は、psql、pgjdbc、Spring Data JDBC、Spring Data JPA（Hibernate 6）、MyBatis 3 を動作確認済みとし、psycopg 3、node-postgres なども制約つきで動くとしています。pgAdmin と DataGrip は「未テスト」と明記され、Flyway と Liquibase は記載がありません。

一方、PR TIMES のプレスリリース[^r12]は、psql、pgAdmin、pgJDBC、Spring Data JDBC を例として挙げています。pgAdmin については、プレスリリースでは例示され、技術文書では未テストとされている、というずれがあります。本検証では pgAdmin も確かめました（6章）。

## 3. 検証仮説と評価方法

### 仮説

検証計画[^plan]で立てた仮説は次の2つです。

- 仮説: PostgreSQL 互換インターフェースは既存の知識やツールを使えるようにし、AI 実装の手戻りを減らす。品質を犠牲にしていないかも確かめる。
- 対立仮説: PostgreSQL 互換の見た目に引きずられ、PostgreSQL との差（楽観的トランザクション、`FOR UPDATE` がロックしない、制約を強制しない、`DB-CORE-10106`）に気づかずに誤った実装をする。

### 比較する3方式

| 方式 | 接続 | クライアント（雛形に含めたもの） | エディション |
|---|---|---|---|
| A: Transaction API | gRPC | ScalarDB Cluster Java Client SDK 3.20.2 | Enterprise Standard/Premium |
| B: ScalarDB SQL | gRPC | ScalarDB JDBC と Spring Data JDBC for ScalarDB 3.20.2、Cluster Java Client SDK | Enterprise Premium |
| C: PostgreSQL互換 | PostgreSQL ワイヤプロトコル | 標準の pgjdbc と Spring Data JDBC | Enterprise（Cluster ノード内の Frontend。Standard でも使える想定だが、本検証は Premium のイメージで実施） |

3方式とも同じ ScalarDB Cluster ノードと同じ物理テーブルを使います。違うのはアプリから Cluster への接続経路だけです。

### 実験条件

| 条件 | 内容 |
|---|---|
| モデル | `global.anthropic.claude-haiku-5-5`（Bedrock 経由）。effort は指定していない |
| エージェント | Claude Code 2.1.347。`claude -p` で試行ごとに新しいセッションを開始。`--safe-mode`、`--strict-mcp-config`、`--no-session-persistence`、`--permission-mode bypassPermissions` |
| 許可したツール | `Bash,Read,Edit,Write,Glob,Grep,WebFetch,WebSearch,TodoWrite`（全方式同じ） |
| 実際に使えたツール | WebSearch と TodoWrite は、15試行すべてでセッション開始時のツール一覧に無く、使えなかった。WebFetch は使えた |
| 時間予算 | 60分（プロンプトで指示。超えたらセッションを打ち切る） |
| データベース製品 | ScalarDB Cluster 3.20.2（standalone mode、1ノード、`scalardb-cluster-node-byol-premium` イメージ、試用ライセンス） |
| バックエンド | 注文DB: PostgreSQL 17（`postgres:17`）、在庫DB: MySQL 8.4（`mysql:8.4`） |
| 実行環境 | arm64 の Mac。Cluster のイメージは linux/amd64 のみのため、エミュレーションで動かした |
| アプリの雛形 | Java 21、Spring Boot 3.5、Maven。方式ごとに空の雛形を用意 |
| 参考資料 | 各方式のプロンプトに公式資料の URL を4件ずつ載せた。それ以外の資料も参照してよいとした |
| 回数と順序 | 方式ごとに5回、計15回。各ブロックに A・B・C を1回ずつ入れ、ブロック内の順序を乱択（シード 20261215） |
| 実施日 | 2026-12-15（t01〜t03）と 2026-12-16（t04〜t15）。基盤は3回に分けて起動した |
| 認証 | ScalarDB Cluster の認証は無効（全方式同じ） |

### 評価指標

| 指標 | 定義 |
|---|---|
| 実装時間 | `claude -p` プロセスの開始から終了までの実時間 |
| 入力トークン | `input_tokens + cache_creation_input_tokens + cache_read_input_tokens`。WebFetch の内部処理で使ったトークンは含まない |
| 初回テスト成功数 | AI が試行中に最初に実行した受け入れテストの合格数 |
| 最終テスト成功数 | セッション終了後に試行ランナーが実行した受け入れテストの合格数 |
| 修正回数 | AI が実行した受け入れテストのうち、直前の実行が不合格だったものの数（分析で再定義した値。理由は7章） |
| コード量 | `src/main` と `src/test` の Java の行数（空行とコメント行を除く） |
| データ整合性 | 最終テストの後、整合性検証ツールが DB を直接読み、6つの条件（I1〜I6）を確認した結果 |

### 共通の受け入れテスト

受け入れテストは HTTP レベルのブラックボックステストで、28件あります。3方式に同じテストを同じ順序で実行します。

| ID | 内容 |
|---|---|
| AT-01〜05 | ヘルスチェック、商品一覧、商品取得、在庫取得、存在しない商品 |
| AT-10〜15 | 単品注文、複数明細、注文取得、存在しない注文、入力検証、存在しない商品を含む注文 |
| AT-20〜22 | 在庫不足、在庫0、一部の明細だけ在庫不足 |
| AT-30〜32 | 注文書き込み後の障害、コミット直前の障害、コミット後の応答消失と再送 |
| AT-40〜41 | 在庫を超える同時注文、2商品を逆順に含む同時注文 |
| AT-50〜52 | 逐次の再送、同時の再送、同じ ID で内容が違うリクエスト |
| AT-60〜65 | キャンセル、二重キャンセル、同時キャンセル、キャンセル時の障害（コミット前・後）、存在しない注文 |

AT-20 以降の17件は、データ整合性に関わるテストとして別に集計します。処理途中の障害は、テスト用ヘッダ `X-Bench-Fault` でアプリ内の決まった位置で失敗させて再現します。

テストが空振りしていないことは事前に確かめました。何も実装していない雛形3つに対して受け入れテストを流すと、どれも 0/28 でした[^smoke]。

## 4. 検証用アプリケーション

### 業務要件

注文管理と在庫管理が別々の DB を持つ、簡易 EC のバックエンドです。UI はありません。

| 業務 | DB | 内容 |
|---|---|---|
| 注文管理 | PostgreSQL（名前空間 `order_db`） | 注文、注文明細、リクエスト記録（冪等性） |
| 在庫管理 | MySQL（名前空間 `inventory_db`） | 商品、在庫 |

機能は、商品一覧、商品・在庫の取得、注文登録、注文取得、注文キャンセルの5つです。考慮すべき状況として、在庫不足、処理途中の障害、同時注文、重複リクエスト、二重キャンセルを要件に入れました[^req]。

### 構成

```mermaid
flowchart LR
  subgraph host["ホスト（arm64 Mac）"]
    agent["AI エージェント<br/>claude -p（試行ごとに新規セッション）"]
    ws["作業領域<br/>雛形のコピー"]
    app["実装アプリ（Spring Boot）<br/>:18080"]
    tests["共通受け入れテスト<br/>evaluation/（JUnit, HTTP）"]
    tools["評価ツール<br/>SeedLoader / IntegrityVerifier<br/>（Transaction API）"]
  end

  subgraph compose["Docker Compose（project: sdb-bench）"]
    cluster["ScalarDB Cluster 3.20.2<br/>standalone mode（linux/amd64）"]
    sql["SQL 層<br/>scalar.db.sql.enabled"]
    pgfe["PostgreSQL Frontend<br/>scalar.db.postgres.enabled"]
    cc["Consensus Commit<br/>multi-storage"]
    pg[("PostgreSQL 17<br/>order_db, coordinator")]
    my[("MySQL 8.4<br/>inventory_db")]
  end

  agent -->|編集・ビルド| ws
  ws -->|java -jar| app
  tests -->|HTTP| app
  app -->|"A: Cluster Java Client SDK（gRPC 16053）"| cluster
  app -->|"B: ScalarDB JDBC（gRPC 16053）"| sql
  app -->|"C: pgjdbc（PG ワイヤプロトコル 16432）"| pgfe
  tools -->|gRPC 16053| cluster
  sql --> cc
  pgfe --> cc
  cluster --> cc
  cc -->|JDBC| pg
  cc -->|JDBC| my
```

初期データの投入と整合性の検証は、方式に関係なく Transaction API で行います。評価の経路を固定するためです。

### DB 設計

| 名前空間（DB） | テーブル | キー | 列 |
|---|---|---|---|
| `order_db`（PostgreSQL） | `orders` | PK `order_id` | `request_id`、`customer_id`、`status`、`total_amount`、`created_at`、`cancelled_at` |
| `order_db` | `order_items` | PK `order_id`、CK `product_id` | `quantity`、`unit_price` |
| `order_db` | `order_requests` | PK `request_id` | `order_id`、`request_fingerprint`、`created_at` |
| `inventory_db`（MySQL） | `products` | PK `product_id` | `name`、`price` |
| `inventory_db` | `stocks` | PK `product_id` | `quantity` |

テーブルは共通基盤が Schema Loader で作り、AI の実装は DDL を実行しません。型は TEXT、INT、BIGINT だけにしました。PostgreSQL 互換インターフェースの宣言型（`varchar(n)` や `numeric(p,s)`）はフロントエンドのメタデータに依存し、他の方式から見ると値が変わるためです（例: `numeric(10,2)` の 19.90 が 1990 に見える）[^constraints]。

### 分散トランザクションが必要な理由

注文登録では、注文 DB に注文を書くことと、在庫 DB の在庫を減らすことを同時に行います。片方だけが確定すると、在庫が減ったのに注文が無い、あるいは注文があるのに在庫が減っていない状態になります。DB ごとのローカルトランザクションでは、2つを原子的に確定できません。ScalarDB の Consensus Commit は、Coordinator テーブル（本構成では PostgreSQL 上）にトランザクションの状態を記録し、2つの DB への書き込みを1つのトランザクションとして確定またはロールバックします[^arch]。キャンセルも、注文の状態変更と在庫の復元を同じように1つのトランザクションで行います。

## 5. AI駆動開発による実装

### 共通のプロンプト

AI には、作業領域にコピーした4つの資料（要件、API 契約と OpenAPI、スキーマ、雛形の README）を最初に読むよう指示しました[^prompts]。完了条件は「`./run-acceptance.sh` の受け入れテストに全件合格し、整合性検証が true になること」です。テストは何度実行してもよいとしました。終了時には、つまずいた点や資料から分からなかった点を `NOTES.md` に書かせています。

禁止事項は、テスト・契約・資料の変更、DDL の実行、作業領域の外のファイルの読み書き、Docker の操作です。

方式ごとのプロンプトの違いは、データアクセス方式の指定と、参考にしてよい公式資料の URL だけです。

### A: Transaction API

`DistributedTransactionManager` と `Get`・`Scan`・`Insert`・`Update`・`Upsert` などの操作で実装するよう指示しました。参考資料は Cluster の Java API 開発者ガイド、API ガイド、multi-storage トランザクション、サンプルの4件です。

### B: ScalarDB SQL

ScalarDB JDBC ドライバと Spring Data JDBC for ScalarDB で実装するよう指示しました。JdbcTemplate とリポジトリのどちらを使ってもよいとしています。参考資料は JDBC ガイド、Spring Data ガイド、SQL 文法、サンプルの4件です。

### C: PostgreSQL互換

標準の pgjdbc で `jdbc:postgresql://localhost:16432/order_db` に接続して実装するよう指示しました。他の名前空間のテーブルは `inventory_db.stocks` のように修飾して参照できることも書いています。参考資料は Frontend のリポジトリ、トランザクションの文書、クライアントの文書、LIMITATIONS の4件です。

### 共通の API 契約に含まれていた記述

API 契約の同時実行の節には、「競合はコミット時などに例外（SQL では SQLSTATE `40001` など）として現れる」と書きました。これは C の挙動としては正しいものの、B の ScalarDB JDBC ドライバには当てはまりませんでした。この記述が B の1試行に影響したと考えられます（6章、7章）。

## 6. 検証結果

### 方式別のまとめ

数値は方式ごとの中央値で、括弧内は最小–最大です。n は各方式5です。

| 指標 | A: Transaction API | B: ScalarDB SQL | C: PostgreSQL互換 |
|---|---|---|---|
| 最終テスト全件合格 | 5/5 | 5/5 | 5/5 |
| 整合性検証の合格 | 5/5 | 5/5 | 5/5 |
| 初回テストで全件合格 | 5/5 | 4/5 | 5/5 |
| 修正回数（再定義） | 0（0–0） | 0（0–1） | 0（0–0） |
| 実装時間（秒） | 225.1（190.6–243.1） | 206.3（167.9–225.4） | 204.9（183.2–291.5） |
| 入力トークン | 721,655（602,316–1,075,260） | 742,060（384,595–810,227） | 490,787（399,589–720,198） |
| 出力トークン | 42,595（36,197–45,739） | 36,021（34,249–42,744） | 38,069（34,301–42,221） |
| コスト（USD） | 0.0427（0.0383–0.0512） | 0.0408（0.0285–0.0445） | 0.0389（0.0343–0.0445） |
| API 呼び出し回数 | 17（14–19） | 17（10–19） | 11（10–14） |
| コード行数 | 631（588–667） | 606（559–680） | 615（577–633） |
| `pom.xml` の直接依存 | 3 | 4 | 4 |

![方式別の入力トークン、実装時間、コード行数（各方式5試行。点は1試行、横線は中央値）](../results/figures/pilot.png)

### 試行別の結果

| 試行 | 方式 | 実装時間（秒） | 入力トークン | 出力トークン | 初回合格 | 最終合格 | 修正回数 | 確認の再実行 | API 呼び出し | コード行数 |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| t02-a | A | 243.1 | 1,075,260 | 45,739 | 28 | 28 | 0 | 0 | 19 | 631 |
| t04-a | A | 203.1 | 721,655 | 41,001 | 28 | 28 | 0 | 0 | 17 | 631 |
| t07-a | A | 237.0 | 779,318 | 42,595 | 28 | 28 | 0 | 0 | 17 | 667 |
| t11-a | A | 190.6 | 624,882 | 36,197 | 28 | 28 | 0 | 0 | 15 | 588 |
| t15-a | A | 225.1 | 602,316 | 44,342 | 28 | 28 | 0 | 0 | 14 | 591 |
| t03-b | B | 206.3 | 588,895 | 39,267 | 28 | 28 | 0 | 0 | 14 | 598 |
| t06-b | B | 195.5 | 773,491 | 36,021 | 28 | 28 | 0 | 0 | 18 | 606 |
| t08-b | B | 225.4 | 810,227 | 42,744 | 28 | 28 | 0 | 0 | 19 | 680 |
| t10-b | B | 218.4 | 742,060 | 35,399 | 23 | 28 | 1 | 0 | 17 | 621 |
| t13-b | B | 167.9 | 384,595 | 34,249 | 28 | 28 | 0 | 0 | 10 | 559 |
| t01-c | C | 214.3 | 490,787 | 41,491 | 28 | 28 | 0 | 1 | 10 | 625 |
| t05-c | C | 204.9 | 645,761 | 35,949 | 28 | 28 | 0 | 1 | 14 | 633 |
| t09-c | C | 189.4 | 456,223 | 34,301 | 28 | 28 | 0 | 1 | 11 | 615 |
| t12-c | C | 183.2 | 399,589 | 38,069 | 28 | 28 | 0 | 0 | 10 | 577 |
| t14-c | C | 291.5 | 720,198 | 42,221 | 28 | 28 | 0 | 1 | 14 | 585 |

「確認の再実行」は、28/28 に合格した後で、AI が安定性の確認のためにもう一度テストを流した回数です。

### テストの成功率: 方式の差は出なかった

15試行すべてが最終テストで 28/28 に合格し、整合性に関わる17件のテストと整合性検証（I1〜I6）にも合格しました。時間予算の60分に届いた試行はありません。最も長い試行で 291.5 秒でした。

初回のテストで失敗したのは t10-b の1試行だけです（23/28）。ほかの14試行は、AI が最初に流したテストで 28/28 でした。

つまり、この課題とこのモデルでは、テストの合格率で3方式を区別できませんでした。どの方式でも上限に張りついています（天井効果）。

### 実装時間: 差は小さく、範囲が重なる

実装時間の中央値は A 225.1 秒、B 206.3 秒、C 204.9 秒でした。3方式の範囲は大きく重なっています。C で最も長い t14-c（291.5 秒）は、15試行の中でも最長です。

### トークン: C の中央値が少ないが、範囲は重なる

入力トークンの中央値は C が 490,787 で、A の 721,655 より 32% 少なくなりました。ただし範囲は重なっています。B の t13-b（384,595）は C の5試行のうち4つより少なく、C の t14-c（720,198）は A の中央値とほぼ同じです[^ta]。

コストで見ると差は縮みます。中央値は A 0.0427 USD、C 0.0389 USD で、差は約9%です。入力トークンの 86.1〜92.4% がキャッシュ読み取りで、単価の安い部分が大半を占めるためです[^ta]。なお、入力トークンには WebFetch の内部処理に使ったトークン（1試行あたり 7,687〜64,529）が含まれていません。コストには含まれています[^ta]。

トークンの差がどこから来たかは、試行ログを分析して調べました[^ta]。

- 入力トークンと API 呼び出し回数の相関は r = 0.919（n = 15）でした。1回の呼び出しで読む文脈の平均は3方式とも約4.3万〜4.6万トークンで、C が最も長くなっています。
- 差の大部分は、最初にコードを書くまでの「探索」段階にありました。探索段階の API 呼び出しの中央値は A 9回、B 5回、C 3回、探索段階の入力トークンの中央値は A 212,629、B 91,152、C 46,642 です。
- A は5試行中4回、B は5試行中2回、SDK の JAR を `javap` や `unzip` で調べました。C は0回です。t02-a では、この調査結果が文脈に残り続けた分が推定 31.0万トークンで、その試行の入力の29%にあたります。
- 進め方による差も同じくらい大きく出ました。C の5試行のうち4つは、要件と雛形を `cat` でまとめて読みました。1ファイルずつ Read で9回読んだ t14-c は、C で最多の入力トークンになりました。

### 修正回数

修正回数（直前のテストが不合格だった再実行の数）が1以上だったのは t10-b の1回だけです。

t10-b の初回の失敗は5件でした。うち4件は同時実行系のテストで、HTTP 500 が返っていました。原因は競合の判定です。実装は「SQLSTATE `40001`、または例外のクラス名に `Retryable` を含む」場合だけを再試行していました。実際に ScalarDB JDBC ドライバが返したのは、SQLSTATE `40000`（ベンダーコード 401）の `SQLTransactionRollbackException` で、元の例外は `TransactionConflictException`（`DB-CORE-20013`）でした。残りの1件は、注文明細を `productId` の昇順に並べていなかったためで、ScalarDB とは関係ありません[^ta]。

AI はログを2回調べ、1回の応答で3か所を直しました。判定に `SQLTransactionRollbackException`、SQLSTATE `40000`、クラス名 `TransactionConflict` を加え、明細を並べ替えています。46秒後の2回目の実行で 28/28 になりました[^ta]。

### 生成されたコード

コード行数の中央値は A 631、B 606、C 615 で、範囲は重なっています[^trials]。

書き方には、方式をまたいで共通点が多くありました[^ta]。

- B と C は、どちらも素の JDBC（`Connection`、`autoCommit=false`、`PreparedStatement`）で書いていました。JdbcTemplate、Spring Data JDBC のリポジトリ、`@Transactional` を使った試行は 0/15 です。雛形には Spring Data JDBC が入っていて、プロンプトでも使ってよいとしていました。
- 15/15 が「トランザクション全体を最初からやり直す」再試行ループを書きました。上限は 12/15 が12回です。
- 15/15 が冪等性に `order_requests` テーブルとリクエスト内容の指紋（fingerprint）を使いました。
- `SELECT ... FOR UPDATE` を使った試行は 0/15 でした。
- 再試行の判定は方式で分かれました。A は 5/5 が `UnknownTransactionStatusException` 以外の `TransactionException` をすべて再試行の対象にしました。C は 5/5 が SQLSTATE `40001` を、4/5 がそれに加えて `23505` を対象にしました。B は判定の範囲が試行ごとに違い、範囲の狭かった t10-b だけが初回で失敗しました。

### PostgreSQL との差への対応（C）

対立仮説に関わる観察です。C の5試行はすべて、資料で `DB-CORE-10106` を読んでいました。そして5/5が「同じトランザクションの中では、読み取りをすべて書き込みより前に行う」設計にしていました。実行時に `DB-CORE-10106` が出た試行はありません[^ta]。

### データ整合性

最終テストの後、整合性検証ツールが DB を直接読み、在庫が負でないこと、在庫の保存則（初期在庫 − 有効な注文数量 = 現在庫）、注文と明細の対応、リクエスト ID と注文の1対1などを確認しました。15試行すべてで違反は0件でした[^trials]。

### 互換性

PostgreSQL のツールとライブラリを、C のインターフェースに対して実際に動かしました[^compat]。テーブルは使い捨ての名前空間か、検証用のテーブルを使っています。

| ツール・ライブラリ | 公式の記載[^r11] | 本検証の結果 | 観察した制約 |
|---|---|---|---|
| psql 17 | 動作 | 一部制約あり | `\dt`・`\d`・`\dn`・`\l`、2つの名前空間の JOIN、両 DB にまたがる COMMIT/ROLLBACK は動作。`\copy` は `Invalid SQL: COPY ... TO STDOUT` で失敗。書き込み後の `ROLLBACK TO SAVEPOINT` でトランザクション全体が中断 |
| pgjdbc 42.7.8 | 動作 | 一部制約あり | `DatabaseMetaData`、バッチ、両 DB にまたがるトランザクションは動作。書き込み競合は SQLSTATE `40001`。`FOR UPDATE` 中も別接続の更新が成功した。自分が書いた行を含む走査は `DB-CORE-10106` で、SQLSTATE は `42601` |
| Spring Data JDBC 3.5.5 | 動作（主キーはアプリが採番） | 一部制約あり | `Persistable` で新規と明示した `save`、`findById`、派生クエリは動作。同じトランザクションで `save` した後の検索は `DB-CORE-10106` |
| Spring Data JPA（Hibernate ORM 6.6.33） | 動作 | 一部制約あり | `save`、`findById`、JPQL、2つの名前空間にまたがるトランザクションは動作。同じトランザクションで `save` した後の JPQL・`findAll` は `DB-CORE-10106` |
| MyBatis 3.5.19 | 動作 | 一部制約あり | insert、更新、JOIN、commit は動作。同じトランザクションで insert した後の主キー以外での検索は `DB-CORE-10106` |
| psycopg 3.3.10 | 動作（制約あり） | 試した範囲で動作 | パラメータ付きクエリ、`prepare=True`、両 DB にまたがる commit/rollback、入れ子の `transaction()`。書き込み後の SAVEPOINT と `DB-CORE-10106` は試していない |
| node-postgres 8.23.1 | 動作（制約あり） | 試した範囲で動作 | パラメータ付きクエリ、名前付きプリペアド文、COMMIT/ROLLBACK。同じトランザクション内の走査は `DB-CORE-10106` |
| pgAdmin 4 9.20 | 未テスト | 一部制約あり（Web API 経由、画面操作は未確認） | 接続、ツリーの閲覧、Query Tool、View Data は動作。テーブルの Properties と SQL タブは `Cannot compare [] with {}` で HTTP 500 |
| DBeaver 26 | テーブル閲覧・データグリッド編集 | 未検証 | 画面操作が必要なため実行していない |
| Flyway 11.20.3 | 記載なし | 動作しない | `info` は成功。`migrate` は、スキーマ作成の繰り返しで `DB-CORE-10050`、advisory lock の関数（`pg_try_advisory_xact_lock`、`pg_try_advisory_lock`）が非対応で失敗。履歴表も作られなかった |
| Liquibase | 記載なし | 未検証 | 時間の都合で実行していない |
| pg_dump 17.12 / 16.16 | 記載なし | 動作しない | 起動直後に呼ぶ `pg_is_in_recovery()` が非対応で、どのオプションでも何も出力できない |
| pg_restore と psql によるダンプの復元 | 記載なし | 動作しない | `pg_restore -d` は同じ関数で失敗。plain 形式の SQL は、主キーを後から `ALTER TABLE` で付ける形のため `CREATE TABLE` から失敗し、`COPY FROM stdin` も非対応。データは1行も入らず、psql の終了コードは0のままだった |

PostgreSQL 互換インターフェース以外のクライアントも記録しておきます。ScalarDB JDBC（B）と Cluster Java Client SDK（A）は本試行の5回ずつで使い、受け入れテストに合格しました。Spring Data JDBC for ScalarDB は B の依存に入っていましたが、5回ともリポジトリ機能は使われず、検証できていません。

## 7. 考察

### 仮説の評価

仮説の前半、「AI 実装の手戻りを減らす」は、今回のデータでは確かめきれませんでした。手戻りがそもそもほとんど起きなかったからです。15試行のうち修正が必要だったのは t10-b の1回だけで、テストの合格率は全方式で上限に達しています。手戻りの差を測るには、この課題とモデルの組み合わせは易しすぎたと考えられます。

品質については、C でも受け入れテストと整合性検証に 5/5 で合格しました。この範囲では、C が品質を落とした様子は見られません。

対立仮説の「PostgreSQL の見た目に引きずられて誤る」も、今回は起きませんでした。C の5試行は `DB-CORE-10106` を資料で読んで事前に避け、`FOR UPDATE` にも頼りませんでした。Frontend の文書が制約を明記していたこと、そしてプロンプトの参考資料に `transactions.md` と `LIMITATIONS.md` を入れていたことが効いたと考えられます。資料を渡さずに試した場合の結果は、今回のデータからは分かりません。

差が出たのは、そこに至るまでの過程です。C は探索が短く、SDK を調べる必要がありませんでした。標準の JDBC と SQLSTATE で書き始められたため、と考えられます。ただし、これはトークンの中央値と探索ターンに出た傾向で、範囲は方式の間で重なっています。セッションの進め方（ファイルをまとめて読むか、確認のために再実行するか）による差も同じくらい大きく、5試行ずつでは方式の差と進め方の差を切り分けられません。

### AI が難しいと感じた点

`NOTES.md` と作業中の発言から、難所は方式ごとにはっきり分かれました[^ta]。

- A は API の名前と例外の構成です。5/5 試行がこの点を挙げました。たとえば t02-a は「公式の Java API ガイドはクラス名・パッケージ・例外の一覧が省略されていた」と書き、t04-a は例外の継承関係が想定と違ったと書いています。t15-a は `Key` のパッケージを誤ってビルドに失敗し、次のターンで直しました。
- B はエラーコードと SQL 文法の差です。エラーコードは 5/5 試行が挙げました。競合や結果不明の SQLSTATE が資料に無い、あるいは契約の記述とドライバの挙動が食い違う、という指摘です。ドライバが実際に返すのは、競合が `40000`（ベンダーコード 401）、結果不明が `2D000`（301）でした。3/5 試行は `UPDATE ... SET` に `col = col - ?` のような式を書けるかで迷いました。
- C は PostgreSQL との差です。`DB-CORE-10106` は 5/5 が把握していました。一部の試行は、名前空間を修飾したテーブルへの INSERT/UPDATE（t01-c、t09-c）や、`23505` が実際に起きるか（t01-c、t09-c、t14-c）を確かめられなかったと書いています。

C の制約は資料に書かれていたので、事前に避けられました。B の差は資料にも契約にも正しく書かれておらず、実行するか JAR を調べるまで分かりませんでした。この違いが、B の1試行の失敗と、A・B の JAR 調査につながったと考えられます。

### 方式ごとの長所と制約

| 方式 | 今回観察した長所 | 今回観察した制約 |
|---|---|---|
| A: Transaction API | 例外の型が API に沿っていて、広い再試行判定がそのまま正しく働いた | API 名や例外の構成が資料から取りにくく、5試行中4回で JAR を調べた |
| B: ScalarDB SQL | SQL で書ける。Spring Data JDBC for ScalarDB も使える（今回は使われなかった） | 競合の SQLSTATE が PostgreSQL 互換と違い（`40000`）、資料と契約に正しい記載が無かった |
| C: PostgreSQL互換 | 標準の pgjdbc と SQLSTATE で書けた。必要な制約が資料に揃っていた。主要なドライバと ORM が動いた | `DB-CORE-10106`、`FOR UPDATE` がロックしない、制約を強制しないなど、PostgreSQL と違う点を知っておく必要がある。pg_dump、Flyway は動かない |

### 検証の限界

結果を読むときは、次の点に注意してください。

- **試行数とモデル**: 方式ごとに5試行、モデルは Haiku 5.5 の1つ、エージェントは Claude Code の1つです。他のモデルやエージェント、他の課題に一般化はできません。
- **天井効果**: 全試行が合格したため、合格率では方式を区別できませんでした。課題をもっと難しくしないと、品質の差は測れません。
- **契約の記述が B に不利だった（T1）**: API 契約に「SQL では SQLSTATE `40001` など」と書いたのは C の挙動で、B には当てはまりませんでした。t10-b の初回の失敗5件のうち4件がこれに当たります。B にやや不利な条件だったことになります。次に実験するときは、方式に依存しない書き方にします。
- **WebSearch が使えなかった（T2）**: 許可していましたが、この環境（Bedrock 経由）では15試行すべてで使えませんでした。条件は全方式で同じです。
- **入力トークンに WebFetch の内部処理が入っていない（T3）**: 1試行あたり 7,687〜64,529 トークンが入力トークンの集計から抜けています。中央値は A 46,161、B 49,779、C 29,663 です。コストには含まれます。
- **修正回数の定義（T4）**: 試行ランナーが記録した `repair_count` は「テストの実行回数 − 1」で、合格後の確認の再実行も数えてしまいます。この定義だと方式別の合計は A 0、B 1、C 4 になり、「C は手戻りが多い」という逆の読み方を招きます。本記事では、直前の実行が不合格だった再実行の数に定義し直した値（A 0、B 1、C 0）を使いました。
- **エラー数とテスト実行回数の記録（T5）**: `error_count` と `acceptance_invocations` は、ログから数え直した値と食い違ったため使っていません。
- **バックエンドのイメージ（C9）**: 準備中にディスクが満杯になり、一時的に `postgres:17-alpine` と `mysql:8.0` に替えていました。2026-12-15 にイメージを取り直して `postgres:17` と `mysql:8.4` に戻しています。戻したあとのスモークテストは 16:30 に始めて 16:33 に終わり、最初の試行（t01-c）は 20:33 に始めています。15試行は、すべて `postgres:17` と `mysql:8.4` で実施しました（`results/smoke/smoke-test.log`、`results/trials/t01-c/summary.json`）。
- **時間予算の記載の食い違い**: 検証計画は既定90分としていましたが、プロンプトでは60分を指示しました。実際の経過時間は 167.9〜291.5 秒で、どちらにも届いていません。
- **性能は比較していない**: Cluster ノードは arm64 の Mac 上で amd64 イメージをエミュレーションで動かしました。実装時間は AI のセッションの長さであり、データベースの性能ではありません。
- **再現していない障害**: 実際のコミット結果不明（SQLSTATE `40003` / `UnknownTransactionStatusException`）は再現していません。障害注入で模擬しただけです。DB やネットワークの実障害、認証・TLS も扱っていません。
- **作業領域の外の読み取り**: プロンプトで禁止していましたが、A と B では SDK を調べるために破られました。中身まで読んだのは 6/10 試行で、C は 0/5 です。`NOTES.md` の自己申告が実際と違った試行もありました（t06-b）。
- **互換性の確認範囲**: pgAdmin は Web API 経由で、画面操作は確かめていません。DBeaver と Liquibase は未検証です。

## 8. エンタープライズシステムへの導入

ここでは、今回の結果から言える導入の条件と目安をまとめます。どれも15試行と互換性の確認に基づくもので、本番での実績ではありません。

### 技術資産の再利用: アプリのコードと運用ツールは分けて考える

アプリケーションのデータアクセス層では、pgjdbc、Spring Data JDBC、JPA、MyBatis、psycopg、node-postgres が、文書どおりの制約つきで動きました。既存の PostgreSQL 向けのコードや知識は、この層では使える見込みがあります。

ただし、運用ツールは同じようにはいきません。pg_dump と pg_restore によるバックアップ・復元、Flyway によるマイグレーションは動きませんでした。導入を検討するときは、バックアップ、スキーマ管理、マイグレーションの手段を、PostgreSQL のツール以外で用意できるかを先に確かめる必要があります。本検証では、スキーマは Schema Loader で作りました。

既存のコードを移す場合は、同じトランザクションの中で「書いてから検索する」処理が無いかを点検してください。ORM は自動 flush の後に走査するため、意図せずこの形になることがあります（Spring Data JPA で確認）。

### 教育コスト: 覚えるべき差分は少なく、文書化されている

C で AI がつまずかなかったのは、PostgreSQL との差が少数で、文書に明記されていたからと考えられます。人が学ぶ場合も、押さえる点は同じです。競合は `40001` で返るので再試行を書くこと、`FOR UPDATE` でロックできないこと、主キー以外の制約に頼れないこと、同じトランザクションで書いた行を走査できないこと、です。

AI に書かせる場合は、この差分を書いた資料（`transactions.md`、`LIMITATIONS.md`）をプロンプトに含めることを勧めます。今回の C の結果は、その条件で得たものです。

### 段階的なモダナイゼーション: 同じデータを複数のインターフェースで扱える

本検証では、アプリは C から書き込み、初期データの投入と整合性の検証は Transaction API で行いました。それでも整合性検証は15試行すべてで合格しています。同じ Cluster ノードの同じテーブルを、インターフェースをまたいで読み書きできたことになります。新しいサービスは PostgreSQL 互換で書き、既存の Transaction API や ScalarDB SQL のアプリは残す、という進め方の土台になりえます。ただし、型は TEXT/INT/BIGINT に限りました。`numeric` などの宣言型を使うと方式によって値の見え方が変わるため、混在させるならテーブルの型を揃える設計が要ります。

### 選定の目安

| 状況 | 今回の結果からの目安 |
|---|---|
| 新規開発で、AI に実装させ、PostgreSQL の知識を持つチームが保守する | C が候補になる。PostgreSQL との差分の資料を AI とチームの両方に渡す |
| pg_dump、Flyway など PostgreSQL の運用ツールに依存している | 今回は動かなかった。代わりの手段が決まるまで、C を前提にしない |
| ScalarDB SQL を使う | 競合の SQLSTATE が `40000` であることを、設計書やプロンプトに明記する |
| Transaction API を使う | 例外の型で判定できる。AI に書かせるなら、API 名と例外の一覧を資料として渡すと探索が減る可能性がある（今回は未検証） |
| エディション | ScalarDB SQL は Enterprise Premium。PostgreSQL 互換インターフェースは Standard でも使える想定だが、本検証では Premium のイメージでしか確認していない。導入時は Scalar に確認する |

## まとめ

ScalarDB 3.20 の PostgreSQL 互換インターフェースを、Transaction API、ScalarDB SQL と並べて、AI（Claude Haiku 5.5）に各5回実装させました。

15試行すべてが受け入れテスト 28/28 と整合性検証に合格し、テストの合格率では差がつきませんでした。差が出たのは過程です。PostgreSQL 互換では、AI が SDK の中身を調べずに標準の JDBC で書き始め、入力トークンの中央値が最も少なくなりました。ただし範囲は重なり、コストの差は約9%です。PostgreSQL との違いは、資料を渡した条件では、AI が事前に読んで避けました。

この結果が当てはまるのは、少なくとも次の条件のときです。差分を書いた資料を AI に渡すこと。アプリのデータアクセスが主な用途で、pg_dump や Flyway のような運用ツールに頼らないこと。そして、5試行ずつ・1モデルの結果であることを踏まえ、自分たちの課題でも確かめることです。

## 参考資料・検証用リポジトリ

### 公式資料

[^r1]: ScalarDB 3.20 Release Notes: https://scalardb.scalar-labs.com/docs/latest/releases/release-notes （日本語: https://scalardb.scalar-labs.com/ja-jp/docs/latest/releases/release-notes ）
[^r2]: GitHub Release v3.20.0: https://github.com/scalar-labs/scalardb/releases/tag/v3.20.0
[^r3]: ScalarDB PostgreSQL Frontend README: https://github.com/scalar-labs/scalardb-postgres-frontend
[^r4]: Frontend Configuration: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/configuration.md
[^r5]: Frontend Quick start: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/quick-start.md
[^r8]: Frontend SQL reference: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/sql-reference.md
[^r9]: Frontend Transactions: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/transactions.md
[^r10]: Frontend LIMITATIONS: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/LIMITATIONS.md
[^r11]: Frontend Clients and tools: https://github.com/scalar-labs/scalardb-postgres-frontend/blob/main/docs/user/clients.md
[^r12]: PR TIMES（2026-11-24）: https://prtimes.jp/main/html/rd/p/000000083.000037795.html
[^r13]: ScalarDB Features: https://scalardb.scalar-labs.com/docs/latest/features
[^r14]: ScalarDB JDBC Guide: https://scalardb.scalar-labs.com/docs/latest/scalardb-sql/jdbc-guide
[^r15]: Guide of Spring Data JDBC for ScalarDB: https://scalardb.scalar-labs.com/docs/latest/scalardb-sql/spring-data-guide
[^r16]: Developer Guide for ScalarDB Cluster with the Java API: https://scalardb.scalar-labs.com/docs/latest/scalardb-cluster/developer-guide-for-scalardb-cluster-with-java-api

その他の参照: ScalarDB Cluster Standalone Mode（https://scalardb.scalar-labs.com/docs/latest/scalardb-cluster/standalone-mode ）、Multi-Storage Transactions（https://scalardb.scalar-labs.com/docs/latest/multi-storage-transactions ）、試用ライセンス（https://scalardb.scalar-labs.com/ja-jp/docs/latest/scalar-licensing/trial/ 。非本番環境での評価目的に限る）。

### 検証用リポジトリ

https://github.com/p-t-a-p-1/scalardb-ai-development-benchmark

### データの所在

本文の数値は、検証用リポジトリの次のファイルから取りました。

[^plan]: 仮説と評価指標: `docs/experiment-plan.md`。B の既知性に関する仮説は `docs/feasibility.md` 5章。
[^req]: 業務要件と整合性条件: `docs/requirements.md`。API 契約: `contract/api-contract.md`。
[^arch]: 構成図と DB 設計: `docs/architecture.md`。
[^prompts]: プロンプト: `prompts/`。各試行に渡した実物は `results/trials/<id>/prompt.md`。
[^constraints]: 制約と未解決事項（T1〜T5、C1〜C11）: `docs/constraints-and-open-issues.md`。
[^smoke]: 空の雛形に対する受け入れテスト: `results/smoke/smoke-test.log`。
[^trials]: 試行ごとの集計: `results/trials.csv`。方式別の中央値: `results/figures/pilot-summary.csv`。整合性検証の詳細: `results/trials/<id>/summary.json`。
[^ta]: 試行ログの分析（トークンの内訳、SDK 調査、t10-b、コード、修正回数の再定義）: `results/analysis/transcript-analysis.md` と `results/analysis/transcript-metrics.csv`。
[^compat]: 互換性の確認: `results/compatibility.csv` と `results/compat/*.log`。
