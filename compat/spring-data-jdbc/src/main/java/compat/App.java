package compat;

import java.util.List;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;
import org.springframework.data.repository.ListCrudRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Spring Data JDBC の最小スモーク（主キーはアプリが採番）。データは架空。 */
@SpringBootApplication
@org.springframework.data.jdbc.repository.config.EnableJdbcRepositories(considerNestedRepositories = true)
public class App {
  public static void main(String[] args) { SpringApplication.run(App.class, args).close(); }

  @Table("orders")
  public static class Order implements Persistable<String> {
    @Id @Column("order_id") String orderId;
    @Column("request_id") String requestId;
    @Column("customer_id") String customerId;
    String status;
    @Column("total_amount") Long totalAmount;
    @Column("created_at") Long createdAt;
    @Column("cancelled_at") Long cancelledAt;
    @Transient boolean isNew;
    public String getId() { return orderId; }
    public boolean isNew() { return isNew; }
    static Order of(String id, String cust, boolean isNew) {
      Order o = new Order(); o.orderId = id; o.requestId = id; o.customerId = cust; o.status = "CREATED";
      o.totalAmount = 120L; o.createdAt = 1700000000000L; o.isNew = isNew; return o;
    }
    public String toString() { return orderId + "/" + customerId + "/" + status + "/" + totalAmount; }
  }

  /** Persistable を実装しない版（id が非 null なので save は UPDATE になる） */
  @Table("orders")
  public static class PlainOrder {
    @Id @Column("order_id") String orderId;
    @Column("request_id") String requestId;
    @Column("customer_id") String customerId;
    String status;
    @Column("total_amount") Long totalAmount;
    @Column("created_at") Long createdAt;
    @Column("cancelled_at") Long cancelledAt;
  }

  public interface OrderRepo extends ListCrudRepository<Order, String> {
    List<Order> findByCustomerId(String customerId);
  }

  public interface PlainOrderRepo extends ListCrudRepository<PlainOrder, String> {}

  static void p(String s) { System.out.println("[compat] " + s); }

  static String root(Throwable e) {
    Throwable c = e; while (c.getCause() != null) c = c.getCause();
    return e.getClass().getSimpleName() + " root=" + c.getClass().getSimpleName()
        + (c instanceof java.sql.SQLException se ? " SQLSTATE=" + se.getSQLState() : "") + " " + String.valueOf(c.getMessage()).replace('\n', ' ');
  }

  @Bean
  CommandLineRunner run(OrderRepo repo, PlainOrderRepo plain, TransactionTemplate tx, JdbcTemplate jdbc) {
    return a -> {
      p("== save (Persistable.isNew=true -> INSERT) + findById");
      try {
        repo.save(Order.of("compat-sdj-1", "cust-fiction-sdj", true));
        p("findById=" + repo.findById("compat-sdj-1").orElse(null));
        p("findByCustomerId=" + repo.findByCustomerId("cust-fiction-sdj"));
      } catch (Exception e) { p("ERROR " + root(e)); }

      p("== update via save (isNew=false -> UPDATE)");
      try {
        Order o = repo.findById("compat-sdj-1").orElseThrow(); o.status = "CANCELLED";
        repo.save(o); p("after update=" + repo.findById("compat-sdj-1").orElse(null));
      } catch (Exception e) { p("ERROR " + root(e)); }

      p("== save without Persistable (assigned id -> Spring issues UPDATE)");
      try {
        PlainOrder po = new PlainOrder(); po.orderId = "compat-sdj-2"; po.requestId = "compat-sdj-2"; po.customerId = "cust-fiction-sdj";
        po.status = "CREATED"; po.totalAmount = 1L; po.createdAt = 1700000000000L;
        plain.save(po); p("saved (unexpected)");
      } catch (Exception e) { p("ERROR " + root(e)); }

      p("== @Transactional: save then derived query (scan) in same tx");
      try {
        tx.executeWithoutResult(s -> {
          repo.save(Order.of("compat-sdj-3", "cust-fiction-sdj", true));
          p("findById in tx=" + repo.findById("compat-sdj-3").orElse(null));
          p("findByCustomerId in tx=" + repo.findByCustomerId("cust-fiction-sdj"));
        });
      } catch (Exception e) { p("ERROR " + root(e)); }

      p("== cleanup deleted=" + jdbc.update("DELETE FROM orders WHERE order_id LIKE 'compat-sdj-%'"));
    };
  }
}
