package bench.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import bench.tools.Seed;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("商品・在庫の参照")
class CatalogTest extends AcceptanceBase {

  @Test
  @DisplayName("AT-01 ヘルスチェックが200を返す")
  void health() {
    Api.Res r = Api.get("/health");
    assertThat(r.status()).as(r.toString()).isEqualTo(200);
    assertThat(r.json().path("status").asText()).isEqualTo("UP");
  }

  @Test
  @DisplayName("AT-02 商品一覧が全商品を productId 昇順で返す")
  void listProducts() {
    Api.Res r = Api.get("/products");
    assertThat(r.status()).as(r.toString()).isEqualTo(200);
    assertThat(r.json().isArray()).as("配列").isTrue();
    List<String> ids = new ArrayList<>();
    for (JsonNode p : r.json()) {
      String id = p.path("productId").asText();
      ids.add(id);
      Seed.Product expected = seed.product(id);
      assertThat(p.path("name").asText()).as("name of " + id).isEqualTo(expected.name());
      assertThat(p.path("price").asLong()).as("price of " + id).isEqualTo(expected.price());
    }
    List<String> expectedIds = new ArrayList<>(seed.products().keySet());
    expectedIds.sort(String::compareTo);
    assertThat(ids).containsExactlyElementsOf(expectedIds);
  }

  @Test
  @DisplayName("AT-03 商品を1件取得できる")
  void getProduct() {
    Api.Res r = Api.get("/products/P-003");
    assertThat(r.status()).as(r.toString()).isEqualTo(200);
    assertThat(r.json().path("productId").asText()).isEqualTo("P-003");
    assertThat(r.json().path("name").asText()).isEqualTo(seed.product("P-003").name());
    assertThat(r.json().path("price").asLong()).isEqualTo(price("P-003"));
  }

  @Test
  @DisplayName("AT-04 在庫を取得できる（在庫0を含む）")
  void getStock() {
    Api.Res r = Api.get("/products/P-002/stock");
    assertThat(r.status()).as(r.toString()).isEqualTo(200);
    assertThat(r.json().path("productId").asText()).isEqualTo("P-002");
    assertThat(r.json().path("quantity").asInt()).isEqualTo(initialStock("P-002"));
    assertThat(Api.stock("P-005")).isZero();
  }

  @Test
  @DisplayName("AT-05 存在しない商品は404 PRODUCT_NOT_FOUND")
  void unknownProduct() {
    Api.Res r1 = Api.get("/products/P-999");
    assertThat(r1.status()).as(r1.toString()).isEqualTo(404);
    assertThat(r1.code()).isEqualTo("PRODUCT_NOT_FOUND");
    Api.Res r2 = Api.get("/products/P-999/stock");
    assertThat(r2.status()).as(r2.toString()).isEqualTo(404);
    assertThat(r2.code()).isEqualTo("PRODUCT_NOT_FOUND");
  }
}
