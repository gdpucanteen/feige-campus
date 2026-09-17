package com.feige.common.exception;

import com.feige.common.result.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.beans.TypeMismatchException;

import com.feige.common.result.CommonResult;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 异常处理综合单元测试
 * 覆盖: BusinessException + GlobalExceptionHandler
 */
@Tag("unit")
class ExceptionTest {

    @Nested
    @DisplayName("BusinessException 业务异常")
    class BusinessExceptionTest {

        @Test
        @DisplayName("构造-ErrorCode参数正确设置code和errorCode")
        void constructor_errorCode_correctFields() {
            BusinessException ex = new BusinessException(ErrorCode.NOT_FOUND);
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
            assertEquals(ErrorCode.NOT_FOUND, ex.getErrorCode());
            assertEquals(ErrorCode.NOT_FOUND.getMessage(), ex.getMessage());
        }

        @Test
        @DisplayName("构造-ErrorCode+自定义message")
        void constructor_errorCodeAndMessage_correctFields() {
            BusinessException ex = new BusinessException(ErrorCode.VALIDATION_ERROR, "参数name不能为空");
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertEquals("参数name不能为空", ex.getMessage());
        }

        @Test
        @DisplayName("构造-int code + message")
        void constructor_intCodeAndMessage_correctFields() {
            BusinessException ex = new BusinessException(404, "资源不存在");
            assertEquals(404, ex.getCode());
            assertEquals("资源不存在", ex.getMessage());
        }

        @Test
        @DisplayName("构造-ErrorCode+message+cause保留原始异常")
        void constructor_withCause_preservesCause() {
            Throwable cause = new RuntimeException("DB连接失败");
            BusinessException ex = new BusinessException(ErrorCode.SYSTEM_ERROR, "系统异常", cause);
            assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), ex.getCode());
            assertSame(cause, ex.getCause());
        }

        @Test
        @DisplayName("构造-int code+message+cause")
        void constructor_intCodeWithCause_preservesCause() {
            Throwable cause = new RuntimeException("Redis故障");
            BusinessException ex = new BusinessException(500, "系统异常", cause);
            assertEquals(500, ex.getCode());
            assertSame(cause, ex.getCause());
        }

        @Test
        @DisplayName("getCode-返回正确的错误码")
        void getCode_returnsCorrectCode() {
            BusinessException ex = new BusinessException(ErrorCode.USER_BANNED);
            assertEquals(ErrorCode.USER_BANNED.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("getErrorCode-返回正确的ErrorCode枚举")
        void getErrorCode_returnsCorrectEnum() {
            BusinessException ex = new BusinessException(ErrorCode.FORBIDDEN);
            assertEquals(ErrorCode.FORBIDDEN, ex.getErrorCode());
        }
    }

    @Nested
    @DisplayName("GlobalExceptionHandler 全局异常处理器")
    class GlobalExceptionHandlerTest {

        private GlobalExceptionHandler handler;

        @BeforeEach
        void setUp() {
            handler = new GlobalExceptionHandler();
        }

        @Test
        @DisplayName("handleBusinessException-返回正确HTTP状态码和traceId")
        void handleBusinessException_correctHttpStatusAndTraceId() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRequestURI()).thenReturn("/api/test");

            BusinessException ex = new BusinessException(ErrorCode.NOT_FOUND);
            ResponseEntity<CommonResult<?>> response = handler.handleBusinessException(ex, mockRequest);

            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
            assertNotNull(response.getHeaders().get("X-Trace-Id"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), response.getBody().getCode());
        }

        @Test
        @DisplayName("handleBusinessException-USER_BANNED返回403")
        void handleBusinessException_userBanned_returns403() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRequestURI()).thenReturn("/api/test");

            BusinessException ex = new BusinessException(ErrorCode.USER_BANNED);
            ResponseEntity<CommonResult<?>> response = handler.handleBusinessException(ex, mockRequest);

            assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        }

        @Test
        @DisplayName("handleBusinessException-TOKEN_INVALID返回401")
        void handleBusinessException_tokenInvalid_returns401() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRequestURI()).thenReturn("/api/test");

            BusinessException ex = new BusinessException(ErrorCode.TOKEN_INVALID);
            ResponseEntity<CommonResult<?>> response = handler.handleBusinessException(ex, mockRequest);

            assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        }

        @Test
        @DisplayName("handleBusinessException-SYSTEM_ERROR返回500")
        void handleBusinessException_systemError_returns500() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRequestURI()).thenReturn("/api/test");

            BusinessException ex = new BusinessException(ErrorCode.SYSTEM_ERROR);
            ResponseEntity<CommonResult<?>> response = handler.handleBusinessException(ex, mockRequest);

            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        }

        @Test
        @DisplayName("handleBusinessException-未知code返回500")
        void handleBusinessException_unknownCode_returns500() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRequestURI()).thenReturn("/api/test");

            BusinessException ex = new BusinessException(99999, "未知错误");
            ResponseEntity<CommonResult<?>> response = handler.handleBusinessException(ex, mockRequest);

            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        }

        @Test
        @DisplayName("handleBusinessException-HTTP标准码直接映射")
        void handleBusinessException_httpStandardCode_mapped() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRequestURI()).thenReturn("/api/test");

            BusinessException ex = new BusinessException(404, "Not Found");
            ResponseEntity<CommonResult<?>> response = handler.handleBusinessException(ex, mockRequest);

            assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        }

        @Test
        @DisplayName("handleNullPointerException-返回500和系统错误消息")
        void handleNullPointerException_returns500() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRequestURI()).thenReturn("/api/test");

            NullPointerException ex = new NullPointerException("null ref");
            CommonResult<?> result = handler.handleNullPointerException(ex, mockRequest);

            assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), result.getCode());
        }

        @Test
        @DisplayName("handleException-未知异常返回500")
        void handleException_unknownException_returns500() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRequestURI()).thenReturn("/api/test");

            Exception ex = new RuntimeException("未知异常");
            CommonResult<?> result = handler.handleException(ex, mockRequest);

            assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), result.getCode());
        }

        @Test
        @DisplayName("handleException-SocketTimeoutException降级处理")
        void handleException_socketTimeout_handledGracefully() {
            HttpServletRequest mockRequest = mock(HttpServletRequest.class);
            when(mockRequest.getRequestURI()).thenReturn("/api/test");

            Exception ex = new java.net.SocketTimeoutException("超时");
            CommonResult<?> result = handler.handleException(ex, mockRequest);

            assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), result.getCode());
        }

        @Test
        @DisplayName("handleIllegalArgumentException-返回400")
        void handleIllegalArgumentException_returns400() {
            IllegalArgumentException ex = new IllegalArgumentException("参数非法");
            CommonResult<?> result = handler.handleIllegalArgumentException(ex);
            assertEquals(ErrorCode.BAD_REQUEST.getCode(), result.getCode());
        }

        @Test
        @DisplayName("handleDuplicateKeyException-返回409")
        void handleDuplicateKeyException_returns409() {
            org.springframework.dao.DuplicateKeyException ex =
                    new org.springframework.dao.DuplicateKeyException("Duplicate key");
            CommonResult<?> result = handler.handleDuplicateKeyException(ex);
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
        }

        @Test
        @DisplayName("handleAuthenticationException-返回401")
        void handleAuthenticationException_returns401() {
            org.springframework.security.core.AuthenticationException ex =
                    new org.springframework.security.core.AuthenticationException("认证失败") {};
            CommonResult<?> result = handler.handleAuthenticationException(ex);
            assertEquals(ErrorCode.UNAUTHORIZED.getCode(), result.getCode());
        }

        @Test
        @DisplayName("handleAccessDeniedException-返回403")
        void handleAccessDeniedException_returns403() {
            org.springframework.security.access.AccessDeniedException ex =
                    new org.springframework.security.access.AccessDeniedException("无权限");
            CommonResult<?> result = handler.handleAccessDeniedException(ex);
            assertEquals(ErrorCode.FORBIDDEN.getCode(), result.getCode());
        }

        @Test
        @DisplayName("handleMissingParam-返回400")
        void handleMissingParam_returns400() {
            org.springframework.web.bind.MissingServletRequestParameterException ex =
                    new org.springframework.web.bind.MissingServletRequestParameterException("page", "int");
            CommonResult<?> result = handler.handleMissingParam(ex);
            assertEquals(ErrorCode.BAD_REQUEST.getCode(), result.getCode());
        }

        @Test
        @DisplayName("handleMethodNotAllowed-返回405")
        void handleMethodNotAllowed_returns405() {
            org.springframework.web.HttpRequestMethodNotSupportedException ex =
                    new org.springframework.web.HttpRequestMethodNotSupportedException("DELETE");
            CommonResult<?> result = handler.handleMethodNotAllowed(ex);
            assertEquals(ErrorCode.METHOD_NOT_ALLOWED.getCode(), result.getCode());
        }

        @Test
        void handleBindException_returnsValidationErrorWithField() {
            BindException ex = new BindException(new Object(), "form");
            ex.addError(new FieldError("form", "name", "required"));
            CommonResult<?> result = handler.handleBindException(ex);
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
            assertTrue(result.getMessage().contains("name"));
        }

        @Test
        void handleConstraintViolation_returnsValidationError() {
            jakarta.validation.ConstraintViolation<?> violation = mock(jakarta.validation.ConstraintViolation.class);
            when(violation.getMessage()).thenReturn("invalid value");
            jakarta.validation.ConstraintViolationException ex =
                    new jakarta.validation.ConstraintViolationException(java.util.Set.of(violation));
            CommonResult<?> result = handler.handleConstraintViolationException(ex);
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
            assertTrue(result.getMessage().contains("invalid value"));
        }

        @Test
        void handleNotFound_returns404() {
            NoHandlerFoundException ex = new NoHandlerFoundException("GET", "/missing", new org.springframework.http.HttpHeaders());
            CommonResult<?> result = handler.handleNotFound(ex);
            assertEquals(ErrorCode.NOT_FOUND.getCode(), result.getCode());
        }

        @Test
        void handleMalformedAndUnsupportedRequests_returnBadRequest() {
            HttpMessageNotReadableException malformed = new HttpMessageNotReadableException("bad json", mock(org.springframework.http.HttpInputMessage.class));
            assertEquals(ErrorCode.BAD_REQUEST.getCode(), handler.handleHttpMessageNotReadableException(malformed).getCode());
            org.springframework.web.HttpMediaTypeNotSupportedException media =
                    new org.springframework.web.HttpMediaTypeNotSupportedException("text/plain");
            assertEquals(ErrorCode.BAD_REQUEST.getCode(), handler.handleHttpMediaTypeNotSupportedException(media).getCode());
        }

        @Test
        void handleTypeMismatch_returnsBadRequest() {
            TypeMismatchException mismatch = new TypeMismatchException("value", Integer.class);
            assertEquals(ErrorCode.BAD_REQUEST.getCode(), handler.handleTypeMismatchException(mismatch).getCode());
            MethodArgumentTypeMismatchException argumentMismatch = new MethodArgumentTypeMismatchException(
                    "abc", Integer.class, "page", null, new IllegalArgumentException("bad"));
            assertEquals(ErrorCode.BAD_REQUEST.getCode(), handler.handleMethodArgumentTypeMismatch(argumentMismatch).getCode());
        }

        @Test
        void handleBusinessException_mapsDomainPrefixesToBadRequestOrUnavailable() {
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/test");

            assertEquals(HttpStatus.BAD_REQUEST,
                    handler.handleBusinessException(new BusinessException(20002, "content"), request).getStatusCode());
            assertEquals(HttpStatus.BAD_REQUEST,
                    handler.handleBusinessException(new BusinessException(30002, "comment"), request).getStatusCode());
            assertEquals(HttpStatus.BAD_REQUEST,
                    handler.handleBusinessException(new BusinessException(50002, "errand"), request).getStatusCode());
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                    handler.handleBusinessException(new BusinessException(70001, "ai"), request).getStatusCode());
            assertEquals(HttpStatus.BAD_REQUEST,
                    handler.handleBusinessException(new BusinessException(80001, "validation"), request).getStatusCode());
            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR,
                    handler.handleBusinessException(new BusinessException(60001, "unknown-prefix"), request).getStatusCode());
        }

        @Test
        void handleBusinessException_mapsNotExistCodesToNotFound() {
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/test");

            // DIM-C2修复: 10001 USER_NOT_FOUND 与 CONTENT/ORDER/ERRAND 不存在对齐，映射 404（原前缀降级 400）
            assertEquals(HttpStatus.NOT_FOUND,
                    handler.handleBusinessException(new BusinessException(ErrorCode.USER_NOT_FOUND), request).getStatusCode());
            assertEquals(HttpStatus.NOT_FOUND,
                    handler.handleBusinessException(new BusinessException(10001, "user"), request).getStatusCode());
        }

        @Test
        void handleBusinessException_mapsStatusConflictCodesToConflict() {
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/test");

            // DIM-C2修复: 40002 ORDER_ALREADY_PAID 是状态冲突 → 409（原 400）
            assertEquals(HttpStatus.CONFLICT,
                    handler.handleBusinessException(new BusinessException(ErrorCode.ORDER_ALREADY_PAID), request).getStatusCode());
        }

        @Test
        void handleBusinessException_insufficientBalance_returns400Not402() {
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/test");

            // DIM-C2修复: 40005 INSUFFICIENT_BALANCE 402 非惯用 → 降级 400（前端 axios 分类器不识别 402）
            assertEquals(HttpStatus.BAD_REQUEST,
                    handler.handleBusinessException(new BusinessException(ErrorCode.INSUFFICIENT_BALANCE), request).getStatusCode());
        }

        @Test
        void handleBusinessException_preservesUnknownCustomMessage() {
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/test");
            CommonResult<?> body = handler.handleBusinessException(
                    new BusinessException(99999, "custom failure"), request).getBody();
            assertNotNull(body);
            assertEquals("custom failure", body.getMessage());
        }

        @Test
        void handleException_expectedNetworkFailures_allReturnSystemError() {
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn("/api/test");
            Exception[] expected = {
                    new java.net.ConnectException("refused"),
                    new java.io.IOException("Broken pipe"),
                    new java.io.IOException("Connection reset"),
                    new java.io.IOException("closed"),
                    new org.springframework.web.client.ResourceAccessException("network"),
                    new java.util.concurrent.TimeoutException("timeout")
            };
            for (Exception exception : expected) {
                assertEquals(ErrorCode.SYSTEM_ERROR.getCode(), handler.handleException(exception, request).getCode());
            }
        }

        @Test
        void handleValidationException_collectsMultipleFieldErrors() {
            org.springframework.validation.BeanPropertyBindingResult bindingResult =
                    new org.springframework.validation.BeanPropertyBindingResult(new Object(), "form");
            bindingResult.addError(new FieldError("form", "name", "required"));
            bindingResult.addError(new FieldError("form", "age", "must be positive"));
            MethodArgumentNotValidException exception = new MethodArgumentNotValidException(null, bindingResult);

            CommonResult<?> result = handler.handleValidationException(exception);

            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), result.getCode());
            assertTrue(result.getMessage().contains("name"));
            assertTrue(result.getMessage().contains("age"));
        }
    }
}
