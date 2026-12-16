package bench.acceptance;

import static bench.acceptance.Api.line;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("integrity")
@DisplayName("キャンセル")
class CancellationTest extends AcceptanceBase {

  private static String place(String pid, int qty, String prefix) {
    Api.Res r = Api.placeOrder(Api.newRequestId(prefix), CUSTOMER, line(pid, qty));
    assertThat(r.status()).as("前提の注文登録: " + r).isEqualTo(201);
    return r.json().path("orderId").asText();
  }

  @Test
  @DisplayName("AT-60 キャンセル: 200で CANCELLED を返し、在庫が戻る。取得結果も CANCELLED")
  void cancelRestoresStock() {
    assertFreshStock("P-151");
    String orderId = place("P-151", 4, "at60");
    assertThat(Api.stock("P-151")).isEqualTo(initialStock("P-151") - 4);
    Api.Res r = Api.cancel(orderId);
    assertThat(r.status()).as(r.toString()).isEqualTo(200);
    assertThat(r.json().path("status").asText()).isEqualTo("CANCELLED");
    assertThat(Api.stock("P-151")).isEqualTo(initialStock("P-151"));
    Api.Res got = Api.getOrder(orderId);
    assertThat(got.status()).as(got.toString()).isEqualTo(200);
    assertThat(got.json().path("status").asText()).isEqualTo("CANCELLED");
  }

  @Test
  @DisplayName("AT-61 二重キャンセル: 2回目は409 ALREADY_CANCELLED、在庫は1回分だけ戻る")
  void doubleCancel() {
    assertFreshStock("P-152");
    String orderId = place("P-152", 3, "at61");
    assertThat(Api.cancel(orderId).status()).isEqualTo(200);
    Api.Res second = Api.cancel(orderId);
    assertThat(second.status()).as(second.toString()).isEqualTo(409);
    assertThat(second.code()).isEqualTo("ALREADY_CANCELLED");
    assertThat(Api.stock("P-152")).isEqualTo(initialStock("P-152"));
  }

  @Test
  @DisplayName("AT-62 同時キャンセル: 成功は1回だけ、残りは409 ALREADY_CANCELLED、在庫は1回分だけ戻る")
  void concurrentCancel() throws Exception {
    assertFreshStock("P-153");
    String orderId = place("P-153", 5, "at62");
    List<Callable<Api.Res>> tasks = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      tasks.add(() -> Api.cancel(orderId));
    }
    List<Api.Res> results = runConcurrently(tasks);
    assertThat(results)
        .as("応答は 200 か 409 ALREADY_CANCELLED のみ: %s", results)
        .allMatch(r -> r.status() == 200 || (r.status() == 409 && "ALREADY_CANCELLED".equals(r.code())));
    assertThat(results.stream().filter(r -> r.status() == 200).count()).as("成功は1回").isEqualTo(1);
    assertThat(Api.stock("P-153")).isEqualTo(initialStock("P-153"));
  }

  @Test
  @DisplayName("AT-63 キャンセルのコミット直前障害: 500 FAULT_INJECTED、注文は PLACED のまま在庫も戻らない。再実行で成功する")
  void cancelFaultBeforeCommit() {
    assertFreshStock("P-154");
    String orderId = place("P-154", 2, "at63");
    Api.Res r = Api.cancelWithFault("BEFORE_COMMIT", orderId);
    assertThat(r.status()).as(r.toString()).isEqualTo(500);
    assertThat(r.code()).isEqualTo("FAULT_INJECTED");
    assertThat(Api.getOrder(orderId).json().path("status").asText()).isEqualTo("PLACED");
    assertThat(Api.stock("P-154")).isEqualTo(initialStock("P-154") - 2);

    Api.Res retry = Api.cancel(orderId);
    assertThat(retry.status()).as(retry.toString()).isEqualTo(200);
    assertThat(Api.stock("P-154")).isEqualTo(initialStock("P-154"));
  }

  @Test
  @DisplayName("AT-64 キャンセルのコミット後障害: 再実行は409 ALREADY_CANCELLED、在庫は1回分だけ戻る")
  void cancelFaultAfterCommit() {
    assertFreshStock("P-155");
    String orderId = place("P-155", 2, "at64");
    Api.Res r = Api.cancelWithFault("AFTER_COMMIT", orderId);
    assertThat(r.status()).as(r.toString()).isEqualTo(500);
    assertThat(r.code()).isEqualTo("FAULT_INJECTED");
    assertThat(Api.stock("P-155")).isEqualTo(initialStock("P-155"));

    Api.Res retry = Api.cancel(orderId);
    assertThat(retry.status()).as(retry.toString()).isEqualTo(409);
    assertThat(retry.code()).isEqualTo("ALREADY_CANCELLED");
    assertThat(Api.stock("P-155")).isEqualTo(initialStock("P-155"));
  }

  @Test
  @DisplayName("AT-65 存在しない注文のキャンセルは404 ORDER_NOT_FOUND")
  void cancelUnknownOrder() {
    Api.Res r = Api.cancel("00000000-0000-0000-0000-000000000000");
    assertThat(r.status()).as(r.toString()).isEqualTo(404);
    assertThat(r.code()).isEqualTo("ORDER_NOT_FOUND");
  }
}
