package com.feige.v2.platform.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import com.feige.v2.platform.port.AiRecordStore;
import com.feige.v2.platform.port.SettlementGateway;
import com.feige.v2.platform.search.SearchApplicationService;
import com.feige.v2.platform.search.SearchDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Task 10 AI 验收：失败回合自动回补且不重复扣；RAG 引用只含可读内容并记录 policy_version。
 */
@DisplayName("AI 回合：扣费/回补与 RAG 授权")
class AiChargeRefundTest {

    private static final Instant T0 = Instant.parse("2026-05-01T02:00:00Z");
    private static final AiChargePolicy POLICY = new AiChargePolicy(2L, 4L, "CNY", 1_000, 500, 8_000);

    private final PublicId actor = V2PlatformTestFakes.id();
    private final PublicId wallet = V2PlatformTestFakes.id();
    private final PublicId conversationId = V2PlatformTestFakes.id();
    private final PublicId openDocId = V2PlatformTestFakes.id();
    private final PublicId verifiedDocId = V2PlatformTestFakes.id();
    private final PublicId privateDocId = V2PlatformTestFakes.id();
    private final PublicId privateOwner = V2PlatformTestFakes.id();

    private V2PlatformTestFakes.FakeAiStore store;
    private V2PlatformTestFakes.FakeSettlement settlement;
    private V2PlatformTestFakes.FakeAccessGateway access;
    private V2PlatformTestFakes.FakeSearchPort es;
    private V2PlatformTestFakes.FakeMirrorStore mirror;
    private V2PlatformTestFakes.RecordingEvents events;
    private TimeProvider.MutableTimeProvider clock;
    private AiApplicationService service;
    private ActiveTenant tenant;
    private ViewerAccess unverified;
    private ViewerAccess verified;

    @BeforeEach
    void setUp() {
        store = new V2PlatformTestFakes.FakeAiStore();
        settlement = new V2PlatformTestFakes.FakeSettlement().withBalance(wallet, 100_000L);
        access = new V2PlatformTestFakes.FakeAccessGateway();
        es = new V2PlatformTestFakes.FakeSearchPort();
        mirror = new V2PlatformTestFakes.FakeMirrorStore();
        events = new V2PlatformTestFakes.RecordingEvents();
        clock = TimeProvider.mutable(T0);
        SearchApplicationService search = new SearchApplicationService(es, mirror, access, events, clock,
                "v2-content-read");
        service = new AiApplicationService(store, new V2PlatformTestFakes.FakeAiGateway(
                List.of(AiGatewayPort.StreamChunk.delta("你好"),
                        AiGatewayPort.StreamChunk.delta("，同学"),
                        AiGatewayPort.StreamChunk.done()),
                new AiGatewayPort.Usage(1_000, 500)), settlement, search, access, events, clock, POLICY);

        tenant = new ActiveTenant(actor, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                ActorRole.STUDENT, 1L, java.util.Set.of());
        unverified = new ViewerAccess(actor, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.UNVERIFIED, null, V2PlatformTestFakes.POLICY_VERSION);
        verified = new ViewerAccess(actor, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.POLICY_VERSION);

        store.insertConversation(AiConversation.open(conversationId, V2PlatformTestFakes.SCHOOL_A, actor,
                "问答", true, T0));
        index(openDocId, VerificationStatus.UNVERIFIED, null, "公开内容 选课攻略", 10L);
        index(verifiedDocId, VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, "认证内容 校内讲座", 20L);
        index(privateDocId, VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, "私密内容 我的成绩单", 30L);
        access.register(V2PlatformTestFakes.snapshot(openDocId, V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.id(), VerificationStatus.UNVERIFIED, null, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC));
        access.register(V2PlatformTestFakes.snapshot(verifiedDocId, V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.id(), VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, false,
                ContentVisibilitySnapshot.Visibility.PUBLIC));
        access.register(V2PlatformTestFakes.snapshot(privateDocId, V2PlatformTestFakes.SCHOOL_A,
                otherAuthor(), VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, false,
                ContentVisibilitySnapshot.Visibility.PRIVATE));
    }

    private PublicId otherAuthor() {
        return privateOwner;
    }

    private void index(PublicId contentId, VerificationStatus verification, Long authorSchool, String text,
                       long engagement) {
        SearchDocumentFixture.index(es, mirror, contentId, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.id(),
                verification, authorSchool, text, engagement, T0);
    }

    private AiApplicationService.AiTurnCommand command(String turnKey) {
        return new AiApplicationService.AiTurnCommand(conversationId, turnKey, "帮我总结选课攻略里的内容",
                "fake-model", 2_048, true, "内容", 10, wallet, "trace-ai");
    }

    @Test
    @DisplayName("成功回合：按预估扣、按实际找差，只产生一次净扣费")
    void successfulTurnReconciles() {
        // 预估 1000*2/1000 + 500*4/1000 = 2 + 2 = 4 分；实际用量与预估相同 -> 无差额
        AiApplicationService.AiTurnOutcome outcome = service.runTurn(tenant, unverified,
                command("turn-success-0001"));

        assertThat(outcome.status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.SUCCEEDED);
        assertThat(outcome.answer()).isEqualTo("你好，同学");
        assertThat(outcome.usage().state()).isEqualTo(AiUsageRecord.CHARGED);
        assertThat(outcome.usage().totalTokens()).isEqualTo(1_500);
        assertThat(outcome.usage().messageId()).isNotNull();
        assertThat(outcome.usage().version()).isEqualTo(4L);
        assertThat(settlement.applied).isEqualTo(1);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE)).isEqualTo(4L);
        assertThat(settlement.kindsOfApplied()).containsExactly(SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE);
        assertThat(events.countOf(EventKind.AI_USAGE_CHARGED)).isEqualTo(1);
    }

    @Test
    @DisplayName("同一 turnKey 重放：不再扣第二次")
    void replayOfSameTurnKeyDoesNotDoubleCharge() {
        service.runTurn(tenant, unverified, command("turn-replay-001"));
        AiApplicationService.AiTurnOutcome replay = service.runTurn(tenant, unverified,
                command("turn-replay-001"));

        assertThat(replay.status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.REPLAYED);
        assertThat(settlement.applied).as("账本只有一笔扣费分录").isEqualTo(1);
        assertThat(store.usages).hasSize(1);
    }

    @Test
    @DisplayName("在途回合重放返回可重试冲突，不把尚未生成的答案当成功")
    void inFlightReplayDoesNotClaimSuccess() {
        service.startTurn(tenant, unverified, command("turn-in-flight-001"));

        assertThatThrownBy(() -> service.startTurn(tenant, unverified, command("turn-in-flight-001")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(settlement.applied).isEqualTo(1);
        assertThat(store.usages).hasSize(1);
    }

    @Test
    @DisplayName("消息已落库但链接回填失败：重试修复链接、复用消息且事件幂等")
    void retriesAfterAssistantMessageAppendCrash() {
        store.failNextMessageLinkUpdate = true;

        assertThatThrownBy(() -> service.runTurn(tenant, unverified,
                command("turn-message-link-crash-001")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("assistant message append");
        assertThat(store.messages).hasSize(1);
        assertThat(store.usages.values().iterator().next().messageId()).isNull();

        AiApplicationService.AiTurnOutcome replay = service.runTurn(tenant, unverified,
                command("turn-message-link-crash-001"));

        assertThat(replay.status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.REPLAYED);
        assertThat(store.messages).hasSize(1);
        assertThat(store.usages.values().iterator().next().messageId()).isEqualTo(store.messages.get(0).id());
        assertThat(events.countOf(EventKind.AI_USAGE_CHARGED)).isEqualTo(1);
    }

    @Test
    @DisplayName("引用部分写入失败后重试：不得永久丢失原始 RAG 引用")
    void retriesAfterPartialCitationWrite() {
        access.withMode(SchoolAccessPolicyMode.OFF);
        store.failCitationAppendAt = 2;

        assertThatThrownBy(() -> service.runTurn(tenant, unverified,
                command("turn-citation-crash-001")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("citation append");
        assertThat(store.citations).hasSize(1);

        store.failCitationAppendAt = -1;
        AiApplicationService.AiTurnOutcome replay = service.runTurn(tenant, unverified,
                command("turn-citation-crash-001"));

        assertThat(replay.status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.REPLAYED);
        assertThat(replay.citations()).hasSize(2);
        assertThat(replay.citations()).extracting(AiCitation::contentId)
                .containsExactlyInAnyOrder(openDocId, verifiedDocId);
    }

    @Test
    void chargeIsNeverAttemptedBeforeDurableTurnClaim() {
        SettlementGateway checking = mock(SettlementGateway.class);
        when(checking.settle(any())).thenAnswer(invocation -> {
            SettlementCommand charge = invocation.getArgument(0);
            AiUsageRecord claimed = store.usageByBusinessEventId(charge.businessEventId()).orElseThrow();
            assertThat(claimed.id()).isEqualTo(charge.aggregateId());
            assertThat(claimed.state()).isEqualTo("PENDING_CHARGE");
            return settlement.settle(charge);
        });

        AiApplicationService guarded = serviceWith(store, checking);
        assertThat(guarded.runTurn(tenant, unverified, command("turn-claim-before-charge"))
                .status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.SUCCEEDED);
        assertThat(settlement.applied).isEqualTo(1);
    }

    @Test
    void unknownChargeResultCanBeRecoveredBySameTurnKey() {
        AtomicBoolean loseFirstResponse = new AtomicBoolean(true);
        SettlementGateway interrupted = mock(SettlementGateway.class);
        when(interrupted.settle(any())).thenAnswer(invocation -> {
            SettlementCommand charge = invocation.getArgument(0);
            var receipt = settlement.settle(charge);
            if (loseFirstResponse.getAndSet(false)) {
                throw new IllegalStateException("charge committed but response lost");
            }
            return receipt;
        });
        AiApplicationService guarded = serviceWith(store, interrupted);
        AiApplicationService.AiTurnCommand command = command("turn-uncertain-charge-001");

        assertThatThrownBy(() -> guarded.startTurn(tenant, unverified, command))
                .isInstanceOf(IllegalStateException.class);
        AiUsageRecord pending = store.usageByBusinessEventId(
                AiApplicationService.chargeBusinessEventId(actor, command.turnKey())).orElseThrow();
        assertThat(pending.state()).isEqualTo("PENDING_CHARGE");
        assertThat(guarded.runTurn(tenant, unverified, command).status())
                .isEqualTo(AiApplicationService.AiTurnOutcome.Status.SUCCEEDED);
        assertThat(settlement.applied).isEqualTo(1);
        assertThat(store.usages).hasSize(1);
    }

    @Test
    void lostChargeReceiptRecoversFromVerifiedDuplicate() {
        AtomicBoolean loseFirstResponse = new AtomicBoolean(true);
        SettlementGateway interrupted = mock(SettlementGateway.class);
        when(interrupted.settle(any())).thenAnswer(invocation -> {
            SettlementCommand charge = invocation.getArgument(0);
            var first = settlement.settle(charge);
            if (loseFirstResponse.getAndSet(false)) {
                throw new IllegalStateException("charge committed but response lost");
            }
            return new SettlementGateway.SettlementReceipt(first.businessEventId(), first.kind(),
                    first.aggregateId(), first.amountMinor(), first.currency(),
                    SettlementGateway.Status.DUPLICATE, first.appliedAt());
        });
        when(interrupted.findByBusinessEventId(any())).thenAnswer(invocation ->
                settlement.findByBusinessEventId(invocation.getArgument(0)));
        AiApplicationService guarded = serviceWith(store, interrupted);
        var command = command("turn-real-duplicate-001");

        assertThatThrownBy(() -> guarded.startTurn(tenant, unverified, command))
                .isInstanceOf(IllegalStateException.class);
        assertThat(guarded.runTurn(tenant, unverified, command).status())
                .isEqualTo(AiApplicationService.AiTurnOutcome.Status.SUCCEEDED);
        assertThat(settlement.applied).isEqualTo(1);
        assertThat(store.usages).hasSize(1);
    }

    @Test
    void duplicateChargeWithoutSettledLedgerProofCannotOpenProvider() {
        SettlementGateway uncertain = mock(SettlementGateway.class);
        when(uncertain.settle(any())).thenAnswer(invocation -> {
            SettlementCommand charge = invocation.getArgument(0);
            return new SettlementGateway.SettlementReceipt(charge.businessEventId(), charge.kind(),
                    charge.aggregateId(), charge.amount().minor(), charge.amount().currency(),
                    SettlementGateway.Status.DUPLICATE, T0);
        });
        AiApplicationService guarded = serviceWith(store, uncertain);

        assertThatThrownBy(() -> guarded.startTurn(tenant, unverified,
                command("turn-unproven-duplicate-001")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(store.usages.values()).singleElement().extracting(AiUsageRecord::state)
                .isEqualTo(AiUsageRecord.PENDING_CHARGE);
    }

    @Test
    void staleChargedWithoutAssistantMessageIsRefundedExactlyOnce() {
        AiTurnSession session = service.startTurn(tenant, unverified, command("turn-stale-charged-001"));
        AiUsageRecord current = store.usage(session.usage().id()).orElseThrow();
        AiUsageRecord stale = current.withActivityAt(T0.minus(Duration.ofHours(1)));
        assertThat(store.updateUsage(stale, current.version())).isTrue();

        AiApplicationService.RecoveryResult first = service.recoverStale(T0, Duration.ofMinutes(5), 10);

        assertThat(first.scanned()).isEqualTo(1);
        assertThat(first.claimed()).isEqualTo(1);
        assertThat(first.refunded()).isEqualTo(1);
        assertThat(store.usage(current.id()).orElseThrow().state()).isEqualTo(AiUsageRecord.FAILED_REFUNDED);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isEqualTo(4L);

        AiApplicationService.RecoveryResult second = service.recoverStale(T0, Duration.ofMinutes(5), 10);
        assertThat(second.scanned()).isZero();
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isEqualTo(4L);
    }

    @Test
    void stalePendingChargeWithAppliedLedgerIsFinalizedThenRefunded() {
        AiUsageRecord pending = AiUsageRecord.pendingCharge(PublicId.random(), V2PlatformTestFakes.SCHOOL_A,
                actor, "fake-llm", "fake-model", POLICY.estimate(), conversationId,
                "recovery-pending-applied-001", T0, wallet, "fingerprint");
        assertThat(store.insertUsage(pending)).isTrue();
        settlement.settle(new SettlementCommand(pending.businessEventId(),
                SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE, pending.id(), "ai_usage",
                pending.tenantId(), wallet, null, pending.chargedAmount(), T0, "trace-recovery"));
        AiUsageRecord stale = pending.withActivityAt(T0.minus(Duration.ofHours(1)));
        assertThat(store.updateUsage(stale, pending.version())).isTrue();

        AiApplicationService.RecoveryResult result = service.recoverStale(T0, Duration.ofMinutes(5), 10);

        assertThat(result.claimed()).isEqualTo(1);
        assertThat(result.refunded()).isEqualTo(1);
        assertThat(store.usage(pending.id()).orElseThrow().state()).isEqualTo(AiUsageRecord.FAILED_REFUNDED);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isEqualTo(4L);
    }

    @Test
    void stalePendingChargeWithoutLedgerProofRemainsPending() {
        AiUsageRecord pending = AiUsageRecord.pendingCharge(PublicId.random(), V2PlatformTestFakes.SCHOOL_A,
                actor, "fake-llm", "fake-model", POLICY.estimate(), conversationId,
                "recovery-pending-unknown-001", T0, wallet, "fingerprint");
        assertThat(store.insertUsage(pending)).isTrue();
        AiUsageRecord stale = pending.withActivityAt(T0.minus(Duration.ofHours(1)));
        assertThat(store.updateUsage(stale, pending.version())).isTrue();

        AiApplicationService.RecoveryResult result = service.recoverStale(T0, Duration.ofMinutes(5), 10);

        assertThat(result.scanned()).isEqualTo(1);
        assertThat(result.claimed()).isEqualTo(1);
        assertThat(result.refunded()).isZero();
        assertThat(result.pendingLedgerUnknown()).isEqualTo(1);
        assertThat(store.usage(pending.id()).orElseThrow().state()).isEqualTo(AiUsageRecord.PENDING_CHARGE);
        assertThat(settlement.applied).isZero();
    }

    @Test
    void activeStreamHeartbeatPreventsPrematureRecovery() {
        AiTurnSession session = service.startTurn(tenant, unverified, command("turn-heartbeat-001"));
        clock.advance(Duration.ofMinutes(1));
        service.streamTurn(session, 1);

        AiApplicationService.RecoveryResult result = service.recoverStale(clock.now(), Duration.ofMinutes(5), 10);

        assertThat(result.scanned()).isZero();
        assertThat(store.usage(session.usage().id()).orElseThrow().state()).isEqualTo(AiUsageRecord.CHARGED);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isZero();
    }

    @Test
    void retryCannotRedirectChargeOrRefundToAnotherWallet() {
        AtomicBoolean loseFirstResponse = new AtomicBoolean(true);
        SettlementGateway interrupted = mock(SettlementGateway.class);
        when(interrupted.settle(any())).thenAnswer(invocation -> {
            SettlementCommand charge = invocation.getArgument(0);
            var receipt = settlement.settle(charge);
            if (loseFirstResponse.getAndSet(false)) {
                throw new IllegalStateException("charge committed but response lost");
            }
            return receipt;
        });
        AiApplicationService guarded = serviceWith(store, interrupted);
        var original = command("turn-wallet-change-001");
        assertThatThrownBy(() -> guarded.startTurn(tenant, unverified, original))
                .isInstanceOf(IllegalStateException.class);
        PublicId otherWallet = V2PlatformTestFakes.id();
        var changed = new AiApplicationService.AiTurnCommand(conversationId, original.turnKey(),
                original.prompt(), original.model(), original.maxTokens(), original.ragEnabled(),
                original.ragKeyword(), original.ragLimit(), otherWallet, original.traceId());
        assertThatThrownBy(() -> guarded.startTurn(tenant, unverified, changed))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(settlement.balance(otherWallet)).isZero();
        assertThat(settlement.applied).isEqualTo(1);
    }

    @Test
    void retryCannotChangePromptAfterChargeReceiptWasLost() {
        AtomicBoolean loseFirstResponse = new AtomicBoolean(true);
        SettlementGateway interrupted = mock(SettlementGateway.class);
        when(interrupted.settle(any())).thenAnswer(invocation -> {
            var receipt = settlement.settle(invocation.getArgument(0));
            if (loseFirstResponse.getAndSet(false)) {
                throw new IllegalStateException("response lost");
            }
            return receipt;
        });
        AiApplicationService guarded = serviceWith(store, interrupted);
        var original = command("turn-prompt-change-001");
        assertThatThrownBy(() -> guarded.startTurn(tenant, unverified, original))
                .isInstanceOf(IllegalStateException.class);
        var changed = new AiApplicationService.AiTurnCommand(conversationId, original.turnKey(),
                "different prompt", original.model(), original.maxTokens(), original.ragEnabled(),
                original.ragKeyword(), original.ragLimit(), wallet, original.traceId());
        assertThatThrownBy(() -> guarded.startTurn(tenant, unverified, changed))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(settlement.applied).isEqualTo(1);
    }

    @Test
    void concurrentClaimsChargeOnceAndOnlyOneOpensTurn() throws Exception {
        CountDownLatch firstAtSettlement = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();
        SettlementGateway interleaved = mock(SettlementGateway.class);
        when(interleaved.settle(any())).thenAnswer(invocation -> {
            SettlementCommand charge = invocation.getArgument(0);
            if (attempts.incrementAndGet() == 1) {
                firstAtSettlement.countDown();
                if (!releaseFirst.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("first charge was not released");
                }
            }
            return settlement.settle(charge);
        });
        AiApplicationService guarded = serviceWith(store, interleaved);
        var command = command("turn-concurrent-claim-001");
        FutureTask<AiTurnSession> first = new FutureTask<>(() -> guarded.startTurn(tenant, unverified, command));
        Thread worker = new Thread(first, "ai-turn-claim-test");
        worker.start();
        try {
            assertThat(firstAtSettlement.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(guarded.runTurn(tenant, unverified, command).status())
                    .isEqualTo(AiApplicationService.AiTurnOutcome.Status.SUCCEEDED);
        } finally {
            releaseFirst.countDown();
        }
        assertThatThrownBy(() -> first.get(5, TimeUnit.SECONDS))
                .hasCauseInstanceOf(V2Exception.class);
        worker.join(5_000);
        assertThat(worker.isAlive()).isFalse();
        assertThat(settlement.applied).isEqualTo(1);
        assertThat(store.messages).hasSize(1);
    }

    @Test
    void failedTurnClaimDoesNotTouchLedger() {
        AiRecordStore brokenStore = spy(store);
        doThrow(new IllegalStateException("claim store unavailable")).when(brokenStore).insertUsage(any());
        AiApplicationService guarded = serviceWith(brokenStore, settlement);

        assertThatThrownBy(() -> guarded.startTurn(tenant, unverified,
                command("turn-claim-fails-001"))).isInstanceOf(IllegalStateException.class);
        assertThat(settlement.applied).isZero();
    }

    @Test
    @DisplayName("不能在另一个会话复用已扣费回合的幂等键")
    void replayKeyCannotCrossConversations() {
        service.runTurn(tenant, unverified, command("turn-cross-chat-001"));
        PublicId secondConversation = V2PlatformTestFakes.id();
        store.insertConversation(AiConversation.open(secondConversation, V2PlatformTestFakes.SCHOOL_A,
                actor, "另一段对话", true, T0));
        AiApplicationService.AiTurnCommand other = new AiApplicationService.AiTurnCommand(
                secondConversation, "turn-cross-chat-001", "帮我总结选课攻略里的内容", "fake-model",
                2_048, true, "内容", 10, wallet, "trace-ai");

        assertThatThrownBy(() -> service.startTurn(tenant, unverified, other))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(settlement.applied).isEqualTo(1);
    }

    @Test
    @DisplayName("供应商不可用：扣费立即全额回补，且重放失败也不重复回补")
    void providerFailureRefundsExactlyOnce() {
        AiApplicationService failing = serviceWith(new V2PlatformTestFakes.FakeAiGateway(List.of(),
                AiGatewayPort.Usage.zero(), false, true));

        assertThatThrownBy(() -> failing.runTurn(tenant, unverified, command("turn-provider-down")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MAINTENANCE_MODE);

        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE)).isEqualTo(4L);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isEqualTo(4L);
        assertThat(settlement.balance(wallet)).as("净扣费为 0").isEqualTo(100_000L);
        AiUsageRecord record = store.usages.values().iterator().next();
        assertThat(record.state()).isEqualTo(AiUsageRecord.FAILED_REFUNDED);
        assertThat(record.failureReason()).contains("provider_unavailable");

        // 重放同一回合：复用既有事实，不再扣也不再退
        AiApplicationService.AiTurnOutcome replay = failing.runTurn(tenant, unverified,
                command("turn-provider-down"));
        assertThat(replay.status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.REFUNDED);
        assertThat(settlement.applied).as("扣费 + 一次回补，重放不再产生分录").isEqualTo(2);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isEqualTo(4L);
    }

    @Test
    void rejectedRefundDoesNotFinalizeUsage() {
        SettlementGateway rejectingRefund = mock(SettlementGateway.class);
        when(rejectingRefund.settle(any())).thenAnswer(invocation -> {
            SettlementCommand command = invocation.getArgument(0);
            SettlementGateway.Status status = command.kind() == SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE
                    ? SettlementGateway.Status.APPLIED
                    : SettlementGateway.Status.REJECTED;
            return new SettlementGateway.SettlementReceipt(command.businessEventId(), command.kind(),
                    command.aggregateId(), command.amount().minor(), command.amount().currency(), status, T0);
        });
        AiApplicationService guarded = serviceWith(store, rejectingRefund);
        AiTurnSession session = guarded.startTurn(tenant, unverified, command("turn-refund-rejected-001"));

        assertThatThrownBy(() -> guarded.failTurn(session, "provider_failed"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(store.usage(session.usage().id()).orElseThrow().state())
                .isEqualTo(AiUsageRecord.REFUND_PENDING);
        assertThat(events.countOf(EventKind.AI_USAGE_REFUNDED)).isZero();
    }

    @Test
    void mismatchedRefundReceiptDoesNotFinalizeUsage() {
        SettlementGateway mismatchedRefund = mock(SettlementGateway.class);
        when(mismatchedRefund.settle(any())).thenAnswer(invocation -> {
            SettlementCommand command = invocation.getArgument(0);
            if (command.kind() == SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE) {
                return new SettlementGateway.SettlementReceipt(command.businessEventId(), command.kind(),
                        command.aggregateId(), command.amount().minor(), command.amount().currency(),
                        SettlementGateway.Status.APPLIED, T0);
            }
            return new SettlementGateway.SettlementReceipt(command.businessEventId(), command.kind(),
                    PublicId.random(), command.amount().minor() + 1, command.amount().currency(),
                    SettlementGateway.Status.APPLIED, T0);
        });
        AiApplicationService guarded = serviceWith(store, mismatchedRefund);
        AiTurnSession session = guarded.startTurn(tenant, unverified, command("turn-refund-mismatch-001"));

        assertThatThrownBy(() -> guarded.failTurn(session, "provider_failed"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(store.usage(session.usage().id()).orElseThrow().state())
                .isEqualTo(AiUsageRecord.REFUND_PENDING);
        assertThat(events.countOf(EventKind.AI_USAGE_REFUNDED)).isZero();
    }

    @Test
    void duplicateRefundRequiresAndUsesCanonicalLedgerFact() {
        SettlementGateway duplicateRefund = mock(SettlementGateway.class);
        when(duplicateRefund.settle(any())).thenAnswer(invocation -> {
            SettlementCommand command = invocation.getArgument(0);
            SettlementGateway.Status status = command.kind() == SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE
                    ? SettlementGateway.Status.APPLIED
                    : SettlementGateway.Status.DUPLICATE;
            return new SettlementGateway.SettlementReceipt(command.businessEventId(), command.kind(),
                    command.aggregateId(), command.amount().minor(), command.amount().currency(), status, T0);
        });
        when(duplicateRefund.findByBusinessEventId(any())).thenAnswer(invocation -> {
            String businessEventId = invocation.getArgument(0);
            if (businessEventId.endsWith(":REFUND")) {
                return java.util.Optional.of(new SettlementGateway.SettlementReceipt(businessEventId,
                        SettlementCommand.SettlementKind.AI_TOKEN_REFUND, store.usages.values().iterator().next().id(),
                        4L, "CNY", SettlementGateway.Status.APPLIED, T0));
            }
            return java.util.Optional.empty();
        });
        AiApplicationService guarded = serviceWith(store, duplicateRefund);
        AiTurnSession session = guarded.startTurn(tenant, unverified, command("turn-refund-duplicate-001"));

        AiUsageRecord refunded = guarded.failTurn(session, "provider_failed");

        assertThat(refunded.state()).isEqualTo(AiUsageRecord.FAILED_REFUNDED);
        assertThat(events.countOf(EventKind.AI_USAGE_REFUNDED)).isEqualTo(1);
    }

    @Test
    void rejectedReconciliationRefundDoesNotCompleteAssistantTurn() {
        SettlementGateway rejectingReconcile = mock(SettlementGateway.class);
        when(rejectingReconcile.settle(any())).thenAnswer(invocation -> {
            SettlementCommand command = invocation.getArgument(0);
            SettlementGateway.Status status = command.kind() == SettlementCommand.SettlementKind.AI_TOKEN_REFUND
                    ? SettlementGateway.Status.REJECTED
                    : SettlementGateway.Status.APPLIED;
            return new SettlementGateway.SettlementReceipt(command.businessEventId(), command.kind(),
                    command.aggregateId(), command.amount().minor(), command.amount().currency(), status, T0);
        });
        AiApplicationService guarded = new AiApplicationService(store,
                new V2PlatformTestFakes.FakeAiGateway(
                        List.of(AiGatewayPort.StreamChunk.delta("answer"), AiGatewayPort.StreamChunk.done()),
                        new AiGatewayPort.Usage(0, 0)), rejectingReconcile,
                new SearchApplicationService(es, mirror, access, events, clock, "v2-content-read"),
                access, events, clock, POLICY);

        assertThatThrownBy(() -> guarded.runTurn(tenant, unverified,
                command("turn-reconcile-refund-rejected-001")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
        AiUsageRecord usage = store.usages.values().iterator().next();
        assertThat(usage.state()).isEqualTo(AiUsageRecord.CHARGED);
        assertThat(usage.chargedMinor()).isEqualTo(POLICY.estimate().minor());
        assertThat(store.messages).isEmpty();
    }

    @Test
    void mismatchedOverageReceiptDoesNotCompleteAssistantTurn() {
        SettlementGateway mismatchedOverage = mock(SettlementGateway.class);
        when(mismatchedOverage.settle(any())).thenAnswer(invocation -> {
            SettlementCommand command = invocation.getArgument(0);
            if (command.kind() == SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE
                    && command.businessEventId().endsWith(":OVERAGE")) {
                return new SettlementGateway.SettlementReceipt(command.businessEventId(), command.kind(),
                        PublicId.random(), command.amount().minor() + 1, command.amount().currency(),
                        SettlementGateway.Status.APPLIED, T0);
            }
            return new SettlementGateway.SettlementReceipt(command.businessEventId(), command.kind(),
                    command.aggregateId(), command.amount().minor(), command.amount().currency(),
                    SettlementGateway.Status.APPLIED, T0);
        });
        AiApplicationService guarded = new AiApplicationService(store,
                new V2PlatformTestFakes.FakeAiGateway(
                        List.of(AiGatewayPort.StreamChunk.delta("answer"), AiGatewayPort.StreamChunk.done()),
                        new AiGatewayPort.Usage(2_000, 1_500)), mismatchedOverage,
                new SearchApplicationService(es, mirror, access, events, clock, "v2-content-read"),
                access, events, clock, POLICY);

        assertThatThrownBy(() -> guarded.runTurn(tenant, unverified,
                command("turn-overage-mismatch-001")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
        AiUsageRecord usage = store.usages.values().iterator().next();
        assertThat(usage.state()).isEqualTo(AiUsageRecord.CHARGED);
        assertThat(usage.chargedMinor()).isEqualTo(POLICY.estimate().minor());
        assertThat(store.messages).isEmpty();
    }

    @Test
    @DisplayName("流中途炸掉：已交付的帧不回滚，但额度必须自动回补")
    void midStreamBlowUpRefunds() {
        AiApplicationService flaky = serviceWith(new V2PlatformTestFakes.FakeAiGateway(
                List.of(AiGatewayPort.StreamChunk.delta("半"), AiGatewayPort.StreamChunk.delta("句"),
                        AiGatewayPort.StreamChunk.done()),
                new AiGatewayPort.Usage(300, 100), true, false));
        AiTurnSession session = flaky.startTurn(tenant, unverified, command("turn-broken-00001"));

        // 渠道异常被吞在流里：返回 error 帧而不是把异常抛给 SSE 端点
        List<AiGatewayPort.StreamChunk> chunks = flaky.streamTurn(session, 8);
        assertThat(chunks).anyMatch(chunk -> chunk.event().equals(AiGatewayPort.StreamChunk.EVENT_ERROR));
        assertThat(session.failed()).isTrue();
        assertThat(store.usage(session.usage().id()).orElseThrow().state())
                .isEqualTo(AiUsageRecord.FAILED_REFUNDED);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isEqualTo(4L);
    }

    @Test
    @DisplayName("error 帧：回补一次；重复 failTurn 不产生第二次回补")
    void errorFrameRefundsOnce() {
        AiApplicationService errored = serviceWith(new V2PlatformTestFakes.FakeAiGateway(
                List.of(AiGatewayPort.StreamChunk.delta("部分内容"),
                        AiGatewayPort.StreamChunk.error("上游 5xx")),
                new AiGatewayPort.Usage(10, 10)));
        AiTurnSession session = errored.startTurn(tenant, unverified, command("turn-error-00001"));
        List<AiGatewayPort.StreamChunk> chunks = errored.streamTurn(session, 8);

        assertThat(chunks).anyMatch(AiGatewayPort.StreamChunk::failed);
        assertThat(session.failed()).isTrue();
        long refundAfterFirst = settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND);
        errored.failTurn(session, "重复失败");
        errored.failTurn(session, "又重复一次");

        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND))
                .as("回补金额不叠加").isEqualTo(refundAfterFirst);
        assertThat(settlement.applied).as("只有扣费 + 一次回补两笔分录").isEqualTo(2);
        assertThat(events.countOf(EventKind.AI_USAGE_REFUNDED)).isEqualTo(1);
    }

    @Test
    @DisplayName("供应商结束但没给 done 帧：视为未交付，回补")
    void missingTerminalFrameRefunds() {
        AiApplicationService truncated = serviceWith(new V2PlatformTestFakes.FakeAiGateway(
                List.of(AiGatewayPort.StreamChunk.delta("断在半路")), new AiGatewayPort.Usage(800, 400)));
        AiTurnSession session = truncated.startTurn(tenant, unverified, command("turn-truncated-001"));
        truncated.streamTurn(session, 8);
        AiApplicationService.AiTurnOutcome outcome = truncated.completeTurn(session);

        assertThat(outcome.status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.REFUNDED);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isEqualTo(4L);
    }

    @Test
    @DisplayName("实际用量高于预估：按 :OVERAGE 补扣，且补扣幂等")
    void overageIsChargedWithStableKey() {
        AiApplicationService heavy = serviceWith(new V2PlatformTestFakes.FakeAiGateway(
                List.of(AiGatewayPort.StreamChunk.delta("长答案"), AiGatewayPort.StreamChunk.done()),
                new AiGatewayPort.Usage(2_000, 1_500)));
        heavy.runTurn(tenant, unverified, command("turn-heavy-00001"));

        // 实际 2000*2/1000 + 1500*4/1000 = 4 + 6 = 10 分，预估 4 分 -> 补扣 6 分
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_PURCHASE)).isEqualTo(10L);
        assertThat(store.usages.values().iterator().next().chargedMinor()).isEqualTo(10L);
        assertThat(store.usages.values().iterator().next().messageId()).isNotNull();
        assertThat(store.usages.values().iterator().next().version()).isEqualTo(5L);
    }

    @Test
    void rejectedOverageRefundsInitialChargeWithoutClaimingSuccess() {
        settlementWithBalance(4L);
        AiApplicationService heavy = serviceWith(new V2PlatformTestFakes.FakeAiGateway(
                List.of(AiGatewayPort.StreamChunk.delta("answer"), AiGatewayPort.StreamChunk.done()),
                new AiGatewayPort.Usage(2_000, 1_500)));

        AiApplicationService.AiTurnOutcome outcome = heavy.runTurn(tenant, unverified,
                command("turn-overage-rejected-001"));

        assertThat(outcome.status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.REFUNDED);
        assertThat(outcome.usage().refunded()).isTrue();
        assertThat(outcome.usage().messageId()).isNull();
        assertThat(settlement.balance(wallet)).isEqualTo(4L);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isEqualTo(4L);
        assertThat(store.messages).isEmpty();
    }

    @Test
    void duplicateAssistantInsertReusesPersistedWinner() {
        AiRecordStore racing = spy(store);
        AtomicReference<PublicId> winnerId = new AtomicReference<>();
        doAnswer(invocation -> {
            AiMessage candidate = invocation.getArgument(0);
            AiMessage winner = new AiMessage(PublicId.random(), candidate.tenantId(), candidate.conversationId(),
                    candidate.role(), candidate.content(), candidate.usageRecordId(), candidate.createdAt());
            winnerId.set(winner.id());
            store.messages.add(winner);
            throw ErrorCode.CONFLICT.of("duplicate assistant usage");
        }).when(racing).appendMessage(any());

        AiApplicationService guarded = serviceWith(racing, settlement);
        AiApplicationService.AiTurnOutcome outcome = guarded.runTurn(tenant, unverified,
                command("turn-assistant-race-001"));

        assertThat(outcome.status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.SUCCEEDED);
        assertThat(outcome.usage().messageId()).isEqualTo(winnerId.get());
        assertThat(store.messages).hasSize(1);
    }

    @Test
    @DisplayName("额度不足：AI_TOKEN_INSUFFICIENT，且不留下 CHARGED 事实")
    void insufficientBalance() {
        settlementWithBalance(1L);
        assertThatThrownBy(() -> service.runTurn(tenant, unverified, command("turn-poor-000001")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.AI_TOKEN_INSUFFICIENT);
        assertThat(settlement.applied).isZero();
        assertThat(settlement.balance(wallet)).isEqualTo(1L);
        assertThat(store.usages).hasSize(1);
        assertThat(store.usages.values().iterator().next().state()).isEqualTo(AiUsageRecord.CHARGE_REJECTED);
        settlementWithBalance(100L);
        assertThatThrownBy(() -> service.startTurn(tenant, unverified, command("turn-poor-000001")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.AI_TOKEN_INSUFFICIENT);
        assertThat(settlement.applied).isZero();
    }

    // ------------------------------------------------------------------ RAG 授权

    @Test
    @DisplayName("RAG 引用只含当前读者可读内容，并记录策略版本")
    void ragOnlyCitesReadableContent() {
        access.withMode(SchoolAccessPolicyMode.VERIFIED_ONLY);
        AiApplicationService.AiTurnOutcome outcome = service.runTurn(tenant, unverified,
                command("turn-rag-000001"));

        assertThat(outcome.citations()).isNotEmpty();
        assertThat(outcome.citations()).extracting(AiCitation::contentId).containsExactly(openDocId);
        assertThat(outcome.citations()).extracting(AiCitation::contentId).doesNotContain(verifiedDocId);
        assertThat(outcome.citations()).allSatisfy(citation ->
                assertThat(citation.policyVersion()).isEqualTo(V2PlatformTestFakes.POLICY_VERSION));

        // 认证读者：认证内容可引用，PRIVATE 条目被出口判定挡下
        AiApplicationService.AiTurnOutcome privileged = service.runTurn(
                new ActiveTenant(actor, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                        ActorRole.STUDENT, 1L, java.util.Set.of()),
                verified, command("turn-rag-000002"));
        assertThat(privileged.citations()).extracting(AiCitation::contentId)
                .containsExactlyInAnyOrder(openDocId, verifiedDocId);
        assertThat(privileged.citations()).extracting(AiCitation::contentId).doesNotContain(privateDocId);
    }

    @Test
    @DisplayName("会话关闭校内上下文：不能引用任何校内内容")
    void schoolContextSwitchBlocksCampusRetrieval() {
        PublicId offConversation = V2PlatformTestFakes.id();
        store.insertConversation(AiConversation.open(offConversation, V2PlatformTestFakes.SCHOOL_A, actor,
                "无校内", false, T0));
        access.withMode(SchoolAccessPolicyMode.OFF);

        AiApplicationService.AiTurnOutcome outcome = service.runTurn(tenant, verified,
                new AiApplicationService.AiTurnCommand(offConversation, "turn-noschool-1",
                        "总结校内讲座内容", "fake-model", 2_048, true, "内容", 10, wallet, "trace-ai"));

        assertThat(outcome.citations()).as("关闭校内上下文后不得引用校内文档").isEmpty();
    }

    @Test
    @DisplayName("引用重新展示时再次判定：策略收紧后旧引用不再回传原文摘要")
    void citationsRecheckedOnRedisplay() {
        access.withMode(SchoolAccessPolicyMode.OFF);
        AiApplicationService.AiTurnOutcome outcome = service.runTurn(tenant, verified,
                command("turn-cite-000001"));
        PublicId messageId = outcome.citations().get(0).messageId();
        assertThat(service.visibleCitationsTo(verified, messageId)).isNotEmpty();

        access.withMode(SchoolAccessPolicyMode.VERIFIED_SAME_SCHOOL);
        assertThat(service.visibleCitationsTo(unverified, messageId))
                .as("未认证读者重新展示：认证作者内容的引用被剔除")
                .extracting(AiCitation::contentId)
                .doesNotContain(verifiedDocId, privateDocId);
    }

    @Test
    @DisplayName("回合校验：缺幂等键/空提问/非法会话分别失败")
    void validatesTurnCommand() {
        assertThatThrownBy(() -> service.runTurn(tenant, unverified,
                new AiApplicationService.AiTurnCommand(conversationId, null, "问题", "m", 100, false, null, 5,
                        wallet, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.runTurn(tenant, unverified,
                new AiApplicationService.AiTurnCommand(conversationId, "turn-blank-0001", "  ", "m", 100,
                        false, null, 5, wallet, null)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("提问内容");
        assertThatThrownBy(() -> service.runTurn(tenant, unverified,
                new AiApplicationService.AiTurnCommand(V2PlatformTestFakes.id(), "turn-noconv-001", "问题",
                        "m", 100, false, null, 5, wallet, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("跨校会话与越权操作者被拒绝")
    void rejectsForeignConversationAndActor() {
        PublicId foreign = V2PlatformTestFakes.id();
        store.insertConversation(AiConversation.open(foreign, V2PlatformTestFakes.SCHOOL_B,
                V2PlatformTestFakes.id(), "别校", true, T0));
        assertThatThrownBy(() -> service.startTurn(tenant, unverified,
                new AiApplicationService.AiTurnCommand(foreign, "turn-foreign-0001", "问题", "m", 100, false,
                        null, 5, wallet, null)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);

        ActiveTenant stranger = new ActiveTenant(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.SCHOOL_A, ActorRole.STUDENT, 1L, java.util.Set.of());
        assertThatThrownBy(() -> service.startTurn(stranger, unverified, command("turn-stranger-001")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("SSE 帧线格式可直接写响应流")
    void sseFrameWireFormat() {
        assertThat(AiGatewayPort.StreamChunk.delta("hi").sseFrame())
                .isEqualTo("event: delta\ndata: hi\n\n");
        assertThat(AiGatewayPort.StreamChunk.done().sseFrame())
                .isEqualTo("event: done\ndata: [DONE]\n\n");
        assertThat(AiGatewayPort.StreamChunk.done().terminal()).isTrue();
    }

    // ------------------------------------------------------------------ 辅助

    private AiApplicationService serviceWith(V2PlatformTestFakes.FakeAiGateway gateway) {
        SearchApplicationService search = new SearchApplicationService(es, mirror, access, events, clock,
                "v2-content-read");
        return new AiApplicationService(store, gateway, settlement, search, access, events, clock, POLICY);
    }

    private AiApplicationService serviceWith(AiRecordStore records, SettlementGateway payer) {
        SearchApplicationService search = new SearchApplicationService(es, mirror, access, events, clock,
                "v2-content-read");
        return new AiApplicationService(records, new V2PlatformTestFakes.FakeAiGateway(
                List.of(AiGatewayPort.StreamChunk.delta("answer"), AiGatewayPort.StreamChunk.done()),
                new AiGatewayPort.Usage(1_000, 500)), payer, search, access, events, clock, POLICY);
    }

    private void settlementWithBalance(long minor) {
        settlement.setBalance(wallet, minor);
    }

    /** 让 SearchDocument 构造集中在一个地方，避免各测试里字段写错。 */
    private static final class SearchDocumentFixture {

        private static void index(V2PlatformTestFakes.FakeSearchPort es, V2PlatformTestFakes.FakeMirrorStore mirror,
                                 PublicId contentId, long tenantId, PublicId authorId,
                                 VerificationStatus verification, Long authorSchool, String text, long engagement,
                                 Instant at) {
            SearchDocument doc = new SearchDocument(contentId, tenantId, authorId, verification, authorSchool,
                    V2PlatformTestFakes.POLICY_VERSION, false, text,
                    "[内容因学生认证策略不可见]", null, List.of(), "PUBLISHED", engagement, at, at);
            es.indexed.put(contentId, doc);
            mirror.upsert(doc);
        }
    }
}
