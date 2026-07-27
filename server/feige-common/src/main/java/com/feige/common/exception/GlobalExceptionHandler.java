package com.feige.common.exception;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.MessageUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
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

import java.util.stream.Collectors;

/**
 * 全局异常处理器
 * 统一异常处理，替代旧系统中Controller各自try-catch的混乱做法
 * <p>
 * i18n: 所有面向用户的消息均通过 MessageUtils 解析，根据 Accept-Language 头返回对应语言。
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
        log.warn("业务异常: {} | path={} | message={} | httpStatus={}", e.getCode(), request.getRequestURI(), e.getMessage(), httpStatus.value());
        // i18n: 如果异常携带了 ErrorCode, 则用 messageKey 翻译; 否则用原始 message
        String i18nMessage = resolveI18nMessage(e);
        return ResponseEntity.status(httpStatus).body(CommonResult.fail(e.getCode(), i18nMessage));
    }

    /**
     * i18n: 优先使用 ErrorCode.messageKey 翻译; 若 BusinessException 未携带 ErrorCode 则降级为原始 message
     */
    private String resolveI18nMessage(BusinessException e) {
        ErrorCode errorCode = ErrorCode.fromCode(e.getCode());
        if (errorCode != ErrorCode.SYSTEM_ERROR) {
            return MessageUtils.get(errorCode.getMessageKey());
        }
        // 降级: 无法匹配 ErrorCode 的自定义 code，直接返回原始 message
        return e.getMessage();
    }

    /**
     * A1修复: 根据业务错误码映射HTTP状态码
     * 约束5: 业务异常不再以HTTP 200返回
     */
    private HttpStatus resolveHttpStatus(int code) {
        // 标准HTTP错误码直接映射
        if (code >= 400 && code < 600) {
            return HttpStatus.valueOf(code);
        }
        // 自定义错误码按前缀映射
        return switch (code / 10000) {
            case 1 -> // 用户相关: 认证/封禁/验证码
                switch (code % 10000) {
                    case 4, 5 -> HttpStatus.FORBIDDEN;      // USER_BANNED, USER_MUTED
                    case 7, 8, 9 -> HttpStatus.UNAUTHORIZED; // TOKEN_INVALID, TOKEN_EXPIRED, REFRESH_TOKEN_INVALID
                    default -> HttpStatus.BAD_REQUEST;
                };
            case 2 -> // 帖子相关
                switch (code % 10000) {
                    case 1 -> HttpStatus.NOT_FOUND;        // CONTENT_NOT_FOUND
                    case 3 -> HttpStatus.FORBIDDEN;        // CONTENT_NO_PERMISSION
                    case 6 -> HttpStatus.NOT_FOUND;        // PLATE_NOT_FOUND
                    default -> HttpStatus.BAD_REQUEST;
                };
            case 3 -> // 评论相关
                switch (code % 10000) {
                    case 1 -> HttpStatus.NOT_FOUND;        // COMMENT_NOT_FOUND
                    default -> HttpStatus.BAD_REQUEST;
                };
            case 4 -> // 交易相关
                switch (code % 10000) {
                    case 1 -> HttpStatus.NOT_FOUND;        // ORDER_NOT_FOUND
                    case 5 -> HttpStatus.PAYMENT_REQUIRED; // INSUFFICIENT_BALANCE
                    default -> HttpStatus.BAD_REQUEST;
                };
            case 5 -> // 跑腿相关
                switch (code % 10000) {
                    case 1 -> HttpStatus.NOT_FOUND;        // ERRAND_NOT_FOUND
                    case 3 -> HttpStatus.FORBIDDEN;        // ERRAND_NO_PERMISSION
                    default -> HttpStatus.BAD_REQUEST;
                };
            case 7 -> // AI相关
                HttpStatus.SERVICE_UNAVAILABLE;
            case 8 -> // 参数校验
                HttpStatus.BAD_REQUEST;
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
     * 未知异常兜底
     */
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public CommonResult<?> handleException(Exception e, HttpServletRequest request) {
        log.error("系统异常: path={} | error={}", request.getRequestURI(), e.getMessage(), e);
        return CommonResult.fail(ErrorCode.SYSTEM_ERROR.getCode(), MessageUtils.get("common.system_error_retry"));
    }
}
