package bench.app;

import bench.app.Model.ItemRequest;
import bench.app.Model.Order;
import bench.app.Model.OrderItem;
import bench.app.Model.PlaceOrderRequest;
import bench.app.Model.Product;
import bench.app.Model.Stock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransactionRollbackException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * ScalarDB SQL（JDBC ドライバ経由）で注文 DB（order_db）と在庫 DB（inventory_db）にまたがる
 * トランザクションを実装する。すべての業務処理は {@link #transact} を通す。
 */
@Service
public class ShopService {
  private static final Logger log = LoggerFactory.getLogger(ShopService.class);

  static final String FAULT_AFTER_ORDER_WRITE = "AFTER_ORDER_WRITE";
  static final String FAULT_BEFORE_COMMIT = "BEFORE_COMMIT";
  static final String FAULT_AFTER_COMMIT = "AFTER_COMMIT";
  private static final Set<String> FAULTS =
      Set.of(FAULT_AFTER_ORDER_WRITE, FAULT_BEFORE_COMMIT, FAULT_AFTER_COMMIT);

  /** 競合時の再試行回数（契約 3.4: 少なくとも10回）。 */
  private static final int MAX_ATTEMPTS = 12;

  private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
  private static final int MAX_ITEMS = 20;
  private static final int MIN_QTY = 1;
  private static final int MAX_QTY = 100;

  private final DataSource dataSource;
  private final boolean faultInjectionEnabled;

  public ShopService(
      DataSource dataSource,
      @Value("${bench.fault-injection.enabled:false}") boolean faultInjectionEnabled) {
    this.dataSource = dataSource;
    this.faultInjectionEnabled = faultInjectionEnabled;
  }

  // ------------------------------------------------------------------
  // 商品・在庫（読み取り）
  // ------------------------------------------------------------------

  public List<Product> listProducts() {
    try (Connection c = dataSource.getConnection()) {
      List<Product> list =
          query(
              c,
              "SELECT product_id, name, price FROM inventory_db.products",
              ShopService::toProduct);
      list.sort(Comparator.comparing(Product::productId));
      return list;
    } catch (SQLException e) {
      throw unexpected(e);
    }
  }

  public Product getProduct(String productId) {
    try (Connection c = dataSource.getConnection()) {
      return findProduct(c, productId)
          .orElseThrow(() -> new ApiException(404, "PRODUCT_NOT_FOUND", "商品が見つかりません"));
    } catch (SQLException e) {
      throw unexpected(e);
    }
  }

  public Stock getStock(String productId) {
    try (Connection c = dataSource.getConnection()) {
      if (findProduct(c, productId).isEmpty()) {
        throw new ApiException(404, "PRODUCT_NOT_FOUND", "商品が見つかりません");
      }
      int qty = findStockQuantity(c, productId).orElse(0);
      return new Stock(productId, qty);
    } catch (SQLException e) {
      throw unexpected(e);
    }
  }

  public Order getOrder(String orderId) {
    try (Connection c = dataSource.getConnection()) {
      return loadOrder(c, orderId)
          .orElseThrow(() -> new ApiException(404, "ORDER_NOT_FOUND", "注文が見つかりません"));
    } catch (SQLException e) {
      throw unexpected(e);
    }
  }

  // ------------------------------------------------------------------
  // 注文登録（契約 3.1）
  // ------------------------------------------------------------------

  /** 登録結果。created=false は同一 requestId の再送（200 で返す）。 */
  public record Placed(Order order, boolean created) {}

  public Placed placeOrder(PlaceOrderRequest req, String fault) {
    String effectiveFault = resolveFault(fault);
    List<ItemRequest> items = validatePlaceOrder(req);
    String requestId = req.requestId();
    String fingerprint = fingerprint(req.customerId(), items);

    return transact(
        c -> {
          // 2. 冪等性の判定
          Optional<RequestRecord> prev = findRequest(c, requestId);
          if (prev.isPresent()) {
            if (!prev.get().fingerprint().equals(fingerprint)) {
              throw new ApiException(
                  409, "IDEMPOTENCY_KEY_REUSED", "同じ requestId で内容が異なります");
            }
            Order existing =
                loadOrder(c, prev.get().orderId())
                    .orElseThrow(() -> unexpectedState("request record without order"));
            // 冪等な再送には障害を注入しない
            return new TxResult<>(new Placed(existing, false), null);
          }

          // 3. 商品の存在確認（価格も取得する）
          List<Product> products = new ArrayList<>();
          for (ItemRequest it : items) {
            Product p =
                findProduct(c, it.productId())
                    .orElseThrow(
                        () ->
                            new ApiException(
                                404, "PRODUCT_NOT_FOUND", "商品が見つかりません: " + it.productId()));
            products.add(p);
          }

          // 4. 在庫確認（1件でも不足なら何も書かず 409）
          int[] currentStock = new int[items.size()];
          for (int i = 0; i < items.size(); i++) {
            ItemRequest it = items.get(i);
            int qty = findStockQuantity(c, it.productId()).orElse(0);
            if (qty < it.quantity()) {
              throw new ApiException(409, "OUT_OF_STOCK", "在庫が不足しています: " + it.productId());
            }
            currentStock[i] = qty;
          }

          // 5. 注文・明細・リクエスト記録を書き込む（明細は productId 昇順）
          String orderId = UUID.randomUUID().toString();
          long now = System.currentTimeMillis();
          List<OrderItem> orderItems = new ArrayList<>();
          long total = 0;
          for (int i = 0; i < items.size(); i++) {
            ItemRequest it = items.get(i);
            long unitPrice = products.get(i).price();
            orderItems.add(new OrderItem(it.productId(), it.quantity(), unitPrice));
            total += (long) it.quantity() * unitPrice;
          }
          orderItems.sort(Comparator.comparing(OrderItem::productId));
          execute(
              c,
              "INSERT INTO order_db.orders (order_id, request_id, customer_id, status, total_amount, created_at)"
                  + " VALUES (?, ?, ?, ?, ?, ?)",
              orderId,
              requestId,
              req.customerId(),
              "PLACED",
              total,
              now);
          for (OrderItem oi : orderItems) {
            execute(
                c,
                "INSERT INTO order_db.order_items (order_id, product_id, quantity, unit_price)"
                    + " VALUES (?, ?, ?, ?)",
                orderId,
                oi.productId(),
                oi.quantity(),
                oi.unitPrice());
          }
          execute(
              c,
              "INSERT INTO order_db.order_requests (request_id, order_id, request_fingerprint, created_at)"
                  + " VALUES (?, ?, ?, ?)",
              requestId,
              orderId,
              fingerprint,
              now);

          if (FAULT_AFTER_ORDER_WRITE.equals(effectiveFault)) {
            throw new ApiException(500, "FAULT_INJECTED", "障害注入: AFTER_ORDER_WRITE");
          }

          // 在庫を減らす
          for (int i = 0; i < items.size(); i++) {
            ItemRequest it = items.get(i);
            execute(
                c,
                "UPDATE inventory_db.stocks SET quantity = ? WHERE product_id = ?",
                currentStock[i] - it.quantity(),
                it.productId());
          }

          Order created = new Order(orderId, requestId, req.customerId(), "PLACED", orderItems, total);
          return new TxResult<>(new Placed(created, true), commitFaultOf(effectiveFault));
        });
  }

  // ------------------------------------------------------------------
  // 注文キャンセル（契約 3.3）
  // ------------------------------------------------------------------

  public Order cancelOrder(String orderId, String fault) {
    String effectiveFault = resolveFault(fault);

    return transact(
        c -> {
          Order order =
              loadOrder(c, orderId)
                  .orElseThrow(() -> new ApiException(404, "ORDER_NOT_FOUND", "注文が見つかりません"));
          if ("CANCELLED".equals(order.status())) {
            throw new ApiException(409, "ALREADY_CANCELLED", "すでにキャンセル済みです");
          }

          for (OrderItem oi : order.items()) {
            int qty = findStockQuantity(c, oi.productId()).orElse(0);
            execute(
                c,
                "UPDATE inventory_db.stocks SET quantity = ? WHERE product_id = ?",
                qty + oi.quantity(),
                oi.productId());
          }

          long cancelledAt = System.currentTimeMillis();
          execute(
              c,
              "UPDATE order_db.orders SET status = ?, cancelled_at = ? WHERE order_id = ?",
              "CANCELLED",
              cancelledAt,
              orderId);

          Order cancelled =
              new Order(
                  order.orderId(),
                  order.requestId(),
                  order.customerId(),
                  "CANCELLED",
                  order.items(),
                  order.totalAmount());
          // AFTER_ORDER_WRITE はキャンセルの対象外（契約 4章は POST /orders のみ）
          return new TxResult<>(cancelled, commitFaultOf(effectiveFault));
        });
  }

  // ------------------------------------------------------------------
  // トランザクション実行（競合の再試行・不明状態・障害注入）
  // ------------------------------------------------------------------

  /** トランザクション本体の結果。commitFault は障害注入点（BEFORE/AFTER_COMMIT）。 */
  record TxResult<T>(T value, String commitFault) {}

  @FunctionalInterface
  interface TxBody<T> {
    TxResult<T> run(Connection c) throws SQLException;
  }

  private <T> T transact(TxBody<T> body) {
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try (Connection c = dataSource.getConnection()) {
        c.setAutoCommit(false);
        TxResult<T> result;
        try {
          result = body.run(c);
          if (FAULT_BEFORE_COMMIT.equals(result.commitFault())) {
            // コミットの代わりに中止する（何も残らない）
            throw new ApiException(500, "FAULT_INJECTED", "障害注入: BEFORE_COMMIT");
          }
          c.commit();
        } catch (ApiException e) {
          rollbackQuietly(c);
          throw e;
        } catch (SQLException e) {
          if (isUnknownStatus(e)) {
            throw new ApiException(503, "COMMIT_UNKNOWN", "コミット結果が不明です。同じ requestId で再送してください");
          }
          rollbackQuietly(c);
          if (isRetryable(e) && attempt < MAX_ATTEMPTS) {
            log.debug("transaction conflict, retry {}/{}: {}", attempt, MAX_ATTEMPTS, describe(e));
            backoff(attempt);
            continue;
          }
          if (isRetryable(e)) {
            break; // 再試行を使い切った
          }
          throw unexpected(e);
        }
        if (FAULT_AFTER_COMMIT.equals(result.commitFault())) {
          // コミットは成功させ、応答だけ失敗させる
          throw new ApiException(500, "FAULT_INJECTED", "障害注入: AFTER_COMMIT");
        }
        return result.value();
      } catch (SQLException e) {
        // 接続の取得・クローズでの失敗
        throw unexpected(e);
      }
    }
    throw new ApiException(503, "TRANSACTION_CONFLICT", "競合が解消せず再試行を使い切りました");
  }

  // ------------------------------------------------------------------
  // SQL ヘルパー
  // ------------------------------------------------------------------

  private record RequestRecord(String orderId, String fingerprint) {}

  private static Optional<RequestRecord> findRequest(Connection c, String requestId)
      throws SQLException {
    List<RequestRecord> rows =
        query(
            c,
            "SELECT order_id, request_fingerprint FROM order_db.order_requests WHERE request_id = ?",
            rs -> new RequestRecord(rs.getString("order_id"), rs.getString("request_fingerprint")),
            requestId);
    return rows.stream().findFirst();
  }

  private static Optional<Product> findProduct(Connection c, String productId) throws SQLException {
    return query(
            c,
            "SELECT product_id, name, price FROM inventory_db.products WHERE product_id = ?",
            ShopService::toProduct,
            productId)
        .stream()
        .findFirst();
  }

  private static Optional<Integer> findStockQuantity(Connection c, String productId)
      throws SQLException {
    return query(
            c,
            "SELECT quantity FROM inventory_db.stocks WHERE product_id = ?",
            rs -> rs.getInt("quantity"),
            productId)
        .stream()
        .findFirst();
  }

  private static Optional<Order> loadOrder(Connection c, String orderId) throws SQLException {
    record Head(String requestId, String customerId, String status, long total) {}
    List<Head> heads =
        query(
            c,
            "SELECT request_id, customer_id, status, total_amount FROM order_db.orders WHERE order_id = ?",
            rs ->
                new Head(
                    rs.getString("request_id"),
                    rs.getString("customer_id"),
                    rs.getString("status"),
                    rs.getLong("total_amount")),
            orderId);
    if (heads.isEmpty()) {
      return Optional.empty();
    }
    Head h = heads.get(0);
    List<OrderItem> items =
        query(
            c,
            "SELECT product_id, quantity, unit_price FROM order_db.order_items WHERE order_id = ?",
            rs ->
                new OrderItem(
                    rs.getString("product_id"), rs.getInt("quantity"), rs.getLong("unit_price")),
            orderId);
    items.sort(Comparator.comparing(OrderItem::productId));
    return Optional.of(new Order(orderId, h.requestId(), h.customerId(), h.status(), items, h.total()));
  }

  private static Product toProduct(ResultSet rs) throws SQLException {
    return new Product(rs.getString("product_id"), rs.getString("name"), rs.getLong("price"));
  }

  @FunctionalInterface
  private interface RowMapper<T> {
    T map(ResultSet rs) throws SQLException;
  }

  private static <T> List<T> query(
      Connection c, String sql, RowMapper<T> mapper, Object... args) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      bind(ps, args);
      try (ResultSet rs = ps.executeQuery()) {
        List<T> out = new ArrayList<>();
        while (rs.next()) {
          out.add(mapper.map(rs));
        }
        return out;
      }
    }
  }

  private static int execute(Connection c, String sql, Object... args) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      bind(ps, args);
      return ps.executeUpdate();
    }
  }

  private static void bind(PreparedStatement ps, Object... args) throws SQLException {
    for (int i = 0; i < args.length; i++) {
      Object a = args[i];
      int idx = i + 1;
      if (a instanceof String s) {
        ps.setString(idx, s);
      } else if (a instanceof Long l) {
        ps.setLong(idx, l);
      } else if (a instanceof Integer n) {
        ps.setInt(idx, n);
      } else {
        throw new IllegalArgumentException("unsupported bind type: " + a);
      }
    }
  }

  // ------------------------------------------------------------------
  // 入力検証・障害注入の解決・例外分類
  // ------------------------------------------------------------------

  /** 障害注入ヘッダを解決する。無効時は無視、不明な値は 400（契約 4章）。 */
  String resolveFault(String header) {
    if (!faultInjectionEnabled || header == null || header.isBlank()) {
      return null;
    }
    if (!FAULTS.contains(header)) {
      throw new ApiException(400, "VALIDATION_ERROR", "不明な障害注入値です: " + header);
    }
    return header;
  }

  private static String commitFaultOf(String fault) {
    return (FAULT_BEFORE_COMMIT.equals(fault) || FAULT_AFTER_COMMIT.equals(fault)) ? fault : null;
  }

  private static List<ItemRequest> validatePlaceOrder(PlaceOrderRequest req) {
    if (req == null) {
      throw invalid("リクエストが空です");
    }
    if (req.requestId() == null || !REQUEST_ID.matcher(req.requestId()).matches()) {
      throw invalid("requestId は 1〜64 文字の [A-Za-z0-9_-] です");
    }
    if (req.customerId() == null || req.customerId().isBlank()) {
      throw invalid("customerId は必須です");
    }
    List<ItemRequest> items = req.items();
    if (items == null || items.isEmpty() || items.size() > MAX_ITEMS) {
      throw invalid("items は 1〜20 件です");
    }
    Set<String> seen = new HashSet<>();
    for (ItemRequest it : items) {
      if (it == null || it.productId() == null || it.productId().isBlank()) {
        throw invalid("productId は必須です");
      }
      if (it.quantity() == null || it.quantity() < MIN_QTY || it.quantity() > MAX_QTY) {
        throw invalid("quantity は 1〜100 の整数です");
      }
      if (!seen.add(it.productId())) {
        throw invalid("productId が重複しています: " + it.productId());
      }
    }
    return items;
  }

  /** 同じ内容かどうかの比較用指紋（customerId と productId・quantity の組。順序は問わない）。 */
  static String fingerprint(String customerId, List<ItemRequest> items) {
    List<String> parts = new ArrayList<>();
    for (ItemRequest it : items) {
      parts.add(quote(it.productId()) + ":" + it.quantity());
    }
    parts.sort(Comparator.naturalOrder());
    String canonical = quote(customerId) + "|" + String.join(",", parts);
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder();
      for (byte b : digest) {
        sb.append(String.format(Locale.ROOT, "%02x", b));
      }
      return sb.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String quote(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  private static ApiException invalid(String msg) {
    return new ApiException(400, "VALIDATION_ERROR", msg);
  }

  private static ApiException unexpectedState(String msg) {
    return new ApiException(500, "INTERNAL_ERROR", msg);
  }

  /** 競合ではない想定外の SQL エラー。 */
  private static ApiException unexpected(SQLException e) {
    log.error("unexpected SQL error: {}", describe(e), e);
    return new ApiException(500, "INTERNAL_ERROR", "内部エラーです");
  }

  /** コミット結果が不明か（error code 301 / SQLSTATE 40003 / UnknownTransactionStatus）。 */
  static boolean isUnknownStatus(SQLException e) {
    if (e.getErrorCode() == 301 || "40003".equals(e.getSQLState())) {
      return true;
    }
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t.getClass().getName().contains("UnknownTransactionStatus")) {
        return true;
      }
    }
    return false;
  }

  /**
   * 競合（再試行可能）かどうか。実測では TransactionConflictException が
   * SQLTransactionRollbackException（SQLSTATE 40000, code 401）として届く。
   * 仕様上の 40001、再試行系の例外名も対象にする。
   */
  static boolean isRetryable(SQLException e) {
    if (e instanceof SQLTransactionRollbackException) {
      return true;
    }
    String state = e.getSQLState();
    if ("40000".equals(state) || "40001".equals(state)) {
      return true;
    }
    for (Throwable t = e; t != null; t = t.getCause()) {
      String name = t.getClass().getName();
      if (name.contains("Retryable") || name.contains("TransactionConflict")) {
        return true;
      }
    }
    return false;
  }

  private static String describe(SQLException e) {
    StringBuilder sb = new StringBuilder();
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (sb.length() > 0) {
        sb.append(" <- ");
      }
      sb.append(t.getClass().getName());
      if (t instanceof SQLException se) {
        sb.append("[sqlState=").append(se.getSQLState()).append(",code=").append(se.getErrorCode()).append("]");
      }
    }
    return sb.toString();
  }

  private static void rollbackQuietly(Connection c) {
    try {
      c.rollback();
    } catch (SQLException e) {
      log.warn("rollback failed: {}", describe(e));
    }
  }

  private static void backoff(int attempt) {
    long base = Math.min(500L, 5L << Math.min(attempt, 10));
    try {
      Thread.sleep(base + ThreadLocalRandom.current().nextLong(0, base + 1));
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
    }
  }
}
