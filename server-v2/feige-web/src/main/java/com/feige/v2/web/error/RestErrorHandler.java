package com.feige.v2.web.error;

import java.util.LinkedHashMap;
import java.util.Map;

import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.operation.AgreementWithdrawn;
import com.feige.v2.social.application.ConsultationRateLimited;
import com.feige.v2.web.observability.V2MetricsFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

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
        if (ex instanceof ConsultationRateLimited limited) {
            return envelope(code, ex.detail(), request, limited.details(), limited.retryAfterSeconds());
        }
        if (ex instanceof AgreementWithdrawn withdrawn) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("agreementWithdrawn", true);
            withdrawn.replacement().ifPresent(replacement -> {
                details.put("replacementDocKey", replacement.docKey());
                details.put("replacementTitle", replacement.title());
            });
            return envelope(code, ex.detail(), request, details);
        }
        return envelope(code, ex.detail(), request,
                ex instanceof com.feige.v2.contracts.access.SchoolActionDenied denied ? denied.details() : Map.of());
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
    public void onUnreadable(HttpMessageNotReadableException ex, HttpServletRequest request,
                             HttpServletResponse response) {
        // 解析异常发生在 Controller 入口前；SSE 客户端只接受 event-stream，不能再经内容协商输出 JSON。
        V2MetricsFilter.recordErrorCode(request, ErrorCode.VALIDATION_FAILED);
        ErrorEnvelopeWriter.write(response, ErrorCode.VALIDATION_FAILED, "请求体格式非法",
                TraceIdFilter.of(request));
    }

    /**
     * 查询参数/路径变量类型转换失败（如 {@code ?limit=abc}、{@code ?cursor=%00}）必须是 400。
     *
     * <p>不接这一条时它落进 {@link #onUnexpected} 被翻成 500 INTERNAL_ERROR：客户端拼错一个参数
     * 就成了"服务端故障"，既污染 5xx 告警（切换窗口的止损阈值正是 5xx 比例，见主执行文档 §10.2），
     * 也让本该由客户端自纠的错误看起来需要我们排查。
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorEnvelope> onTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                           HttpServletRequest request) {
        // 不回显提交值：参数值可能是手机号/令牌片段，且值本身对排障无用（缺的是字段名与目标类型）。
        return envelope(ErrorCode.VALIDATION_FAILED,
                "参数 " + ex.getName() + " 不是合法取值", request, Map.of());
    }

    /**
     * 缺少必填 query 参数必须是 400（论坛审查 2026-10-12 P3-2）：此前无此处理器，它会落进
     * {@link #onUnexpected} 被翻成 500 INTERNAL_ERROR——客户端少传一个参数就成了"服务端故障"，
     * 既污染 5xx 告警阈值，也让本可自纠的请求看起来需要我们排查。只回参数名，不回提交值。
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiErrorEnvelope> onMissingParameter(MissingServletRequestParameterException ex,
                                                               HttpServletRequest request) {
        return envelope(ErrorCode.VALIDATION_FAILED, "缺少必填参数 " + ex.getParameterName(), request, Map.of());
    }

    /**
     * 控制器自己解析路径/查询参数时抛的 {@link IllegalArgumentException} 必须是 400。
     *
     * <p>典型来源是<b>裸 {@code PublicId.parse(...)}</b>：路径变量是 {@code String}，UUID 形状的校验
     * 不在 Spring 转换器里，而在控制器体内——畸形 ID 由它抛 {@code IllegalArgumentException}。
     * 此前无此处理器，这类请求落进 {@link #onUnexpected} 被翻成 <b>500 INTERNAL_ERROR</b>：
     * 客户端拼错一个 ID 就成了"服务端故障"，既污染切换窗口的 5xx 止损阈值，也让本可自纠的
     * 错误看起来需要我们排查（§九 P2-10：Role/Operation 控制器共 8 处裸 parse）。
     *
     * <p>回体**固定文案**、不回显异常消息：IAE 的来源不止一种，消息里可能带内部状态；
     * 排障靠 WARN 日志 + traceId。领域侧请继续抛 {@link V2Exception}（那条路会带上自己的 code）。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorEnvelope> onIllegalArgument(IllegalArgumentException ex,
                                                             HttpServletRequest request) {
        log.warn("V2 请求参数非法 path={}", request.getRequestURI(), ex);
        return envelope(ErrorCode.VALIDATION_FAILED, "请求参数格式非法", request, Map.of());
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<ApiErrorEnvelope> onNoHandler(NoHandlerFoundException ex, HttpServletRequest request) {
        return envelope(ErrorCode.RESOURCE_NOT_FOUND, "接口不存在", request, Map.of());
    }

    /**
     * 未注册的 API 路径必须是 404，不能落进 500 兜底。
     *
     * <p>Spring Boot 3.2 起，"没有任何 Controller 命中"的请求会先落到静态资源处理器并以
     * {@link NoResourceFoundException} 抛出（而不是 {@link NoHandlerFoundException}），
     * 于是每一条尚未实现的路由都在贡献 5xx。这不是观感问题：主执行文档 §10.2 的切换止损阈值
     * 看的就是 5xx 比例，V2 铺开路由期间前端先上线的页面会稳定制造 5xx，把一次正常切换判成故障。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiErrorEnvelope> onNoResource(NoResourceFoundException ex, HttpServletRequest request) {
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
        return envelope(code, detail, request, extra, retryAfterSeconds(code));
    }

    private ResponseEntity<ApiErrorEnvelope> envelope(ErrorCode code, String detail, HttpServletRequest request,
                                                      Map<String, Object> extra, Long retryAfter) {
        // 交给请求外层的指标过滤器：errorCode 是本指标唯一有鉴别力的 label，
        // 而在过滤器里反解响应体既贵又看不到"还没写出响应就被拒"的那一批。
        V2MetricsFilter.recordErrorCode(request, code);
        ApiErrorEnvelope body = ApiErrorEnvelope.of(code, detail, TraceIdFilter.of(request), extra);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.valueOf(code.httpStatus()));
        if (retryAfter != null) {
            // P0-3：可重试的争用/限流类错误必须告诉客户端"等多久"，而不是让它立刻重打。
            // 携带同一 Idempotency-Key 的重放是安全的（同键收敛到首次结果），1 秒足够覆盖
            // 一次锁争用退避；内部错误(500)即使 retryable 也不发——"什么时候会好"没有答案。
            response.header(org.springframework.http.HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        }
        return response.body(body);
    }

    /** 可重试且语义是"等待后重试"的状态（409 争用 / 429 限流 / 503 暂不可用）才发 Retry-After。 */
    private static Long retryAfterSeconds(ErrorCode code) {
        if (!code.retryable()) {
            return null;
        }
        return switch (code.httpStatus()) {
            case 409, 429, 503 -> 1L;
            default -> null;
        };
    }
}
