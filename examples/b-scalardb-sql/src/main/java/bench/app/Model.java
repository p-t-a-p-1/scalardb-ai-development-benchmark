package bench.app;

import java.util.List;

/** API の入出力 DTO（契約 2章）。 */
public final class Model {
  private Model() {}

  public record Product(String productId, String name, long price) {}

  public record Stock(String productId, int quantity) {}

  public record ItemRequest(String productId, Integer quantity) {}

  public record PlaceOrderRequest(String requestId, String customerId, List<ItemRequest> items) {}

  public record OrderItem(String productId, int quantity, long unitPrice) {}

  public record Order(
      String orderId,
      String requestId,
      String customerId,
      String status,
      List<OrderItem> items,
      long totalAmount) {}
}
