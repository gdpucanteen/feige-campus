package com.feige.v2.web.ws;

import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * WS 握手鉴权（契约 {@code openChatSocket}）：access token 走 {@code Sec-WebSocket-Protocol}
 * 子协议承载，不进 URL query（URL 会进访问日志与代理日志）。
 *
 * <p>为什么绕开 {@code Authorization} 头：浏览器 WebSocket API 不允许自定义请求头，
 * 两个过滤器（认证/版本闸门）在握手请求上永远拿不到凭据——所以 ws 路径在
 * {@code DEFAULT_PUBLIC_PATHS} 里逐条豁免，鉴权在这里完成，且语义与 HTTP 过滤器一致：
 * 缺令牌 401、坏令牌 401、非学生角色 403（契约 {@code x-roles: [STUDENT]}）。
 * "公开"绝不等于"忽略令牌"。拒绝响应的 JSON 信封由 {@code ErrorEnvelopeWriter}
 * 集中写出（与认证过滤器、流式端点错误段同一形状）。
 *
 * <p>子协议回显：服务器选定（回显）客户端声明的子协议是 RFC 6455 的握手续约步骤；
 * 浏览器端只有回显匹配，{@code WebSocket} 连接才会进入 OPEN。
 */
@Component
public class ChatHandshakeInterceptor implements HandshakeInterceptor {

    /** 握手成功后注入 attributes 的键：后续帧处理都从这里取服务端验签的租户。 */
    public static final String ATTR_TENANT = "feige.v2.ws.tenant";

    /** 原始 access token：帧处理时复验会话是否仍 ACTIVE / 未过期 / 未被吊销。 */
    public static final String ATTR_TOKEN = "feige.v2.ws.token";

    private static final String SUBPROTOCOL_HEADER = "Sec-WebSocket-Protocol";

    private final TenantApplicationService tenants;

    public ChatHandshakeInterceptor(TenantApplicationService tenants) {
        this.tenants = tenants;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, java.util.Map<String, Object> attributes) {
        String token = firstSubprotocol(request.getHeaders().get(SUBPROTOCOL_HEADER));
        if (token == null) {
            return reject(request, response, ErrorCode.TENANT_CONTEXT_MISSING,
                    "握手必须以 Sec-WebSocket-Protocol 子协议携带访问令牌");
        }
        try {
            TenantApplicationService.AuthenticatedRequest authenticated = tenants.authenticate(token);
            ActiveTenant tenant = authenticated.tenant();
            if (tenant.role() != ActorRole.STUDENT) {
                return reject(request, response, ErrorCode.ACCESS_DENIED, "聊天通道仅限学生账号");
            }
            attributes.put(ATTR_TENANT, tenant);
            attributes.put(ATTR_TOKEN, token);
            response.getHeaders().add(SUBPROTOCOL_HEADER, token);
            return true;
        } catch (V2Exception ex) {
            return reject(request, response, ex.errorCode(), ex.detail());
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 升级结果由容器接管，无收尾动作
    }

    /** 令牌是 JWT（base64url + 两枚点），整段就是一个合法的 RFC 6455 子协议 token。 */
    private static String firstSubprotocol(List<String> headerValues) {
        if (headerValues == null) {
            return null;
        }
        for (String value : headerValues) {
            for (String candidate : value.split(",")) {
                String trimmed = candidate.trim();
                if (!trimmed.isEmpty()) {
                    return trimmed;
                }
            }
        }
        return null;
    }

    private boolean reject(ServerHttpRequest request, ServerHttpResponse response,
                           ErrorCode code, String detail) {
        response.setStatusCode(HttpStatus.valueOf(code.httpStatus()));
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        try {
            com.feige.v2.web.error.ErrorEnvelopeWriter.writeTo(response.getBody(), code, detail,
                    traceIdOf(request));
        } catch (java.io.IOException ignored) {
            // 握手拒绝阶段写体失败：状态码已经置位，升级必然失败
        }
        return false;
    }

    private static String traceIdOf(ServerHttpRequest request) {
        if (request instanceof org.springframework.http.server.ServletServerHttpRequest servlet) {
            return com.feige.v2.web.error.TraceIdFilter.of(servlet.getServletRequest());
        }
        return null;
    }
}
