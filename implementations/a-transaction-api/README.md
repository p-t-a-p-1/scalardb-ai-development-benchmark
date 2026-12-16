# 雛形 A: ScalarDB Transaction API

試行セッションに渡す空の実装環境です。業務機能はまだ何も実装していません（`Application.java` の main だけ）。

## 試行セッションでやること

`reference/`（試行ランナーがコピーする）の契約に従い、次を実装する。

- REST API: `/health`、`/products`、`/products/{id}`、`/products/{id}/stock`、`/orders`、`/orders/{id}`、`/orders/{id}/cancel`
- 注文登録・キャンセルを、注文DB（PostgreSQL）と在庫DB（MySQL）にまたがる1つの ScalarDB トランザクションで原子的に行う
- 在庫不足、処理途中の障害（`X-Bench-Fault`）、同時実行（競合時の再試行）、重複リクエスト（`requestId` による冪等性）、二重キャンセル

## データアクセス方式

ScalarDB の Transaction API（CRUD API）。`TransactionFactory` → `DistributedTransactionManager` を作り、`Get` / `Scan` / `Insert` / `Update` などで読み書きする。ScalarDB Cluster Java Client SDK で Cluster（`localhost:16053`）に接続する。

## 雛形に含まれるもの

| ファイル | 内容 |
|---|---|
| `pom.xml` | Spring Boot 3.5.7、Java 21。依存: `spring-boot-starter-web`、`com.scalar-labs:scalardb-cluster-java-client-sdk:3.20.2` |
| `src/main/resources/scalardb.properties` | Cluster への接続設定（`transaction_manager=cluster`、`indirect:localhost`、ポート 16053） |
| `src/main/resources/application.properties` | ポートと障害注入の設定 |
| `src/main/java/bench/app/Application.java` | Spring Boot の起動クラスのみ |

## 実行と確認

```bash
./run-acceptance.sh     # 作業領域で（試行ランナーが用意する）
# 雛形を直接確かめる場合（プロジェクトのルートで）
scripts/run-acceptance.sh implementations/a-transaction-api
```

- 待ち受けポート: 環境変数 `SERVER_PORT`（既定 18080）
- 障害注入: 環境変数 `BENCH_FAULT_INJECTION_ENABLED=true` のときだけ有効（実行スクリプトが設定する）
- テーブルは作成済み。DDL を実行しない
