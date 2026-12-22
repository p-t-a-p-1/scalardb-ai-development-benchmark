package bench.app;

import com.scalar.db.api.DistributedTransaction;
import com.scalar.db.api.Insert;
import com.scalar.db.api.Isolation;
import com.scalar.db.api.Result;
import com.scalar.db.api.Scan;
import com.scalar.db.api.Update;
import com.scalar.db.api.Upsert;
import com.scalar.db.exception.transaction.TransactionException;
import com.scalar.db.io.Key;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

import static bench.app.Tables.*;

/** 注文の登録・取得・キャンセル。注文DBと在庫DBにまたがる1トランザクションで行う。 */
@Service
public class OrderService {

  public record PlaceResult(Dtos.Order order, boolean created) {}

  private static final String ORDER_STATUS_PLACED = "PLACED";
  private static final String ORDER_STATUS_CANCELLED = "CANCELLED";

  private final TxRunner tx;

  public OrderService(TxRunner tx) {
    this.tx = tx;
  }

  // ---------- 注文登録（3.1）----------

  public PlaceResult place(Dtos.PlaceOrderRequest req, Fault fault) {
    String requestId = validateRequestId(req.requestId());
    String customerId = validateCustomerId(req.customerId());
    List<Dtos.ItemRequest> items = validateItems(req.items());
    String fingerprint = fingerprint(customerId, items);

    return tx.execute(
        Isolation.SERIALIZABLE,
        fault,
        (t, f) -> {
          // 2. 同じ requestId の処理済み記録
          Optional<Result> prior =
              t.get(CatalogOrderGets.get(ORDER_DB, ORDER_REQUESTS, "request_id", requestId));
          if (prior.isPresent()) {
            if (!fingerprint.equals(prior.get().getText("request_fingerprint"))) {
              throw new ApiException(
                  409, "IDEMPOTENCY_KEY_REUSED", "同じ requestId で内容が異なります");
            }
            String existingId = prior.get().getText("order_id");
            Dtos.Order existing =
                loadOrder(t, existingId)
                    .orElseThrow(() -> new ApiException(500, "INTERNAL", "処理済み注文が見つかりません"));
            return new TxRunner.Plan<>(new PlaceResult(existing, false), false);
          }

          // 3. 商品の存在と価格
          Map<String, Long> prices = new HashMap<>();
          for (Dtos.ItemRequest item : items) {
            Result p =
                t.get(CatalogOrderGets.get(INVENTORY_DB, PRODUCTS, "product_id", item.productId()))
                    .orElseThrow(() -> CatalogService.notFound(item.productId()));
            prices.put(item.productId(), p.getBigInt("price"));
          }

          // 4. 在庫の確認（不足なら何も書かない）
          Map<String, Integer> stockBefore = new HashMap<>();
          for (Dtos.ItemRequest item : items) {
            int qty =
                t.get(CatalogOrderGets.get(INVENTORY_DB, STOCKS, "product_id", item.productId()))
                    .map(r -> r.getInt("quantity"))
                    .orElse(0);
            if (qty < item.quantity()) {
              throw new ApiException(409, "OUT_OF_STOCK", "在庫が不足しています: " + item.productId());
            }
            stockBefore.put(item.productId(), qty);
          }

          // 5. 注文・明細・リクエスト記録を書く
          String orderId = UUID.randomUUID().toString();
          long now = System.currentTimeMillis();
          long total = 0;
          List<Dtos.OrderItem> orderItems = new ArrayList<>();
          for (Dtos.ItemRequest item : items) {
            long unitPrice = prices.get(item.productId());
            total += unitPrice * item.quantity();
            orderItems.add(new Dtos.OrderItem(item.productId(), item.quantity(), unitPrice));
          }

          t.insert(
              Insert.newBuilder()
                  .namespace(ORDER_DB)
                  .table(ORDERS)
                  .partitionKey(key("order_id", orderId))
                  .textValue("request_id", requestId)
                  .textValue("customer_id", customerId)
                  .textValue("status", ORDER_STATUS_PLACED)
                  .bigIntValue("total_amount", total)
                  .bigIntValue("created_at", now)
                  .build());
          for (Dtos.OrderItem oi : orderItems) {
            t.insert(
                Insert.newBuilder()
                    .namespace(ORDER_DB)
                    .table(ORDER_ITEMS)
                    .partitionKey(key("order_id", orderId))
                    .clusteringKey(key("product_id", oi.productId()))
                    .intValue("quantity", oi.quantity())
                    .bigIntValue("unit_price", oi.unitPrice())
                    .build());
          }
          t.insert(
              Insert.newBuilder()
                  .namespace(ORDER_DB)
                  .table(ORDER_REQUESTS)
                  .partitionKey(key("request_id", requestId))
                  .textValue("order_id", orderId)
                  .textValue("request_fingerprint", fingerprint)
                  .bigIntValue("created_at", now)
                  .build());

          if (f == Fault.AFTER_ORDER_WRITE) {
            throw Fault.AFTER_ORDER_WRITE.toException();
          }

          // 在庫を減らす
          for (Dtos.ItemRequest item : items) {
            t.update(
                Update.newBuilder()
                    .namespace(INVENTORY_DB)
                    .table(STOCKS)
                    .partitionKey(key("product_id", item.productId()))
                    .intValue(
                        "quantity", stockBefore.get(item.productId()) - item.quantity())
                    .build());
          }

          Dtos.Order order =
              new Dtos.Order(
                  orderId,
                  requestId,
                  customerId,
                  ORDER_STATUS_PLACED,
                  orderItems,
                  total);
          return new TxRunner.Plan<>(new PlaceResult(order, true), true);
        });
  }

  // ---------- 注文取得（3.2）----------

  public Dtos.Order get(String orderId) {
    return tx.execute(
        Isolation.SNAPSHOT,
        null,
        (t, f) -> {
          Dtos.Order o =
              loadOrder(t, orderId)
                  .orElseThrow(
                      () -> new ApiException(404, "ORDER_NOT_FOUND", "注文が見つかりません: " + orderId));
          return new TxRunner.Plan<>(o, false);
        });
  }

  // ---------- キャンセル（3.3）----------

  public Dtos.Order cancel(String orderId, Fault fault) {
    return tx.execute(
        Isolation.SERIALIZABLE,
        // AFTER_ORDER_WRITE は注文登録のみの障害なので、キャンセルでは無視する
        fault == Fault.AFTER_ORDER_WRITE ? null : fault,
        (t, f) -> {
          Dtos.Order order =
              loadOrder(t, orderId)
                  .orElseThrow(
                      () -> new ApiException(404, "ORDER_NOT_FOUND", "注文が見つかりません: " + orderId));
          if (ORDER_STATUS_CANCELLED.equals(order.status())) {
            throw new ApiException(409, "ALREADY_CANCELLED", "すでにキャンセル済みです");
          }

          // 在庫を戻す
          for (Dtos.OrderItem oi : order.items()) {
            int qty =
                t.get(CatalogOrderGets.get(INVENTORY_DB, STOCKS, "product_id", oi.productId()))
                    .map(r -> r.getInt("quantity"))
                    .orElse(0);
            t.upsert(
                Upsert.newBuilder()
                    .namespace(INVENTORY_DB)
                    .table(STOCKS)
                    .partitionKey(key("product_id", oi.productId()))
                    .intValue("quantity", qty + oi.quantity())
                    .build());
          }

          long now = System.currentTimeMillis();
          t.update(
              Update.newBuilder()
                  .namespace(ORDER_DB)
                  .table(ORDERS)
                  .partitionKey(key("order_id", orderId))
                  .textValue("status", ORDER_STATUS_CANCELLED)
                  .bigIntValue("cancelled_at", now)
                  .build());

          Dtos.Order cancelled =
              new Dtos.Order(
                  order.orderId(),
                  order.requestId(),
                  order.customerId(),
                  ORDER_STATUS_CANCELLED,
                  order.items(),
                  order.totalAmount());
          return new TxRunner.Plan<>(cancelled, true);
        });
  }

  // ---------- 共通処理 ----------

  /** 注文と明細を読む。無ければ empty。 */
  private static Optional<Dtos.Order> loadOrder(DistributedTransaction t, String orderId)
      throws TransactionException {
    Optional<Result> head =
        t.get(CatalogOrderGets.get(ORDER_DB, ORDERS, "order_id", orderId));
    if (head.isEmpty()) {
      return Optional.empty();
    }
    Result r = head.get();
    List<Result> rows =
        t.scan(
            Scan.newBuilder()
                .namespace(ORDER_DB)
                .table(ORDER_ITEMS)
                .partitionKey(key("order_id", orderId))
                .build());
    List<Dtos.OrderItem> items =
        rows.stream()
            .map(
                row ->
                    new Dtos.OrderItem(
                        row.getText("product_id"), row.getInt("quantity"), row.getBigInt("unit_price")))
            .sorted(Comparator.comparing(Dtos.OrderItem::productId))
            .toList();
    return Optional.of(
        new Dtos.Order(
            orderId,
            r.getText("request_id"),
            r.getText("customer_id"),
            r.getText("status"),
            items,
            r.getBigInt("total_amount")));
  }

  private static Key key(String column, String value) {
    return Tables.key(column, value);
  }

  static String validateRequestId(String requestId) {
    if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,64}")) {
      throw validation("requestId が不正です");
    }
    return requestId;
  }

  static String validateCustomerId(String customerId) {
    if (customerId == null || customerId.isBlank()) {
      throw validation("customerId が不正です");
    }
    return customerId;
  }

  /** 件数・数量・productId 重複を検査し、productId 昇順に並べて返す。 */
  static List<Dtos.ItemRequest> validateItems(List<Dtos.ItemRequest> items) {
    if (items == null || items.isEmpty() || items.size() > 20) {
      throw validation("items は 1〜20 件で指定してください");
    }
    Set<String> seen = new HashSet<>();
    for (Dtos.ItemRequest item : items) {
      if (item == null || item.productId() == null || item.productId().isBlank()) {
        throw validation("productId が不正です");
      }
      if (item.quantity() == null || item.quantity() < 1 || item.quantity() > 100) {
        throw validation("quantity は 1〜100 の整数で指定してください");
      }
      if (!seen.add(item.productId())) {
        throw validation("productId が重複しています");
      }
    }
    List<Dtos.ItemRequest> sorted = new ArrayList<>(items);
    sorted.sort(Comparator.comparing(Dtos.ItemRequest::productId));
    return sorted;
  }

  /** 内容の比較用フィンガープリント（customerId と (productId, quantity) の集合。順序は問わない）。 */
  static String fingerprint(String customerId, List<Dtos.ItemRequest> sortedItems) {
    StringBuilder sb = new StringBuilder();
    sb.append(customerId.length()).append(':').append(customerId);
    for (Dtos.ItemRequest item : sortedItems) {
      sb.append('|')
          .append(item.productId().length())
          .append(':')
          .append(item.productId())
          .append('=')
          .append(item.quantity());
    }
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static ApiException validation(String message) {
    return new ApiException(400, "VALIDATION_ERROR", message);
  }
}
