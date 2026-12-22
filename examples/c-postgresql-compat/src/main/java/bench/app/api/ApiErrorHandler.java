package bench.app.api;

import bench.app.model.Models.ErrorBody;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** 例外を契約の形式 {"code","message"} に変換する。 */
@RestControllerAdvice
public class ApiErrorHandler {

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<ErrorBody> handleApi(ApiException e) {
    return ResponseEntity.status(e.getStatus()).body(new ErrorBody(e.getCode(), e.getMessage()));
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
  public ResponseEntity<ErrorBody> handleBadInput(Exception e) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", "リクエストが不正です"));
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ErrorBody> handleOther(Exception e) {
    // Spring 自身の 404/405 などはそのステータスを返す
    if (e instanceof ErrorResponse er) {
      int status = er.getStatusCode().value();
      return ResponseEntity.status(status).body(new ErrorBody("HTTP_" + status, "リクエストを処理できません"));
    }
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(new ErrorBody("INTERNAL_ERROR", "内部エラー"));
  }
}
