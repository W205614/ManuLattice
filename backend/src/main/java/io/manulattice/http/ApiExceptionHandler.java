package io.manulattice.http;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiError> handle(ApiException error, HttpServletRequest request) {
        if (error.status() == HttpStatus.FORBIDDEN || error.status() == HttpStatus.NOT_FOUND) {
            log.info("request_denied requestId={} status={}", ApiError.requestId(request), error.status().value());
        }
        return ResponseEntity.status(error.status())
                .body(new ApiError(error.code(), error.getMessage(), ApiError.requestId(request)));
    }

    @ExceptionHandler(PessimisticLockingFailureException.class)
    ResponseEntity<ApiError> handleLockConflict(HttpServletRequest request) {
        return handle(ApiException.conflict("RESOURCE_BUSY", "资源正在更新，请刷新后再试。"), request);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, TypeMismatchException.class})
    ResponseEntity<ApiError> handleInvalidBody(HttpServletRequest request) {
        return handle(ApiException.invalid("请求参数或正文格式无效。"), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> handleUnexpected(Exception error, HttpServletRequest request) {
        if (error instanceof ErrorResponse frameworkError) {
            var status = frameworkError.getStatusCode();
            var code = status.value() == 404 ? "NOT_FOUND" : "INVALID_REQUEST";
            return ResponseEntity.status(status).headers(frameworkError.getHeaders())
                    .body(new ApiError(code, "请求格式或路径无效。", ApiError.requestId(request)));
        }
        log.error("request_failed requestId={} exception={}",
                ApiError.requestId(request), error.getClass().getName());
        return ResponseEntity.internalServerError()
                .body(new ApiError("INTERNAL_ERROR", "请求处理失败。", ApiError.requestId(request)));
    }
}
