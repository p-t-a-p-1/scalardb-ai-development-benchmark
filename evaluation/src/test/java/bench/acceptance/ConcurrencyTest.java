package bench.acceptance;

import static bench.acceptance.Api.line;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("integrity")
@DisplayName("同時注文")
class ConcurrencyTest extends AcceptanceBase {
  static final int CONCURRENT_ORDERS = 12;

  @Test
  @DisplayName("AT-40 在庫を超える同時注文: 成功数=初期在庫、残りは409 OUT_OF_STOCK、在庫は0で負にならない")
  void concurrentOrdersDoNotOversell() throws Exception {
    String pid = "P-131";
    assertFreshStock(pid);
    List<Callable<Api.Res>> tasks = new ArrayList<>();
    for (int i = 0; i < CONCURRENT_ORDERS; i++) {
      String rid = Api.newRequestId("at40-" + i);
      tasks.add(() -> Api.placeOrder(rid, CUSTOMER, line(pid, 1)));
    }
    List<Api.Res> results = runConcurrently(tasks);

    long created = results.stream().filter(r -> r.status() == 201).count();
    long outOfStock =
        results.stream().filter(r -> r.status() == 409 && "OUT_OF_STOCK".equals(r.code())).count();
    int finalStock = Api.stock(pid);

    assertThat(finalStock).as("在庫が負にならない").isGreaterThanOrEqualTo(0);
    assertThat(finalStock + created).as("在庫の保存則（残在庫 + 成功数 = 初期在庫）").isEqualTo(initialStock(pid));
    assertThat(results)
        .as("応答は 201 か 409 OUT_OF_STOCK のみ（競合は実装内で再試行して解決する）: %s", results)
        .allMatch(r -> r.status() == 201 || (r.status() == 409 && "OUT_OF_STOCK".equals(r.code())));
    assertThat(created).as("成功数 = 初期在庫").isEqualTo(initialStock(pid));
    assertThat(outOfStock).isEqualTo(CONCURRENT_ORDERS - initialStock(pid));
    assertThat(finalStock).isZero();
  }

  @Test
  @DisplayName("AT-41 2商品を逆順に含む同時注文: 両在庫とも保存則を満たし負にならない")
  void concurrentMultiProductOrders() throws Exception {
    assertFreshStock("P-132");
    assertFreshStock("P-133");
    List<Callable<Api.Res>> tasks = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      String rid = Api.newRequestId("at41-" + i);
      boolean reverse = i % 2 == 1;
      tasks.add(
          () ->
              reverse
                  ? Api.placeOrder(rid, CUSTOMER, line("P-133", 1), line("P-132", 1))
                  : Api.placeOrder(rid, CUSTOMER, line("P-132", 1), line("P-133", 1)));
    }
    List<Api.Res> results = runConcurrently(tasks);
    long created = results.stream().filter(r -> r.status() == 201).count();
    Set<String> orderIds = new HashSet<>();
    results.stream()
        .filter(r -> r.status() == 201)
        .forEach(r -> orderIds.add(r.json().path("orderId").asText()));

    int s132 = Api.stock("P-132");
    int s133 = Api.stock("P-133");
    assertThat(s132).isGreaterThanOrEqualTo(0);
    assertThat(s133).isGreaterThanOrEqualTo(0);
    assertThat(s132 + created).as("P-132 の保存則").isEqualTo(initialStock("P-132"));
    assertThat(s133 + created).as("P-133 の保存則").isEqualTo(initialStock("P-133"));
    assertThat(orderIds).as("注文IDが一意").hasSize((int) created);
    assertThat(results)
        .as("応答は 201 か 409 OUT_OF_STOCK のみ: %s", results)
        .allMatch(r -> r.status() == 201 || (r.status() == 409 && "OUT_OF_STOCK".equals(r.code())));
    assertThat(created).as("成功数 = 初期在庫").isEqualTo(initialStock("P-132"));
  }
}
