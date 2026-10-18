package com.feige.v2.commerce;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ErrandEvidenceRepository;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * 跑腿证据审核回写（ER-4）。
 *
 * <p>修的是"状态永不推进"：证据在提交时按媒体<b>当时</b>的审核事实定状态——媒体尚未过审就落
 * {@code PENDING}。此后媒体审核（机器扫描或人工台）出结论时全仓没有回写点，于是
 * {@code PENDING} 永不推进、{@code REJECTED} 永不产生；REQUIRED 策略下阶段门槛永远不满足、
 * 订单卡死。本类覆盖回写的三态口径与纪律：
 * <ul>
 *   <li><b>推进</b>：媒体已过审 → {@code ACCEPTED}；审核拒绝/已删除/对象不存在 → {@code REJECTED}；</li>
 *   <li><b>不伪装</b>：媒体仍在扫描（既未通过也未拒绝）→ 保持 {@code PENDING}，绝不提前放行；</li>
 *   <li><b>纪律</b>：幂等（第二轮扫不到已回写的行）、限批、非法 limit 先拒、
 *       CAS 冲突跳过并继续、非冲突错误原样上抛。</li>
 * </ul>
 */
@DisplayName("跑腿证据审核回写：三态口径 + 幂等 + CAS 纪律")
class ErrandEvidenceReconciliationTest {

    private static final long TENANT = 88L;
    private static final Instant T0 = Instant.parse("2026-10-02T08:00:00Z");
    private static final ErrandFulfillmentPolicy POLICY = new ErrandFulfillmentPolicy(3,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            30, 48, 5, 30, 7, false);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();
    private final CommerceFakes.ErrandEvidence evidence = new CommerceFakes.ErrandEvidence();
    private final CommerceFakes.EvidenceMedia media = new CommerceFakes.EvidenceMedia();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();

    private final PublicId riderId = PublicId.random();

    private final ErrandEvidenceService service = new ErrandEvidenceService(orders, evidence, media,
            idempotency, identifiers, time, UnitOfWork.passthrough());

    private final ActiveTenant rider = new ActiveTenant(riderId, TENANT, TENANT, ActorRole.STUDENT, 1L, Set.of());

    // ------------------------------------------------------------------ 三态口径

    @Test
    @DisplayName("媒体已过审 → PENDING 证据推进为 ACCEPTED（版本 +1、原因清空）")
    void approvesWhenMediaModerationPasses() {
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-approved");
        ErrandEvidence pending = insert(pendingRow(mediaId));

        assertThat(service.reconcilePendingEvidence(10)).isEqualTo(1);

        ErrandEvidence after = evidence.findById(TENANT, pending.id()).orElseThrow();
        assertThat(after.status()).isEqualTo(ErrandEvidenceStatus.ACCEPTED);
        assertThat(after.rejectReason()).isNull();
        assertThat(after.version()).isEqualTo(pending.version() + 1);
        assertThat(after.updatedAt()).isEqualTo(T0);
        assertThat(after.createdAt()).as("回写不是重建：登记时刻不动").isEqualTo(pending.createdAt());
    }

    @Test
    @DisplayName("媒体审核拒绝 → 证据 REJECTED 且写明原因")
    void rejectsWhenMediaModerationRejects() {
        PublicId mediaId = PublicId.random();
        media.publishRejected(TENANT, mediaId, riderId, "sha256-rejected");
        ErrandEvidence pending = insert(pendingRow(mediaId));

        assertThat(service.reconcilePendingEvidence(10)).isEqualTo(1);

        ErrandEvidence after = evidence.findById(TENANT, pending.id()).orElseThrow();
        assertThat(after.status()).isEqualTo(ErrandEvidenceStatus.REJECTED);
        assertThat(after.rejectReason()).isNotBlank();
    }

    @Test
    @DisplayName("媒体已删除 → 证据 REJECTED")
    void rejectsWhenMediaDeleted() {
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-deleted", true, true);
        ErrandEvidence pending = insert(pendingRow(mediaId));

        assertThat(service.reconcilePendingEvidence(10)).isEqualTo(1);

        assertThat(evidence.findById(TENANT, pending.id()).orElseThrow().status())
                .isEqualTo(ErrandEvidenceStatus.REJECTED);
    }

    @Test
    @DisplayName("媒体对象不存在（跨租户/被物理删）→ 证据 REJECTED，不留悬空 PENDING")
    void rejectsWhenMediaFactsMissing() {
        ErrandEvidence pending = insert(pendingRow(PublicId.random()));

        assertThat(service.reconcilePendingEvidence(10)).isEqualTo(1);

        assertThat(evidence.findById(TENANT, pending.id()).orElseThrow().status())
                .isEqualTo(ErrandEvidenceStatus.REJECTED);
    }

    @Test
    @DisplayName("媒体仍在扫描（既未通过也未拒绝）→ 保持 PENDING，绝不伪装合格")
    void keepsPendingWhileModerationUndecided() {
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-scanning", false, false);
        ErrandEvidence pending = insert(pendingRow(mediaId));

        assertThat(service.reconcilePendingEvidence(10)).as("判不出来就不写").isZero();

        ErrandEvidence after = evidence.findById(TENANT, pending.id()).orElseThrow();
        assertThat(after.status()).isEqualTo(ErrandEvidenceStatus.PENDING);
        assertThat(after.version()).as("没回写就不涨版本").isEqualTo(pending.version());
    }

    @Test
    @DisplayName("审核后台改判后下一轮能跟上：拒绝 → 复核通过 → 证据从 REJECTED 变 ACCEPTED 需人工补拍，不回改")
    void doesNotReopenAlreadyDecidedRows() {
        PublicId mediaId = PublicId.random();
        media.publishRejected(TENANT, mediaId, riderId, "sha256-x");
        ErrandEvidence pending = insert(pendingRow(mediaId));

        assertThat(service.reconcilePendingEvidence(10)).isEqualTo(1);
        assertThat(evidence.findById(TENANT, pending.id()).orElseThrow().status())
                .isEqualTo(ErrandEvidenceStatus.REJECTED);

        // 媒体随后被改判为通过，但证据已落 REJECTED：扫描谓词只看 PENDING，不回头改历史结论。
        media.approve(mediaId);
        assertThat(service.reconcilePendingEvidence(10)).isZero();
        assertThat(evidence.findById(TENANT, pending.id()).orElseThrow().status())
                .as("已裁决的证据不被回改（补拍新媒体才是出口）").isEqualTo(ErrandEvidenceStatus.REJECTED);
    }

    // ------------------------------------------------------------------ 幂等 / 限批 / 非法入参

    @Test
    @DisplayName("幂等：第二轮扫不到已回写的行，返回 0 且不再写库")
    void reconcileIsIdempotentAcrossRounds() {
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-a");
        ErrandEvidence pending = insert(pendingRow(mediaId));

        assertThat(service.reconcilePendingEvidence(10)).isEqualTo(1);
        long version = evidence.findById(TENANT, pending.id()).orElseThrow().version();

        assertThat(service.reconcilePendingEvidence(10)).as("第二轮没有可回写的行").isZero();
        assertThat(evidence.findById(TENANT, pending.id()).orElseThrow().version()).isEqualTo(version);
    }

    @Test
    @DisplayName("单轮批量上限：limit 之外的行留给下一轮，不会被静默丢掉")
    void honoursTheScanLimit() {
        for (int i = 0; i < 3; i++) {
            PublicId mediaId = PublicId.random();
            media.publish(TENANT, mediaId, riderId, "sha256-" + i);
            insert(pendingRow(mediaId));
        }

        assertThat(service.reconcilePendingEvidence(2)).isEqualTo(2);
        assertThat(service.reconcilePendingEvidence(2)).as("剩下的那一轮还看得见").isEqualTo(1);
        assertThat(service.reconcilePendingEvidence(2)).isZero();
    }

    @Test
    @DisplayName("非法批量在扫库之前就被拒（不得把 limit=0 变成「无事可做」的静默成功）")
    void rejectsNonPositiveLimit() {
        for (int limit : new int[] {0, -1}) {
            assertThatThrownBy(() -> service.reconcilePendingEvidence(limit))
                    .isInstanceOf(V2Exception.class)
                    .extracting(thrown -> ((V2Exception) thrown).errorCode())
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
    }

    // ------------------------------------------------------------------ CAS 纪律

    @Test
    @DisplayName("回写遇 CAS 冲突：跳过该行继续处理其余，计数不含被跳过的那条")
    void skipsOptimisticConflictsAndKeepsGoing() {
        PublicId firstMedia = PublicId.random();
        PublicId conflictMedia = PublicId.random();
        PublicId thirdMedia = PublicId.random();
        media.publish(TENANT, firstMedia, riderId, "sha256-1");
        media.publish(TENANT, conflictMedia, riderId, "sha256-2");
        media.publish(TENANT, thirdMedia, riderId, "sha256-3");
        ErrandEvidence a = pendingRow(firstMedia);
        ErrandEvidence conflicted = pendingRow(conflictMedia);
        ErrandEvidence c = pendingRow(thirdMedia);
        List<ErrandEvidence> attempted = new java.util.ArrayList<>();

        ErrandEvidenceService scripted = serviceWithRepository(scriptedRepository(List.of(a, conflicted, c),
                next -> {
                    attempted.add(next);
                    if (next.id().equals(conflicted.id())) {
                        throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("这一行已被另一个副本回写过");
                    }
                    return next;
                }));

        assertThat(scripted.reconcilePendingEvidence(10)).as("冲突行不计入，也不中断整批").isEqualTo(2);
        assertThat(attempted).as("三条都被尝试过——冲突不是提前退出").hasSize(3);
    }

    @Test
    @DisplayName("回写遇非冲突错误码：原样上抛，不吞成「本轮没有可回写的行」")
    void propagatesNonConflictFailures() {
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-x");
        ErrandEvidence a = pendingRow(mediaId);
        ErrandEvidenceService scripted = serviceWithRepository(scriptedRepository(List.of(a),
                next -> {
                    throw ErrorCode.INTERNAL_ERROR.of("存储层故障");
                }));

        Throwable thrown = catchThrowable(() -> scripted.reconcilePendingEvidence(10));
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    @DisplayName("非 PENDING 行永不被回写：仓储谓词放宽也拦在服务层（防御分支）")
    void neverRewritesDecidedRowsEvenIfRepositoryIsLoose() {
        PublicId mediaId = PublicId.random();
        media.publish(TENANT, mediaId, riderId, "sha256-x");
        ErrandEvidence accepted = new ErrandEvidence(PublicId.random(), TENANT, PublicId.random(),
                ErrandEvidenceStage.PICKUP, mediaId, riderId, T0.minusSeconds(60), "sha256-x",
                ErrandEvidenceStatus.ACCEPTED, null, ErrandEvidence.VISIBILITY_PARTICIPANTS,
                T0.plus(Duration.ofDays(30)), 1L, T0, T0);
        List<ErrandEvidence> attempted = new java.util.ArrayList<>();

        ErrandEvidenceService scripted = serviceWithRepository(scriptedRepository(List.of(accepted),
                next -> {
                    attempted.add(next);
                    return next;
                }));

        assertThat(scripted.reconcilePendingEvidence(10)).isZero();
        assertThat(attempted).as("终态行不进 update").isEmpty();
    }

    // ------------------------------------------------------------------ 批量取事实（N+1 收口）

    @Test
    @DisplayName("整批媒体事实一次取回：不得逐条 findFacts（旧实现每轮 200 条=200 次跨上下文查询）")
    void fetchesMediaFactsInOneBatch() {
        PublicId firstMedia = PublicId.random();
        PublicId secondMedia = PublicId.random();
        media.publish(TENANT, firstMedia, riderId, "sha256-batch-1");
        media.publish(TENANT, secondMedia, riderId, "sha256-batch-2");
        insert(pendingRow(firstMedia));
        insert(pendingRow(secondMedia));
        CountingBatchMedia counting = new CountingBatchMedia(media);
        ErrandEvidenceService batching = new ErrandEvidenceService(orders, evidence, counting, idempotency,
                identifiers, time, UnitOfWork.passthrough());

        assertThat(batching.reconcilePendingEvidence(10)).isEqualTo(2);
        assertThat(counting.batchCalls).as("整批只查一次媒体上下文").isEqualTo(1);
        assertThat(counting.singleCalls).as("不得回退到逐条 N+1").isZero();
    }

    // ------------------------------------------------------------------ 夹具

    /** 记录单条/批量调用次数的媒体端口包装（批量方法默认实现会逐条委托，故单独计数）。 */
    private static final class CountingBatchMedia implements com.feige.v2.commerce.port.ErrandEvidenceMediaPort {

        private final CommerceFakes.EvidenceMedia delegate;
        private int singleCalls;
        private int batchCalls;

        CountingBatchMedia(CommerceFakes.EvidenceMedia delegate) {
            this.delegate = delegate;
        }

        @Override
        public MediaFacts requireUsableEvidence(long tenantId, PublicId mediaId, PublicId uploaderId) {
            return delegate.requireUsableEvidence(tenantId, mediaId, uploaderId);
        }

        @Override
        public Optional<MediaFacts> findFacts(long tenantId, PublicId mediaId) {
            singleCalls++;
            return delegate.findFacts(tenantId, mediaId);
        }

        @Override
        public java.util.Map<PublicId, MediaFacts> findFactsBatch(long tenantId,
                                                                  java.util.Collection<PublicId> mediaIds) {
            batchCalls++;
            return delegate.findFactsBatch(tenantId, mediaIds);
        }
    }

    private ErrandEvidence pendingRow(PublicId mediaId) {
        return new ErrandEvidence(PublicId.random(), TENANT, PublicId.random(), ErrandEvidenceStage.PICKUP,
                mediaId, riderId, T0.minusSeconds(120), "sha256-pending", ErrandEvidenceStatus.PENDING, null,
                ErrandEvidence.VISIBILITY_PARTICIPANTS, T0.plus(Duration.ofDays(30)), 1L, T0, T0);
    }

    private ErrandEvidence insert(ErrandEvidence value) {
        assertThat(evidence.insert(value)).as("夹具写入不得撞唯一键").isTrue();
        return value;
    }

    private ErrandEvidenceService serviceWithRepository(ErrandEvidenceRepository repository) {
        return new ErrandEvidenceService(orders, repository, media, idempotency, identifiers, time,
                UnitOfWork.passthrough());
    }

    /**
     * 脚本化仓储：只实现审核回写真正用到的方法，其余一律抛 {@link UnsupportedOperationException}
     * ——声明"本用例不覆盖那些路径"，将来若回写循环新增一次仓储调用，用例会立刻失败而不是悄悄依赖
     * 一个从未被断言的替身行为。
     */
    private static ErrandEvidenceRepository scriptedRepository(List<ErrandEvidence> candidates,
                                                               Function<ErrandEvidence, ErrandEvidence> onUpdate) {
        return new ErrandEvidenceRepository() {

            @Override
            public List<ErrandEvidence> scanPending(int limit) {
                return candidates.stream().limit(limit).toList();
            }

            @Override
            public ErrandEvidence update(ErrandEvidence value) {
                return onUpdate.apply(value);
            }

            @Override
            public boolean insert(ErrandEvidence value) {
                throw new UnsupportedOperationException("不在审核回写路径上");
            }

            @Override
            public Optional<ErrandEvidence> findById(long tenantId, PublicId evidenceId) {
                throw new UnsupportedOperationException("不在审核回写路径上");
            }

            @Override
            public Optional<ErrandEvidence> findByMedia(long tenantId, PublicId orderId, PublicId mediaId) {
                throw new UnsupportedOperationException("不在审核回写路径上");
            }

            @Override
            public boolean existsForMedia(PublicId mediaId) {
                throw new UnsupportedOperationException("不在审核回写路径上");
            }

            @Override
            public List<ErrandEvidence> findByOrder(long tenantId, PublicId orderId, ErrandEvidenceStage stage) {
                throw new UnsupportedOperationException("不在审核回写路径上");
            }

            @Override
            public int countAccepted(long tenantId, PublicId orderId, ErrandEvidenceStage stage,
                                     PublicId riderId) {
                throw new UnsupportedOperationException("不在审核回写路径上");
            }

            @Override
            public CursorPage<ErrandEvidence> scanByReviewStatus(long tenantId, ErrandEvidenceStage stage,
                                                                 String reviewStatus, String cursor, int limit) {
                throw new UnsupportedOperationException("不在审核回写路径上");
            }

            @Override
            public List<ErrandEvidence> scanExpiredParticipants(Instant now, int limit) {
                throw new UnsupportedOperationException("不在审核回写路径上");
            }
        };
    }
}
