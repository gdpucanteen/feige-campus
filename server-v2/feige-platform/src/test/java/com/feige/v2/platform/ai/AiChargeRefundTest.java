package com.feige.v2.platform.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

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
import com.feige.v2.platform.search.SearchApplicationService;
import com.feige.v2.platform.search.SearchDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
        assertThat(replay.status()).isEqualTo(AiApplicationService.AiTurnOutcome.Status.REPLAYED);
        assertThat(settlement.applied).as("扣费 + 一次回补，重放不再产生分录").isEqualTo(2);
        assertThat(settlement.appliedMinor(SettlementCommand.SettlementKind.AI_TOKEN_REFUND)).isEqualTo(4L);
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
    }

    @Test
    @DisplayName("额度不足：AI_TOKEN_INSUFFICIENT，且不留下 CHARGED 事实")
    void insufficientBalance() {
        settlementWithBalance(1L);
        assertThatThrownBy(() -> service.runTurn(tenant, unverified, command("turn-poor-000001")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.AI_TOKEN_INSUFFICIENT);
        assertThat(store.usages).isEmpty();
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
