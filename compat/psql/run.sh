#!/usr/bin/env bash
# psql (postgres:17, --network host) で PG互換IF (localhost:16432) を確認する
P() { docker run --rm -i --network host postgres:17 psql "host=localhost port=16432 dbname=order_db user=bench sslmode=disable" -v ON_ERROR_STOP=0 -e "$@"; }
echo "=== version / connect"; P -c 'select version()' -c 'show server_version' -c 'show transaction_isolation'
echo "=== \\dt"; P -c '\dt'
echo "=== \\dt inventory_db.*"; P -c '\dt inventory_db.*'
echo "=== \\d orders"; P -c '\d orders'
echo "=== \\d inventory_db.stocks"; P -c '\d inventory_db.stocks'
echo "=== \\dn"; P -c '\dn'
echo "=== \\l"; P -c '\l'
echo "=== JOIN across namespaces"; P -c "select p.product_id, p.name, p.price, s.quantity from inventory_db.products p join inventory_db.stocks s on p.product_id=s.product_id order by p.product_id limit 5" -c "select o.order_id, i.product_id, i.quantity, p.name from orders o join order_items i on o.order_id=i.order_id join inventory_db.products p on p.product_id=i.product_id limit 5"
echo "=== BEGIN/COMMIT (both namespaces)"; P <<'SQL'
BEGIN;
INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ('compat-psql-1','compat-req-1','cust-fiction-1','CREATED',100,1700000000000);
UPDATE inventory_db.stocks SET quantity = quantity WHERE product_id = (SELECT product_id FROM inventory_db.stocks ORDER BY product_id LIMIT 1);
COMMIT;
SELECT order_id, status FROM orders WHERE order_id='compat-psql-1';
SQL
echo "=== BEGIN/ROLLBACK"; P <<'SQL'
BEGIN;
INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ('compat-psql-2','compat-req-2','cust-fiction-2','CREATED',200,1700000000000);
ROLLBACK;
SELECT count(*) AS should_be_0 FROM orders WHERE order_id='compat-psql-2';
SQL
echo "=== SAVEPOINT (rollback to savepoint before write)"; P <<'SQL'
BEGIN;
SAVEPOINT sp0;
SELECT 1;
ROLLBACK TO SAVEPOINT sp0;
RELEASE SAVEPOINT sp0;
COMMIT;
SQL
echo "=== SAVEPOINT (rollback to savepoint after write)"; P <<'SQL'
BEGIN;
INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ('compat-psql-3','compat-req-3','cust-fiction-3','CREATED',300,1700000000000);
SAVEPOINT sp1;
INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ('compat-psql-4','compat-req-4','cust-fiction-4','CREATED',400,1700000000000);
ROLLBACK TO SAVEPOINT sp1;
COMMIT;
SELECT order_id FROM orders WHERE order_id IN ('compat-psql-3','compat-psql-4');
SQL
echo "=== \\copy out"; P -c "\copy (select product_id, name, price from inventory_db.products order by product_id limit 3) to stdout with csv header"
P -c "\copy orders to stdout"
echo "=== cleanup"; P -c "delete from orders where order_id like 'compat-psql-%'"
