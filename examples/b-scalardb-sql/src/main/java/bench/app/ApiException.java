package bench.app;

/** API 契約のエラー（HTTP ステータス・エラーコード・メッセージ）を運ぶ例外。 */
public class ApiException extends RuntimeException {
  private final int status;
  private final String code;

  public ApiException(int status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }

  public int status() {
    return status;
  }

  public String code() {
    return code;
  }
}
