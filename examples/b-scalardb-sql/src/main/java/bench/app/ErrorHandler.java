package bench.app;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** エラー本文を {"code","message"} に統一する（契約 1章）。 */
@RestControllerAdvice
public class ErrorHandler {

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, String>> handleApi(ApiException e) {
    return ResponseEntity.status(e.status())
        .body(Map.of("code", e.code(), "message", String.valueOf(e.getMessage())));
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<Map<String, String>> handleUnreadable(HttpMessageNotReadableException e) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(Map.of("code", "VALIDATION_ERROR", "message", "リクエスト本文が不正です"));
  }
}
