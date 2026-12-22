package bench.app;

import java.util.List;

/** API の入出力（api-contract.md 2章）。 */
public final class Dtos {
  private Dtos() {}

  public record Product(String productId, String name, long price) {}

  public record Stock(String productId, int quantity) {}

  /** 検証のため null を許す型で受ける。 */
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

  public record ErrorBody(String code, String message) {}
}
