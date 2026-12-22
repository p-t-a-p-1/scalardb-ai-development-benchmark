package bench.app;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CatalogController {

  private final CatalogService catalog;

  public CatalogController(CatalogService catalog) {
    this.catalog = catalog;
  }

  @GetMapping("/health")
  Map<String, String> health() {
    return Map.of("status", "UP");
  }

  @GetMapping("/products")
  List<Dtos.Product> products() {
    return catalog.listProducts();
  }

  @GetMapping("/products/{productId}")
  Dtos.Product product(@PathVariable String productId) {
    return catalog.getProduct(productId);
  }

  @GetMapping("/products/{productId}/stock")
  Dtos.Stock stock(@PathVariable String productId) {
    return catalog.getStock(productId);
  }
}
