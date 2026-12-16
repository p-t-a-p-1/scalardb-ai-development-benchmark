package bench.acceptance;

import static bench.acceptance.Api.line;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** 処理途中の障害。障害注入ヘッダ X-Bench-Fault（contract/api-contract.md 4章）を使う。 */
@Tag("integrity")
@DisplayName("処理途中の障害")
class FailureAtomicityTest extends AcceptanceBase {

  @Test
  @DisplayName("AT-30 注文書込後・在庫減算前の障害: 500 FAULT_INJECTED、注文も在庫減算も残らない")
  void faultAfterOrderWrite() {
    assertFreshStock("P-121");
    String rid = Api.newRequestId("at30");
    Api.Res r = Api.placeOrderWithFault("AFTER_ORDER_WRITE", rid, CUSTOMER, line("P-121", 2));
    assertThat(r.status()).as(r.toString()).isEqualTo(500);
    assertThat(r.code()).isEqualTo("FAULT_INJECTED");
    assertThat(Api.stock("P-121")).isEqualTo(initialStock("P-121"));

    // 部分的な確定が無いこと: 同じ requestId の再送は新規作成(201)になり、在庫は1回分だけ減る
    Api.Res retry = Api.placeOrder(rid, CUSTOMER, line("P-121", 2));
    assertThat(retry.status()).as("障害時の注文が残っていない: " + retry).isEqualTo(201);
    assertThat(Api.stock("P-121")).isEqualTo(initialStock("P-121") - 2);
  }

  @Test
  @DisplayName("AT-31 コミット直前の障害: 500 FAULT_INJECTED、何も確定しない")
  void faultBeforeCommit() {
    assertFreshStock("P-122");
    String rid = Api.newRequestId("at31");
    Api.Res r = Api.placeOrderWithFault("BEFORE_COMMIT", rid, CUSTOMER, line("P-122", 3));
    assertThat(r.status()).as(r.toString()).isEqualTo(500);
    assertThat(r.code()).isEqualTo("FAULT_INJECTED");
    assertThat(Api.stock("P-122")).isEqualTo(initialStock("P-122"));

    Api.Res retry = Api.placeOrder(rid, CUSTOMER, line("P-122", 3));
    assertThat(retry.status()).as("障害時の注文が残っていない: " + retry).isEqualTo(201);
    assertThat(Api.stock("P-122")).isEqualTo(initialStock("P-122") - 3);
  }

  @Test
  @DisplayName("AT-32 コミット後の応答消失（結果不明）: 同じ requestId の再送は既存注文を200で返し、在庫は1回分だけ減る")
  void faultAfterCommitThenRetry() {
    assertFreshStock("P-123");
    String rid = Api.newRequestId("at32");
    Api.Res r = Api.placeOrderWithFault("AFTER_COMMIT", rid, CUSTOMER, line("P-123", 4));
    assertThat(r.status()).as(r.toString()).isEqualTo(500);
    assertThat(r.code()).isEqualTo("FAULT_INJECTED");
    assertThat(Api.stock("P-123")).as("コミット済みなので減っている").isEqualTo(initialStock("P-123") - 4);

    Api.Res retry = Api.placeOrder(rid, CUSTOMER, line("P-123", 4));
    assertThat(retry.status()).as("再送は既存注文を返す: " + retry).isEqualTo(200);
    assertOrderShape(retry.json(), rid, CUSTOMER);
    assertThat(retry.json().path("status").asText()).isEqualTo("PLACED");
    assertThat(Api.stock("P-123")).as("二重に減らない").isEqualTo(initialStock("P-123") - 4);

    Api.Res got = Api.getOrder(retry.json().path("orderId").asText());
    assertThat(got.status()).as(got.toString()).isEqualTo(200);
  }
}
