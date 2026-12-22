package bench.app;

import org.springframework.beans.factory.annotation.Value;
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

  private final OrderService orders;
  private final boolean faultInjectionEnabled;

  public OrderController(
      OrderService orders,
      @Value("${bench.fault-injection.enabled:false}") boolean faultInjectionEnabled) {
    this.orders = orders;
    this.faultInjectionEnabled = faultInjectionEnabled;
  }

  @PostMapping
  ResponseEntity<Dtos.Order> place(
      @RequestBody Dtos.PlaceOrderRequest request,
      @RequestHeader(value = "X-Bench-Fault", required = false) String faultHeader) {
    Fault fault = faultInjectionEnabled ? Fault.parse(faultHeader) : null;
    OrderService.PlaceResult result = orders.place(request, fault);
    return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
        .body(result.order());
  }

  @GetMapping("/{orderId}")
  Dtos.Order get(@PathVariable String orderId) {
    return orders.get(orderId);
  }

  @PostMapping("/{orderId}/cancel")
  Dtos.Order cancel(
      @PathVariable String orderId,
      @RequestHeader(value = "X-Bench-Fault", required = false) String faultHeader) {
    Fault fault = faultInjectionEnabled ? Fault.parse(faultHeader) : null;
    return orders.cancel(orderId, fault);
  }
}
