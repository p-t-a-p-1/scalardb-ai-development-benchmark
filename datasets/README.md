# 初期データ

`seed.json` は検証用の架空データです。実在の商品・企業・個人とは関係ありません。

- `scripts/reset-data.sh` が業務テーブル5つを空にしてから投入します。
- 投入は評価ツール（`evaluation/` の `bench.tools.SeedLoader`）が ScalarDB Cluster の Transaction API で行います。対象方式（A/B/C）に関係なく、同じ経路・同じ内容で投入します。
- 受け入れテストは同じ `seed.json` を読み、期待値（価格・初期在庫）を求めます。テストに数値を直書きしません。
- テスト同士が干渉しないよう、テストケースごとに専用の商品（`P-1xx`）を割り当てています。`purpose` が用途です。
- 内容を変えたら試行の比較可能性が崩れます。試行を始めた後は変更しないでください。

| 投入先 | テーブル | 列 |
|---|---|---|
| 在庫DB（MySQL） | `inventory_db.products` | `product_id`, `name`, `price` |
| 在庫DB（MySQL） | `inventory_db.stocks` | `product_id`, `quantity` |

注文DB（PostgreSQL）の `order_db.*` は空の状態から始めます。顧客IDは `customers` の値をテストで使いますが、テーブルはありません。
