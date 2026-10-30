package com.feige.v2.platform.ai;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.AiRecordStore;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DomainEventPublisher;
import com.feige.v2.platform.port.PolicyFilter;
import com.feige.v2.platform.port.SettlementGateway;
import com.feige.v2.platform.search.SearchApplicationService;
import com.feige.v2.platform.search.SearchHit;

/**
 * AI 应用服务：流式回合、RAG 引用授权、token 计量与失败自动回补。
 *
 * <p>三条不可让步的规则（附录B Task 10）：
 * <ol>
 *   <li><b>RAG 只能引用当前读者可读的内容</b>：候选来自
 *       {@link SearchApplicationService#searchNarrowed} —— 检索侧已下推 {@link PolicyFilter}，
 *       出口又按 {@link ContentAccessGateway} 精判；被脱敏（{@link SearchHit#masked()}）的条目
 *       连模型上下文都不进入。引用落库带 {@code policy_version}。</li>
 *   <li><b>扣费只走 {@link SettlementCommand}</b>：AI_TOKEN_PURCHASE 扣、AI_TOKEN_REFUND 回补，
 *       平台侧不碰余额。</li>
 *   <li><b>失败必须自动回补且不重复</b>：稳定幂等键（扣费 / {@code :REFUND} / {@code :OVERAGE}）
 *       加上 {@code ai_usage_record.state} 的 CAS 迁移，使"重放两次失败"只回补一次；
 *       没有终止帧的断流一律按失败处理。</li>
 * </ol>
 *
 * <p>学校上下文开关（{@code ai_conversation.school_context}）只用于**收窄**检索范围，
 * 由 {@link PolicyFilter#narrowedToUnscopedOnly()} 表达并经 {@code noWiderThan} 断言。
 */
public final class AiApplicationService {

    private static final String AGGREGATE_TYPE = "ai_usage";
    private static final int MAX_PROMPT_LENGTH = 8000;
    private static final int MAX_PAGE_SIZE = 100;

    /** 契约 {@code AiConversationCreateRequest.scene} 的取值域（交付层枚举与这里同源）。 */
    private static final java.util.Set<String> SCENES =
            java.util.Set.of("SUMMARY", "RAG_QA", "SEARCH_EXPAND", "MODERATION_ASSIST");
    private static final int MAX_TITLE_LENGTH = 80;

    private final AiRecordStore store;
    private final AiGatewayPort gateway;
    private final SettlementGateway settlement;
    private final SearchApplicationService search;
    private final ContentAccessGateway access;
    private final DomainEventPublisher events;
    private final TimeProvider time;
    private final AiChargePolicy chargePolicy;
    private com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public AiApplicationService(AiRecordStore store,
                                AiGatewayPort gateway,
                                SettlementGateway settlement,
                                SearchApplicationService search,
                                ContentAccessGateway access,
                                DomainEventPublisher events,
                                TimeProvider time,
                                AiChargePolicy chargePolicy) {
        this.store = Objects.requireNonNull(store, "store");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.settlement = Objects.requireNonNull(settlement, "settlement");
        this.search = Objects.requireNonNull(search, "search");
        this.access = Objects.requireNonNull(access, "access");
        this.events = Objects.requireNonNull(events, "events");
        this.time = Objects.requireNonNull(time, "time");
        this.chargePolicy = Objects.requireNonNull(chargePolicy, "chargePolicy");
    }

    /** 打开回合：授权 → RAG → 扣费 → 建立流。 */
    public AiTurnSession startTurn(ActiveTenant tenant, ViewerAccess viewer, AiTurnCommand command) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(viewer, "viewer");
        validate(command);

        AiConversation conversation = store.conversation(command.conversationId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("AI 会话不存在: " + command.conversationId));
        tenant.requireSameTenant(conversation.tenantId());
        if (!conversation.usable()) {
            throw ErrorCode.CONFLICT.of("会话已 " + conversation.state() + "，不能发起新回合");
        }
        if (!conversation.accountId().equals(tenant.actorId())) {
            throw ErrorCode.ACCESS_DENIED.of("会话不属于当前操作者");
        }

        String chargeKey = chargeBusinessEventId(tenant.actorId(), command.turnKey);
        String fingerprint = requestFingerprint(command);
        AiUsageRecord existing = store.usageByBusinessEventId(chargeKey).orElse(null);
        if (existing != null) {
            requireSameClaim(existing, conversation, command, fingerprint);
            if (existing.chargeRejected()) {
                throw ErrorCode.AI_TOKEN_INSUFFICIENT.of("AI 额度不足或账户异常");
            }
            if (existing.charged() && existing.messageId() == null) {
                existing = recoverAssistantMessageLink(existing, conversation.tenantId(), conversation.id());
                if (existing.messageId() == null) {
                    throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("AI 回合尚未完成，请用同一幂等键重试");
                }
            }
            if (!existing.pendingCharge()) {
                if (existing.charged()) {
                    // Re-run only the read-only, policy-filtered lookup so an
                    // interrupted citation write can be repaired on replay.
                    RagResult replayRag = retrieveContext(viewer, conversation, command);
                    return AiTurnSession.replayed(existing, conversation.id(), viewer,
                            conversation.tenantId(), replayRag.readableHits());
                }
                return AiTurnSession.replayed(existing, conversation.id(), viewer, conversation.tenantId());
            }
        }

        RagResult rag = retrieveContext(viewer, conversation, command);
        if (existing == null) {
            AiUsageRecord claim = AiUsageRecord.pendingCharge(PublicId.random(), conversation.tenantId(),
                    tenant.actorId(), gateway.provider(), command.model, chargePolicy.estimate(),
                    conversation.id(), chargeKey, time.now(), command.walletAccountId, fingerprint);
            try {
                if (store.insertUsage(claim)) {
                    existing = claim;
                }
            } catch (V2Exception ex) {
                if (ex.errorCode() != ErrorCode.CONFLICT) {
                    throw ex;
                }
                // The unique business-event key, not the initial read, arbitrates concurrent requests.
            }
            if (existing == null) {
                existing = store.usageByBusinessEventId(chargeKey)
                        .orElseThrow(() -> ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("AI 回合认领冲突，请重试"));
                requireSameClaim(existing, conversation, command, fingerprint);
                if (!existing.pendingCharge()) {
                    throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("AI 回合认领已被另一请求处理，请重试");
                }
            }
        }
        PublicId usageId = existing.id();
        Money estimate = existing.chargedAmount();
        SettlementGateway.SettlementReceipt receipt = settle(new SettlementCommand(chargeKey,
                SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE, usageId, AGGREGATE_TYPE,
                conversation.tenantId(), command.walletAccountId(), null, estimate, time.now(), command.traceId()));
        requireChargeReceipt(receipt, chargeKey, usageId, estimate);
        if (receipt.status() == SettlementGateway.Status.REJECTED) {
            if (!store.updateUsage(existing.markedChargeRejected(), existing.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("AI 扣费拒绝状态更新冲突");
            }
            throw ErrorCode.AI_TOKEN_INSUFFICIENT.of("AI 额度不足或账户异常");
        }
        if (receipt.status() == SettlementGateway.Status.DUPLICATE) {
            receipt = settlement.findByBusinessEventId(chargeKey)
                    .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("AI 重复扣费缺少可核验账本事实: " + chargeKey));
            requireChargeReceipt(receipt, chargeKey, usageId, estimate);
        }
        if (receipt.status() != SettlementGateway.Status.APPLIED) {
            throw ErrorCode.INTERNAL_ERROR.of("AI 扣费回执未确认: " + chargeKey);
        }
        AiUsageRecord charged = existing.markedCharged();
        if (!store.updateUsage(charged, existing.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("AI 回合扣费确认并发冲突，请用同一幂等键重试");
        }
        metrics.aiUsageCharged("CHARGED");

        AiGatewayPort.Turn turn;
        try {
            if (!gateway.available()) {
                throw new AiGatewayPort.ProviderUnavailableException("AI 供应商不可用", true);
            }
            turn = gateway.open(new AiGatewayPort.TurnRequest(chargeKey, command.model, command.prompt,
                    rag.contexts(), Math.min(command.maxTokens, chargePolicy.maxTokensPerTurn())));
        } catch (AiGatewayPort.ProviderUnavailableException ex) {
            // 连接都没建立成功：全额自动回补后再报错，绝不留"扣了钱没服务"
            refund(usageId, command.walletAccountId(), "provider_unavailable: " + ex.getMessage());
            throw ErrorCode.MAINTENANCE_MODE.of("AI 服务暂不可用，本次额度已退回", ex);
        }
        return new AiTurnSession(store.usage(usageId).orElseThrow(), turn, rag.readableHits(),
                conversation.id(), command.walletAccountId(), viewer, conversation.tenantId(), time.now());
    }

    /**
     * 取下一段 SSE 帧。
     *
     * <p>供应商抛异常、给出 error 帧、或"已结束但没有终止帧"都会**立即**触发回补，
     * 并返回一个 error 帧让失败在流上可见，而不是静默吞掉。
     */
    public List<AiGatewayPort.StreamChunk> streamTurn(AiTurnSession session, int maxChunks) {
        Objects.requireNonNull(session, "session");
        if (session.settled() || session.replayed()) {
            return List.of();
        }
        heartbeat(session);
        session.markStreaming();
        List<AiGatewayPort.StreamChunk> delivered = new ArrayList<>();
        try {
            for (AiGatewayPort.StreamChunk chunk : session.turn().poll(Math.max(1, maxChunks))) {
                if (AiGatewayPort.StreamChunk.EVENT_DELTA.equals(chunk.event())) {
                    session.append(chunk.data());
                    session.counted();
                    delivered.add(chunk);
                } else if (chunk.failed()) {
                    failTurn(session, chunk.data());
                    delivered.add(chunk);
                    return delivered;
                } else if (AiGatewayPort.StreamChunk.EVENT_DONE.equals(chunk.event())) {
                    session.markDone();
                    delivered.add(chunk);
                    return delivered;
                }
            }
        } catch (RuntimeException ex) {
            failTurn(session, "stream_broken: " + ex.getClass().getSimpleName());
            delivered.add(AiGatewayPort.StreamChunk.error("流中断，本次额度已退回"));
            return delivered;
        }
        if (session.turn().finished()) {
            // 供应商说结束了却没给终止帧：等同断流，必须回补
            failTurn(session, "missing_terminal_frame");
            delivered.add(AiGatewayPort.StreamChunk.error("响应不完整，本次额度已退回"));
        }
        return delivered;
    }

    /** 收口回合：成功则按实际用量找差，失败则全额回补。 */
    public AiTurnOutcome completeTurn(AiTurnSession session) {
        Objects.requireNonNull(session, "session");
        AiUsageRecord current = store.usage(session.usage().id())
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("AI 计量事实丢失: " + session.usage().id()));
        if (session.failed()) {
            return new AiTurnOutcome(current, session.accumulatedText(), List.of(), AiTurnOutcome.Status.REFUNDED);
        }
        if (session.replayed()) {
            // 幂等重放：既有事实是什么状态就返回什么，绝不重复扣费或回补。
            if (current.refunded()) {
                return new AiTurnOutcome(current, "", List.of(), AiTurnOutcome.Status.REFUNDED);
            }
            return replayedOutcome(current, session);
        }
        if (current.refunded()) {
            return new AiTurnOutcome(current, session.accumulatedText(), List.of(), AiTurnOutcome.Status.REPLAYED);
        }
        if (!session.doneSeen()) {
            // 客户端提前断开也必须回补：没有 done 帧就是没交付
            AiUsageRecord refunded = refund(current.id(), session.walletAccountId(), "client_aborted_before_done");
            return new AiTurnOutcome(refunded, session.accumulatedText(), List.of(), AiTurnOutcome.Status.REFUNDED);
        }

        AiGatewayPort.Usage usage = session.turn() == null
                ? AiGatewayPort.Usage.zero() : session.turn().usage();
        AiUsageRecord withTokens = current.withTokens(usage.promptTokens(), usage.completionTokens());
        if (!store.updateUsage(withTokens, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("AI 计量事实并发变更: " + current.id());
        }
        AiUsageRecord reconciled = reconcile(withTokens, usage, session.walletAccountId());
        if (reconciled.refunded()) {
            return new AiTurnOutcome(reconciled, session.accumulatedText(), List.of(),
                    AiTurnOutcome.Status.REFUNDED);
        }

        PublicId assistantMessageId = reconciled.messageId();
        if (assistantMessageId == null) {
            Optional<AiMessage> durable = store.messageByUsageRecordId(reconciled.id());
            if (durable.isPresent()) {
                validateAssistantMessage(durable.get(), reconciled.tenantId(), session.conversationId(),
                        reconciled.id());
                assistantMessageId = durable.get().id();
            } else {
                assistantMessageId = PublicId.random();
                AiMessage candidate = new AiMessage(assistantMessageId, reconciled.tenantId(),
                        session.conversationId(), AiMessage.ROLE_ASSISTANT, session.accumulatedText(),
                        reconciled.id(), time.now());
                try {
                    store.appendMessage(candidate);
                } catch (V2Exception ex) {
                    if (ex.errorCode() != ErrorCode.CONFLICT) {
                        throw ex;
                    }
                    // A unique usage-record conflict means another completion won the insert race.
                    // Re-read and validate that row; unrelated conflicts must still fail closed.
                    AiMessage raced = store.messageByUsageRecordId(reconciled.id())
                            .orElseThrow(() -> ex);
                    validateAssistantMessage(raced, reconciled.tenantId(), session.conversationId(),
                            reconciled.id());
                    assistantMessageId = raced.id();
                }
            }
        }
        // V24: assistant 消息落库后回填 message_id（契约 AiUsageRecord.messageId）
        AiUsageRecord withMessage = reconciled;
        if (reconciled.messageId() == null) {
            withMessage = reconciled.withMessage(assistantMessageId);
            if (!store.updateUsage(withMessage, reconciled.version())) {
                AiUsageRecord raced = recoverAssistantMessageLink(reconciled, session.tenantId(),
                        session.conversationId());
                if (raced.messageId() == null) {
                    throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(
                            "AI usage message link changed concurrently: " + reconciled.id());
                }
                withMessage = raced;
                assistantMessageId = raced.messageId();
            }
        }
        List<AiCitation> saved = saveCitations(session, assistantMessageId);
        AiUsageRecord finalRecord = store.usage(withMessage.id()).orElse(withMessage);
        publishCharged(finalRecord, usage, saved.size());
        return new AiTurnOutcome(finalRecord, session.accumulatedText(), saved, AiTurnOutcome.Status.SUCCEEDED);
    }

    private void publishCharged(AiUsageRecord record, AiGatewayPort.Usage usage, int citationCount) {
        events.publish(DomainEventEnvelope.of(EventKind.AI_USAGE_CHARGED,
                stableEventId(EventKind.AI_USAGE_CHARGED, record.id()),
                record.id().value(), record.tenantId(), time.now(), null,
                new AiUsageFact(record.id().value(), record.businessEventId(), usage.promptTokens(),
                        usage.completionTokens(), record.chargedMinor(), record.currency(), citationCount)));
    }

    private AiTurnOutcome replayedOutcome(AiUsageRecord current, AiTurnSession session) {
        AiMessage message = store.messageByUsageRecordId(current.id())
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of(
                        "AI usage 已完成但 assistant 消息丢失: " + current.id()));
        validateAssistantMessage(message, current.tenantId(), session.conversationId(), current.id());
        if (!session.ragHits().isEmpty()) {
            saveCitations(session, message.id());
        }
        List<AiCitation> citations = store.citationsOf(List.of(message.id()));
        publishCharged(current, new AiGatewayPort.Usage(current.promptTokens(), current.completionTokens()),
                citations.size());
        return new AiTurnOutcome(current, message.content(), citations, AiTurnOutcome.Status.REPLAYED);
    }

    private AiUsageRecord recoverAssistantMessageLink(AiUsageRecord usage, long tenantId,
                                                       PublicId conversationId) {
        Optional<AiMessage> message = store.messageByUsageRecordId(usage.id());
        if (message.isEmpty()) {
            return usage;
        }
        validateAssistantMessage(message.get(), tenantId, conversationId, usage.id());
        AiUsageRecord linked = usage.withMessage(message.get().id());
        if (store.updateUsage(linked, usage.version())) {
            return linked;
        }
        return store.usage(usage.id()).orElse(usage);
    }

    private static void validateAssistantMessage(AiMessage message, long tenantId,
                                                  PublicId conversationId, PublicId usageId) {
        if (message.tenantId() != tenantId
                || !conversationId.equals(message.conversationId())
                || !AiMessage.ROLE_ASSISTANT.equals(message.role())
                || !usageId.equals(message.usageRecordId())) {
            throw ErrorCode.INTERNAL_ERROR.of("AI assistant 消息归属不一致: " + message.id());
        }
    }

    private static String stableEventId(EventKind kind, PublicId usageId) {
        return UUID.nameUUIDFromBytes(("feige:v2:ai:" + kind.name() + ":" + usageId.value())
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** 显式失败：幂等回补；重复调用只回补一次。 */
    public AiUsageRecord failTurn(AiTurnSession session, String reason) {
        Objects.requireNonNull(session, "session");
        if (session.failed()) {
            return session.usage();
        }
        session.markFailed(reason);
        return refund(session.usage().id(), session.walletAccountId(), reason);
    }

    /** 一次跑完（非流式调用与测试用）。 */
    public AiTurnOutcome runTurn(ActiveTenant tenant, ViewerAccess viewer, AiTurnCommand command) {
        AiTurnSession session = startTurn(tenant, viewer, command);
        if (!session.replayed()) {
            List<AiGatewayPort.StreamChunk> chunks;
            do {
                chunks = streamTurn(session, 8);
            } while (!session.settled() && !chunks.isEmpty());
            closeQuietly(session);
        }
        return completeTurn(session);
    }

    /**
     * Reclaims AI usage facts left behind by a crashed request or a lost settlement response.
     * Every candidate is first claimed with the usage version CAS. The settlement ledger is the
     * source of truth for an uncertain purchase; without an applied ledger fact no refund is made.
     */
    public RecoveryResult recoverStale(Instant now, Duration staleAfter, int limit) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(staleAfter, "staleAfter");
        if (staleAfter.isNegative() || staleAfter.isZero() || limit <= 0) {
            return new RecoveryResult(0, 0, 0, 0, 0);
        }
        List<AiUsageRecord> candidates = store.staleUsages(now.minus(staleAfter), Math.min(limit, 1_000));
        int scanned = 0;
        int claimed = 0;
        int refunded = 0;
        int rejected = 0;
        int pendingLedgerUnknown = 0;
        for (AiUsageRecord candidate : candidates) {
            scanned++;
            AiUsageRecord current = store.usage(candidate.id()).orElse(null);
            if (current == null || current.messageId() != null
                    || !(current.pendingCharge() || current.charged() || current.refundPending())
                    || !current.lastActivityAt().isBefore(now.minus(staleAfter))) {
                continue;
            }
            AiUsageRecord claim = current.withActivityAt(now);
            if (!store.updateUsage(claim, current.version())) {
                continue;
            }
            claimed++;
            current = store.usage(claim.id()).orElse(claim);

            if (current.pendingCharge()) {
                var receipt = settlement.findByBusinessEventId(current.businessEventId());
                if (receipt.isEmpty()) {
                    pendingLedgerUnknown++;
                    continue;
                }
                SettlementGateway.SettlementReceipt fact = receipt.get();
                if (fact.status() == SettlementGateway.Status.REJECTED) {
                    AiUsageRecord rejectedRecord = current.markedChargeRejected();
                    if (store.updateUsage(rejectedRecord, current.version())) {
                        rejected++;
                    }
                    continue;
                }
                if (fact.status() != SettlementGateway.Status.APPLIED) {
                    pendingLedgerUnknown++;
                    continue;
                }
                requireChargeReceipt(fact, current.businessEventId(), current.id(), current.chargedAmount());
                AiUsageRecord charged = current.markedCharged();
                if (!store.updateUsage(charged, current.version())) {
                    continue;
                }
                metrics.aiUsageCharged("CHARGED");
                current = charged;
            }

            if ((current.charged() || current.refundPending()) && current.messageId() == null) {
                AiUsageRecord result = refund(current.id(), current.walletAccountId(), "stale_ai_turn_recovery");
                if (result.refunded()) {
                    refunded++;
                }
            }
        }
        return new RecoveryResult(scanned, claimed, refunded, rejected, pendingLedgerUnknown);
    }

    public record RecoveryResult(int scanned, int claimed, int refunded, int rejected,
                                 int pendingLedgerUnknown) {
    }

    /**
     * 引用读取（前端展示）：只返回该读者**当前**仍可读的引用。
     *
     * <p>引用落库后不回改（{@code policy_version} 记录当时的判定），但重新展示必须重新判定，
     * 否则"策略收紧后旧链接仍能看到原文摘要"。
     */
    public List<AiCitation> visibleCitationsTo(ViewerAccess viewer, PublicId messageId) {
        Objects.requireNonNull(viewer, "viewer");
        List<AiCitation> citations = store.citationsOf(List.of(messageId));
        if (citations.isEmpty()) {
            return List.of();
        }
        List<PublicId> contentIds = citations.stream().map(AiCitation::contentId).toList();
        Map<PublicId, AccessDecision> decisions = access.decideBatch(viewer, contentIds);
        List<AiCitation> visible = new ArrayList<>(citations.size());
        for (AiCitation citation : citations) {
            AccessDecision decision = decisions.get(citation.contentId());
            if (decision == null || !decision.allowed()) {
                continue;
            }
            visible.add(decision.maskAuthor()
                    ? new AiCitation(citation.id(), citation.tenantId(), citation.messageId(),
                            citation.contentId(), citation.policyVersion(), AccessDecision.MASKED_EXCERPT,
                            citation.createdAt())
                    : citation);
        }
        return List.copyOf(visible);
    }

    // ------------------------------------------------------------------ 内部

    private void heartbeat(AiTurnSession session) {
        AiUsageRecord current = store.usage(session.usage().id()).orElse(null);
        if (current == null || !current.charged() || current.messageId() != null) {
            return;
        }
        Instant now = time.now();
        if (!now.isAfter(current.lastActivityAt())) {
            return;
        }
        AiUsageRecord heartbeat = current.withActivityAt(now);
        if (!store.updateUsage(heartbeat, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("AI 回合租约已被恢复任务认领: " + current.id());
        }
    }

    private void closeQuietly(AiTurnSession session) {
        try {
            if (session.turn() != null) {
                session.turn().close();
            }
        } catch (RuntimeException ignored) {
            // 关闭失败不影响已完成的计量与回补
        }
    }

    private RagResult retrieveContext(ViewerAccess viewer, AiConversation conversation, AiTurnCommand command) {
        if (!command.ragEnabled || command.ragKeyword == null || command.ragKeyword.isBlank()) {
            return new RagResult(List.of(), List.of());
        }
        PolicyFilter granted = access.policyFilterFor(viewer);
        PolicyFilter effective = conversation.schoolContext() ? granted : granted.narrowedToUnscopedOnly();
        if (!effective.noWiderThan(granted)) {
            throw ErrorCode.ACCESS_DENIED.of("校内上下文开关未能收窄检索范围");
        }
        SearchHit.Results results = search.searchNarrowed(viewer, command.ragKeyword, effective, command.ragLimit);
        List<AiGatewayPort.RagContext> contexts = new ArrayList<>();
        List<SearchHit> readable = new ArrayList<>();
        for (SearchHit hit : results.hits()) {
            if (hit.masked()) {
                // 被脱敏条目连模型上下文都不进
                continue;
            }
            contexts.add(new AiGatewayPort.RagContext(hit.contentId().value(), hit.snippet()));
            readable.add(hit);
        }
        return new RagResult(contexts, readable);
    }

    private List<AiCitation> saveCitations(AiTurnSession session, PublicId messageId) {
        long policyVersion = access.policyFilterFor(session.viewer()).policyVersion();
        java.util.Set<PublicId> existingContentIds = store.citationsOf(List.of(messageId)).stream()
                .map(AiCitation::contentId)
                .collect(java.util.stream.Collectors.toSet());
        for (SearchHit hit : session.ragHits()) {
            if (!existingContentIds.add(hit.contentId())) {
                continue;
            }
            AiCitation citation = new AiCitation(PublicId.random(), session.tenantId(), messageId,
                    hit.contentId(), policyVersion, hit.snippet(), time.now());
            try {
                store.appendCitation(citation);
            } catch (V2Exception ex) {
                if (ex.errorCode() != ErrorCode.CONFLICT) {
                    throw ex;
                }
                // A retry may race with the original citation insert. The durable
                // (message_id, content_id) uniqueness rule makes this idempotent.
            }
        }
        return store.citationsOf(List.of(messageId));
    }

    /** 实际用量与预估的差额调整：正数补扣、负数退回，两把独立幂等键。 */
    private AiUsageRecord reconcile(AiUsageRecord current, AiGatewayPort.Usage usage, PublicId walletAccountId) {
        long delta = chargePolicy.deltaMinor(current.chargedAmount(), usage.promptTokens(),
                usage.completionTokens());
        if (delta == 0) {
            return current;
        }
        PublicId persistedWallet = current.walletAccountId();
        if (persistedWallet == null) {
            throw ErrorCode.INTERNAL_ERROR.of("AI 找差缺少原始钱包归属，拒绝变更账本: " + current.id());
        }
        if (walletAccountId != null && !persistedWallet.equals(walletAccountId)) {
            throw ErrorCode.CONFLICT.of("AI 找差钱包与原始扣费钱包不一致: " + current.id());
        }
        if (delta < 0) {
            SettlementCommand refundCommand = new SettlementCommand(current.reconciliationBusinessEventId(),
                    SettlementCommand.SettlementKind.AI_TOKEN_REFUND, current.id(), AGGREGATE_TYPE,
                    current.tenantId(), null, persistedWallet, Money.ofMinor(-delta, current.currency()),
                    time.now(), null);
            SettlementGateway.SettlementReceipt refund = verifySettlementReceipt(settle(refundCommand),
                    refundCommand);
            requireAppliedOrDuplicate(refund, refundCommand.businessEventId(), "AI 找差退款");
            AiUsageRecord adjusted = current.withCharged(Money.ofMinor(current.chargedMinor() + delta,
                    current.currency()));
            if (!store.updateUsage(adjusted, current.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("AI usage charge changed concurrently: " + current.id());
            }
            return adjusted;
        }
        SettlementCommand overageCommand = new SettlementCommand(current.overageBusinessEventId(),
                SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE, current.id(), AGGREGATE_TYPE,
                current.tenantId(), persistedWallet, null, Money.ofMinor(delta, current.currency()),
                time.now(), null);
        SettlementGateway.SettlementReceipt overage = verifySettlementReceipt(settle(overageCommand),
                overageCommand);
        if (overage.status() == SettlementGateway.Status.REJECTED) {
            return refund(current.id(), walletAccountId, "overage_insufficient_balance");
        }
        requireAppliedOrDuplicate(overage, overageCommand.businessEventId(), "AI 超额扣费");
        AiUsageRecord adjusted = current.withCharged(Money.ofMinor(current.chargedMinor() + delta,
                current.currency()));
        if (!store.updateUsage(adjusted, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("AI usage charge changed concurrently: " + current.id());
        }
        return adjusted;
    }

    private AiUsageRecord refund(PublicId usageId, PublicId walletAccountId, String reason) {
        AiUsageRecord fresh = store.usage(usageId).orElse(null);
        if (fresh == null) {
            throw ErrorCode.INTERNAL_ERROR.of("AI 计量事实不存在，无法回补: " + usageId);
        }
        if (!fresh.refundable()) {
            return fresh;
        }
        AiUsageRecord pending = fresh.charged() ? fresh.markedRefundPending(reason) : fresh;
        if (fresh.charged() && !store.updateUsage(pending, fresh.version())) {
            // 已被并发处理：重读后按其状态返回，绝不重复回补
            AiUsageRecord raced = store.usage(usageId).orElse(pending);
            return raced.refunded() ? raced : refund(usageId, walletAccountId, reason);
        }
        if (pending.chargedMinor() > 0) {
            PublicId persistedWallet = pending.walletAccountId();
            if (persistedWallet == null) {
                throw ErrorCode.INTERNAL_ERROR.of("AI 回补缺少原始钱包归属，拒绝完成回补: " + usageId);
            }
            SettlementCommand refundCommand = new SettlementCommand(pending.refundBusinessEventId(),
                    SettlementCommand.SettlementKind.AI_TOKEN_REFUND, pending.id(), AGGREGATE_TYPE,
                    pending.tenantId(), null, persistedWallet,
                    Money.ofMinor(pending.chargedMinor(), pending.currency()), time.now(), null);
            SettlementGateway.SettlementReceipt receipt = verifySettlementReceipt(settle(refundCommand),
                    refundCommand);
            requireAppliedOrDuplicate(receipt, refundCommand.businessEventId(), "AI 回补");
        }
        AiUsageRecord refunded = pending.markedRefunded(reason);
        if (!store.updateUsage(refunded, pending.version())) {
            return store.usage(usageId).orElse(refunded);
        }
        metrics.aiUsageCharged("REFUNDED");
        events.publish(DomainEventEnvelope.of(EventKind.AI_USAGE_REFUNDED,
                stableEventId(EventKind.AI_USAGE_REFUNDED, refunded.id()),
                refunded.id().value(), refunded.tenantId(), time.now(), null,
                new AiRefundFact(refunded.id().value(), refunded.refundBusinessEventId(),
                        refunded.chargedMinor(), refunded.currency(), reason)));
        return refunded;
    }

    private SettlementGateway.SettlementReceipt settle(SettlementCommand command) {
        SettlementGateway.SettlementReceipt receipt = settlement.settle(command);
        if (receipt == null) {
            throw ErrorCode.INTERNAL_ERROR.of("结算端口未返回凭据: " + command.businessEventId());
        }
        return receipt;
    }

    /**
     * Validates the immutable identity of a settlement response. A DUPLICATE response is
     * re-read from the ledger so a transport adapter cannot claim idempotent success without
     * a durable canonical fact.
     */
    private SettlementGateway.SettlementReceipt verifySettlementReceipt(
            SettlementGateway.SettlementReceipt receipt, SettlementCommand command) {
        if (receipt == null) {
            throw ErrorCode.INTERNAL_ERROR.of("结算回执为空: " + command.businessEventId());
        }
        SettlementGateway.SettlementReceipt verified = receipt;
        if (receipt.status() == SettlementGateway.Status.DUPLICATE) {
            verified = settlement.findByBusinessEventId(command.businessEventId())
                    .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of(
                            "重复结算缺少账本事实: " + command.businessEventId()));
        }
        if (!command.businessEventId().equals(verified.businessEventId())
                || command.kind() != verified.kind()
                || !command.aggregateId().equals(verified.aggregateId())
                || command.amount().minor() != verified.amountMinor()
                || !command.amount().currency().equals(verified.currency())) {
            throw ErrorCode.INTERNAL_ERROR.of("结算回执与命令事实不一致: " + command.businessEventId());
        }
        return verified;
    }

    private static void requireAppliedOrDuplicate(SettlementGateway.SettlementReceipt receipt,
                                                   String businessEventId, String operation) {
        if (receipt.status() != SettlementGateway.Status.APPLIED
                && receipt.status() != SettlementGateway.Status.DUPLICATE) {
            throw ErrorCode.INTERNAL_ERROR.of(operation + "未成功: " + businessEventId);
        }
    }

    private static void requireChargeReceipt(SettlementGateway.SettlementReceipt receipt,
                                             String chargeKey, PublicId usageId, Money estimate) {
        if (!chargeKey.equals(receipt.businessEventId()) || !usageId.equals(receipt.aggregateId())
                || receipt.kind() != SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE
                || receipt.amountMinor() != estimate.minor() || !estimate.currency().equals(receipt.currency())) {
            throw ErrorCode.INTERNAL_ERROR.of("AI 扣费回执与回合认领事实不一致: " + chargeKey);
        }
    }

    /** 扣费幂等键：actor + turnKey，重放同键。 */
    static String chargeBusinessEventId(PublicId actorId, String turnKey) {
        return new IdempotencyKey(turnKey).scopedTo(actorId, "AI_TURN") + ":CHARGE";
    }

    private static void requireSameClaim(AiUsageRecord claim, AiConversation conversation,
                                         AiTurnCommand command, String fingerprint) {
        if (claim.tenantId() != conversation.tenantId()
                || !conversation.id().equals(claim.conversationId())
                || !command.walletAccountId.equals(claim.walletAccountId())
                || !fingerprint.equals(claim.requestFingerprint())) {
            throw ErrorCode.CONFLICT.of("AI 回合幂等键已用于不同的请求或扣费钱包");
        }
    }

    private static String requestFingerprint(AiTurnCommand command) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : List.of(command.conversationId.value(), command.walletAccountId.value(),
                    command.model, command.prompt, Integer.toString(command.maxTokens),
                    Boolean.toString(command.ragEnabled), command.ragKeyword == null ? "" : command.ragKeyword,
                    Integer.toString(command.ragLimit))) {
                byte[] encoded = part.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(encoded.length).array());
                digest.update(encoded);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static void validate(AiTurnCommand command) {
        require(command != null, ErrorCode.VALIDATION_FAILED, "AI 回合命令缺失");
        require(command.conversationId != null, ErrorCode.VALIDATION_FAILED, "会话 ID 缺失");
        require(command.prompt != null && !command.prompt.isBlank(), ErrorCode.VALIDATION_FAILED,
                "提问内容不能为空");
        require(command.prompt.length() <= MAX_PROMPT_LENGTH, ErrorCode.VALIDATION_FAILED,
                "提问内容超过 " + MAX_PROMPT_LENGTH + " 字符");
        require(command.turnKey != null, ErrorCode.VALIDATION_FAILED, "缺少回合幂等键");
        try {
            new IdempotencyKey(command.turnKey);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("回合幂等键非法: " + ex.getMessage());
        }
        require(command.maxTokens >= 1, ErrorCode.VALIDATION_FAILED, "maxTokens 必须为正");
        require(command.walletAccountId != null, ErrorCode.VALIDATION_FAILED, "缺少扣费账户");
        require(command.model != null && !command.model.isBlank(), ErrorCode.VALIDATION_FAILED, "缺少模型标识");
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    private record RagResult(List<AiGatewayPort.RagContext> contexts, List<SearchHit> readableHits) {
    }

    /**
     * 回合命令。
     *
     * @param turnKey 客户端幂等键（8~64 位字母数字/-/_），同一键重放不重复扣费
     */
    public static final class AiTurnCommand {

        private final PublicId conversationId;
        private final String turnKey;
        private final String prompt;
        private final String model;
        private final int maxTokens;
        private final boolean ragEnabled;
        private final String ragKeyword;
        private final int ragLimit;
        private final PublicId walletAccountId;
        private final String traceId;

        public AiTurnCommand(PublicId conversationId, String turnKey, String prompt, String model, int maxTokens,
                             boolean ragEnabled, String ragKeyword, int ragLimit, PublicId walletAccountId,
                             String traceId) {
            this.conversationId = conversationId;
            this.turnKey = turnKey;
            this.prompt = prompt;
            this.model = model;
            this.maxTokens = maxTokens <= 0 ? 1024 : maxTokens;
            this.ragEnabled = ragEnabled;
            this.ragKeyword = ragKeyword;
            this.ragLimit = ragLimit <= 0 ? 5 : Math.min(ragLimit, 20);
            this.walletAccountId = walletAccountId;
            this.traceId = traceId;
        }

        public PublicId conversationId() {
            return conversationId;
        }

        public String turnKey() {
            return turnKey;
        }

        public String prompt() {
            return prompt;
        }

        public String model() {
            return model;
        }

        public int maxTokens() {
            return maxTokens;
        }

        public boolean ragEnabled() {
            return ragEnabled;
        }

        public String ragKeyword() {
            return ragKeyword;
        }

        public int ragLimit() {
            return ragLimit;
        }

        public PublicId walletAccountId() {
            return walletAccountId;
        }

        public String traceId() {
            return traceId;
        }
    }

    /** 回合结果。 */
    public record AiTurnOutcome(AiUsageRecord usage, String answer, List<AiCitation> citations, Status status) {

        public AiTurnOutcome {
            citations = List.copyOf(Objects.requireNonNull(citations, "citations"));
        }

        public enum Status {
            SUCCEEDED,
            /** 已自动回补 */
            REFUNDED,
            /** 幂等重放命中的既有事实 */
            REPLAYED
        }

        public boolean charged() {
            return status == Status.SUCCEEDED;
        }
    }

    /** {@code ai.usageCharged} 负载。 */
    public record AiUsageFact(String usageId, String businessEventId, int promptTokens, int completionTokens,
                              long chargedMinor, String currency, int citationCount) {
    }

    /** {@code ai.usageRefunded} 负载。 */
    public record AiRefundFact(String usageId, String refundBusinessEventId, long amountMinor, String currency,
                               String reason) {
    }

    // ==================== V24: 会话创建与用量列表（W4） ====================

    /** 契约 {@code AiConversationCreateRequest} 的领域形状。 */
    public record OpenConversationCommand(String scene, String title, boolean schoolContext) {
    }

    /** 用量分页（领域事实 + hasMore；cursor 编解码归交付层）。 */
    public record AiUsagePage(List<AiUsageRecord> items, boolean hasMore) {
        public AiUsagePage {
            items = List.copyOf(items); // EI_EXPOSE_REP: 分页事实不可变快照，调用方事后改写不得影响已下发页
        }
    }

    /**
     * V24: 开会话 —— 补齐契约 {@code POST /api/v2/ai/conversations} 缺失的用例。
     *
     * <p>场景白名单校验 + 标题钳制（≤80）+ 落库。上下文绑定（contextTargetType=CONTENT/COURSE）
     * 的 RAG 收窄通道未实现，交付层在其到达本用例前拒绝（fail-closed）。
     */
    public AiConversation openConversation(ActiveTenant tenant, OpenConversationCommand cmd) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(cmd, "cmd");
        if (cmd.scene() == null || !SCENES.contains(cmd.scene())) {
            throw ErrorCode.VALIDATION_FAILED.of("未知的会话场景: " + cmd.scene());
        }
        String title = cmd.title() == null ? "" : cmd.title().trim();
        if (title.length() > MAX_TITLE_LENGTH) {
            throw ErrorCode.VALIDATION_FAILED.of("标题长度不得超过 " + MAX_TITLE_LENGTH);
        }
        AiConversation conversation = AiConversation.open(PublicId.random(), tenant.tenantId(),
                tenant.actorId(), cmd.scene(), title, cmd.schoolContext(), time.now());
        store.insertConversation(conversation);
        return conversation;
    }

    /**
     * V24: 按账号列用量 —— 补齐契约 {@code GET /api/v2/ai/usage} 缺失的用例。
     *
     * <p>keyset 分页：{@code cursor} 由交付层解码为 {@code createdBefore/beforeId} 传入；
     * {@code limit} 钳制在 1~100。{@code conversationId} 非空时按会话过滤。
     */
    public AiUsagePage usagesOfAccount(ActiveTenant tenant, PublicId accountId, PublicId conversationId,
                                       java.time.Instant createdBefore, PublicId beforeId, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(accountId, "accountId");
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1~" + MAX_PAGE_SIZE + " 之间");
        }
        List<AiUsageRecord> records = store.usagesOfAccount(accountId, conversationId,
                createdBefore, beforeId, limit + 1);
        boolean hasMore = records.size() > limit;
        return new AiUsagePage(List.copyOf(hasMore ? records.subList(0, limit) : records), hasMore);
    }

    /** V24: 批量取会话（交付层拼装用量视图的 scene 回显）。 */
    public List<AiConversation> conversationsOf(java.util.Collection<PublicId> conversationIds) {
        return store.conversationsOf(conversationIds);
    }
}
