package bench.app.api;

import bench.app.model.Models.Product;
import bench.app.model.Models.Stock;
import bench.app.service.ShopService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ProductController {

  private final ShopService shop;

  public ProductController(ShopService shop) {
    this.shop = shop;
  }

  @GetMapping("/products")
  public List<Product> listProducts() {
    return shop.listProducts();
  }

  @GetMapping("/products/{productId}")
  public Product getProduct(@PathVariable("productId") String productId) {
    return shop.getProduct(productId);
  }

  @GetMapping("/products/{productId}/stock")
  public Stock getStock(@PathVariable("productId") String productId) {
    return shop.getStock(productId);
  }
}
