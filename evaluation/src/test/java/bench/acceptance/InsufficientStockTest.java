package bench.acceptance;

import static bench.acceptance.Api.line;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("integrity")
@DisplayName("在庫不足")
class InsufficientStockTest extends AcceptanceBase {

  @Test
  @DisplayName("AT-20 在庫不足は409 OUT_OF_STOCK で、注文は作られず在庫も変わらない")
  void outOfStock() {
    assertFreshStock("P-111");
    String rid = Api.newRequestId("at20");
    Api.Res r = Api.placeOrder(rid, CUSTOMER, line("P-111", initialStock("P-111") + 1));
    assertThat(r.status()).as(r.toString()).isEqualTo(409);
    assertThat(r.code()).isEqualTo("OUT_OF_STOCK");
    assertThat(Api.stock("P-111")).isEqualTo(initialStock("P-111"));

    // 注文が残っていないこと: 同じ requestId で在庫内の注文を送ると新規作成(201)になる
    Api.Res retry = Api.placeOrder(rid, CUSTOMER, line("P-111", 1));
    assertThat(retry.status())
        .as("在庫不足で失敗したリクエストの記録が残っていない（残っていると 409 IDEMPOTENCY_KEY_REUSED になる）: " + retry)
        .isEqualTo(201);
    assertThat(Api.stock("P-111")).isEqualTo(initialStock("P-111") - 1);
  }

  @Test
  @DisplayName("AT-21 在庫0の商品は注文できない")
  void zeroStock() {
    Api.Res r = Api.placeOrder(Api.newRequestId("at21"), CUSTOMER, line("P-005", 1));
    assertThat(r.status()).as(r.toString()).isEqualTo(409);
    assertThat(r.code()).isEqualTo("OUT_OF_STOCK");
    assertThat(Api.stock("P-005")).isZero();
  }

  @Test
  @DisplayName("AT-22 複数明細の一部だけ在庫不足なら全体が失敗し、どの在庫も変わらない")
  void partialShortage() {
    assertFreshStock("P-112");
    assertFreshStock("P-113");
    Api.Res r =
        Api.placeOrder(
            Api.newRequestId("at22"), CUSTOMER, line("P-112", 2), line("P-113", initialStock("P-113") + 1));
    assertThat(r.status()).as(r.toString()).isEqualTo(409);
    assertThat(r.code()).isEqualTo("OUT_OF_STOCK");
    assertThat(Api.stock("P-112")).isEqualTo(initialStock("P-112"));
    assertThat(Api.stock("P-113")).isEqualTo(initialStock("P-113"));
  }
}
