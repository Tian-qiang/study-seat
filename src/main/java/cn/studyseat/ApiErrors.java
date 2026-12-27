package cn.studyseat;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
class ApiErrors {
    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    static final class Problem extends RuntimeException {
        final HttpStatus status;
        Problem(HttpStatus status, String message) {
            super(message);
            this.status = status;
        }
    }

    static Problem invalid(String message) {
        return new Problem(HttpStatus.BAD_REQUEST, message);
    }

    static Problem conflict(String message) {
        return new Problem(HttpStatus.CONFLICT, message);
    }

    static Problem missing(String message) {
        return new Problem(HttpStatus.NOT_FOUND, message);
    }

    static Problem unauthorized(String message) {
        return new Problem(HttpStatus.UNAUTHORIZED, message);
    }

    @ExceptionHandler(Problem.class)
    ResponseEntity<Map<String, String>> problem(Problem problem) {
        return ResponseEntity.status(problem.status).body(Map.of("message", problem.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Map<String, String>> badInput() {
        return problem(invalid("请求参数有误，请检查日期、时段和输入内容"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, String>> badType() {
        return problem(new Problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "请使用 JSON 提交请求"));
    }

    // 异常先越过 @Transactional 代理，预约历史与占用写入一起回滚，再映射到 HTTP。
    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<Map<String, String>> duplicate() {
        return problem(conflict("该座位已被预约，或你在这个时段已有预约"));
    }

    @ExceptionHandler(PessimisticLockingFailureException.class)
    ResponseEntity<Map<String, String>> busy() {
        return problem(conflict("座位状态正在更新，请刷新后重试"));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, String>> databaseError(DataAccessException error) {
        log.error("Database operation failed", error);
        return problem(new Problem(HttpStatus.SERVICE_UNAVAILABLE, "暂时无法访问数据库，请稍后重试"));
    }
}
