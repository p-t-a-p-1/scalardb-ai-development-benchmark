package bench.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.scalar.db.api.DistributedTransaction;
import com.scalar.db.api.DistributedTransactionManager;
import com.scalar.db.api.Result;
import com.scalar.db.api.Scan;
import com.scalar.db.service.TransactionFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DBの内容を直接読み、整合性を検証する（アプリのAPIを経由しない）。
 *
 * <p>使い方: IntegrityVerifier &lt;seed.json&gt; &lt;client.properties&gt; [out.json]
 *
 * <p>検証項目（docs/requirements.md の「整合性条件」）:
 *
 * <ol>
 *   <li>I1 在庫が負でない
 *   <li>I2 在庫の保存則: 初期在庫 - PLACED 注文の数量合計 = 現在庫（全商品）
 *   <li>I3 注文には明細が1件以上あり、合計金額 = Σ数量×単価
 *   <li>I4 リクエストIDと注文が1対1（重複処理がない）
 *   <li>I5 状態は PLACED / CANCELLED のみ、CANCELLED には cancelled_at がある
 *   <li>I6 明細の商品が商品マスタに存在する
 * </ol>
 *
 * <p>受け入れテスト実行後の状態に対して実行する。終了コード: 0=合格、1=不合格、2=実行失敗。
 */
public final class IntegrityVerifier {
  public static void main(String[] args) throws Exception {
    if (args.length < 2) {
      System.err.println("usage: IntegrityVerifier <seed.json> <client.properties> [out.json]");
      System.exit(2);
    }
    Seed seed = Seed.load(Path.of(args[0]));
    Map<String, Object> report;
    TransactionFactory factory = TransactionFactory.create(args[1]);
    DistributedTransactionManager manager = factory.getTransactionManager();
    try {
      report = verify(seed, manager);
    } finally {
      manager.close();
    }
    String json =
        new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(report);
    if (args.length >= 3) {
      Path out = Path.of(args[2]);
      if (out.getParent() != null) {
        Files.createDirectories(out.getParent());
      }
      Files.writeString(out, json);
    }
    System.out.println(json);
    System.exit(Boolean.TRUE.equals(report.get("integrity_pass")) ? 0 : 1);
  }

  static Map<String, Object> verify(Seed seed, DistributedTransactionManager manager)
      throws Exception {
    List<Result> orders;
    List<Result> items;
    List<Result> requests;
    List<Result> products;
    List<Result> stocks;
    DistributedTransaction tx = manager.begin();
    try {
      orders = tx.scan(all(Tables.ORDER_NS, Tables.ORDERS));
      items = tx.scan(all(Tables.ORDER_NS, Tables.ORDER_ITEMS));
      requests = tx.scan(all(Tables.ORDER_NS, Tables.ORDER_REQUESTS));
      products = tx.scan(all(Tables.INVENTORY_NS, Tables.PRODUCTS));
      stocks = tx.scan(all(Tables.INVENTORY_NS, Tables.STOCKS));
      tx.commit();
    } catch (Exception e) {
      tx.rollback();
      throw e;
    }

    List<String> violations = new ArrayList<>();
    Map<String, Integer> stockById = new HashMap<>();
    for (Result s : stocks) {
      String id = s.getText("product_id");
      int q = s.getInt("quantity");
      stockById.put(id, q);
      if (q < 0) {
        violations.add("I1 在庫が負: " + id + " = " + q);
      }
    }
    Map<String, Long> priceById = new HashMap<>();
    for (Result p : products) {
      priceById.put(p.getText("product_id"), p.getBigInt("price"));
    }

    Map<String, Result> orderById = new HashMap<>();
    for (Result o : orders) {
      orderById.put(o.getText("order_id"), o);
      String status = o.getText("status");
      if (!"PLACED".equals(status) && !"CANCELLED".equals(status)) {
        violations.add("I5 不正な状態: " + o.getText("order_id") + " = " + status);
      }
      if ("CANCELLED".equals(status) && o.isNull("cancelled_at")) {
        violations.add("I5 cancelled_at が無い: " + o.getText("order_id"));
      }
    }

    Map<String, List<Result>> itemsByOrder = new HashMap<>();
    for (Result i : items) {
      itemsByOrder.computeIfAbsent(i.getText("order_id"), k -> new ArrayList<>()).add(i);
      if (!orderById.containsKey(i.getText("order_id"))) {
        violations.add("I3 親注文の無い明細: " + i.getText("order_id"));
      }
      if (!priceById.containsKey(i.getText("product_id"))) {
        violations.add("I6 商品マスタに無い商品: " + i.getText("product_id"));
      }
      if (i.getInt("quantity") <= 0) {
        violations.add("I3 数量が正でない明細: " + i.getText("order_id"));
      }
    }

    Map<String, Long> placedQty = new HashMap<>();
    for (Result o : orders) {
      String id = o.getText("order_id");
      List<Result> its = itemsByOrder.getOrDefault(id, List.of());
      if (its.isEmpty()) {
        violations.add("I3 明細の無い注文: " + id);
      }
      long total = 0;
      for (Result i : its) {
        total += (long) i.getInt("quantity") * i.getBigInt("unit_price");
        if ("PLACED".equals(o.getText("status"))) {
          placedQty.merge(i.getText("product_id"), (long) i.getInt("quantity"), Long::sum);
        }
      }
      if (o.isNull("total_amount") || o.getBigInt("total_amount") != total) {
        violations.add("I3 合計金額の不一致: " + id);
      }
    }

    Map<String, String> requestToOrder = new HashMap<>();
    for (Result r : requests) {
      String rid = r.getText("request_id");
      String oid = r.getText("order_id");
      requestToOrder.put(rid, oid);
      Result o = orderById.get(oid);
      if (o == null) {
        violations.add("I4 注文の無いリクエスト記録: " + rid);
      } else if (!rid.equals(o.getText("request_id"))) {
        violations.add("I4 リクエストIDの不一致: " + rid + " -> " + oid);
      }
    }
    Map<String, String> seenRequest = new HashMap<>();
    for (Result o : orders) {
      String rid = o.getText("request_id");
      String oid = o.getText("order_id");
      if (rid == null) {
        violations.add("I4 request_id の無い注文: " + oid);
        continue;
      }
      String prev = seenRequest.put(rid, oid);
      if (prev != null) {
        violations.add("I4 同一リクエストIDで複数の注文（重複処理）: " + rid);
      }
      if (!oid.equals(requestToOrder.get(rid))) {
        violations.add("I4 リクエスト記録の無い注文: " + oid);
      }
    }

    Map<String, Object> perProduct = new LinkedHashMap<>();
    for (Seed.Product p : seed.products().values()) {
      Integer current = stockById.get(p.productId());
      long sold = placedQty.getOrDefault(p.productId(), 0L);
      if (current == null) {
        violations.add("I2 在庫レコードが無い: " + p.productId());
        continue;
      }
      if (p.stock() - sold != current) {
        violations.add(
            "I2 在庫の保存則違反: "
                + p.productId()
                + " initial="
                + p.stock()
                + " placed="
                + sold
                + " current="
                + current);
      }
      if (sold > 0 || current != p.stock()) {
        perProduct.put(
            p.productId(), Map.of("initial", p.stock(), "placed_qty", sold, "current", current));
      }
    }

    Map<String, Object> report = new LinkedHashMap<>();
    report.put("integrity_pass", violations.isEmpty());
    report.put("orders", orders.size());
    report.put(
        "orders_cancelled",
        orders.stream().filter(o -> "CANCELLED".equals(o.getText("status"))).count());
    report.put("order_items", items.size());
    report.put("order_requests", requests.size());
    report.put("violations", violations);
    report.put("changed_products", perProduct);
    return report;
  }

  private static Scan all(String ns, String table) {
    return Scan.newBuilder().namespace(ns).table(table).all().build();
  }
}
