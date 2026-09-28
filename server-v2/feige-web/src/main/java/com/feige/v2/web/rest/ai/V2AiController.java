package com.feige.v2.web.rest.ai;

import java.io.IOException;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.platform.ai.AiApplicationService;
import com.feige.v2.platform.ai.AiConversation;
import com.feige.v2.platform.ai.AiGatewayPort;
import com.feige.v2.platform.ai.AiTurnSession;
import com.feige.v2.platform.ai.AiUsageRecord;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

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
 * SSE 流式路由 {@code POST /ai/conversations/{id}/messages} 也在本类：同步段（授权/扣费/建流）
 * 在控制器线程，取帧轮询在虚拟线程执行器上（见 {@link AiStreamHandle}）。
 */
@RestController
@RequestMapping("/api/v2/ai")
public class V2AiController {

    /** 契约 {@code AiUsageListResponse.items} 的 {@code maxItems} 与 {@code Limit} 参数上限。 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 契约 {@code AiMessageRequest.maxOutputUnits} 的取值上限（领域侧另有 chargePolicy 硬钳）。 */
    private static final int MAX_OUTPUT_UNITS = 20_000;

    /** 契约 {@code AiMessageRequest.content} 的长度上限（与领域侧 MAX_PROMPT_LENGTH 同源）。 */
    private static final int MAX_PROMPT_LENGTH = 8000;

    /** 契约搜索参数 {@code q} 的长度上限：RAG 检索词从提问派生时按它截断。 */
    private static final int SEARCH_KEYWORD_MAX = 64;

    private static final int DEFAULT_RAG_LIMIT = 5;

    /**
     * SSE 流的生命周期上界。轮询超时与 emitter 超时取同一值：超时即断流，
     * 由 completeTurn 的 {@code client_aborted_before_done} 语义自动回补。
     */
    private static final long STREAM_TIMEOUT_MILLIS = 120_000L;

    /** 供应商 poll 是非阻塞增量取帧：空轮询按此节奏退避，直到终止帧或超时。 */
    private static final long POLL_BACKOFF_MILLIS = 50L;

    /**
     * 回合模型标识。契约不在请求里传 model；供应商模型属于部署期决策——Spring 按配置
     * {@code feige.v2.ai.model} 注入（与 HttpAiGatewayAdapter 读同一配置键，双方必然一致），
     * 未配置时保留 {@code feige-default} 占位，仅用于计量与追踪定位。
     */
    private final String modelDefault;

    private final AiApplicationService ai;
    private final WalletApplicationService wallets;
    private final StudentVerificationApplicationService profiles;
    private final Executor streamExecutor;
    private final V2Metrics metrics;

    @org.springframework.beans.factory.annotation.Autowired
    public V2AiController(AiApplicationService ai,
                          WalletApplicationService wallets,
                          StudentVerificationApplicationService profiles,
                          @org.springframework.beans.factory.annotation.Value("${feige.v2.ai.model:feige-default}")
                          String modelDefault,
                          V2Metrics metrics) {
        this(ai, wallets, profiles, modelDefault, Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("v2-ai-stream-", 0).factory()), metrics);
    }

    /** 测试便利构造器：默认模型 + 每任务虚拟线程。 */
    V2AiController(AiApplicationService ai,
                   WalletApplicationService wallets,
                   StudentVerificationApplicationService profiles) {
        this(ai, wallets, profiles, "feige-default", Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("v2-ai-stream-", 0).factory()), V2Metrics.noop());
    }

    V2AiController(AiApplicationService ai,
                   WalletApplicationService wallets,
                   StudentVerificationApplicationService profiles,
                   Executor streamExecutor) {
        this(ai, wallets, profiles, "feige-default", streamExecutor, V2Metrics.noop());
    }

    V2AiController(AiApplicationService ai,
                   WalletApplicationService wallets,
                   StudentVerificationApplicationService profiles,
                   String modelDefault,
                   Executor streamExecutor) {
        this(ai, wallets, profiles, modelDefault, streamExecutor, V2Metrics.noop());
    }

    V2AiController(AiApplicationService ai,
                   WalletApplicationService wallets,
                   StudentVerificationApplicationService profiles,
                   String modelDefault,
                   Executor streamExecutor,
                   V2Metrics metrics) {
        this.ai = ai;
        this.wallets = wallets;
        this.profiles = profiles;
        this.modelDefault = modelDefault == null || modelDefault.isBlank() ? "feige-default" : modelDefault.trim();
        this.streamExecutor = streamExecutor;
        this.metrics = metrics == null ? V2Metrics.noop() : metrics;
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
            metrics.cursorDecodeFailure();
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

    private Cursor decodeCursor(String cursor) {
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
            metrics.cursorDecodeFailure();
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

    // ---------------------------------------------------------- SSE 流式回合（契约 streamAiMessage）

    /** 契约 {@code AiMessageRequest}。 */
    public record AiMessageRequest(@NotNull PublicId clientMessageId,
                                   @NotNull @Size(min = 1, max = 8000) String content,
                                   Boolean ragEnabled,
                                   Integer maxOutputUnits) {
    }

    /**
     * 发送消息并以 SSE 流式返回（契约 {@code POST /api/v2/ai/conversations/{id}/messages}）。
     *
     * <p>三个不可退让的口径：
     * <ol>
     *   <li><b>业务错误赶在异步开始前</b>：鉴权、幂等键、会话归属、额度扣减（{@code startTurn}）
     *       都在本方法调用栈内同步完成——契约声明的 400/401/403/404/409 必须以真实状态码到达；
     *       流一旦开始就只剩 SSE 帧，绝不能把 404 藏进 {@code ai.error}。</li>
     *   <li><b>断线重连靠 Idempotency-Key</b>：同键重放由 {@code startTurn} 命中既有计量事实，
     *       本端点只回 {@code ai.done}（含原 messageId），不再取流、不再扣费。</li>
     *   <li><b>收口恰好一次</b>：{@code completeTurn} 由 {@link AiStreamHandle#settled} 守卫——
     *       无论成功、断流还是客户端提前断开，额度找差/回补恰好执行一次。</li>
     * </ol>
     *
     * <p>错误出口的两个结构决定：
     * <ul>
     *   <li>刻意<b>不声明 {@code produces = text/event-stream}</b>——声明后异常解析阶段的响应
     *       媒体类型被钉死，event-stream 之外的 JSON 错误信封协商不出来；成功路径的 content-type
     *       由 {@link SseEmitter} 自身强制为 text/event-stream，不依赖 produces。</li>
     *   <li>同步段的 {@code V2Exception} 在本方法内直接写 {@link ApiErrorEnvelope}（与
     *       {@code V2AuthenticationFilter} 同一先例：advice 够不到的交付面自己写同形信封）。
     *       流式客户端的 Accept 钉在 text/event-stream 上，交给 advice 做协商只会把契约的
     *       400/401/403/404/409 折腾成 5xx。信封各字段都是线格式原子值，无需值类型模块。</li>
     * </ul>
     *
     * <p>因此<b>请求体校验也刻意不用 {@code @Valid}</b>：注解校验失败走
     * {@code MethodArgumentNotValidException} → advice，同样过不了 event-stream 的协商。
     * 校验在 try 块内手动完成，与鉴权/幂等键走同一个错误出口。
     */
    @PostMapping(value = "/conversations/{id}/messages")
    public SseEmitter streamMessage(@PathVariable String id,
                                    @RequestBody AiMessageRequest body,
                                    HttpServletRequest request,
                                    jakarta.servlet.http.HttpServletResponse response) {
        ActiveTenant tenant;
        IdempotencyKey turnKey;
        AiStreamHandle handle;
        try {
            tenant = V2Requests.tenant(request);
            turnKey = V2Requests.idempotencyKey(request);
            if (turnKey == null) {
                throw ErrorCode.VALIDATION_FAILED.of("Idempotency-Key 必填：断线重连靠它复用首次生成结果，避免重复计费");
            }
            if (body.clientMessageId() == null) {
                throw ErrorCode.VALIDATION_FAILED.of("clientMessageId 必填");
            }
            if (body.content() == null || body.content().isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("content 不能为空");
            }
            if (body.content().length() > MAX_PROMPT_LENGTH) {
                throw ErrorCode.VALIDATION_FAILED.of("content 超过 " + MAX_PROMPT_LENGTH + " 字符");
            }
            if (body.maxOutputUnits() != null
                    && (body.maxOutputUnits() < 1 || body.maxOutputUnits() > MAX_OUTPUT_UNITS)) {
                throw ErrorCode.VALIDATION_FAILED.of("maxOutputUnits 必须在 1~" + MAX_OUTPUT_UNITS + " 之间");
            }
            handle = open(tenant, turnKey, requireId(id), body, TraceIdFilter.of(request));
        } catch (V2Exception ex) {
            // 流一旦开始就只剩 SSE 帧；这里的失败都发生在流开始前，必须按契约状态码 + JSON 信封到达
            writeErrorEnvelope(response, request, ex.errorCode(), ex.detail());
            return null;
        } catch (org.springframework.http.converter.HttpMessageNotReadableException ex) {
            // 缺请求体/非法 JSON：advice 对这条同样过不了 event-stream 协商，按 400 信封直写
            writeErrorEnvelope(response, request, ErrorCode.VALIDATION_FAILED, "请求体格式非法");
            return null;
        }
        handle.emitter().onCompletion(handle::onClientGone);
        handle.emitter().onTimeout(handle::onClientGone);
        handle.emitter().onError(ex -> handle.onClientGone());
        try {
            streamExecutor.execute(handle::pump);
        } catch (RejectedExecutionException ex) {
            // 执行器不可用：同步跑完收口流程。宁可本次请求慢，也不能丢掉"恰好一次收口"。
            handle.pump();
        }
        return handle.emitter();
    }

    /** 信封写出集中在 {@code ErrorEnvelopeWriter}（advice 够不到的出口共用），不在此拼 JSON。 */
    private static void writeErrorEnvelope(jakarta.servlet.http.HttpServletResponse response,
                                           HttpServletRequest request, ErrorCode code, String detail) {
        com.feige.v2.web.error.ErrorEnvelopeWriter.write(response, code, detail,
                TraceIdFilter.of(request));
    }

    /**
     * 发消息入口的角色口径：<b>任意已登录角色</b>（管理端 AI 工作台同用本路由）。
     *
     * <p>学生能力不受影响；非学生角色发消息时，{@link #viewerAccess} 派生的读者快照在
     * 未通过学生认证（或认证不在本校）时 {@code verified()==false}——RAG 检索的
     * {@code PolicyFilter} 会把可读学校集收成空集（只命中无学校范围的公开文档），
     * 引用随之自然为空：纯对话照常可用，检索/引用能力静默降级为"无引用"，
     * 不抛 NPE 也不 500。角色门删于 V36：原来 {@code requireStudent} 把管理员全部挡在门外，
     * 与管理端工作台直接矛盾。
     */
    AiStreamHandle open(ActiveTenant tenant, IdempotencyKey turnKey, PublicId conversationId,
                        AiMessageRequest body, String traceId) {
        boolean ragEnabled = body.ragEnabled() == null || body.ragEnabled();
        AiApplicationService.AiTurnCommand command = new AiApplicationService.AiTurnCommand(
                conversationId, turnKey.value(), body.content(), modelDefault,
                body.maxOutputUnits() == null ? 0 : body.maxOutputUnits(),
                ragEnabled,
                ragEnabled ? keywordOf(body.content()) : null,
                DEFAULT_RAG_LIMIT,
                wallets.walletOf(tenant.tenantId(), tenant.actorId()).accountId(),
                traceId);
        AiTurnSession session = ai.startTurn(tenant, viewerAccess(tenant), command);
        return new AiStreamHandle(session, traceId);
    }

    /** 一个进行中的流式回合交付：生命周期状态与收口守卫都在句柄里，测试可同步驱动。 */
    public final class AiStreamHandle {

        private final SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MILLIS);
        private final AiTurnSession session;
        private final String traceId;
        private final AtomicBoolean settled = new AtomicBoolean();

        private AiStreamHandle(AiTurnSession session, String traceId) {
            this.session = session;
            this.traceId = traceId;
        }

        public SseEmitter emitter() {
            return emitter;
        }

        /** 流式主循环：取帧→发 {@code ai.chunk}→终止后恰好一次收口。 */
        public void pump() {
            if (session == null) {
                return;
            }
            boolean terminalError = false;
            try {
                if (settled.get()) {
                    // 断开回调先于本任务执行：收口已完成，只剩关闭供应商连接（finally）
                    return;
                }
                if (!session.replayed()) {
                    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(STREAM_TIMEOUT_MILLIS);
                    List<AiGatewayPort.StreamChunk> chunks;
                    do {
                        chunks = ai.streamTurn(session, 8);
                        for (AiGatewayPort.StreamChunk chunk : chunks) {
                            if (AiGatewayPort.StreamChunk.EVENT_DELTA.equals(chunk.event())) {
                                send("ai.chunk", chunkFrame(chunk.data()));
                            } else if (chunk.failed()) {
                                terminalError = true;
                                send("ai.error", errorFrame(ErrorCode.MAINTENANCE_MODE,
                                        "生成失败，本次额度已退回"));
                            }
                        }
                        if (terminalError) {
                            break;
                        }
                        if (chunks.isEmpty() && !session.settled()) {
                            if (System.nanoTime() >= deadline) {
                                break;
                            }
                            Thread.sleep(POLL_BACKOFF_MILLIS);
                        }
                    } while (!settled.get() && !session.settled());
                }
                settle(terminalError);
                emitter.complete();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                settle(terminalError);
                completeQuietly();
            } catch (IOException | RuntimeException ex) {
                // 连接已不可写：转收口路径，让额度回补发生；不再向死连接写任何帧
                onClientGone();
                completeQuietly();
            } finally {
                closeTurnQuietly();
            }
        }

        /** 客户端断开/超时/流关闭后的收口：{@code completeTurn} 的断流回补恰好发生一次。 */
        public void onClientGone() {
            if (!settled.compareAndSet(false, true)) {
                return;
            }
            try {
                ai.completeTurn(session);
            } catch (RuntimeException ignored) {
                // 断开路径上收口再失败，事实已由应用层状态机保全；连接已死，无帧可发
            }
        }

        /** 恰好一次收口：已退款重放发错误帧，成功或已完成重放才发 done。 */
        private void settle(boolean terminalError) {
            if (!settled.compareAndSet(false, true)) {
                return;
            }
            try {
                AiApplicationService.AiTurnOutcome outcome = ai.completeTurn(session);
                if (!terminalError) {
                    if (outcome.status() == AiApplicationService.AiTurnOutcome.Status.REFUNDED) {
                        send("ai.error", errorFrame(ErrorCode.MAINTENANCE_MODE, "回合未成功，本次额度已退回"));
                    } else {
                        send("ai.done", doneFrame(outcome));
                    }
                }
            } catch (IOException connectionDead) {
                // 连接已死：计量收口已完成/已保全，没有帧可发
            } catch (RuntimeException ex) {
                // 计量收口失败必须对流上可见（silently 断流会让客户端把半截答案当完整答案）
                try {
                    send("ai.error", errorFrame(ErrorCode.INTERNAL_ERROR, "回合收口失败"));
                } catch (IOException ignored) {
                    // 连接已死，只能放弃
                }
            }
        }

        private void closeTurnQuietly() {
            try {
                if (session.turn() != null) {
                    session.turn().close();
                }
            } catch (RuntimeException ignored) {
                // 关闭失败不影响已完成的计量与回补
            }
        }

        private void completeQuietly() {
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // complete 对已终止的连接可能再抛：放弃即可
            }
        }

        private void send(String name, Map<String, Object> payload) throws IOException {
            emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event()
                    .id(String.valueOf(payload.get("eventId")))
                    .name(name)
                    .data(payload, MediaType.APPLICATION_JSON));
        }

        private Map<String, Object> chunkFrame(String text) {
            Map<String, Object> frame = baseFrame("ai.chunk");
            frame.put("text", text == null ? "" : text);
            return frame;
        }

        private Map<String, Object> doneFrame(AiApplicationService.AiTurnOutcome outcome) {
            Map<String, Object> frame = baseFrame("ai.done");
            if (outcome.usage() != null && outcome.usage().messageId() != null) {
                frame.put("messageId", outcome.usage().messageId().value());
            }
            frame.put("finishReason", "STOP");
            frame.put("citedContentIds", outcome.citations().stream()
                    .map(citation -> citation.contentId().value()).toList());
            return frame;
        }

        private Map<String, Object> errorFrame(ErrorCode code, String message) {
            Map<String, Object> frame = baseFrame("ai.error");
            frame.put("finishReason", "ERROR");
            frame.put("error", ApiErrorEnvelope.of(code, message, traceId));
            return frame;
        }

        private Map<String, Object> baseFrame(String type) {
            Map<String, Object> frame = new LinkedHashMap<>();
            frame.put("type", type);
            frame.put("eventId", PublicId.random().value());
            return frame;
        }
    }

    /** 读取派生快照 → {@link ViewerAccess}：RAG 检索与引用授权都用它判定。 */
    private ViewerAccess viewerAccess(ActiveTenant tenant) {
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(tenant.actorId(), tenant.tenantId());
        return new ViewerAccess(tenant.actorId(), tenant.role(), tenant.tenantId(), snapshot.status(),
                snapshot.verificationSchoolId(), snapshot.policyVersion(), tenant.viewScope());
    }

    /** RAG 检索词从提问派生，按契约搜索参数的长度上限截断。 */
    private static String keywordOf(String content) {
        String trimmed = content == null ? "" : content.strip();
        return trimmed.length() <= SEARCH_KEYWORD_MAX ? trimmed : trimmed.substring(0, SEARCH_KEYWORD_MAX);
    }
}
