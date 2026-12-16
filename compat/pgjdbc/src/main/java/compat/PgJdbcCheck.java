package compat;

import java.sql.*;
import java.util.concurrent.*;

/** pgjdbc で ScalarDB PG互換IF (localhost:16432) を確認する使い捨てプログラム。データは架空。 */
public class PgJdbcCheck {
  static final String URL = "jdbc:postgresql://localhost:16432/order_db?sslmode=disable";

  static Connection conn() throws SQLException {
    return DriverManager.getConnection(URL, "bench", "");
  }

  static void p(String s) { System.out.println(s); }

  static void err(String label, SQLException e) {
    p(label + " -> SQLException SQLSTATE=" + e.getSQLState() + " message=" + e.getMessage().replace('\n', ' '));
  }

  public static void main(String[] args) throws Exception {
    try (Connection c = conn()) {
      DatabaseMetaData md = c.getMetaData();
      p("== connect: " + md.getDatabaseProductName() + " " + md.getDatabaseProductVersion()
          + " / driver " + md.getDriverName() + " " + md.getDriverVersion());
      p("default isolation=" + md.getDefaultTransactionIsolation() + " conn isolation=" + c.getTransactionIsolation());

      p("== getCatalogs");
      try (ResultSet rs = md.getCatalogs()) { while (rs.next()) p("  " + rs.getString(1)); } catch (SQLException e) { err("getCatalogs", e); }
      p("== getSchemas");
      try (ResultSet rs = md.getSchemas()) { while (rs.next()) p("  " + rs.getString("TABLE_SCHEM")); } catch (SQLException e) { err("getSchemas", e); }
      p("== getTables(null,null,%,TABLE)");
      try (ResultSet rs = md.getTables(null, null, "%", new String[] {"TABLE"})) {
        while (rs.next()) p("  " + rs.getString("TABLE_SCHEM") + "." + rs.getString("TABLE_NAME") + " type=" + rs.getString("TABLE_TYPE"));
      } catch (SQLException e) { err("getTables", e); }
      p("== getColumns(public.orders)");
      try (ResultSet rs = md.getColumns(null, "public", "orders", "%")) {
        while (rs.next()) p("  " + rs.getString("COLUMN_NAME") + " " + rs.getString("TYPE_NAME") + " nullable=" + rs.getString("IS_NULLABLE"));
      } catch (SQLException e) { err("getColumns", e); }
      p("== getColumns(inventory_db.stocks)");
      try (ResultSet rs = md.getColumns(null, "inventory_db", "stocks", "%")) {
        while (rs.next()) p("  " + rs.getString("COLUMN_NAME") + " " + rs.getString("TYPE_NAME"));
      } catch (SQLException e) { err("getColumns", e); }
      p("== getPrimaryKeys(public.order_items)");
      try (ResultSet rs = md.getPrimaryKeys(null, "public", "order_items")) {
        while (rs.next()) p("  " + rs.getString("COLUMN_NAME") + " seq=" + rs.getShort("KEY_SEQ") + " pk=" + rs.getString("PK_NAME"));
      } catch (SQLException e) { err("getPrimaryKeys", e); }
      p("== getIndexInfo(public.orders)");
      try (ResultSet rs = md.getIndexInfo(null, "public", "orders", false, false)) {
        while (rs.next()) p("  " + rs.getString("INDEX_NAME") + " " + rs.getString("COLUMN_NAME"));
      } catch (SQLException e) { err("getIndexInfo", e); }
      p("== getImportedKeys(public.order_items)");
      try (ResultSet rs = md.getImportedKeys(null, "public", "order_items")) {
        int n = 0; while (rs.next()) n++; p("  rows=" + n);
      } catch (SQLException e) { err("getImportedKeys", e); }

      // PreparedStatement batch
      p("== PreparedStatement batch (3 rows, autocommit)");
      try (PreparedStatement ps = c.prepareStatement(
          "INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES (?,?,?,?,?,?)")) {
        for (int i = 1; i <= 3; i++) {
          ps.setString(1, "compat-jdbc-b" + i); ps.setString(2, "compat-req-b" + i); ps.setString(3, "cust-fiction");
          ps.setString(4, "CREATED"); ps.setLong(5, 100L * i); ps.setLong(6, 1700000000000L); ps.addBatch();
        }
        int[] r = ps.executeBatch();
        p("  executeBatch=" + java.util.Arrays.toString(r));
      } catch (SQLException e) { err("batch", e); }
      p("== batch (autocommit=false, then commit)");
      c.setAutoCommit(false);
      try (PreparedStatement ps = c.prepareStatement("UPDATE orders SET status=? WHERE order_id=?")) {
        for (int i = 1; i <= 3; i++) { ps.setString(1, "CANCELLED"); ps.setString(2, "compat-jdbc-b" + i); ps.addBatch(); }
        p("  executeBatch=" + java.util.Arrays.toString(ps.executeBatch()));
        c.commit();
        p("  commit OK");
      } catch (SQLException e) { err("batch tx", e); c.rollback(); }
      c.setAutoCommit(true);
      try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
          "SELECT order_id, status FROM orders WHERE order_id IN ('compat-jdbc-b1','compat-jdbc-b2','compat-jdbc-b3') ORDER BY order_id")) {
        while (rs.next()) p("  " + rs.getString(1) + " " + rs.getString(2));
      }

      // 2 名前空間にまたがるトランザクション
      p("== transaction across order_db (PostgreSQL) and inventory_db (MySQL)");
      int before = stock(c, "P-001");
      c.setAutoCommit(false);
      try (PreparedStatement a = c.prepareStatement(
               "INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ('compat-jdbc-x1','compat-req-x1','cust-fiction','CREATED',220,1700000000000)");
           PreparedStatement b = c.prepareStatement("UPDATE inventory_db.stocks SET quantity = quantity - 1 WHERE product_id = ?")) {
        a.executeUpdate(); b.setString(1, "P-001"); p("  update stocks=" + b.executeUpdate());
        c.commit(); p("  commit OK");
      } catch (SQLException e) { err("cross tx", e); c.rollback(); }
      c.setAutoCommit(true);
      p("  stock P-001 before=" + before + " after=" + stock(c, "P-001") + " order exists=" + exists(c, "compat-jdbc-x1"));
      p("== cross-namespace rollback");
      c.setAutoCommit(false);
      try (Statement st = c.createStatement()) {
        st.executeUpdate("INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ('compat-jdbc-x2','compat-req-x2','cust-fiction','CREATED',220,1700000000000)");
        st.executeUpdate("UPDATE inventory_db.stocks SET quantity = quantity - 1 WHERE product_id = 'P-001'");
        c.rollback(); p("  rollback OK");
      }
      c.setAutoCommit(true);
      p("  stock P-001=" + stock(c, "P-001") + " order x2 exists=" + exists(c, "compat-jdbc-x2"));
    }

    conflict();
    forUpdate();
    scanOwnWrite();

    try (Connection c = conn(); Statement st = c.createStatement()) {
      p("== cleanup: delete " + st.executeUpdate("DELETE FROM orders WHERE order_id LIKE 'compat-jdbc-%'") + " rows");
    }
  }

  static int stock(Connection c, String pid) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement("SELECT quantity FROM inventory_db.stocks WHERE product_id=?")) {
      ps.setString(1, pid); try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1); }
    }
  }

  static boolean exists(Connection c, String oid) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM orders WHERE order_id=?")) {
      ps.setString(1, oid); try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
    }
  }

  /** 2 接続が同じ行を読み書きし、後からコミットした側が 40001 になるか。 */
  static void conflict() throws Exception {
    p("== write conflict (two connections, same row inventory_db.stocks P-002)");
    try (Connection c1 = conn(); Connection c2 = conn()) {
      c1.setAutoCommit(false); c2.setAutoCommit(false);
      int q1 = stock(c1, "P-002"), q2 = stock(c2, "P-002");
      p("  c1 read=" + q1 + " c2 read=" + q2);
      try (PreparedStatement u1 = c1.prepareStatement("UPDATE inventory_db.stocks SET quantity=? WHERE product_id='P-002'");
           PreparedStatement u2 = c2.prepareStatement("UPDATE inventory_db.stocks SET quantity=? WHERE product_id='P-002'")) {
        u1.setInt(1, q1 - 1); p("  c1 update=" + u1.executeUpdate());
        u2.setInt(1, q2 - 1); p("  c2 update=" + u2.executeUpdate());
        c1.commit(); p("  c1 commit OK");
        try { c2.commit(); p("  c2 commit OK (no conflict detected!)"); }
        catch (SQLException e) { err("  c2 commit", e); try { c2.rollback(); } catch (SQLException ignore) {} }
      }
      c1.setAutoCommit(true); c2.setAutoCommit(true);
      p("  final P-002=" + stock(c1, "P-002"));
      // 元に戻す
      try (PreparedStatement u = c1.prepareStatement("UPDATE inventory_db.stocks SET quantity=? WHERE product_id='P-002'")) {
        u.setInt(1, q1); u.executeUpdate();
      }
    }
  }

  /** SELECT ... FOR UPDATE が他接続の更新をブロックしないこと。 */
  static void forUpdate() throws Exception {
    p("== SELECT ... FOR UPDATE (c1 holds, c2 updates same row P-003)");
    ExecutorService ex = Executors.newSingleThreadExecutor();
    try (Connection c1 = conn(); Connection c2 = conn()) {
      c1.setAutoCommit(false);
      int q;
      try (Statement st = c1.createStatement(); ResultSet rs = st.executeQuery(
          "SELECT quantity FROM inventory_db.stocks WHERE product_id='P-003' FOR UPDATE")) {
        rs.next(); q = rs.getInt(1); p("  c1 SELECT FOR UPDATE ok, quantity=" + q);
      } catch (SQLException e) { err("  c1 for update", e); c1.rollback(); return; }
      long t0 = System.nanoTime();
      Future<String> f = ex.submit(() -> {
        try (PreparedStatement u = c2.prepareStatement("UPDATE inventory_db.stocks SET quantity=? WHERE product_id='P-003'")) {
          u.setInt(1, q - 1); return "c2 autocommit update=" + u.executeUpdate();
        } catch (SQLException e) { return "c2 SQLException SQLSTATE=" + e.getSQLState() + " " + e.getMessage(); }
      });
      try { p("  " + f.get(20, TimeUnit.SECONDS) + " elapsed_ms=" + (System.nanoTime() - t0) / 1_000_000 + " (c1 still open -> not blocked)"); }
      catch (TimeoutException te) { p("  c2 blocked > 20s (locking observed)"); }
      try (PreparedStatement u = c1.prepareStatement("UPDATE inventory_db.stocks SET quantity=? WHERE product_id='P-003'")) {
        u.setInt(1, q - 1); u.executeUpdate();
        c1.commit(); p("  c1 commit OK (lost update!)");
      } catch (SQLException e) { err("  c1 update+commit after c2", e); try { c1.rollback(); } catch (SQLException ignore) {} }
      c1.setAutoCommit(true);
      p("  final P-003=" + stock(c1, "P-003") + " (original " + q + ")");
      try (PreparedStatement u = c1.prepareStatement("UPDATE inventory_db.stocks SET quantity=? WHERE product_id='P-003'")) {
        u.setInt(1, q); u.executeUpdate();
      }
    } finally { ex.shutdownNow(); }
  }

  /** 同一トランザクションで書いた行を含む範囲を走査する（DB-CORE-10106 の確認）。 */
  static void scanOwnWrite() throws Exception {
    p("== scan including own write in same tx");
    try (Connection c = conn()) {
      c.setAutoCommit(false);
      try (Statement st = c.createStatement()) {
        st.executeUpdate("INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES ('compat-jdbc-s1','compat-req-s1','cust-fiction-scan','CREATED',1,1700000000000)");
        try (ResultSet rs = st.executeQuery("SELECT order_id FROM orders WHERE order_id='compat-jdbc-s1'")) { p("  PK read own write: found=" + rs.next()); }
        try (ResultSet rs = st.executeQuery("SELECT count(*) FROM orders WHERE customer_id='cust-fiction-scan'")) { rs.next(); p("  scan count=" + rs.getInt(1)); }
        c.commit();
      } catch (SQLException e) { err("  scan", e); try { c.rollback(); } catch (SQLException ignore) {} }
    }
  }
}
