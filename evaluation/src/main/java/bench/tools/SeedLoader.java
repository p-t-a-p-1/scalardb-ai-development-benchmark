package bench.tools;

import com.scalar.db.api.DistributedTransaction;
import com.scalar.db.api.DistributedTransactionAdmin;
import com.scalar.db.api.DistributedTransactionManager;
import com.scalar.db.api.Insert;
import com.scalar.db.io.Key;
import com.scalar.db.service.TransactionFactory;
import java.nio.file.Path;

/**
 * 業務テーブルを空にして初期データを投入する。
 *
 * <p>使い方: SeedLoader &lt;seed.json&gt; &lt;scalardb client properties&gt;
 *
 * <p>ScalarDB Cluster の Transaction API（Cluster Java Client SDK）を使う。対象方式に関係なく同じ経路で投入する。
 */
public final class SeedLoader {
  public static void main(String[] args) throws Exception {
    if (args.length < 2) {
      System.err.println("usage: SeedLoader <seed.json> <client.properties>");
      System.exit(2);
    }
    Seed seed = Seed.load(Path.of(args[0]));
    TransactionFactory factory = TransactionFactory.create(args[1]);
    DistributedTransactionAdmin admin = factory.getTransactionAdmin();
    DistributedTransactionManager manager = factory.getTransactionManager();
    try {
      String[][] tables = {
        {Tables.ORDER_NS, Tables.ORDERS},
        {Tables.ORDER_NS, Tables.ORDER_ITEMS},
        {Tables.ORDER_NS, Tables.ORDER_REQUESTS},
        {Tables.INVENTORY_NS, Tables.PRODUCTS},
        {Tables.INVENTORY_NS, Tables.STOCKS},
      };
      for (String[] t : tables) {
        admin.truncateTable(t[0], t[1]);
      }
      DistributedTransaction tx = manager.begin();
      try {
        for (Seed.Product p : seed.products().values()) {
          tx.insert(
              Insert.newBuilder()
                  .namespace(Tables.INVENTORY_NS)
                  .table(Tables.PRODUCTS)
                  .partitionKey(Key.ofText("product_id", p.productId()))
                  .textValue("name", p.name())
                  .bigIntValue("price", p.price())
                  .build());
          tx.insert(
              Insert.newBuilder()
                  .namespace(Tables.INVENTORY_NS)
                  .table(Tables.STOCKS)
                  .partitionKey(Key.ofText("product_id", p.productId()))
                  .intValue("quantity", p.stock())
                  .build());
        }
        tx.commit();
      } catch (Exception e) {
        tx.rollback();
        throw e;
      }
      System.out.printf("seeded %d products (orders truncated)%n", seed.products().size());
    } finally {
      manager.close();
      admin.close();
    }
  }
}
