package bench.app.service;

/** 障害注入ポイント（api-contract.md 4章）。 */
public enum Fault {
  AFTER_ORDER_WRITE,
  BEFORE_COMMIT,
  AFTER_COMMIT
}
