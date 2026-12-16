package compat;

import java.util.List;
import org.apache.ibatis.annotations.*;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

/** MyBatis 3 の最小スモーク。データは架空。 */
public class MyBatisCheck {
  public static class Order {
    public String orderId; public String customerId; public String status; public Long totalAmount;
    public String toString() { return orderId + "/" + customerId + "/" + status + "/" + totalAmount; }
  }

  public static class StockRow { public String productId; public String name; public Integer quantity;
    public String toString() { return productId + "/" + name + "/" + quantity; } }

  public interface OrderMapper {
    @Insert("INSERT INTO orders(order_id, request_id, customer_id, status, total_amount, created_at) VALUES (#{orderId}, #{orderId}, #{customerId}, #{status}, #{totalAmount}, 1700000000000)")
    int insert(Order o);
    @Select("SELECT order_id AS orderId, customer_id AS customerId, status, total_amount AS totalAmount FROM orders WHERE order_id = #{id}")
    Order findById(String id);
    @Select("SELECT order_id AS orderId, customer_id AS customerId, status, total_amount AS totalAmount FROM orders WHERE customer_id = #{c}")
    List<Order> findByCustomer(String c);
    @Update("UPDATE inventory_db.stocks SET quantity = quantity - #{n} WHERE product_id = #{pid}")
    int decrementStock(@Param("pid") String pid, @Param("n") int n);
    @Select("SELECT p.product_id AS productId, p.name, s.quantity FROM inventory_db.products p JOIN inventory_db.stocks s ON p.product_id = s.product_id WHERE p.product_id = #{pid}")
    StockRow stock(String pid);
    @Delete("DELETE FROM orders WHERE order_id LIKE 'compat-mybatis-%'")
    int cleanup();
  }

  static void p(String s) { System.out.println(s); }

  public static void main(String[] args) {
    UnpooledDataSource ds = new UnpooledDataSource("org.postgresql.Driver",
        "jdbc:postgresql://localhost:16432/order_db?sslmode=disable", "bench", "");
    Configuration cfg = new Configuration(new Environment("compat", new JdbcTransactionFactory(), ds));
    cfg.addMapper(OrderMapper.class);
    SqlSessionFactory f = new SqlSessionFactoryBuilder().build(cfg);

    p("== tx1: insert order + decrement stock (2 namespaces), commit");
    try (SqlSession s = f.openSession(false)) {
      OrderMapper m = s.getMapper(OrderMapper.class);
      Order o = new Order(); o.orderId = "compat-mybatis-1"; o.customerId = "cust-fiction-mb"; o.status = "CREATED"; o.totalAmount = 980L;
      p("  insert=" + m.insert(o));
      p("  decrementStock=" + m.decrementStock("P-003", 1));
      p("  findById (own write, PK read)=" + m.findById("compat-mybatis-1"));
      s.commit(); p("  commit OK");
    } catch (Exception e) { p("  ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage()); }

    p("== tx2: read in new session");
    try (SqlSession s = f.openSession(true)) {
      OrderMapper m = s.getMapper(OrderMapper.class);
      p("  findById=" + m.findById("compat-mybatis-1"));
      p("  findByCustomer=" + m.findByCustomer("cust-fiction-mb"));
      p("  stock P-003=" + m.stock("P-003"));
    } catch (Exception e) { p("  ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage()); }

    p("== tx3: insert then non-PK select in same tx (expect DB-CORE-10106)");
    try (SqlSession s = f.openSession(false)) {
      OrderMapper m = s.getMapper(OrderMapper.class);
      Order o = new Order(); o.orderId = "compat-mybatis-2"; o.customerId = "cust-fiction-mb"; o.status = "CREATED"; o.totalAmount = 1L;
      m.insert(o);
      p("  findByCustomer=" + m.findByCustomer("cust-fiction-mb"));
      s.commit();
    } catch (Exception e) {
      Throwable c = e; while (c.getCause() != null) c = c.getCause();
      p("  ERROR " + e.getClass().getSimpleName() + " root=" + c.getClass().getSimpleName()
          + (c instanceof java.sql.SQLException se ? " SQLSTATE=" + se.getSQLState() : "") + " " + c.getMessage().replace('\n', ' '));
    }

    try (SqlSession s = f.openSession(true)) {
      OrderMapper m = s.getMapper(OrderMapper.class);
      p("== cleanup deleted=" + m.cleanup() + "; restore stock P-003 " + m.decrementStock("P-003", -1));
    }
  }
}
