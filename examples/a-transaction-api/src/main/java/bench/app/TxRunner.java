package bench.app;

import com.scalar.db.api.DistributedTransaction;
import com.scalar.db.api.DistributedTransactionManager;
import com.scalar.db.api.Isolation;
import com.scalar.db.exception.transaction.TransactionException;
import com.scalar.db.exception.transaction.UnknownTransactionStatusException;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/**
 * ScalarDB トランザクションの実行と再試行。
 * 競合（TransactionException）は最初から再試行し、上限を超えたら 503 TRANSACTION_CONFLICT。
 * コミット結果が不明なら 503 COMMIT_UNKNOWN（再試行しない）。
 */
@Component
public class TxRunner {

  static final int MAX_ATTEMPTS = 12;

  /** 業務処理本体。write=false なら書き込みなし（読み取り・冪等な再送）。 */
  public record Plan<T>(T value, boolean write) {}

  @FunctionalInterface
  public interface Body<T> {
    Plan<T> apply(DistributedTransaction tx, Fault fault) throws TransactionException;
  }

  private final DistributedTransactionManager manager;

  public TxRunner(DistributedTransactionManager manager) {
    this.manager = manager;
  }

  public <T> T execute(Isolation isolation, Fault fault, Body<T> body) {
    for (int attempt = 1; ; attempt++) {
      DistributedTransaction tx = null;
      Plan<T> plan;
      try {
        tx = manager.start(isolation);
        plan = body.apply(tx, fault);
        if (plan.write() && fault == Fault.BEFORE_COMMIT) {
          throw Fault.BEFORE_COMMIT.toException();
        }
        tx.commit();
      } catch (UnknownTransactionStatusException e) {
        throw new ApiException(503, "COMMIT_UNKNOWN", "コミット結果が不明です。同じ requestId で再送してください");
      } catch (TransactionException e) {
        abortQuietly(tx);
        if (attempt >= MAX_ATTEMPTS) {
          throw new ApiException(503, "TRANSACTION_CONFLICT", "競合が解消しなかったため処理を中止しました");
        }
        backoff(attempt);
        continue;
      } catch (RuntimeException e) {
        abortQuietly(tx);
        throw e;
      }
      // コミット後に応答を消す障害（結果は確定している）
      if (plan.write() && fault == Fault.AFTER_COMMIT) {
        throw Fault.AFTER_COMMIT.toException();
      }
      return plan.value();
    }
  }

  private static void abortQuietly(DistributedTransaction tx) {
    if (tx == null) {
      return;
    }
    try {
      tx.rollback();
    } catch (Exception ignored) {
      // 既に終了している場合がある。元の例外を優先する
    }
  }

  private static void backoff(int attempt) {
    try {
      Thread.sleep(ThreadLocalRandom.current().nextLong(5, 10L * attempt + 20));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ApiException(503, "TRANSACTION_CONFLICT", "処理が中断されました");
    }
  }
}
