package bench.app;

import com.scalar.db.api.Isolation;
import com.scalar.db.api.Result;
import com.scalar.db.api.Scan;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

import static bench.app.Tables.*;

/** 商品と在庫の参照（読み取りのみ）。 */
@Service
public class CatalogService {

  private final TxRunner tx;

  public CatalogService(TxRunner tx) {
    this.tx = tx;
  }

  public List<Dtos.Product> listProducts() {
    return tx.execute(
        Isolation.SNAPSHOT,
        null,
        (t, f) -> {
          List<Result> rows =
              t.scan(Scan.newBuilder().namespace(INVENTORY_DB).table(PRODUCTS).all().build());
          List<Dtos.Product> products =
              rows.stream()
                  .map(CatalogService::toProduct)
                  .sorted(Comparator.comparing(Dtos.Product::productId))
                  .toList();
          return new TxRunner.Plan<>(products, false);
        });
  }

  public Dtos.Product getProduct(String productId) {
    return tx.execute(
        Isolation.SNAPSHOT,
        null,
        (t, f) -> {
          Dtos.Product p = findProduct(t, productId)
              .orElseThrow(() -> notFound(productId));
          return new TxRunner.Plan<>(p, false);
        });
  }

  public Dtos.Stock getStock(String productId) {
    return tx.execute(
        Isolation.SNAPSHOT,
        null,
        (t, f) -> {
          if (findProduct(t, productId).isEmpty()) {
            throw notFound(productId);
          }
          int quantity =
              t.get(CatalogOrderGets.get(INVENTORY_DB, STOCKS, "product_id", productId))
                  .map(r -> r.getInt("quantity"))
                  .orElse(0);
          return new TxRunner.Plan<>(new Dtos.Stock(productId, quantity), false);
        });
  }

  static Optional<Dtos.Product> findProduct(com.scalar.db.api.DistributedTransaction t, String productId)
      throws com.scalar.db.exception.transaction.TransactionException {
    return t.get(CatalogOrderGets.get(INVENTORY_DB, PRODUCTS, "product_id", productId)).map(CatalogService::toProduct);
  }


  static Dtos.Product toProduct(Result r) {
    return new Dtos.Product(r.getText("product_id"), r.getText("name"), r.getBigInt("price"));
  }

  static ApiException notFound(String productId) {
    return new ApiException(404, "PRODUCT_NOT_FOUND", "商品が見つかりません: " + productId);
  }
}
