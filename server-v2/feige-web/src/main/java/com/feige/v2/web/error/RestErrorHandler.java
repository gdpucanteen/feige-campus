package com.feige.v2.web.error;

import java.util.LinkedHashMap;
import java.util.Map;

import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;

/**
 * 把异常翻成 {@link ApiErrorEnvelope}：这是 V2 唯一的错误出口，禁止 Controller 自己拼错误体。
 *
 * <p>三条硬约束：
 * 1) 未预期异常一律返回 {@code INTERNAL_ERROR} 的固定文案，绝不把异常消息透出——消息里常有 SQL 片段、
 *    表名、其他租户的主键；真实堆栈只进日志，日志靠 traceId 关联；
 * 2) 参数校验失败只回字段名与规则名，不回字段值（值可能是手机号、口令）；
 * 3) HTTP 状态取自 {@link ErrorCode#httpStatus()}，客户端分支靠稳定的 {@code code}，不靠文案。
 */
@RestControllerAdvice
public class RestErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(RestErrorHandler.class);

    @ExceptionHandler(V2Exception.class)
    public ResponseEntity<ApiErrorEnvelope> onDomain(V2Exception ex, HttpServletRequest request) {
        ErrorCode code = ex.errorCode();
        // 4xx 属于预期分支，按 WARN 记一条即可；刷屏的 401/403 不应该淹没真正的 5xx。
        if (code.httpStatus() >= 500) {
            log.error("V2 服务端错误 code={} path={}", code.code(), request.getRequestURI(), ex);
        } else {
            log.warn("V2 请求被拒 code={} path={} detail={}", code.code(), request.getRequestURI(), ex.detail());
        }
        return envelope(code, ex.detail(), request, Map.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorEnvelope> onInvalid(MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            fields.putIfAbsent(error.getField(), error.getCode());
        }
        return envelope(ErrorCode.VALIDATION_FAILED, "请求字段校验失败", request, Map.of("fields", fields));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorEnvelope> onUnreadable(HttpMessageNotReadableException ex,
                                                         HttpServletRequest request) {
        // 不回显原始 body：请求体里可能有口令。
        return envelope(ErrorCode.VALIDATION_FAILED, "请求体格式非法", request, Map.of());
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<ApiErrorEnvelope> onNoHandler(NoHandlerFoundException ex, HttpServletRequest request) {
        return envelope(ErrorCode.RESOURCE_NOT_FOUND, "接口不存在", request, Map.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorEnvelope> onMethodNotAllowed(HttpRequestMethodNotSupportedException ex,
                                                               HttpServletRequest request) {
        // 标准交付语义必须在兜底之前分档：405 被 Exception 兜底吞成 500，供应商/网关就无法分支。
        return envelope(ErrorCode.METHOD_NOT_ALLOWED, null, request, Map.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiErrorEnvelope> onUnsupportedMediaType(HttpMediaTypeNotSupportedException ex,
                                                                   HttpServletRequest request) {
        return envelope(ErrorCode.UNSUPPORTED_MEDIA_TYPE, null, request, Map.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorEnvelope> onUnexpected(Exception ex, HttpServletRequest request) {
        log.error("V2 未预期异常 path={}", request.getRequestURI(), ex);
        return envelope(ErrorCode.INTERNAL_ERROR, null, request, Map.of());
    }

    private ResponseEntity<ApiErrorEnvelope> envelope(ErrorCode code, String detail, HttpServletRequest request,
                                                      Map<String, Object> extra) {
        ApiErrorEnvelope body = ApiErrorEnvelope.of(code, detail, TraceIdFilter.of(request), extra);
        return ResponseEntity.status(HttpStatus.valueOf(code.httpStatus())).body(body);
    }
}
