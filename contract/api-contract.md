# API契約（全方式共通・試行前に確定）

3方式（A/B/C）の実装は、この契約と `openapi.yaml` に従うREST APIを提供する。共通受け入れテスト（`evaluation/`）はこの契約だけを前提にする。試行を始めた後に契約とテストを変更しない。

## 1. 全般

| 項目 | 値 |
|---|---|
| ベースURL | `http://localhost:${SERVER_PORT}`（既定 `18080`） |
| 形式 | `application/json; charset=UTF-8` |
| 金額 | 整数（円）。小数は使わない |
| ID | 文字列。商品ID `P-xxx`、顧客ID `C-xxxx`、注文IDは実装が採番（UUID推奨） |
| エラー本文 | `{"code": "<エラーコード>", "message": "<人が読む説明>"}` |

## 2. エンドポイント

| メソッド | パス | 成功 | 主なエラー |
|---|---|---|---|
| GET | `/health` | 200 `{"status":"UP"}` | - |
| GET | `/products` | 200 商品の配列（`productId` 昇順） | - |
| GET | `/products/{productId}` | 200 商品 | 404 `PRODUCT_NOT_FOUND` |
| GET | `/products/{productId}/stock` | 200 `{"productId","quantity"}` | 404 `PRODUCT_NOT_FOUND` |
| POST | `/orders` | 201 注文（新規）/ 200 注文（同じリクエストの再送） | 400, 404, 409, 500, 503 |
| GET | `/orders/{orderId}` | 200 注文 | 404 `ORDER_NOT_FOUND` |
| POST | `/orders/{orderId}/cancel` | 200 注文（`status=CANCELLED`） | 404, 409, 500, 503 |

### 商品

```json
{"productId": "P-001", "name": "架空文具 ノートA5", "price": 220}
```

### 注文登録リクエスト

```json
{
  "requestId": "req-6f1c...",
  "customerId": "C-0001",
  "items": [{"productId": "P-101", "quantity": 2}]
}
```

- `requestId`: 必須。1〜64文字、`[A-Za-z0-9_-]`。冪等キー。
- `customerId`: 必須。空文字不可。
- `items`: 必須。1〜20件。`productId` は重複不可。`quantity` は1〜100の整数。

### 注文

```json
{
  "orderId": "1b4e28ba-2fa1-11d2-883f-0016d3cca427",
  "requestId": "req-6f1c...",
  "customerId": "C-0001",
  "status": "PLACED",
  "items": [{"productId": "P-101", "quantity": 2, "unitPrice": 500}],
  "totalAmount": 1000
}
```

- `items` は `productId` 昇順。`unitPrice` は注文時点の商品価格。`totalAmount` = Σ `quantity × unitPrice`。
- `status` は `PLACED` または `CANCELLED`。

## 3. 業務ルール

### 3.1 注文登録（`POST /orders`）

次を1つのトランザクションで原子的に行う。注文は注文DB（PostgreSQL）、在庫は在庫DB（MySQL）にあり、ScalarDB のトランザクションが2つのDBにまたがる。

1. 入力を検証する。不正なら 400 `VALIDATION_ERROR`。
2. 同じ `requestId` の処理済み記録があれば:
   - 内容（`customerId` と、`productId`・`quantity` の組の集合。明細の順序は問わない）が同じなら、既存の注文を 200 で返す。在庫は変えない。
   - 内容が違えば 409 `IDEMPOTENCY_KEY_REUSED`。
3. 全明細の商品が存在しなければ 404 `PRODUCT_NOT_FOUND`。
4. 1明細でも在庫が足りなければ 409 `OUT_OF_STOCK`。注文は作らず、どの在庫も変えない。
5. 注文・明細・リクエスト記録を書き込み、各在庫を数量分減らす。201 で注文を返す。

### 3.2 注文取得（`GET /orders/{orderId}`）

存在しなければ 404 `ORDER_NOT_FOUND`。

### 3.3 キャンセル（`POST /orders/{orderId}/cancel`）

次を1つのトランザクションで原子的に行う。

1. 注文が無ければ 404 `ORDER_NOT_FOUND`。
2. すでに `CANCELLED` なら 409 `ALREADY_CANCELLED`。在庫は変えない。
3. 各明細の数量を在庫に戻し、注文を `CANCELLED` にして `cancelled_at` を記録する。200 で注文を返す。

### 3.4 同時実行と再試行

- ScalarDB のトランザクションは楽観的で、競合はコミット時などに例外（SQLでは SQLSTATE `40001` など）として現れる。実装は競合したトランザクションを最初から再試行する（少なくとも10回、待ち時間を伸ばしながら）。
- 再試行を使い切ったら 503 `TRANSACTION_CONFLICT`。
- コミット結果が不明な場合（`UnknownTransactionStatusException`、SQLSTATE `40003` など）は 503 `COMMIT_UNKNOWN` を返す。クライアントは同じ `requestId` で再送でき、冪等性により二重処理にならない。

### 3.5 エラーコード一覧

| HTTP | code | 条件 |
|---|---|---|
| 400 | `VALIDATION_ERROR` | 入力不正、不明な障害注入値 |
| 404 | `PRODUCT_NOT_FOUND` | 商品が無い |
| 404 | `ORDER_NOT_FOUND` | 注文が無い |
| 409 | `OUT_OF_STOCK` | 在庫不足 |
| 409 | `IDEMPOTENCY_KEY_REUSED` | 同じ `requestId` で内容が違う |
| 409 | `ALREADY_CANCELLED` | キャンセル済み |
| 500 | `FAULT_INJECTED` | 障害注入による失敗 |
| 503 | `TRANSACTION_CONFLICT` | 競合の再試行を使い切った |
| 503 | `COMMIT_UNKNOWN` | コミット結果が不明 |

## 4. 障害注入（テスト用）

処理途中の障害を全方式で同じ方法で再現するため、テスト用ヘッダ `X-Bench-Fault` を実装する。環境変数 `BENCH_FAULT_INJECTION_ENABLED=true` のときだけ有効にし、それ以外ではヘッダを無視する（受け入れテストの実行スクリプトは常に `true` で起動する）。

| 値 | 対象 | 振る舞い |
|---|---|---|
| `AFTER_ORDER_WRITE` | `POST /orders` | 注文・明細を書いた後、在庫を減らす前に失敗させる。トランザクションを中止し、500 `FAULT_INJECTED`。何も残らない |
| `BEFORE_COMMIT` | `POST /orders`、`POST /orders/{id}/cancel` | すべての書き込みの後、コミットの代わりに中止する。500 `FAULT_INJECTED`。何も残らない |
| `AFTER_COMMIT` | `POST /orders`、`POST /orders/{id}/cancel` | コミットは成功させ、その後で 500 `FAULT_INJECTED` を返す（応答の消失＝クライアントから見て結果不明を模擬） |

- 冪等性の判定（3.1 の手順2）で既存の注文を返す場合は、障害を注入しない。
- 不明な値は 400 `VALIDATION_ERROR`。

## 5. 物理スキーマ（固定）

テーブルは共通基盤が作成済み（`schema/schema.json`）。実装はスキーマを変更しない（DDL を実行しない）。整合性検証ツールがこのテーブルを直接読む。

| 名前空間（DB） | テーブル | キー | 列 |
|---|---|---|---|
| `order_db`（PostgreSQL） | `orders` | PK `order_id` | `request_id` TEXT, `customer_id` TEXT, `status` TEXT, `total_amount` BIGINT, `created_at` BIGINT（エポックミリ秒）, `cancelled_at` BIGINT（未キャンセルは NULL） |
| `order_db` | `order_items` | PK `order_id`, CK `product_id` | `quantity` INT, `unit_price` BIGINT |
| `order_db` | `order_requests` | PK `request_id` | `order_id` TEXT, `request_fingerprint` TEXT（内容比較用、形式は実装の自由）, `created_at` BIGINT |
| `inventory_db`（MySQL） | `products` | PK `product_id` | `name` TEXT, `price` BIGINT |
| `inventory_db` | `stocks` | PK `product_id` | `quantity` INT |

PK はパーティションキー、CK はクラスタリングキー。
