package bench.acceptance;

import static bench.acceptance.Api.line;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("注文登録・取得")
class OrderPlacementTest extends AcceptanceBase {

  @Test
  @DisplayName("AT-10 単品注文: 201で注文を返し、在庫が数量分減る")
  void placeSingleItemOrder() {
    assertFreshStock("P-101");
    String rid = Api.newRequestId("at10");
    Api.Res r = Api.placeOrder(rid, CUSTOMER, line("P-101", 3));
    assertThat(r.status()).as(r.toString()).isEqualTo(201);
    JsonNode o = r.json();
    assertOrderShape(o, rid, CUSTOMER);
    assertThat(o.path("status").asText()).isEqualTo("PLACED");
    assertThat(o.path("items")).hasSize(1);
    assertThat(o.path("items").get(0).path("productId").asText()).isEqualTo("P-101");
    assertThat(o.path("items").get(0).path("quantity").asInt()).isEqualTo(3);
    assertThat(o.path("items").get(0).path("unitPrice").asLong()).isEqualTo(price("P-101"));
    assertThat(o.path("totalAmount").asLong()).isEqualTo(3 * price("P-101"));
    assertThat(Api.stock("P-101")).isEqualTo(initialStock("P-101") - 3);
  }

  @Test
  @DisplayName("AT-11 複数明細の注文: 明細は productId 昇順、合計金額と各在庫が正しい")
  void placeMultiItemOrder() {
    assertFreshStock("P-102");
    assertFreshStock("P-103");
    String rid = Api.newRequestId("at11");
    Api.Res r = Api.placeOrder(rid, CUSTOMER, line("P-103", 1), line("P-102", 4));
    assertThat(r.status()).as(r.toString()).isEqualTo(201);
    JsonNode items = r.json().path("items");
    assertThat(items).hasSize(2);
    assertThat(items.get(0).path("productId").asText()).isEqualTo("P-102");
    assertThat(items.get(1).path("productId").asText()).isEqualTo("P-103");
    assertThat(r.json().path("totalAmount").asLong())
        .isEqualTo(4 * price("P-102") + price("P-103"));
    assertThat(Api.stock("P-102")).isEqualTo(initialStock("P-102") - 4);
    assertThat(Api.stock("P-103")).isEqualTo(initialStock("P-103") - 1);
  }

  @Test
  @DisplayName("AT-12 登録した注文を取得できる")
  void getPlacedOrder() {
    String rid = Api.newRequestId("at12");
    Api.Res placed = Api.placeOrder(rid, "C-0002", line("P-001", 1), line("P-002", 2));
    assertThat(placed.status()).as(placed.toString()).isEqualTo(201);
    String orderId = placed.json().path("orderId").asText();
    Api.Res got = Api.getOrder(orderId);
    assertThat(got.status()).as(got.toString()).isEqualTo(200);
    assertOrderShape(got.json(), rid, "C-0002");
    assertThat(got.json().path("orderId").asText()).isEqualTo(orderId);
    assertThat(got.json().path("status").asText()).isEqualTo("PLACED");
    assertThat(got.json().path("items")).isEqualTo(placed.json().path("items"));
    assertThat(got.json().path("totalAmount").asLong())
        .isEqualTo(price("P-001") + 2 * price("P-002"));
  }

  @Test
  @DisplayName("AT-13 存在しない注文は404 ORDER_NOT_FOUND")
  void unknownOrder() {
    Api.Res r = Api.getOrder("00000000-0000-0000-0000-000000000000");
    assertThat(r.status()).as(r.toString()).isEqualTo(404);
    assertThat(r.code()).isEqualTo("ORDER_NOT_FOUND");
  }

  @Test
  @DisplayName("AT-14 入力不正は400 VALIDATION_ERROR（数量0、明細なし、requestId なし、商品重複、不正な障害注入値）")
  void validationErrors() {
    int before = Api.stock("P-004");
    Api.Res zeroQty = Api.placeOrder(Api.newRequestId("at14a"), CUSTOMER, line("P-004", 0));
    assertThat(zeroQty.status()).as(zeroQty.toString()).isEqualTo(400);
    assertThat(zeroQty.code()).isEqualTo("VALIDATION_ERROR");

    Api.Res noItems = Api.placeOrder(Api.newRequestId("at14b"), CUSTOMER);
    assertThat(noItems.status()).as(noItems.toString()).isEqualTo(400);
    assertThat(noItems.code()).isEqualTo("VALIDATION_ERROR");

    Api.Res noRequestId =
        Api.post("/orders", "{\"customerId\":\"C-0001\",\"items\":[{\"productId\":\"P-004\",\"quantity\":1}]}", null);
    assertThat(noRequestId.status()).as(noRequestId.toString()).isEqualTo(400);
    assertThat(noRequestId.code()).isEqualTo("VALIDATION_ERROR");

    Api.Res dup =
        Api.placeOrder(Api.newRequestId("at14d"), CUSTOMER, line("P-004", 1), line("P-004", 1));
    assertThat(dup.status()).as(dup.toString()).isEqualTo(400);
    assertThat(dup.code()).isEqualTo("VALIDATION_ERROR");

    Api.Res badFault =
        Api.placeOrderWithFault("NO_SUCH_FAULT", Api.newRequestId("at14e"), CUSTOMER, line("P-004", 1));
    assertThat(badFault.status()).as(badFault.toString()).isEqualTo(400);
    assertThat(badFault.code()).isEqualTo("VALIDATION_ERROR");

    assertThat(Api.stock("P-004")).as("入力不正では在庫が変わらない").isEqualTo(before);
  }

  @Test
  @DisplayName("AT-15 存在しない商品を含む注文は404 PRODUCT_NOT_FOUND で、他の在庫も変わらない")
  void unknownProductInOrder() {
    assertFreshStock("P-104");
    String rid = Api.newRequestId("at15");
    Api.Res r = Api.placeOrder(rid, CUSTOMER, line("P-104", 1), line("P-999", 1));
    assertThat(r.status()).as(r.toString()).isEqualTo(404);
    assertThat(r.code()).isEqualTo("PRODUCT_NOT_FOUND");
    assertThat(Api.stock("P-104")).isEqualTo(initialStock("P-104"));
  }
}
