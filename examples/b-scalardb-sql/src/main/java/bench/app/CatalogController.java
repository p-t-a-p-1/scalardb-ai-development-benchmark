package bench.app;

import bench.app.Model.Product;
import bench.app.Model.Stock;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** ヘルスチェック・商品・在庫の参照。 */
@RestController
public class CatalogController {
  private final ShopService shop;

  public CatalogController(ShopService shop) {
    this.shop = shop;
  }

  @GetMapping("/health")
  public Map<String, String> health() {
    return Map.of("status", "UP");
  }

  @GetMapping("/products")
  public List<Product> products() {
    return shop.listProducts();
  }

  @GetMapping("/products/{productId}")
  public Product product(@PathVariable String productId) {
    return shop.getProduct(productId);
  }

  @GetMapping("/products/{productId}/stock")
  public Stock stock(@PathVariable String productId) {
    return shop.getStock(productId);
  }
}
