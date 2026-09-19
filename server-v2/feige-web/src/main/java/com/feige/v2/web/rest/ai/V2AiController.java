package com.feige.v2.web.rest.ai;

import java.time.Instant;
import java.util.List;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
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
 * AI 交付面（契约 {@code POST /api/v2/ai/conversations} 与 {@code GET /api/v2/ai/usage}）——
 * <b>两条都必须显式 503，一条都不许先返回 200/201 再补事实</b>。
 *
 * <h2>缺的不是流式，是用例与字段</h2>
 * 契约里唯一"只有流式才能兑现"的操作是 {@code POST /api/v2/ai/conversations/{id}/messages}
 * （SSE 帧格式已定在 {@code AiGatewayPort.StreamChunk#sseFrame()}，不在本类范围）。剩下两条看似
 * 只是"读一次库"，实际各自缺两层：
 *
 * <h3>{@code POST /api/v2/ai/conversations}</h3>
 * <ol>
 *   <li>{@code AiApplicationService} 没有任何"开会话"的用例（它只有 startTurn / streamTurn /
 *       completeTurn / failTurn / runTurn / visibleCitationsTo）；建会话今天只能直接调
 *       {@code AiRecordStore#insertConversation}，那是让交付层自己写库，绕过用例层。</li>
 *   <li>响应契约的必填字段 {@code scene} 在领域与表里<b>都不存在</b>：{@code ai_conversation}
 *       （V7）只有 {@code id / tenant_id / account_id / title / school_context / state / created_at /
 *       version}。请求体的 {@code scene} 与 {@code contextTargetType / contextTargetId}
 *       同样无处落——收下后返回一个猜出来的 {@code scene}，客户端就以为会话真的按该场景配置了
 *       检索范围。</li>
 *   <li>{@code quotaRemaining} 是资金事实（AI_TOKEN 账本余额），归 money 上下文，
 *       platform 侧没有出口。</li>
 * </ol>
 *
 * <h3>{@code GET /api/v2/ai/usage}</h3>
 * <ol>
 *   <li>没有"按账号列用量"的用例，端口 {@code AiRecordStore} 也只有按 ID / 按幂等键取一条
 *       （{@code usage} / {@code usageByBusinessEventId}）；分页游标无处可查。</li>
 *   <li>响应必填字段 {@code AiUsageRecord.conversationId} 在领域与表里都不存在：
 *       {@code ai_usage_record} 与会话之间只隔着 {@code ai_message.usage_record_id}，
 *       {@code business_event_id} 里也只有"操作者 + 回合幂等键"，反解不出会话 ID。
 *       {@code messageId} 与 {@code scene} 同理缺列。</li>
 *   <li>单位对不上：契约的 {@code chargedUnits / refundedUnits} 写明"token 计量单位，非货币"，
 *       而领域的 {@code chargedMinor} 是<b>分</b>（带 {@code currency}，走 {@code SettlementCommand}
 *       的 AI_TOKEN_PURCHASE/AI_TOKEN_REFUND 账本）。把 1200 分当 1200 单位发出去，
 *       用户读到的是一笔被放大或缩小的额度。</li>
 *   <li>状态档位对不上：领域是 {@code CHARGED → REFUND_PENDING → FAILED_REFUNDED}，契约只有
 *       {@code CHARGED / REFUNDED / FAILED}。回补在途（{@code REFUND_PENDING}）既不是"已退回"
 *       也不是"失败"，没有可折叠的档位——折成任一个都是在替用户判定一笔尚未完成的资金动作。</li>
 * </ol>
 *
 * <p>补法（都需要 platform/契约侧改动，不是本层能替它决定的）：给
 * {@code AiApplicationService} 增加 {@code openConversation} 与 {@code usageOfAccount} 两个用例、
 * 给 {@code ai_conversation}/{@code ai_usage_record} 补 {@code scene} 与
 * {@code conversation_id}/{@code message_id} 列（或由契约去掉这两个必填）、把 units 与 minor 的
 * 单位口径统一。补齐之前，交付层能做的只有：把契约要求的请求形状守住，并让"登录"这件事先于
 * 任何拒绝发生。
 *
 * <p>方法签名保留契约的请求/响应形状，接线时只替换方法体——与 {@code V2ProfilePrivacyController}
 * 同一个诚实 503 的写法。
 */
@RestController
@RequestMapping("/api/v2/ai")
public class V2AiController {

    /** 契约 {@code AiUsageListResponse.items} 的 {@code maxItems} 与 {@code Limit} 参数上限。 */
    private static final int MAX_PAGE_SIZE = 100;

    /**
     * 创建 AI 会话（契约 {@code createAiConversation}）。见类注释：没有开会话的用例，
     * 且 {@code scene} 既进不去也回不来。
     */
    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public AiConversationView createConversation(@RequestBody @Valid AiConversationCreateRequest body,
                                                 HttpServletRequest request) {
        refuseUnauthenticated(request);
        if (body.contextTargetType() == ContextTarget.CONTENT || body.contextTargetType() == ContextTarget.COURSE) {
            // 契约的两个非 NONE 档要求"会话绑定一个上下文对象"，而按目标类型授权读取的通道在
            // 会话表里根本没有列——静默按 NONE 建会话，用户以为限定在这条内容/这门课上问答。
            throw notConfigured("会话上下文绑定（contextTargetType=" + body.contextTargetType() + "）");
        }
        throw notConfigured("AI 会话创建");
    }

    /**
     * AI 用量与额度（契约 {@code listAiUsage}）。
     *
     * <p>{@code limit} 的钳制写在交付层是因为这条路径今天到不了领域：契约把 {@code Limit} 定义为
     * 1~100，越界是客户端缺陷（400），不能和"能力未装配"（503）混成同一个答案。接线之后这个判断
     * 应随分页一起下沉到用例层，与内容侧 {@code clampPageSize} 同口径。
     */
    @GetMapping("/usage")
    public AiUsagePageView listUsage(@RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(required = false) String conversationId,
                                      HttpServletRequest request) {
        refuseUnauthenticated(request);
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1~" + MAX_PAGE_SIZE + " 之间");
        }
        if (cursor != null && !cursor.isBlank() && !cursor.matches("^[A-Za-z0-9_.\\-]{1,512}$")) {
            throw ErrorCode.VALIDATION_FAILED.of("cursor 不是合法的不透明游标");
        }
        if (conversationId != null && !conversationId.isBlank()) {
            requireId(conversationId);
        }
        throw notConfigured("AI 用量列表");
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
     * 契约 {@code AiUsageRecord} 的<b>有事实支撑</b>子集：{@code id / occurredAt(created_at) /
     * model / inputUnits(prompt_tokens) / outputUnits(completion_tokens) / status}。
     *
     * <p>刻意不声明 {@code conversationId}（契约必填，但表和领域都没有这一列）、{@code messageId}、
     * {@code scene}、{@code traceId}（回补链路靠 {@code business_event_id} 定位，用量行不带追踪号）、
     * 以及单位口径尚未统一的 {@code chargedUnits / refundedUnits}——把它们写进形状里，
     * 就是在邀请接线的人"填个看起来合理的值"。
     */
    public record AiUsageView(String id, Instant occurredAt, String model, Long inputUnits, Long outputUnits,
                              String status) {
    }

    // ------------------------------------------------------------------ 私有

    private static void refuseUnauthenticated(HttpServletRequest request) {
        V2Requests.tenant(request);
    }

    private static V2Exception notConfigured(String capability) {
        return ErrorCode.CAPABILITY_NOT_CONFIGURED.of(capability + "未装配：AiApplicationService 没有对应用例，"
                + "且 ai_conversation / ai_usage_record 缺少 scene / conversation_id 等契约必填事实的列");
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("conversationId 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
