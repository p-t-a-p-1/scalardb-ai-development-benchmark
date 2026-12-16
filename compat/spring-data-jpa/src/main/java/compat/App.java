package compat;

import jakarta.persistence.*;
import java.util.List;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Spring Data JPA (Hibernate 6) の最小スモーク（主キーはアプリが採番）。データは架空。 */
@SpringBootApplication
@org.springframework.data.jpa.repository.config.EnableJpaRepositories(considerNestedRepositories = true)
public class App {
  public static void main(String[] args) { SpringApplication.run(App.class, args).close(); }

  @Entity(name = "CompatOrder") @Table(name = "orders")
  public static class Order {
    @Id @Column(name = "order_id") public String orderId;
    @Column(name = "request_id") public String requestId;
    @Column(name = "customer_id") public String customerId;
    public String status;
    @Column(name = "total_amount") public Long totalAmount;
    @Column(name = "created_at") public Long createdAt;
    @Column(name = "cancelled_at") public Long cancelledAt;
    static Order of(String id, String cust) {
      Order o = new Order(); o.orderId = id; o.requestId = id; o.customerId = cust; o.status = "CREATED";
      o.totalAmount = 980L; o.createdAt = 1700000000000L; return o;
    }
    public String toString() { return orderId + "/" + customerId + "/" + status + "/" + totalAmount; }
  }

  @Entity @Table(name = "stocks", schema = "inventory_db")
  public static class Stock {
    @Id @Column(name = "product_id") public String productId;
    public Integer quantity;
    public String toString() { return productId + "/" + quantity; }
  }

  public interface OrderRepo extends JpaRepository<Order, String> {
    @Query("select o from CompatOrder o where o.customerId = :c")
    List<Order> byCustomer(@org.springframework.data.repository.query.Param("c") String c);
  }

  public interface StockRepo extends JpaRepository<Stock, String> {}

  static void p(String s) { System.out.println("[compat] " + s); }

  static String root(Throwable e) {
    Throwable c = e; while (c.getCause() != null) c = c.getCause();
    return e.getClass().getSimpleName() + " root=" + c.getClass().getSimpleName()
        + (c instanceof java.sql.SQLException se ? " SQLSTATE=" + se.getSQLState() : "") + " " + String.valueOf(c.getMessage()).replace('\n', ' ');
  }

  @Bean
  CommandLineRunner run(OrderRepo repo, StockRepo stocks, TransactionTemplate tx, JdbcTemplate jdbc) {
    return a -> {
      p("== save + findById (separate tx)");
      try {
        repo.save(Order.of("compat-jpa-1", "cust-fiction-jpa"));
        p("findById=" + repo.findById("compat-jpa-1").orElse(null));
        p("JPQL byCustomer=" + repo.byCustomer("cust-fiction-jpa"));
      } catch (Exception e) { p("ERROR " + root(e)); }

      p("== tx across namespaces: save order + modify inventory_db.stocks entity");
      try {
        tx.executeWithoutResult(s -> {
          repo.save(Order.of("compat-jpa-2", "cust-fiction-jpa2"));
          Stock st = stocks.findById("P-004").orElseThrow(); st.quantity = st.quantity - 1;
        });
        p("after commit stock=" + stocks.findById("P-004").orElse(null) + " order=" + repo.findById("compat-jpa-2").orElse(null));
        tx.executeWithoutResult(s -> { Stock st = stocks.findById("P-004").orElseThrow(); st.quantity = st.quantity + 1; });
      } catch (Exception e) { p("ERROR " + root(e)); }

      p("== same tx: save then JPQL query (auto-flush, then scan)");
      try {
        tx.executeWithoutResult(s -> {
          repo.save(Order.of("compat-jpa-3", "cust-fiction-jpa"));
          p("JPQL byCustomer in tx=" + repo.byCustomer("cust-fiction-jpa"));
        });
      } catch (Exception e) { p("ERROR " + root(e)); }

      p("== same tx: save then findAll()");
      try {
        tx.executeWithoutResult(s -> {
          repo.save(Order.of("compat-jpa-4", "cust-fiction-jpa"));
          p("findAll size in tx=" + repo.findAll().size());
        });
      } catch (Exception e) { p("ERROR " + root(e)); }

      p("== cleanup deleted=" + jdbc.update("DELETE FROM orders WHERE order_id LIKE 'compat-jpa-%'"));
    };
  }
}
