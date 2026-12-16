// node-postgres (pg) で PG互換IF を確認する（データは架空）
const { Client } = require('pg');
(async () => {
  const c = new Client({ host: 'localhost', port: 16432, database: 'order_db', user: 'bench', ssl: false });
  await c.connect();
  console.log('pg', require('pg/package.json').version, (await c.query('select version()')).rows[0]);
  console.log('== parameterized query');
  console.log((await c.query('SELECT p.product_id, p.name, s.quantity FROM inventory_db.products p JOIN inventory_db.stocks s ON p.product_id = s.product_id WHERE p.product_id = $1', ['P-002'])).rows);
  console.log('== named prepared statement');
  try { console.log((await c.query({ name: 'byid', text: 'SELECT name FROM inventory_db.products WHERE product_id = $1', values: ['P-003'] })).rows);
        console.log((await c.query({ name: 'byid', values: ['P-004'] })).rows); } catch (e) { console.log('ERROR', e.code, e.message); }
  console.log('== transaction across namespaces (commit)');
  try {
    await c.query('BEGIN');
    await c.query('INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ($1,$2,$3,$4,$5,$6)', ['compat-node-1', 'compat-node-1', 'cust-fiction-node', 'CREATED', 120, 1700000000000]);
    await c.query('UPDATE inventory_db.stocks SET quantity = quantity - 1 WHERE product_id = $1', ['P-002']);
    await c.query('COMMIT');
    console.log('commit OK', (await c.query('SELECT order_id FROM orders WHERE order_id=$1', ['compat-node-1'])).rows,
      (await c.query('SELECT quantity FROM inventory_db.stocks WHERE product_id=$1', ['P-002'])).rows);
  } catch (e) { console.log('ERROR', e.code, e.message); await c.query('ROLLBACK'); }
  console.log('== transaction rollback');
  await c.query('BEGIN');
  await c.query('INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ($1,$1,$2,$3,$4,$5)', ['compat-node-2', 'cust-fiction-node', 'CREATED', 1, 1700000000000]);
  await c.query('ROLLBACK');
  console.log('exists after rollback:', (await c.query('SELECT count(*)::int AS n FROM orders WHERE order_id=$1', ['compat-node-2'])).rows);
  console.log('== error inside tx: conflict-style error code check (scan own write)');
  try {
    await c.query('BEGIN');
    await c.query("INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ('compat-node-3','compat-node-3','cust-fiction-node','CREATED',1,1700000000000)");
    await c.query("SELECT count(*) FROM orders WHERE customer_id='cust-fiction-node'");
    await c.query('COMMIT');
  } catch (e) { console.log('ERROR code=' + e.code, e.message); await c.query('ROLLBACK'); }
  console.log('== cleanup', (await c.query("DELETE FROM orders WHERE order_id LIKE 'compat-node-%'")).rowCount,
    (await c.query("UPDATE inventory_db.stocks SET quantity = quantity + 1 WHERE product_id = 'P-002'")).rowCount);
  await c.end();
})().catch(e => { console.error('FATAL', e); process.exit(1); });
