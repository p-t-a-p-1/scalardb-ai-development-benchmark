package bench.app.api;

import bench.app.model.Models.Order;
import bench.app.model.Models.PlaceOrderRequest;
import bench.app.model.Models.PlaceResult;
import bench.app.service.Fault;
import bench.app.service.ShopService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OrderController {

  private static final String FAULT_HEADER = "X-Bench-Fault";

  private final ShopService shop;

  public OrderController(ShopService shop) {
    this.shop = shop;
  }

  @PostMapping("/orders")
  public ResponseEntity<Order> placeOrder(
      @RequestHeader(value = FAULT_HEADER, required = false) String faultHeader,
      @RequestBody PlaceOrderRequest body) {
    Fault fault = shop.resolveFault(faultHeader);
    PlaceResult result = shop.placeOrder(body, fault);
    HttpStatus status = result.replay() ? HttpStatus.OK : HttpStatus.CREATED;
    return ResponseEntity.status(status).body(result.order());
  }

  @GetMapping("/orders/{orderId}")
  public Order getOrder(@PathVariable("orderId") String orderId) {
    return shop.getOrder(orderId);
  }

  @PostMapping("/orders/{orderId}/cancel")
  public Order cancelOrder(
      @PathVariable("orderId") String orderId,
      @RequestHeader(value = FAULT_HEADER, required = false) String faultHeader) {
    Fault fault = shop.resolveFault(faultHeader);
    return shop.cancelOrder(orderId, fault);
  }
}
