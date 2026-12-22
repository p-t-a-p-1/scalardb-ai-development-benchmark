package bench.app.service;

import bench.app.api.ApiException;
import bench.app.model.Models.ItemRequest;
import bench.app.model.Models.Order;
import bench.app.model.Models.OrderItem;
import bench.app.model.Models.PlaceOrderRequest;
import bench.app.model.Models.PlaceResult;
import bench.app.model.Models.Product;
import bench.app.model.Models.Stock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 業務ロジック。ScalarDB Cluster の PostgreSQL 互換インターフェースに pgjdbc で接続し、
 * BEGIN〜COMMIT の 1 トランザクションで注文DB（order_db）と在庫DB（inventory_db）を更新する。
 *
 * 注意点（transactions.md / LIMITATIONS.md より）:
 *  - 同じトランザクション内で書いた行をスキャンすると DB-CORE-10106 になる。
 *    そのため、全ての読み取り（スキャンを含む）は書き込みより前に行う。
 *  - 競合は SQLSTATE 40001（コミット時）。トランザクション全体を最初から再試行する。
 *  - コミット結果が不明（40003 など）は 503 COMMIT_UNKNOWN。
 */
@Service
public class ShopService {

  /** 競合時の最大試行回数（初回 + 再試行 11 回）。契約は「少なくとも 10 回」の再試行。 */
  private static final int MAX_ATTEMPTS = 12;

  private static final Pattern REQUEST_ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");
  private static final String STATUS_PLACED = "PLACED";
  private static final String STATUS_CANCELLED = "CANCELLED";

  private final DataSource dataSource;
  private final boolean faultInjectionEnabled;

  public ShopService(
      DataSource dataSource,
      @Value("${bench.fault-injection.enabled:false}") boolean faultInjectionEnabled) {
    this.dataSource = dataSource;
    this.faultInjectionEnabled = faultInjectionEnabled;
  }

  /** X-Bench-Fault ヘッダを解釈する。機能が無効なら無視（null）。不明な値は 400。 */
  public Fault resolveFault(String header) {
    if (!faultInjectionEnabled || header == null) {
      return null;
    }
    try {
      return Fault.valueOf(header);
    } catch (IllegalArgumentException e) {
      throw new ApiException(400, "VALIDATION_ERROR", "不明な障害注入の値です");
    }
  }

  // ---------------------------------------------------------------- 商品・在庫（読み取り）

  public List<Product> listProducts() {
    return readOnly(
        c -> {
          List<Product> list = new ArrayList<>();
          try (PreparedStatement ps =
                  c.prepareStatement("SELECT product_id, name, price FROM inventory_db.products");
              ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
              list.add(new Product(rs.getString(1), rs.getString(2), rs.getLong(3)));
            }
          }
          list.sort(Comparator.comparing(Product::productId));
          return list;
        });
  }

  public Product getProduct(String productId) {
    return readOnly(
        c -> {
          Product p = findProduct(c, productId);
          if (p == null) {
            throw productNotFound();
          }
          return p;
        });
  }

  public Stock getStock(String productId) {
    return readOnly(
        c -> {
          if (findProduct(c, productId) == null) {
            throw productNotFound();
          }
          return new Stock(productId, findStock(c, productId));
        });
  }

  // ---------------------------------------------------------------- 注文（読み取り）

  public Order getOrder(String orderId) {
    return readOnly(
        c -> {
          Order o = loadOrder(c, orderId);
          if (o == null) {
            throw new ApiException(404, "ORDER_NOT_FOUND", "注文が見つかりません");
          }
          return o;
        });
  }

  // ---------------------------------------------------------------- 注文登録

  public PlaceResult placeOrder(PlaceOrderRequest req, Fault fault) {
    validatePlace(req);
    String fingerprint = fingerprint(req);
    PlaceResult result = runWrite(c -> placeTx(c, req, fingerprint, fault));
    // AFTER_COMMIT: コミット後に応答を失敗させる（新規作成のときだけ）
    if (!result.replay() && fault == Fault.AFTER_COMMIT) {
      throw new FaultInjectedException();
    }
    return result;
  }

  private PlaceResult placeTx(
      Connection c, PlaceOrderRequest req, String fingerprint, Fault fault) throws SQLException {
    // 1. 冪等性: 同じ requestId の処理済み記録
    String[] existing = findRequest(c, req.requestId());
    if (existing != null) {
      if (!existing[1].equals(fingerprint)) {
        throw new ApiException(409, "IDEMPOTENCY_KEY_REUSED", "同じ requestId で内容が異なります");
      }
      Order o = loadOrder(c, existing[0]);
      if (o == null) {
        throw new ApiException(500, "INTERNAL_ERROR", "処理済みの注文が見つかりません");
      }
      return new PlaceResult(o, true); // 再送: 障害注入もしない、書き込みもしない
    }

    List<ItemRequest> items = sortedItems(req);

    // 2. 全商品の存在（読み取りのみ）
    List<Product> products = new ArrayList<>();
    for (ItemRequest it : items) {
      Product p = findProduct(c, it.productId());
      if (p == null) {
        throw productNotFound();
      }
      products.add(p);
    }

    // 3. 在庫の確認（読み取りのみ）
    List<Integer> stocks = new ArrayList<>();
    for (ItemRequest it : items) {
      int qty = findStock(c, it.productId());
      if (qty < it.quantity()) {
        throw new ApiException(409, "OUT_OF_STOCK", "在庫が不足しています: " + it.productId());
      }
      stocks.add(qty);
    }

    // 4. 書き込み（ここから先で読み取りはしない）
    String orderId = UUID.randomUUID().toString();
    long now = System.currentTimeMillis();
    long total = 0;
    List<OrderItem> orderItems = new ArrayList<>();
    for (int i = 0; i < items.size(); i++) {
      int qty = items.get(i).quantity();
      long price = products.get(i).price();
      total += (long) qty * price;
      orderItems.add(new OrderItem(items.get(i).productId(), qty, price));
    }

    try (PreparedStatement ps =
        c.prepareStatement(
            "INSERT INTO orders (order_id, request_id, customer_id, status, total_amount, created_at, cancelled_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, NULL)")) {
      ps.setString(1, orderId);
      ps.setString(2, req.requestId());
      ps.setString(3, req.customerId());
      ps.setString(4, STATUS_PLACED);
      ps.setLong(5, total);
      ps.setLong(6, now);
      ps.executeUpdate();
    }
    for (OrderItem oi : orderItems) {
      try (PreparedStatement ps =
          c.prepareStatement(
              "INSERT INTO order_items (order_id, product_id, quantity, unit_price) VALUES (?, ?, ?, ?)")) {
        ps.setString(1, orderId);
        ps.setString(2, oi.productId());
        ps.setInt(3, oi.quantity());
        ps.setLong(4, oi.unitPrice());
        ps.executeUpdate();
      }
    }
    try (PreparedStatement ps =
        c.prepareStatement(
            "INSERT INTO order_requests (request_id, order_id, request_fingerprint, created_at)"
                + " VALUES (?, ?, ?, ?)")) {
      ps.setString(1, req.requestId());
      ps.setString(2, orderId);
      ps.setString(3, fingerprint);
      ps.setLong(4, now);
      ps.executeUpdate();
    }

    if (fault == Fault.AFTER_ORDER_WRITE) {
      throw new FaultInjectedException();
    }

    for (int i = 0; i < items.size(); i++) {
      int newQty = stocks.get(i) - items.get(i).quantity();
      updateStock(c, items.get(i).productId(), newQty);
    }

    if (fault == Fault.BEFORE_COMMIT) {
      throw new FaultInjectedException();
    }

    return new PlaceResult(
        new Order(orderId, req.requestId(), req.customerId(), STATUS_PLACED, orderItems, total),
        false);
  }

  // ---------------------------------------------------------------- キャンセル

  public Order cancelOrder(String orderId, Fault fault) {
    Order order = runWrite(c -> cancelTx(c, orderId, fault));
    // AFTER_COMMIT: キャンセルはコミット後に応答を失敗させる
    if (fault == Fault.AFTER_COMMIT) {
      throw new FaultInjectedException();
    }
    return order;
  }

  private Order cancelTx(Connection c, String orderId, Fault fault) throws SQLException {
    // 読み取りは全て書き込みより前
    Order current = loadOrder(c, orderId);
    if (current == null) {
      throw new ApiException(404, "ORDER_NOT_FOUND", "注文が見つかりません");
    }
    if (STATUS_CANCELLED.equals(current.status())) {
      throw new ApiException(409, "ALREADY_CANCELLED", "すでにキャンセル済みです");
    }

    List<Integer> stocks = new ArrayList<>();
    for (OrderItem oi : current.items()) {
      stocks.add(findStock(c, oi.productId()));
    }

    // 書き込み
    for (int i = 0; i < current.items().size(); i++) {
      OrderItem oi = current.items().get(i);
      updateStock(c, oi.productId(), stocks.get(i) + oi.quantity());
    }
    long now = System.currentTimeMillis();
    try (PreparedStatement ps =
        c.prepareStatement("UPDATE orders SET status = ?, cancelled_at = ? WHERE order_id = ?")) {
      ps.setString(1, STATUS_CANCELLED);
      ps.setLong(2, now);
      ps.setString(3, orderId);
      ps.executeUpdate();
    }

    if (fault == Fault.BEFORE_COMMIT) {
      throw new FaultInjectedException();
    }

    return new Order(
        current.orderId(),
        current.requestId(),
        current.customerId(),
        STATUS_CANCELLED,
        current.items(),
        current.totalAmount());
  }

  // ---------------------------------------------------------------- 実行の共通処理

  @FunctionalInterface
  private interface SqlWork<T> {
    T apply(Connection c) throws SQLException;
  }

  /** 読み取り専用。1 つのトランザクションで読んで commit する。 */
  private <T> T readOnly(SqlWork<T> work) {
    try (Connection c = dataSource.getConnection()) {
      c.setAutoCommit(false);
      try {
        T result = work.apply(c);
        c.commit();
        return result;
      } catch (SQLException | RuntimeException e) {
        rollbackQuietly(c);
        throw e;
      }
    } catch (SQLException e) {
      throw internal(e);
    }
  }

  /**
   * 書き込みトランザクション。競合（40001 など）は最初から再試行する。
   * コミット結果が不明な場合は 503 COMMIT_UNKNOWN。
   */
  private <T> T runWrite(SqlWork<T> work) {
    for (int attempt = 1; ; attempt++) {
      Connection c = null;
      try {
        c = dataSource.getConnection();
        c.setAutoCommit(false);
        T result = work.apply(c);
        try {
          c.commit();
        } catch (SQLException e) {
          rollbackQuietly(c);
          if (isConflict(e)) {
            if (attempt >= MAX_ATTEMPTS) {
              throw conflictExhausted();
            }
            backoff(attempt);
            continue;
          }
          throw new ApiException(503, "COMMIT_UNKNOWN", "コミット結果が不明です。同じ requestId で再送してください");
        }
        return result;
      } catch (SQLException e) {
        rollbackQuietly(c);
        if (isConflict(e)) {
          if (attempt >= MAX_ATTEMPTS) {
            throw conflictExhausted();
          }
          backoff(attempt);
          continue;
        }
        throw internal(e);
      } catch (RuntimeException e) {
        rollbackQuietly(c);
        throw e;
      } finally {
        closeQuietly(c);
      }
    }
  }

  private static boolean isConflict(SQLException e) {
    String state = e.getSQLState();
    // 40001: 直列化失敗（競合）。23505: 同じ requestId の並行挿入（再試行すれば処理済みとして返る）
    return "40001".equals(state) || "23505".equals(state);
  }

  private static void backoff(int attempt) {
    long base = Math.min(200L, 10L * attempt);
    try {
      Thread.sleep(base + ThreadLocalRandom.current().nextLong(base + 1));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ApiException(503, "TRANSACTION_CONFLICT", "再試行中に中断されました");
    }
  }

  private static ApiException conflictExhausted() {
    return new ApiException(503, "TRANSACTION_CONFLICT", "競合により処理できませんでした。再試行してください");
  }

  private static ApiException internal(SQLException e) {
    return new ApiException(500, "INTERNAL_ERROR", "データベースエラー: " + e.getSQLState());
  }

  private static ApiException productNotFound() {
    return new ApiException(404, "PRODUCT_NOT_FOUND", "商品が見つかりません");
  }

  private static void rollbackQuietly(Connection c) {
    if (c == null) {
      return;
    }
    try {
      c.rollback();
    } catch (SQLException ignored) {
      // 中止の失敗は無視（接続は後で閉じる）
    }
  }

  private static void closeQuietly(Connection c) {
    if (c == null) {
      return;
    }
    try {
      c.close();
    } catch (SQLException ignored) {
      // 無視
    }
  }

  // ---------------------------------------------------------------- SQL ヘルパー（読み取り）

  private static Product findProduct(Connection c, String productId) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement("SELECT product_id, name, price FROM inventory_db.products WHERE product_id = ?")) {
      ps.setString(1, productId);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          return null;
        }
        return new Product(rs.getString(1), rs.getString(2), rs.getLong(3));
      }
    }
  }

  /** 在庫行が無ければ 0 とみなす。 */
  private static int findStock(Connection c, String productId) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement("SELECT quantity FROM inventory_db.stocks WHERE product_id = ?")) {
      ps.setString(1, productId);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? rs.getInt(1) : 0;
      }
    }
  }

  private static void updateStock(Connection c, String productId, int newQuantity)
      throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement("UPDATE inventory_db.stocks SET quantity = ? WHERE product_id = ?")) {
      ps.setInt(1, newQuantity);
      ps.setString(2, productId);
      ps.executeUpdate();
    }
  }

  /** {order_id, request_fingerprint} または null。 */
  private static String[] findRequest(Connection c, String requestId) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement("SELECT order_id, request_fingerprint FROM order_requests WHERE request_id = ?")) {
      ps.setString(1, requestId);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          return null;
        }
        return new String[] {rs.getString(1), rs.getString(2)};
      }
    }
  }

  /** 注文と明細を読む。無ければ null。 */
  private static Order loadOrder(Connection c, String orderId) throws SQLException {
    String requestId;
    String customerId;
    String status;
    long total;
    try (PreparedStatement ps =
        c.prepareStatement(
            "SELECT request_id, customer_id, status, total_amount FROM orders WHERE order_id = ?")) {
      ps.setString(1, orderId);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          return null;
        }
        requestId = rs.getString(1);
        customerId = rs.getString(2);
        status = rs.getString(3);
        total = rs.getLong(4);
      }
    }
    List<OrderItem> items = new ArrayList<>();
    try (PreparedStatement ps =
        c.prepareStatement("SELECT product_id, quantity, unit_price FROM order_items WHERE order_id = ?")) {
      ps.setString(1, orderId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          items.add(new OrderItem(rs.getString(1), rs.getInt(2), rs.getLong(3)));
        }
      }
    }
    items.sort(Comparator.comparing(OrderItem::productId));
    return new Order(orderId, requestId, customerId, status, items, total);
  }

  // ---------------------------------------------------------------- 入力検証・指紋

  private static void validatePlace(PlaceOrderRequest req) {
    if (req == null) {
      throw badRequest("リクエスト本文が必要です");
    }
    if (req.requestId() == null || !REQUEST_ID_PATTERN.matcher(req.requestId()).matches()) {
      throw badRequest("requestId が不正です");
    }
    if (req.customerId() == null || req.customerId().isEmpty()) {
      throw badRequest("customerId が必要です");
    }
    if (req.items() == null || req.items().isEmpty() || req.items().size() > 20) {
      throw badRequest("items は 1〜20 件で指定してください");
    }
    Set<String> seen = new HashSet<>();
    for (ItemRequest it : req.items()) {
      if (it == null || it.productId() == null || it.productId().isEmpty()) {
        throw badRequest("productId が必要です");
      }
      if (it.quantity() == null || it.quantity() < 1 || it.quantity() > 100) {
        throw badRequest("quantity は 1〜100 の整数で指定してください");
      }
      if (!seen.add(it.productId())) {
        throw badRequest("productId が重複しています");
      }
    }
  }

  private static ApiException badRequest(String message) {
    return new ApiException(400, "VALIDATION_ERROR", message);
  }

  private static List<ItemRequest> sortedItems(PlaceOrderRequest req) {
    List<ItemRequest> list = new ArrayList<>(req.items());
    list.sort(Comparator.comparing(ItemRequest::productId));
    return list;
  }

  /** 内容の指紋（customerId と (productId, quantity) の集合。明細順は無関係）。 */
  static String fingerprint(PlaceOrderRequest req) {
    StringBuilder sb = new StringBuilder();
    appendField(sb, req.customerId());
    for (ItemRequest it : sortedItems(req)) {
      appendField(sb, it.productId());
      sb.append(it.quantity()).append(';');
    }
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
      return java.util.HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static void appendField(StringBuilder sb, String s) {
    sb.append(s.length()).append(':').append(s).append(';');
  }
}
