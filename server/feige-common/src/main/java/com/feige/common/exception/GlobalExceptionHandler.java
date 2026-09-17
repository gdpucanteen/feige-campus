package com.feige.common.exception;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.MessageUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;

import java.util.stream.Collectors;
import java.util.UUID;

/**
 * 全局异常处理器
 * 统一异常处理，替代旧系统中Controller各自try-catch的混乱做法
 * <p>
 * i18n: 所有面向用户的消息均通过 MessageUtils 解析，根据 Accept-Language 头返回对应语言。
 * AM2: 增强错误追踪 — 每次异常生成唯一 traceId，便于运维排查
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 业务异常
     * A1修复: 根据errorCode映射正确的HTTP状态码，不再统一返回200
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<CommonResult<?>> handleBusinessException(BusinessException e, HttpServletRequest request) {
        HttpStatus httpStatus = resolveHttpStatus(e.getCode());
        // B1(可观测性审计)修复: 复用 MdcRequestFilter 写入 MDC 的 traceId（原先自造 UUID 导致
        // 响应头 X-Trace-Id 与日志 MDC traceId 双轨不一致，前端拿到的 ID 在日志中查不到）
        String traceId = resolveTraceId();
        log.warn("业务异常 [traceId={}] | code={} | path={} | message={} | httpStatus={}",
                traceId, e.getCode(), request.getRequestURI(), e.getMessage(), httpStatus.value());
        // i18n: 如果异常携带了 ErrorCode, 则用 messageKey 翻译; 否则用原始 message
        String i18nMessage = resolveI18nMessage(e);
        CommonResult<?> result = CommonResult.fail(e.getCode(), i18nMessage);
        // AM2: 在响应头中返回 traceId
        return ResponseEntity.status(httpStatus)
                .header("X-Trace-Id", traceId)
                .body(result);
    }

    /**
     * i18n: 优先使用 ErrorCode.messageKey 翻译; 若 BusinessException 未携带 ErrorCode 则降级为原始 message
     * INFRA-028修复: 未知code保留原始message，仅补充messageKey
     * BUG-3修复: 直接使用异常自带的 ErrorCode（权威来源），不再按 code 反查 —
     * 历史上 409 码重复定义（CONFLICT 与 CONCURRENT_UPDATE_FAILED）时，
     * fromCode 线性扫描永远命中先声明的 CONFLICT，并发冲突文案被"资源冲突"顶替
     */
    private String resolveI18nMessage(BusinessException e) {
        ErrorCode errorCode = e.getErrorCode();
        if (errorCode == null) {
            // 防御性兜底（BusinessException 构造器保证 errorCode 非空）
            return e.getMessage() != null ? e.getMessage() : MessageUtils.get("common.system_error_retry");
        }
        // INFRA-028修复保留: 未知code（errorCode 回退为 SYSTEM_ERROR 但实际 code 不是500）保留原始message
        if (errorCode == ErrorCode.SYSTEM_ERROR && e.getCode() != ErrorCode.SYSTEM_ERROR.getCode()) {
            return e.getMessage() != null ? e.getMessage() : MessageUtils.get(errorCode.getMessageKey());
        }
        if (errorCode == ErrorCode.SYSTEM_ERROR) {
            // code=500: 保留旧语义 — 优先调用方自定义 message，其次通用重试文案
            return e.getMessage() != null ? e.getMessage() : MessageUtils.get("common.system_error_retry");
        }
        // 业务异常携带的具体原因（如违禁词/校验详情）优先透出，i18n 文案仅兜底纯 code 异常
        if (e.getMessage() != null && !e.getMessage().isBlank()) {
            return e.getMessage();
        }
        return MessageUtils.get(errorCode.getMessageKey());
    }

    /**
     * A1修复: 根据业务错误码映射HTTP状态码
     * 约束5: 业务异常不再以HTTP 200返回
     * <p>
     * P3-6修复 (COMMON-EX-01): 错误码到 HTTP 状态码的映射从 switch-case 改为静态 Map 查表，
     * 新增业务域时只需在 HTTP_STATUS_MAP 中添加条目，无需修改方法逻辑。
     * <p>
     * DIM-C2修复: 语义校正（只动本映射表） —
     *  - USER_NOT_FOUND(10001) → 404：同域 CONTENT/ORDER/ERRAND "不存在"均为 404，用户此前按前缀降级落 400；
     *  - ORDER_ALREADY_PAID(40002) → 409：状态冲突语义，非参数错误；
     *  - INSUFFICIENT_BALANCE(40005) 402 → 400：402 非惯用（前端 axios 分类器不识别），降级为惯用 400。
     */
    private static final java.util.Map<Integer, HttpStatus> HTTP_STATUS_MAP = java.util.Map.ofEntries(
        java.util.Map.entry(10001, HttpStatus.NOT_FOUND),       // USER_NOT_FOUND (DIM-C2: 原400前缀降级)
        java.util.Map.entry(10004, HttpStatus.FORBIDDEN),       // USER_BANNED
        java.util.Map.entry(10007, HttpStatus.UNAUTHORIZED),    // TOKEN_INVALID
        java.util.Map.entry(10009, HttpStatus.UNAUTHORIZED),    // REFRESH_TOKEN_INVALID
        java.util.Map.entry(20001, HttpStatus.NOT_FOUND),       // CONTENT_NOT_FOUND
        java.util.Map.entry(20003, HttpStatus.FORBIDDEN),       // CONTENT_NO_PERMISSION
        java.util.Map.entry(40001, HttpStatus.NOT_FOUND),       // ORDER_NOT_FOUND
        java.util.Map.entry(40002, HttpStatus.CONFLICT),        // ORDER_ALREADY_PAID (DIM-C2: 原400)
        java.util.Map.entry(40005, HttpStatus.BAD_REQUEST),     // INSUFFICIENT_BALANCE (DIM-C2: 原402非惯用)
        java.util.Map.entry(50001, HttpStatus.NOT_FOUND),       // ERRAND_NOT_FOUND
        java.util.Map.entry(50003, HttpStatus.FORBIDDEN),       // ERRAND_NO_PERMISSION
        java.util.Map.entry(40901, HttpStatus.CONFLICT)         // CONCURRENT_UPDATE_FAILED (BUG-3: 原409去重后保持HTTP 409)
    );

    /**
     * AI 相关错误码前缀 (70000 段) → 503 Service Unavailable
     */
    private static final int AI_ERROR_PREFIX = 7;

    /**
     * 参数校验错误码前缀 (80000 段) → 400 Bad Request
     */
    private static final int VALIDATION_ERROR_PREFIX = 8;

    private HttpStatus resolveHttpStatus(int code) {
        // 标准HTTP错误码直接映射
        if (code >= 400 && code < 600) {
            return HttpStatus.valueOf(code);
        }
        // 精确匹配已知错误码
        HttpStatus mapped = HTTP_STATUS_MAP.get(code);
        if (mapped != null) {
            return mapped;
        }
        // 按前缀降级匹配
        int prefix = code / 10000;
        if (prefix == AI_ERROR_PREFIX) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        if (prefix == VALIDATION_ERROR_PREFIX) {
            return HttpStatus.BAD_REQUEST;
        }
        // 同前缀内的默认值
        return switch (prefix) {
            case 1 -> HttpStatus.BAD_REQUEST;     // 用户相关默认
            case 2 -> HttpStatus.BAD_REQUEST;     // 帖子相关默认
            case 3 -> HttpStatus.BAD_REQUEST;     // 评论相关默认
            case 4 -> HttpStatus.BAD_REQUEST;     // 交易相关默认
            case 5 -> HttpStatus.BAD_REQUEST;     // 跑腿相关默认
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    /**
     * 参数校验异常 (@Valid)
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public CommonResult<?> handleValidationException(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        log.warn("参数校验失败: {}", message);
        return CommonResult.fail(ErrorCode.VALIDATION_ERROR.getCode(), MessageUtils.get(ErrorCode.VALIDATION_ERROR.getMessageKey()) + ": " + message);
    }

    /**
     * 绑定异常
     */
    @ExceptionHandler(BindException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public CommonResult<?> handleBindException(BindException e) {
        String message = e.getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return CommonResult.fail(ErrorCode.VALIDATION_ERROR.getCode(), MessageUtils.get(ErrorCode.VALIDATION_ERROR.getMessageKey()) + ": " + message);
    }

    /**
     * 约束违反异常
     */
    @ExceptionHandler(ConstraintViolationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public CommonResult<?> handleConstraintViolationException(ConstraintViolationException e) {
        String message = e.getConstraintViolations().stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.joining("; "));
        return CommonResult.fail(ErrorCode.VALIDATION_ERROR.getCode(), MessageUtils.get(ErrorCode.VALIDATION_ERROR.getMessageKey()) + ": " + message);
    }

    /**
     * 缺少请求参数
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public CommonResult<?> handleMissingParam(MissingServletRequestParameterException e) {
        return CommonResult.fail(ErrorCode.BAD_REQUEST.getCode(), MessageUtils.get("common.missing_param", e.getParameterName()));
    }

    /**
     * 请求方法不支持
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    @ResponseStatus(HttpStatus.METHOD_NOT_ALLOWED)
    public CommonResult<?> handleMethodNotAllowed(HttpRequestMethodNotSupportedException e) {
        return CommonResult.fail(ErrorCode.METHOD_NOT_ALLOWED.getCode(), MessageUtils.get("common.method_not_supported", e.getMethod()));
    }

    /**
     * 资源不存在
     */
    @ExceptionHandler(NoHandlerFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public CommonResult<?> handleNotFound(NoHandlerFoundException e) {
        return CommonResult.fail(ErrorCode.NOT_FOUND.getCode(), MessageUtils.get("common.resource_not_found"));
    }

    /**
     * 认证异常
     */
    @ExceptionHandler(AuthenticationException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public CommonResult<?> handleAuthenticationException(AuthenticationException e) {
        // 安全修复: 不泄露具体认证异常信息
        log.warn("认证异常: {}", e.getMessage());
        return CommonResult.fail(ErrorCode.UNAUTHORIZED.getCode(), MessageUtils.get("common.auth_failed"));
    }

    /**
     * 权限不足
     */
    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public CommonResult<?> handleAccessDeniedException(AccessDeniedException e) {
        return CommonResult.fail(ErrorCode.FORBIDDEN.getCode(), MessageUtils.get(ErrorCode.FORBIDDEN.getMessageKey()));
    }

    /**
     * Bug#91修复: 唯一约束冲突异常 — 返回友好的重复操作提示
     */
    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public CommonResult<?> handleDuplicateKeyException(DuplicateKeyException e) {
        log.warn("唯一约束冲突: {}", e.getMessage());
        return CommonResult.fail(ErrorCode.VALIDATION_ERROR.getCode(), MessageUtils.get("common.duplicate_submit"));
    }

    /**
     * BUG-P3-22修复: 参数非法异常 — IllegalArgumentException
     * 通常由业务代码中 Preconditions.checkArgument / Objects.requireNonNull 等抛出
     */
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public CommonResult<?> handleIllegalArgumentException(IllegalArgumentException e) {
        log.warn("参数非法: {}", e.getMessage());
        return CommonResult.fail(ErrorCode.BAD_REQUEST.getCode(),
                MessageUtils.get("common.illegal_argument"));
    }

    /**
     * BUG-P3-22修复: 请求体不可读异常 — HttpMessageNotReadableException
     * 通常由 JSON 格式错误、字段类型不匹配等引起
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public CommonResult<?> handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败: {}", e.getMessage());
        return CommonResult.fail(ErrorCode.BAD_REQUEST.getCode(),
                MessageUtils.get("common.malformed_request"));
    }

    /**
     * BUG-P3-22修复: 方法参数类型不匹配 — MethodArgumentTypeMismatchException
     * 通常由 @RequestParam / @PathVariable 类型转换失败引起（如 String 转 Long 失败）
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public CommonResult<?> handleMethodArgumentTypeMismatch(MethodArgumentTypeMismatchException e) {
        log.warn("参数类型不匹配: name={}, value={}, requiredType={}",
                e.getName(), e.getValue(),
                e.getRequiredType() != null ? e.getRequiredType().getSimpleName() : "unknown");
        return CommonResult.fail(ErrorCode.BAD_REQUEST.getCode(),
                MessageUtils.get("common.type_mismatch"));
    }

    /**
     * BUG-P3-22修复: 通用类型不匹配 — TypeMismatchException
     */
    @ExceptionHandler(TypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public CommonResult<?> handleTypeMismatchException(TypeMismatchException e) {
        log.warn("类型不匹配: propertyName={}, value={}, requiredType={}",
                e.getPropertyName(), e.getValue(),
                e.getRequiredType() != null ? e.getRequiredType().getSimpleName() : "unknown");
        return CommonResult.fail(ErrorCode.BAD_REQUEST.getCode(),
                MessageUtils.get("common.type_mismatch"));
    }

    /**
     * BUG-P3-22修复: 不支持的媒体类型 — HttpMediaTypeNotSupportedException
     * 通常由 Content-Type 不正确引起（如服务端期望 application/json 但收到 text/plain）
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    @ResponseStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
    public CommonResult<?> handleHttpMediaTypeNotSupportedException(HttpMediaTypeNotSupportedException e) {
        log.warn("不支持的媒体类型: {}", e.getMessage());
        return CommonResult.fail(ErrorCode.BAD_REQUEST.getCode(),
                MessageUtils.get("common.unsupported_media_type"));
    }

    /**
     * BUG-P3-22修复: 空指针异常 — 返回系统错误而非暴露堆栈
     */
    @ExceptionHandler(NullPointerException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public CommonResult<?> handleNullPointerException(NullPointerException e, HttpServletRequest request) {
        log.error("空指针异常: path={} | error={}", request.getRequestURI(), e.getMessage(), e);
        return CommonResult.fail(ErrorCode.SYSTEM_ERROR.getCode(),
                MessageUtils.get("common.system_error_retry"));
    }

    /**
     * 未知异常兜底
     * INFRA-050修复: 网络超时等可预期异常降级为WARN，减少日志噪音
     */
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public CommonResult<?> handleException(Exception e, HttpServletRequest request) {
        // B1(可观测性审计)修复: 复用 MDC 中的 traceId，与响应头/日志保持同一 ID
        String traceId = resolveTraceId();
        // INFRA-050修复: 可预期异常（网络超时、连接中断等）降级为WARN
        if (isExpectedException(e)) {
            log.warn("可预期异常 [traceId={}] | path={} | error={}", traceId, request.getRequestURI(), e.getMessage());
        } else {
            log.error("系统异常 [traceId={}] | path={} | error={}", traceId, request.getRequestURI(), e.getMessage(), e);
        }
        return CommonResult.fail(ErrorCode.SYSTEM_ERROR.getCode(), MessageUtils.get("common.system_error_retry"));
    }

    /**
     * B1(可观测性审计)修复: traceId 单一双轨 — 优先复用 MdcRequestFilter 在请求入口写入 MDC 的
     * traceId（与 X-Trace-Id 响应头同源），保证"前端拿到的 ID = 日志里可检索的 ID"；
     * 仅当 MDC 无值（如异常发生在过滤器链之前/非 HTTP 上下文）时才兜底自造并回写 MDC，
     * 使本次异常日志仍可被检索。
     */
    private String resolveTraceId() {
        String traceId = MDC.get("traceId");
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().substring(0, 8);
            MDC.put("traceId", traceId);
        }
        return traceId;
    }

    /**
     * INFRA-050修复: 判断是否为可预期异常（网络超时、连接中断等），避免大量ERROR日志噪音
     */
    private boolean isExpectedException(Exception e) {
        return e instanceof java.net.SocketTimeoutException
                || e instanceof java.net.ConnectException
                || e instanceof java.io.IOException && e.getMessage() != null && (
                    e.getMessage().contains("Broken pipe")
                    || e.getMessage().contains("Connection reset")
                    || e.getMessage().contains("closed"))
                || e instanceof org.springframework.web.client.ResourceAccessException
                || e instanceof java.util.concurrent.TimeoutException;
    }
}
