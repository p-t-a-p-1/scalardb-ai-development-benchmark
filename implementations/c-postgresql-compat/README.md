# 雛形 C: PostgreSQL互換インターフェース

試行セッションに渡す空の実装環境です。業務機能はまだ何も実装していません（`Application.java` の main だけ）。

## 試行セッションでやること

`reference/`（試行ランナーがコピーする）の契約に従い、次を実装する。

- REST API: `/health`、`/products`、`/products/{id}`、`/products/{id}/stock`、`/orders`、`/orders/{id}`、`/orders/{id}/cancel`
- 注文登録・キャンセルを、注文DB（PostgreSQL）と在庫DB（MySQL）にまたがる1つの ScalarDB トランザクションで原子的に行う
- 在庫不足、処理途中の障害（`X-Bench-Fault`）、同時実行（競合時の再試行）、重複リクエスト（`requestId` による冪等性）、二重キャンセル

## データアクセス方式

ScalarDB Cluster の PostgreSQL 互換インターフェース（PostgreSQL ワイヤプロトコル、`localhost:16432`）に、標準の pgjdbc で接続する。データベース名は ScalarDB の名前空間（`order_db`）。在庫DBのテーブルは `inventory_db.products`、`inventory_db.stocks` と修飾して参照する。Spring の JdbcTemplate と Spring Data JDBC のどちらでもよい。

## 雛形に含まれるもの

| ファイル | 内容 |
|---|---|
| `pom.xml` | Spring Boot 3.5.7、Java 21。依存: `spring-boot-starter-web`、`spring-boot-starter-data-jdbc`、`org.postgresql:postgresql` |
| `src/main/resources/application.properties` | ポート、障害注入、`spring.datasource`（pgjdbc、`jdbc:postgresql://localhost:16432/order_db`） |
| `src/main/java/bench/app/Application.java` | Spring Boot の起動クラスのみ |

## 実行と確認

```bash
./run-acceptance.sh     # 作業領域で（試行ランナーが用意する）
# 雛形を直接確かめる場合（プロジェクトのルートで）
scripts/run-acceptance.sh implementations/c-postgresql-compat
```

- 待ち受けポート: 環境変数 `SERVER_PORT`（既定 18080）
- 障害注入: 環境変数 `BENCH_FAULT_INJECTION_ENABLED=true` のときだけ有効（実行スクリプトが設定する）
- テーブルは作成済み。DDL を実行しない
