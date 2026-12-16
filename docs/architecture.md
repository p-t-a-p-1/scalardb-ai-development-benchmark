# 構成

## 1. 全体図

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

- 3方式とも同じ Cluster ノードと同じ物理テーブルを使う。違いはアプリから Cluster への接続経路だけ。
- 初期データの投入と整合性検証は、方式に関係なく Transaction API で行う（評価経路を固定するため）。
- ホスト側ポート: PostgreSQL 15432、MySQL 13306、Cluster gRPC 16053、PG互換 16432、アプリ 18080。同じマシンの他プロジェクトと衝突しない範囲を選んだ。

## 2. 方式ごとの接続

| 方式 | 依存（雛形） | 接続設定 | 書き方 |
|---|---|---|---|
| A: Transaction API | `scalardb-cluster-java-client-sdk:3.20.2` | `scalardb.properties`: `scalar.db.transaction_manager=cluster`、`contact_points=indirect:localhost`、`contact_port=16053` | `DistributedTransactionManager` と `Get`/`Scan`/`Insert`/`Update` などの CRUD 操作 |
| B: ScalarDB SQL | `scalardb-sql-spring-data:3.20.2`、`scalardb-cluster-java-client-sdk:3.20.2` | `jdbc:scalardb:?scalar.db.sql.connection_mode=cluster&...contact_port=16053` | ScalarDB SQL を JDBC / Spring Data JDBC for ScalarDB で実行 |
| C: PostgreSQL互換 | `spring-boot-starter-data-jdbc`、`org.postgresql:postgresql` | `jdbc:postgresql://localhost:16432/order_db` | PostgreSQL の SQL を標準の JDBC / Spring Data JDBC で実行 |

## 3. DB 設計

```mermaid
erDiagram
  ORDERS ||--|{ ORDER_ITEMS : has
  ORDER_REQUESTS ||--|| ORDERS : "maps to"
  PRODUCTS ||--|| STOCKS : has
  ORDER_ITEMS }o--|| PRODUCTS : refers

  ORDERS {
    text order_id PK
    text request_id
    text customer_id
    text status
    bigint total_amount
    bigint created_at
    bigint cancelled_at
  }
  ORDER_ITEMS {
    text order_id PK
    text product_id CK
    int quantity
    bigint unit_price
  }
  ORDER_REQUESTS {
    text request_id PK
    text order_id
    text request_fingerprint
    bigint created_at
  }
  PRODUCTS {
    text product_id PK
    text name
    bigint price
  }
  STOCKS {
    text product_id PK
    int quantity
  }
```

- `orders`、`order_items`、`order_requests` は注文DB（PostgreSQL）、`products`、`stocks` は在庫DB（MySQL）。ScalarDB の multi-storage 設定（`scalar.db.multi_storage.namespace_mapping`）で名前空間をDBに割り当てる。
- 外部キーは無い（ScalarDB は DB をまたぐ参照整合性を持たない）。整合性は整合性検証ツールで確認する。
- `order_requests` は冪等性のための表。主キーが `request_id` なので、同じIDで同時に作成しようとしたトランザクションは ScalarDB の競合検出でどちらかが失敗する。
- 型は TEXT / INT / BIGINT のみ。PG互換IFの宣言型（`varchar(n)`、`numeric(p,s)`）に依存しないようにして、3方式で同じテーブルを使えるようにした。

## 4. 分散トランザクションが必要な理由

注文登録は「注文DBに注文を書く」と「在庫DBの在庫を減らす」を同時に行う。片方だけ確定すると、在庫が減ったのに注文が無い、または注文があるのに在庫が減っていない状態になる。DBごとのトランザクションでは両方を原子的に確定できない。ScalarDB の Consensus Commit は、Coordinator テーブル（本構成では PostgreSQL）にトランザクションの状態を記録し、2つのDBへの書き込みを1つのトランザクションとして確定またはロールバックする。

## 5. 試行の流れ

```mermaid
sequenceDiagram
  participant R as run-trial.py
  participant W as 作業領域
  participant A as claude -p
  participant T as run-acceptance.sh
  R->>W: 雛形・契約・スキーマをコピー
  R->>A: 方式別プロンプトで新規セッション開始（開始時刻）
  loop AI の作業
    A->>W: 実装・ビルド
    A->>T: ./run-acceptance.sh（任意回数、結果は .bench/ に記録）
  end
  A-->>R: 終了または時間切れ（終了時刻）
  R->>T: 最終の受け入れテストと整合性検証
  R->>R: トークン・LOC・依存数を集計し results/trials.csv に追記
```
