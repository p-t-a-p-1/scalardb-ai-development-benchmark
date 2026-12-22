package bench.app.model;

import java.util.List;

/** API の入出力 DTO（api-contract.md 2章）。 */
public final class Models {

  private Models() {}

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

  public record ErrorBody(String code, String message) {}

  /** 注文登録の結果。replay=true は同じ requestId の再送（既存の注文を返した）。 */
  public record PlaceResult(Order order, boolean replay) {}
}
