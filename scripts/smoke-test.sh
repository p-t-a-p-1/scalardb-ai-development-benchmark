#!/usr/bin/env bash
# スモークテスト: 基盤起動 -> スキーマ -> 初期データ -> PG互換IFへ接続 -> 空の雛形に対して受け入れテスト
# 結果は results/smoke/ に保存する（SMOKE_OUT_DIR で変更可。既定の場所は公開済みの記録を上書きする）。
# 最後に docker compose down する（KEEP_STACK=1 で残す）。
source "$(dirname "$0")/lib/common.sh"
out="${SMOKE_OUT_DIR:-$BENCH_ROOT/results/smoke}"
mkdir -p "$out"
exec > >(tee "$out/smoke-test.log") 2>&1

step() { echo; echo "=== $* ==="; }

step "1. 基盤起動とスキーマ適用"
"$BENCH_ROOT/scripts/up.sh"

step "2. 初期データ投入（Transaction API）"
"$BENCH_ROOT/scripts/reset-data.sh"

step "3. PG互換インターフェースへ psql で接続"
bench_psql order_db -v ON_ERROR_STOP=1 <<'SQL'
SELECT version();
SHOW transaction_isolation;
\dt
SELECT product_id, name, price FROM inventory_db.products WHERE product_id IN ('P-001','P-005') ORDER BY product_id;
SELECT product_id, quantity FROM inventory_db.stocks WHERE product_id = 'P-001';
SQL

step "4. PG互換IFで2つのDBにまたがるトランザクション（PostgreSQL の order_db と MySQL の inventory_db）"
bench_psql order_db -v ON_ERROR_STOP=1 <<'SQL'
BEGIN;
UPDATE inventory_db.stocks SET quantity = quantity - 1 WHERE product_id = 'P-001';
INSERT INTO order_db.orders (order_id, request_id, customer_id, status, total_amount, created_at)
  VALUES ('smoke-0001', 'smoke-req-0001', 'C-0001', 'PLACED', 220, 0);
COMMIT;
SELECT o.order_id, o.status, s.quantity AS p001_stock
  FROM order_db.orders o, inventory_db.stocks s
 WHERE o.order_id = 'smoke-0001' AND s.product_id = 'P-001';
BEGIN;
UPDATE inventory_db.stocks SET quantity = quantity - 1 WHERE product_id = 'P-001';
ROLLBACK;
SELECT quantity AS p001_after_rollback FROM inventory_db.stocks WHERE product_id = 'P-001';
SQL

step "5. JDBC/Transaction API 側から同じデータが見えること（整合性検証ツール）"
"$BENCH_ROOT/scripts/verify-integrity.sh" "$out/integrity-after-psql.json" || echo "(I2/I3/I4 違反は想定どおり: smoke 用の注文に明細とリクエスト記録が無いため)"

step "6. 空の雛形 3つに対して受け入れテスト（失敗するのが正しい）"
for impl in a-transaction-api b-scalardb-sql c-postgresql-compat; do
  echo "--- $impl"
  "$BENCH_ROOT/scripts/run-acceptance.sh" "$BENCH_ROOT/implementations/$impl" "$out/acceptance-$impl" \
    && echo "exit=0" || echo "exit=$?"
done

step "7. 後片付け"
rm -rf "$BENCH_ROOT"/implementations/*/target "$BENCH_ROOT"/implementations/*/.bench
if [[ "${KEEP_STACK:-0}" != "1" ]]; then compose down; fi
echo "smoke test finished"
