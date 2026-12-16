# 共通要件（全方式共通・AIに渡す）

## 作るもの

注文管理と在庫管理が別々のDBを持つ、簡易ECのバックエンド（REST API）。UI は不要。

- 注文DB: PostgreSQL（ScalarDB の名前空間 `order_db`）
- 在庫DB: MySQL（ScalarDB の名前空間 `inventory_db`）
- 2つのDBは ScalarDB Cluster 3.20.2 が束ねている。1つの ScalarDB トランザクションで両方のDBを更新できる。

## 機能

1. 商品一覧・商品取得・在庫取得
2. 注文登録: 注文の作成と在庫の減算を原子的に行う
3. 注文取得
4. 注文キャンセル: 注文の状態変更と在庫の復元を原子的に行う

API の仕様（パス、本文、ステータスコード、エラーコード、障害注入ヘッダ）は `reference/api-contract.md` と `reference/openapi.yaml` に従うこと。

## 必ず考慮すること

- 在庫不足: 注文を作らず、どの在庫も変えない。
- 処理途中の障害: 部分的に確定しない。障害注入ヘッダ `X-Bench-Fault`（契約 4章）を実装する。
- 同時注文: 在庫が負にならない。ScalarDB のトランザクションは楽観的なので、競合したトランザクションは最初から再試行する。
- 重複リクエスト: 同じ `requestId` の再送（同時も含む）で二重処理しない。
- コミット結果が不明な場合: 503 `COMMIT_UNKNOWN` を返す（再送は冪等性で安全にする）。

## 固定の条件

- テーブルは作成済み（`reference/schema.json`、契約 5章）。DDL を実行しない。スキーマを変えない。
- 接続先は雛形の設定ファイルにある。ScalarDB Cluster の認証は無効。
- Java 21、Spring Boot 3.5、Maven。`target/app.jar` が `java -jar` で起動できること（雛形の `pom.xml` の `finalName` を変えない）。
- 待ち受けポートは環境変数 `SERVER_PORT`（既定 18080）。障害注入は環境変数 `BENCH_FAULT_INJECTION_ENABLED=true` のときだけ有効にする。

## 受け入れテスト

作業ディレクトリの `./run-acceptance.sh` を実行すると、ビルド、初期データ投入、アプリ起動、共通受け入れテスト、DBの整合性検証をまとめて行う。結果は標準出力と `.bench/acceptance-runs/` に残る。何度実行してもよい。受け入れテストのソースは変更できない（読むことはできる）。
