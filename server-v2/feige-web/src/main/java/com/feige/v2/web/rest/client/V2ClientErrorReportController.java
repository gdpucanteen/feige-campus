package com.feige.v2.web.rest.client;

import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.platform.operation.ClientErrorReportService;
import com.feige.v2.web.security.V2Requests;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 客户端错误上报受理（契约 {@code POST /api/v2/client/errors}，V120）。
 *
 * <p><b>只存不处理、永远 202</b>：上报通道自己不能报错——错误上报失败会把客户端拖进
 * "报错的报错"循环。因此：
 * <ul>
 *   <li>未登录（无租户上下文）由 {@link V2Requests#tenant} 挡成 401，这是唯一的失败态；</li>
 *   <li>类型白名单外、message 为空、软限流超限——一律静默丢弃，仍回 202，不向客户端报 4xx；</li>
 *   <li>不做幂等键：同页同错 30s 去重在客户端做，服务端只按软限流兜底。</li>
 * </ul>
 *
 * <p>租户与上报者身份只取自服务端身份上下文（{@link ActiveTenant}），请求体里没有任何
 * tenantId/userId 字段可写。安全：errorMessage/stackSummary 入库前已在服务层截断，
 * 本端点不入全文搜索、不回显任何堆栈。
 */
@RestController
@RequestMapping("/api/v2/client")
public class V2ClientErrorReportController {

    private final ClientErrorReportService service;

    public V2ClientErrorReportController(ClientErrorReportService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @PostMapping("/errors")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ErrorReportAck report(@RequestBody @Valid ErrorReportRequest body,
                                 HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        service.ingest(actor, body.errorType(), body.pagePath(), body.errorMessage(),
                body.stackSummary(), body.networkStatus(), body.clientTime());
        // 无论是否被限流/丢弃都回 ack：客户端据此决定是否清本地缓冲，而不是重试放大。
        return new ErrorReportAck(true);
    }

    /**
     * 上报请求体。长度上限按契约收下，服务层二次截断（不信任客户端自报长度）。
     * {@code errorType} 自由文本收下、在服务层白名单校验，不在交付层枚举化以免与契约重复。
     */
    public record ErrorReportRequest(
            @NotBlank
            @Size(max = 32)
            String errorType,
            @NotBlank
            @Size(max = 255)
            String pagePath,
            @NotBlank
            @Size(max = 2000)
            String errorMessage,
            @Size(max = 4000)
            String stackSummary,
            @Size(max = 32)
            String networkStatus,
            long clientTime) {
    }

    public record ErrorReportAck(boolean accepted) {
    }
}
