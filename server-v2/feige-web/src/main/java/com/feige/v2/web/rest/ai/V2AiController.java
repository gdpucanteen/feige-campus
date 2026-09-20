package com.feige.v2.web.rest.ai;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.ai.AiApplicationService;
import com.feige.v2.platform.ai.AiConversation;
import com.feige.v2.platform.ai.AiUsageRecord;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 交付面（契约 {@code POST /api/v2/ai/conversations} 与 {@code GET /api/v2/ai/usage}）。
 *
 * <p>V24 起两条路由由"诚实 503"转真：{@code AiApplicationService.openConversation /
 * usagesOfAccount} 用例 + {@code ai_conversation.scene} 与 {@code ai_usage_record.conversation_id}
 * 列（V24）补齐了此前的全部事实缺口。
 *
 * <h2>口径与边界（接线时的三个决定，勿"顺手改掉"）</h2>
 * <ol>
 *   <li>{@code contextTargetType=CONTENT/COURSE} 仍拒绝（503）：绑定列已在（V24 落事实），
 *       但"按目标类型收窄 RAG 检索"的通道未实现——收下绑定再按 NONE 问答，
 *       用户会以为限定了范围。</li>
 *   <li>{@code status} 折叠：领域 {@code REFUND_PENDING}（回补在途）折叠为契约
 *       {@code CHARGED}——资金动作完成前 charge 仍然生效，替用户判定"已退回"是假事实。</li>
 *   <li>{@code chargedUnits/refundedUnits} 的口径是<b>资金分</b>（AI_TOKEN 账本计量），
 *       与 {@code inputUnits/outputUnits}（prompt/completion token 数）不同源；
 *       契约描述已同步，勿把分当 token 渲染成"剩余额度"。</li>
 * </ol>
 * {@code quotaRemaining} 是 money 上下文的账本余额，platform 侧没有出口，仍不下发（契约可选）。
 * SSE 契约路由 {@code POST /ai/conversations/{id}/messages} 不在本类（帧格式见
 * {@code AiGatewayPort.StreamChunk#sseFrame()}）。
 */
@RestController
@RequestMapping("/api/v2/ai")
public class V2AiController {

    /** 契约 {@code AiUsageListResponse.items} 的 {@code maxItems} 与 {@code Limit} 参数上限。 */
    private static final int MAX_PAGE_SIZE = 100;

    private final AiApplicationService ai;

    public V2AiController(AiApplicationService ai) {
        this.ai = ai;
    }

    /**
     * 创建 AI 会话（V24 转真）：scene 白名单校验 + 标题钳制在用例层；
     * contextTarget 绑定非 NONE 时 503（通道未实现，fail-closed）。
     */
    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public AiConversationView createConversation(@RequestBody @Valid AiConversationCreateRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant tenant = V2Requests.tenant(request);
        if (body.contextTargetType() != null && body.contextTargetType() != ContextTarget.NONE) {
            // 契约允许声明绑定，但"按目标收窄检索"的通道未实现——诚实 503，不静默按 NONE 建
            throw notConfigured("会话上下文绑定（contextTargetType=" + body.contextTargetType() + "）");
        }
        AiConversation conversation = ai.openConversation(tenant,
                new AiApplicationService.OpenConversationCommand(
                        body.scene() == null ? null : body.scene().name(),
                        body.title(), true));
        return new AiConversationView(conversation.id().value(), conversation.scene(),
                emptyToNull(conversation.title()), conversation.state(), conversation.createdAt());
    }

    /**
     * AI 用量列表（V24 转真）：keyset 分页（不透明游标），按账号 + 可选会话过滤。
     * status 折叠：领域 REFUND_PENDING → 契约 CHARGED。
     */
    @GetMapping("/usage")
    public AiUsagePageView listUsage(@RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     @RequestParam(required = false) String conversationId,
                                     HttpServletRequest request) {
        ActiveTenant tenant = V2Requests.tenant(request);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1~" + MAX_PAGE_SIZE + " 之间");
        }
        if (cursor != null && !cursor.isBlank() && !cursor.matches("^[A-Za-z0-9_.\\-]{1,512}$")) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的不透明游标");
        }
        PublicId conversationFilter = conversationId == null || conversationId.isBlank()
                ? null : requireId(conversationId);

        Cursor decoded = decodeCursor(cursor);
        AiApplicationService.AiUsagePage page = ai.usagesOfAccount(tenant, tenant.actorId(),
                conversationFilter, decoded.createdBefore(), decoded.beforeId(), limit);

        List<AiUsageRecord> rows = page.items();
        Map<PublicId, String> sceneByConversation = ai.conversationsOf(
                        rows.stream().map(AiUsageRecord::conversationId)
                                .filter(java.util.Objects::nonNull).toList())
                .stream()
                .collect(Collectors.toMap(AiConversation::id, AiConversation::scene, (a, b) -> a));

        List<AiUsageView> items = rows.stream().map(r -> new AiUsageView(
                r.id().value(),
                r.createdAt(),
                r.conversationId() == null ? null : r.conversationId().value(),
                sceneByConversation.get(r.conversationId()),
                r.model(),
                (long) r.promptTokens(),
                (long) r.completionTokens(),
                r.chargedMinor(),
                r.refunded() ? r.chargedMinor() : 0L,
                contractStatus(r.state()))).toList();

        String nextCursor = page.hasMore() && !rows.isEmpty()
                ? encodeCursor(rows.get(rows.size() - 1).createdAt(), rows.get(rows.size() - 1).id())
                : null;
        return new AiUsagePageView(items, nextCursor, page.hasMore());
    }

    // ------------------------------------------------------------------ 游标

    private record Cursor(Instant createdBefore, PublicId beforeId) {
    }

    private static Cursor decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return new Cursor(null, null);
        }
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(cursor),
                    java.nio.charset.StandardCharsets.UTF_8);
            int sep = decoded.indexOf('|');
            if (sep <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的不透明游标");
            }
            Instant created = Instant.ofEpochMilli(Long.parseLong(decoded.substring(0, sep)));
            PublicId id = PublicId.parse(decoded.substring(sep + 1));
            return new Cursor(created, id);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的不透明游标");
        }
    }

    private static String encodeCursor(Instant createdAt, PublicId id) {
        String raw = createdAt.toEpochMilli() + "|" + id.value();
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** 领域状态 → 契约 status（REFUND_PENDING 折叠进 CHARGED）。 */
    private static String contractStatus(String domainState) {
        return AiUsageRecord.REFUND_PENDING.equals(domainState) ? "CHARGED" : domainState;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static V2Exception notConfigured(String capability) {
        return ErrorCode.CAPABILITY_NOT_CONFIGURED.of(capability + "通道未实现");
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("conversationId 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code AiConversationCreateRequest}。 */
    public record AiConversationCreateRequest(@NotNull Scene scene, @Size(max = 80) String title,
                                              ContextTarget contextTargetType, PublicId contextTargetId) {
    }

    /** 契约 {@code AiConversationCreateRequest.scene} / {@code AiConversation.scene} 取值域。 */
    public enum Scene {
        SUMMARY, RAG_QA, SEARCH_EXPAND, MODERATION_ASSIST
    }

    /** 契约 {@code AiConversationCreateRequest.contextTargetType} 取值域。 */
    public enum ContextTarget {
        CONTENT, COURSE, NONE
    }

    /**
     * 契约 {@code AiConversation}：POST 的目标形状。
     *
     * <p>{@code quotaRemaining} 刻意不出现在本形状里——它是 money 上下文的事实，platform 侧现在
     * 给不出、以后也不该由交付层拼一个。
     */
    public record AiConversationView(String id, String scene, String title, String state, Instant createdAt) {
    }

    /**
     * 契约 {@code AiUsageListResponse} 的游标三件套。
     *
     * <p>{@code quotaRemaining} 同 {@link AiConversationView} 的理由省略：它是 AI_TOKEN 账本余额
     * （money 上下文的事实），platform 侧没有出口。
     */
    public record AiUsagePageView(List<AiUsageView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 契约 {@code AiUsageRecord}。
     *
     * <p>V24 起 {@code conversationId / scene} 有事实来源（usage 行与会话列）；
     * {@code messageId} 仅在回合成功收口后回填，重放/失败行为 {@code null}（可选字段，如实省略）。
     * {@code chargedUnits/refundedUnits} 的口径是<b>资金分</b>（AI_TOKEN 账本），
     * 不是 {@code inputUnits/outputUnits} 的 token 数——契约描述已同步。
     */
    public record AiUsageView(String id, Instant occurredAt, String conversationId, String scene,
                              String model, Long inputUnits, Long outputUnits, Long chargedUnits,
                              Long refundedUnits, String status) {
    }
}
