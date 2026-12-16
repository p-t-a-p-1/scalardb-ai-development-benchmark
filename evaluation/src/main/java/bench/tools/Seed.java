package bench.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** datasets/seed.json の読み込み。テストと評価ツールで共有する。 */
public final class Seed {
  public record Product(String productId, String name, long price, int stock, String purpose) {}

  private final Map<String, Product> products;
  private final List<String> customers;

  private Seed(Map<String, Product> products, List<String> customers) {
    this.products = products;
    this.customers = customers;
  }

  public static Seed load(Path path) throws IOException {
    JsonNode root = new ObjectMapper().readTree(path.toFile());
    Map<String, Product> products = new LinkedHashMap<>();
    for (JsonNode p : root.get("products")) {
      Product product =
          new Product(
              p.get("productId").asText(),
              p.get("name").asText(),
              p.get("price").asLong(),
              p.get("stock").asInt(),
              p.path("purpose").asText(""));
      products.put(product.productId(), product);
    }
    List<String> customers = new ArrayList<>();
    root.get("customers").forEach(c -> customers.add(c.asText()));
    return new Seed(products, customers);
  }

  public static Seed loadDefault() throws IOException {
    String p = System.getProperty("bench.seed", "../datasets/seed.json");
    return load(Path.of(p));
  }

  public Map<String, Product> products() {
    return products;
  }

  public Product product(String id) {
    Product p = products.get(id);
    if (p == null) {
      throw new IllegalArgumentException("seed.json に商品がありません: " + id);
    }
    return p;
  }

  public List<String> customers() {
    return customers;
  }
}
