package bench.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import bench.tools.Seed;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;

/**
 * 受け入れテストの共通処理。
 *
 * <p>前提: scripts/reset-data.sh で初期データを投入した直後の状態で、スイートを1回実行する
 * （scripts/run-acceptance.sh が自動で行う）。各テストは専用の商品を使うため、テスト間で干渉しない。
 */
abstract class AcceptanceBase {
  static Seed seed;
  static final String CUSTOMER = "C-0001";

  @BeforeAll
  static void loadSeed() throws Exception {
    seed = Seed.loadDefault();
  }

  static int initialStock(String productId) {
    return seed.product(productId).stock();
  }

  static long price(String productId) {
    return seed.product(productId).price();
  }

  /** 初期データ投入直後の在庫であることを確認する（前提が崩れていれば分かりやすく失敗させる）。 */
  static void assertFreshStock(String productId) {
    assertThat(Api.stock(productId))
        .as("前提: %s の在庫が初期値。scripts/reset-data.sh 後に実行すること", productId)
        .isEqualTo(initialStock(productId));
  }

  static void assertOrderShape(JsonNode order, String requestId, String customerId) {
    assertThat(order).as("注文の本文がJSON").isNotNull();
    assertThat(order.path("orderId").asText("")).as("orderId").isNotBlank();
    assertThat(order.path("requestId").asText()).as("requestId").isEqualTo(requestId);
    assertThat(order.path("customerId").asText()).as("customerId").isEqualTo(customerId);
    assertThat(order.path("items").isArray()).as("items は配列").isTrue();
  }

  /** 全タスクを同時に開始し、結果を返す。 */
  static <T> List<T> runConcurrently(List<Callable<T>> tasks) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
    CountDownLatch ready = new CountDownLatch(tasks.size());
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<T>> futures = new ArrayList<>();
      for (Callable<T> t : tasks) {
        futures.add(
            pool.submit(
                () -> {
                  ready.countDown();
                  start.await();
                  return t.call();
                }));
      }
      ready.await(30, TimeUnit.SECONDS);
      start.countDown();
      List<T> results = new ArrayList<>();
      for (Future<T> f : futures) {
        results.add(f.get(10, TimeUnit.MINUTES));
      }
      return results;
    } finally {
      pool.shutdownNow();
    }
  }
}
