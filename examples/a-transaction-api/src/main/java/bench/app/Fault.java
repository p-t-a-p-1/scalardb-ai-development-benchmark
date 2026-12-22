package bench.app;

/** 障害注入（api-contract.md 4章）。ヘッダ X-Bench-Fault の値。 */
public enum Fault {
  AFTER_ORDER_WRITE,
  BEFORE_COMMIT,
  AFTER_COMMIT;

  /** ヘッダが無ければ null。不明な値は 400。 */
  public static Fault parse(String header) {
    if (header == null) {
      return null;
    }
    for (Fault f : values()) {
      if (f.name().equals(header)) {
        return f;
      }
    }
    throw new ApiException(400, "VALIDATION_ERROR", "不明な障害注入の値です: " + header);
  }

  public ApiException toException() {
    return new ApiException(500, "FAULT_INJECTED", "障害注入(" + name() + ")により失敗させました");
  }
}
