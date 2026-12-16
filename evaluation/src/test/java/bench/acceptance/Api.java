package bench.acceptance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

/** 実装のREST APIを呼ぶ薄いクライアント。契約: contract/api-contract.md */
final class Api {
  static final ObjectMapper JSON = new ObjectMapper();
  static final String BASE_URL =
      System.getProperty(
          "bench.baseUrl", System.getenv().getOrDefault("BENCH_BASE_URL", "http://localhost:18080"));
  private static final HttpClient CLIENT =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  private static final Duration TIMEOUT = Duration.ofSeconds(120);

  /** HTTP応答。本文がJSONでなければ json は null。 */
  record Res(int status, String body, JsonNode json) {
    String code() {
      return json != null && json.has("code") ? json.get("code").asText() : null;
    }

    @Override
    public String toString() {
      return "HTTP " + status + " " + (body.length() > 500 ? body.substring(0, 500) + "..." : body);
    }
  }

  record Line(String productId, int quantity) {}

  private Api() {}

  static String newRequestId(String prefix) {
    return prefix + "-" + UUID.randomUUID();
  }

  static Res get(String path) {
    return send(HttpRequest.newBuilder(URI.create(BASE_URL + path)).timeout(TIMEOUT).GET().build());
  }

  static Res post(String path, String body, String fault) {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(URI.create(BASE_URL + path))
            .timeout(TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
    if (fault != null) {
      b.header("X-Bench-Fault", fault);
    }
    return send(b.build());
  }

  static String orderBody(String requestId, String customerId, Line... lines) {
    ObjectNode root = JSON.createObjectNode();
    root.put("requestId", requestId);
    root.put("customerId", customerId);
    ArrayNode items = root.putArray("items");
    for (Line l : lines) {
      items.addObject().put("productId", l.productId()).put("quantity", l.quantity());
    }
    return root.toString();
  }

  static Res placeOrder(String requestId, String customerId, Line... lines) {
    return post("/orders", orderBody(requestId, customerId, lines), null);
  }

  static Res placeOrderWithFault(String fault, String requestId, String customerId, Line... lines) {
    return post("/orders", orderBody(requestId, customerId, lines), fault);
  }

  static Res cancel(String orderId) {
    return post("/orders/" + orderId + "/cancel", "", null);
  }

  static Res cancelWithFault(String fault, String orderId) {
    return post("/orders/" + orderId + "/cancel", "", fault);
  }

  static Res getOrder(String orderId) {
    return get("/orders/" + orderId);
  }

  /** 在庫数を返す。取得できなければ AssertionError。 */
  static int stock(String productId) {
    Res r = get("/products/" + productId + "/stock");
    if (r.status() != 200 || r.json() == null || !r.json().has("quantity")) {
      throw new AssertionError("在庫を取得できない: " + productId + " -> " + r);
    }
    return r.json().get("quantity").asInt();
  }

  static Line line(String productId, int quantity) {
    return new Line(productId, quantity);
  }

  private static Res send(HttpRequest req) {
    try {
      HttpResponse<String> resp = CLIENT.send(req, HttpResponse.BodyHandlers.ofString());
      JsonNode json = null;
      try {
        if (resp.body() != null && !resp.body().isBlank()) {
          json = JSON.readTree(resp.body());
        }
      } catch (IOException ignore) {
        json = null;
      }
      return new Res(resp.statusCode(), resp.body() == null ? "" : resp.body(), json);
    } catch (IOException e) {
      throw new AssertionError("HTTP 通信に失敗: " + req.method() + " " + req.uri() + " : " + e, e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }
}
