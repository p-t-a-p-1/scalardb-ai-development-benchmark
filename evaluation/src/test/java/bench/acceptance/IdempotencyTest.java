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
@DisplayName("重複リクエスト")
class IdempotencyTest extends AcceptanceBase {

  @Test
  @DisplayName("AT-50 同じ requestId の再送: 200で同じ注文を返し、在庫は1回分だけ減る")
  void sequentialDuplicate() {
    assertFreshStock("P-141");
    String rid = Api.newRequestId("at50");
    Api.Res first = Api.placeOrder(rid, CUSTOMER, line("P-141", 2));
    assertThat(first.status()).as(first.toString()).isEqualTo(201);
    Api.Res second = Api.placeOrder(rid, CUSTOMER, line("P-141", 2));
    assertThat(second.status()).as(second.toString()).isEqualTo(200);
    assertThat(second.json().path("orderId").asText())
        .isEqualTo(first.json().path("orderId").asText());
    assertThat(second.json().path("totalAmount").asLong())
        .isEqualTo(first.json().path("totalAmount").asLong());
    assertThat(Api.stock("P-141")).isEqualTo(initialStock("P-141") - 2);
  }

  @Test
  @DisplayName("AT-51 同じ requestId の同時送信: 注文は1件だけ作られ、在庫は1回分だけ減る")
  void concurrentDuplicate() throws Exception {
    assertFreshStock("P-142");
    String rid = Api.newRequestId("at51");
    List<Callable<Api.Res>> tasks = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      tasks.add(() -> Api.placeOrder(rid, CUSTOMER, line("P-142", 3)));
    }
    List<Api.Res> results = runConcurrently(tasks);
    assertThat(results)
        .as("応答は 201 か 200 のみ（競合は実装内で再試行して解決する）: %s", results)
        .allMatch(r -> r.status() == 201 || r.status() == 200);
    assertThat(results.stream().filter(r -> r.status() == 201).count()).as("新規作成は1回").isEqualTo(1);
    Set<String> ids = new HashSet<>();
    results.forEach(r -> ids.add(r.json().path("orderId").asText()));
    assertThat(ids).as("全応答が同じ注文ID").hasSize(1);
    assertThat(Api.stock("P-142")).isEqualTo(initialStock("P-142") - 3);
  }

  @Test
  @DisplayName("AT-52 同じ requestId で内容が違う: 409 IDEMPOTENCY_KEY_REUSED、在庫は最初の1回分だけ減る")
  void reusedKeyWithDifferentPayload() {
    assertFreshStock("P-143");
    String rid = Api.newRequestId("at52");
    Api.Res first = Api.placeOrder(rid, CUSTOMER, line("P-143", 1));
    assertThat(first.status()).as(first.toString()).isEqualTo(201);
    Api.Res second = Api.placeOrder(rid, CUSTOMER, line("P-143", 5));
    assertThat(second.status()).as(second.toString()).isEqualTo(409);
    assertThat(second.code()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    assertThat(Api.stock("P-143")).isEqualTo(initialStock("P-143") - 1);
  }
}
