"""psycopg 3 で PG互換IF を確認する（データは架空）。"""
import psycopg

DSN = "host=localhost port=16432 dbname=order_db user=bench sslmode=disable"

def p(*a):
    print(*a, flush=True)

with psycopg.connect(DSN) as conn:
    p("psycopg", psycopg.__version__, "libpq", psycopg.pq.version(), "server_version", conn.info.server_version)
    p("== parameterized query (server-side binding, default)")
    cur = conn.execute("SELECT p.product_id, p.name, s.quantity FROM inventory_db.products p JOIN inventory_db.stocks s ON p.product_id = s.product_id WHERE p.product_id = %s", ("P-001",))
    p(cur.fetchall())
    conn.commit()
    p("== prepared statement (prepare=True)")
    try:
        p(conn.execute("SELECT name FROM inventory_db.products WHERE product_id = %s", ("P-002",), prepare=True).fetchone())
        conn.commit()
    except Exception as e:
        p("ERROR", type(e).__name__, getattr(e, "sqlstate", None), e); conn.rollback()
    p("== transaction across namespaces (commit)")
    try:
        with conn.transaction():
            conn.execute("INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES (%s,%s,%s,%s,%s,%s)",
                         ("compat-py-1", "compat-py-1", "cust-fiction-py", "CREATED", 220, 1700000000000))
            conn.execute("UPDATE inventory_db.stocks SET quantity = quantity - 1 WHERE product_id = %s", ("P-001",))
        p("commit OK; order:", conn.execute("SELECT order_id, status FROM orders WHERE order_id=%s", ("compat-py-1",)).fetchone(),
          "stock P-001:", conn.execute("SELECT quantity FROM inventory_db.stocks WHERE product_id=%s", ("P-001",)).fetchone())
        conn.commit()
    except Exception as e:
        p("ERROR", type(e).__name__, getattr(e, "sqlstate", None), e); conn.rollback()
    p("== transaction rollback")
    class Abort(Exception): pass
    try:
        with conn.transaction():
            conn.execute("INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES (%s,%s,%s,%s,%s,%s)",
                         ("compat-py-2", "compat-py-2", "cust-fiction-py", "CREATED", 1, 1700000000000))
            raise Abort()
    except Abort:
        p("rolled back; exists:", conn.execute("SELECT count(*) FROM orders WHERE order_id=%s", ("compat-py-2",)).fetchone())
        conn.commit()
    p("== nested transaction() (uses SAVEPOINT)")
    try:
        with conn.transaction():
            conn.execute("SELECT 1")
            with conn.transaction():
                conn.execute("SELECT 2")
        p("nested OK")
    except Exception as e:
        p("ERROR", type(e).__name__, getattr(e, "sqlstate", None), e)
    p("== cleanup + restore stock")
    conn.execute("DELETE FROM orders WHERE order_id LIKE 'compat-py-%'")
    conn.execute("UPDATE inventory_db.stocks SET quantity = quantity + 1 WHERE product_id = %s", ("P-001",))
    conn.commit()
    p("done")
