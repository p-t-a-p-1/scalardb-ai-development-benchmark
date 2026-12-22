package bench.app;

import bench.app.Model.Order;
import bench.app.Model.PlaceOrderRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/orders")
public class OrderController {
  private final ShopService shop;

  public OrderController(ShopService shop) {
    this.shop = shop;
  }

  @PostMapping
  public ResponseEntity<Order> place(
      @RequestBody PlaceOrderRequest request,
      @RequestHeader(value = "X-Bench-Fault", required = false) String fault) {
    ShopService.Placed placed = shop.placeOrder(request, fault);
    return ResponseEntity.status(placed.created() ? HttpStatus.CREATED : HttpStatus.OK)
        .body(placed.order());
  }

  @GetMapping("/{orderId}")
  public Order get(@PathVariable String orderId) {
    return shop.getOrder(orderId);
  }

  @PostMapping("/{orderId}/cancel")
  public Order cancel(
      @PathVariable String orderId,
      @RequestHeader(value = "X-Bench-Fault", required = false) String fault) {
    return shop.cancelOrder(orderId, fault);
  }
}
