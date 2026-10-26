package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.social.application.DirectMessageGovernanceService;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import com.feige.v2.web.error.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 私信治理查看（管理端，2026-10-24）：管理员查看指定用户参与的会话列表与某个会话的消息正文。
 *
 * <p>对齐二手订单聊天查看（{@code SECONDHAND_ORDER_CHAT_VIEW}）的治理范式：<b>查看即审计</b>——
 * 理由必填（至少 2 字），一次查看落一行 {@code operation_audit}（动作码
 * {@code DM_CONVERSATIONS_VIEW} / {@code DM_CHAT_VIEW}），操作者/时间/IP 前缀随行落库，
 * 在操作审计页可按动作码检索。消息正文经管理端只读端口解密；已销毁消息只回元数据。
 */
@RestController
@RequestMapping("/api/v2/admin/users")
public class V2AdminDirectMessageController {

    private final DirectMessageGovernanceService governance;
    private final AdminAuditService adminAudit;

    public V2AdminDirectMessageController(DirectMessageGovernanceService governance,
                                          AdminAuditService adminAudit) {
        this.governance = Objects.requireNonNull(governance, "governance");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    /** 该用户参与的私信会话列表（治理视角 = 全部会话）。理由必填（审计）。 */
    @GetMapping("/{accountId}/dm-conversations")
    public AdminDmConversationsResponse conversations(@PathVariable String accountId,
                                                      @RequestParam(name = "reason") String reason,
                                                      @RequestParam(required = false) String cursor,
                                                      @RequestParam(defaultValue = "20") int limit,
                                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId targetId = requireAccountId(accountId);
        requireReason(reason);
        var page = governance.conversationsOf(admin.tenantId(), targetId, blankToNull(cursor), limit);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.DM_CONVERSATIONS_VIEW, "account", targetId,
                reason.strip(), null, null, "conversations=" + page.items().size(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminDmConversationsResponse(page.items().stream()
                .map(row -> new AdminDmConversationView(row.conversationId().value(), row.counterpartId().value(),
                        row.pendingRequest(), row.requestHidden(), row.targetIsOpener(),
                        row.lastMessageAt(), row.createdAt()))
                .toList(), page.nextCursor(), page.hasMore());
    }

    /** 指定会话的消息正文（目标用户必须是参与者）。理由必填（审计）。 */
    @GetMapping("/{accountId}/dm-messages")
    public AdminDmMessagesResponse messages(@PathVariable String accountId,
                                            @RequestParam(name = "reason") String reason,
                                            @RequestParam(name = "conversationId") String conversationId,
                                            @RequestParam(defaultValue = "200") int limit,
                                            HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId targetId = requireAccountId(accountId);
        PublicId conversation = requireAccountId(conversationId, "conversationId");
        requireReason(reason);
        List<DirectMessageAdminReadPort.Message> items =
                governance.messagesOf(admin.tenantId(), targetId, conversation, limit);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.DM_CHAT_VIEW, "dm_conversation", conversation,
                reason.strip(), null, null,
                "target=" + targetId.value() + " messages=" + items.size(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminDmMessagesResponse(items.stream()
                .map(message -> new AdminDmMessageView(message.id().value(), message.senderId().value(),
                        message.body(), message.sentAt(), message.readAt(), message.contentState(),
                        message.attachmentPresent(), message.destroyedAt()))
                .toList());
    }

    // ------------------------------------------------------------------ 形状与校验

    /** 契约 {@code AdminDmConversationView}。 */
    public record AdminDmConversationView(String conversationId, String counterpartId, boolean pendingRequest,
                                          boolean requestHidden, boolean targetIsOpener,
                                          Instant lastMessageAt, Instant createdAt) {
    }

    public record AdminDmConversationsResponse(List<AdminDmConversationView> items, String nextCursor,
                                               boolean hasMore) {
        public AdminDmConversationsResponse {
            items = List.copyOf(items);
        }
    }

    /** 契约 {@code AdminDmMessageView}：destroyedAt 非空 = 已销毁，body 恒为 null（端口契约）。 */
    public record AdminDmMessageView(String id, String senderId, String body, Instant sentAt, Instant readAt,
                                     String contentState, boolean attachmentPresent, Instant destroyedAt) {
    }

    public record AdminDmMessagesResponse(List<AdminDmMessageView> items) {
        public AdminDmMessagesResponse {
            items = List.copyOf(items);
        }
    }

    private static PublicId requireAccountId(String raw) {
        return requireAccountId(raw, "accountId");
    }

    private static PublicId requireAccountId(String raw, String field) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of(field + " 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.strip().length() < 2) {
            throw ErrorCode.VALIDATION_FAILED.of("查看理由必填（至少 2 字，随操作审计落库）");
        }
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
