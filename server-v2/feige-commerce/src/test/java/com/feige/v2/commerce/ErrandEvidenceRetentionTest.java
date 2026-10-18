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
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ErrandEvidenceRepository;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * 跑腿证据保留期收口（P2-34）。
 *
 * <p>修的是"承诺不执行"：{@code errand_evidence.expires_at} 在提交时就按
 * {@code evidenceRetentionDays} 写好、{@code visibility} 恒写 {@code PARTICIPANTS}，
 * 但这两个字段此前全仓零读取点。本类覆盖收口后的两条独立防线：
 * <ul>
 *   <li><b>读路径</b>（{@link ErrandEvidenceService#visibleEvidence}）自己判保留期与可见范围——
 *       后台 worker 没跑或跑挂也不会漏放；</li>
 *   <li><b>后台收窄</b>（{@link ErrandEvidenceService#restrictExpiredEvidence}）把到期行落成
 *       {@code visibility = ADMIN} 的可查询事实，让"这条过期了"不用靠时间戳重新推演。</li>
 * </ul>
 *
 * <p>另有一条纪律性断言：收窄循环遇到 CAS 冲突<b>跳过并继续</b>，遇到其它错误码<b>上抛</b>——
 * 把真实故障吞成"本轮没有可收窄的行"会让问题静默。
 */
@DisplayName("跑腿证据保留期：读路径过滤 + 后台收窄 + CAS 冲突语义")
class ErrandEvidenceRetentionTest {

    private static final long TENANT = 77L;
    private static final Instant T0 = Instant.parse("2026-10-01T08:00:00Z");
    /** 保留期 30 天，售后窗口 7 天（保留不得短于售后）。 */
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

    private final PublicId publisherId = PublicId.random();
    private final PublicId riderId = PublicId.random();
    private final PublicId campusId = PublicId.random();

    private final ErrandEvidenceService service = new ErrandEvidenceService(orders, evidence, media,
            idempotency, identifiers, time, UnitOfWork.passthrough());

    private final ActiveTenant publisher = new ActiveTenant(publisherId, TENANT, TENANT, ActorRole.STUDENT, 1L,
            Set.of());
    private final ActiveTenant outsider = new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT,
            1L, Set.of());

    // ------------------------------------------------------------------ 领域谓词

    @Test
    @DisplayName("到期判定：到点即过期，差一点不算；判据是 now 而不是时钟来源")
    void expiryBoundaryIsInclusiveOfTheDeadline() {
        Instant deadline = T0.plus(Duration.ofDays(30));
        ErrandEvidence row = row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS, deadline,
                ErrandEvidenceStatus.ACCEPTED);

        assertThat(row.expiredAt(deadline.minusNanos(1))).as("差 1 纳秒不算过期").isFalse();
        assertThat(row.expiredAt(deadline)).as("恰好到点即过期").isTrue();
        assertThat(row.expiredAt(deadline.plusSeconds(1))).isTrue();
        assertThat(row.visibleToParticipantsAt(deadline.minusNanos(1))).isTrue();
        assertThat(row.visibleToParticipantsAt(deadline)).isFalse();
    }

    @Test
    @DisplayName("历史行没有保留期承诺（expires_at 为 null）不得被当成过期")
    void missingDeadlineNeverExpires() {
        ErrandEvidence historical = row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS, null,
                ErrandEvidenceStatus.ACCEPTED);

        assertThat(historical.expiredAt(T0.plus(Duration.ofDays(3_650)))).as("缺席不是过期").isFalse();
        assertThat(historical.visibleToParticipantsAt(T0.plus(Duration.ofDays(3_650)))).isTrue();
    }

    @Test
    @DisplayName("可见范围与保留期是两回事：授权面仍写着参与方、保留期未到，两者都对才可见")
    void visibilityAndRetentionAreJudgedSeparately() {
        ErrandEvidence narrowed = row(PublicId.random(), ErrandEvidence.VISIBILITY_ADMIN,
                T0.plus(Duration.ofDays(365)), ErrandEvidenceStatus.ACCEPTED);
        assertThat(narrowed.expiredAt(T0)).isFalse();
        assertThat(narrowed.visibleToParticipantsAt(T0)).as("授权已收窄，保留期再长也不可见").isFalse();

        ErrandEvidence restricted = narrowed.restrictedToAdmin(narrowed.version() + 1, T0);
        assertThat(restricted.visibility()).isEqualTo(ErrandEvidence.VISIBILITY_ADMIN);
        assertThat(restricted.version()).isEqualTo(narrowed.version() + 1);
        assertThat(restricted.updatedAt()).isEqualTo(T0);
        assertThat(restricted.createdAt()).as("收窄不是重建：登记时刻不动").isEqualTo(narrowed.createdAt());
        assertThat(restricted.expiresAt()).as("保留期不因收窄改变").isEqualTo(narrowed.expiresAt());
        assertThat(restricted.capturedAt()).isEqualTo(narrowed.capturedAt());
        assertThat(restricted.mediaSha256()).isEqualTo(narrowed.mediaSha256());
        assertThat(restricted.status()).isEqualTo(narrowed.status());
    }

    // ------------------------------------------------------------------ 读路径

    @Test
    @DisplayName("参与方视角：过期行与 ADMIN 收窄行都不出现；管理员全量历史仍在")
    void participantViewHidesExpiredWhileAdminHistoryKeepsThem() {
        PublicId orderId = openOrder();
        Instant expiredAt = T0.minusSeconds(1);
        ErrandEvidence live = insert(row(orderId, ErrandEvidence.VISIBILITY_PARTICIPANTS,
                T0.plus(Duration.ofDays(10)), ErrandEvidenceStatus.ACCEPTED));
        ErrandEvidence expired = insert(row(orderId, ErrandEvidence.VISIBILITY_PARTICIPANTS, expiredAt,
                ErrandEvidenceStatus.ACCEPTED));
        ErrandEvidence narrowed = insert(row(orderId, ErrandEvidence.VISIBILITY_ADMIN,
                T0.plus(Duration.ofDays(10)), ErrandEvidenceStatus.ACCEPTED));
        ErrandEvidence rejected = insert(row(orderId, ErrandEvidence.VISIBILITY_PARTICIPANTS,
                T0.plus(Duration.ofDays(10)), ErrandEvidenceStatus.REJECTED));

        assertThat(service.visibleEvidence(TENANT, orderId, publisher))
                .as("过期、已收窄、未合格三类都不可见")
                .extracting(ErrandEvidence::id)
                .containsExactly(live.id());
        assertThat(service.allEvidence(TENANT, orderId))
                .as("管理员历史一条不少（收窄只改可见范围，删记录会让争议无从追责）")
                .extracting(ErrandEvidence::id)
                .containsExactlyInAnyOrder(live.id(), expired.id(), narrowed.id(), rejected.id());
    }

    @Test
    @DisplayName("读路径不依赖后台是否跑过：时钟走过保留期后，参与方立刻看不到（worker 未运行）")
    void participantViewFiltersWithoutAnyBackgroundRun() {
        PublicId orderId = openOrder();
        PublicId rowId = insert(row(orderId, ErrandEvidence.VISIBILITY_PARTICIPANTS,
                T0.plus(Duration.ofDays(30)), ErrandEvidenceStatus.ACCEPTED)).id();

        assertThat(service.visibleEvidence(TENANT, orderId, publisher)).hasSize(1);
        time.set(T0.plus(Duration.ofDays(30)));
        assertThat(service.visibleEvidence(TENANT, orderId, publisher))
                .as("收窄从未执行过，读路径自己把它挡掉").isEmpty();
        assertThat(evidence.findById(TENANT, rowId).orElseThrow().visibility())
                .as("读路径只负责看不见，不负责改数据").isEqualTo(ErrandEvidence.VISIBILITY_PARTICIPANTS);
        assertThat(service.allEvidence(TENANT, orderId)).hasSize(1);
    }

    @Test
    @DisplayName("非参与方看证据仍被拒（保留期过滤不得顺手放宽授权）")
    void retentionFilterDoesNotLoosenAuthorization() {
        PublicId orderId = openOrder();
        insert(row(orderId, ErrandEvidence.VISIBILITY_PARTICIPANTS, T0.plus(Duration.ofDays(10)),
                ErrandEvidenceStatus.ACCEPTED));

        assertThatThrownBy(() -> service.visibleEvidence(TENANT, orderId, outsider))
                .isInstanceOf(V2Exception.class)
                .extracting(thrown -> ((V2Exception) thrown).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
    }

    // ------------------------------------------------------------------ 后台收窄

    @Test
    @DisplayName("收窄只动「已过期且仍写着参与方可见」的行；版本 +1、可见范围落 ADMIN")
    void restrictNarrowsOnlyExpiredParticipantRows() {
        Instant expiredAt = T0.minus(Duration.ofDays(1));
        ErrandEvidence first = insert(row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS, expiredAt,
                ErrandEvidenceStatus.ACCEPTED));
        ErrandEvidence second = insert(row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS,
                expiredAt.plusSeconds(60), ErrandEvidenceStatus.PENDING));
        ErrandEvidence alreadyNarrowed = insert(row(PublicId.random(), ErrandEvidence.VISIBILITY_ADMIN,
                expiredAt, ErrandEvidenceStatus.ACCEPTED));
        ErrandEvidence stillLive = insert(row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS,
                T0.plus(Duration.ofDays(1)), ErrandEvidenceStatus.ACCEPTED));
        ErrandEvidence noDeadline = insert(row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS, null,
                ErrandEvidenceStatus.ACCEPTED));

        // 当前时钟就是 T0：两条 participated 行的 expiresAt 都落在 T0 之前，所以都该被收窄，
        // 而 stillLive（T0+1d）与 noDeadline（null）两条必须原样留着。
        assertThat(service.restrictExpiredEvidence(10)).as("两条到期参与方行").isEqualTo(2);

        assertThat(narrowed(first)).isTrue();
        assertThat(narrowed(second)).isTrue();
        assertThat(evidence.findById(TENANT, alreadyNarrowed.id()).orElseThrow().visibility())
                .as("已收窄过的不重复处理（谓词里 visibility 条件的意义）")
                .isEqualTo(ErrandEvidence.VISIBILITY_ADMIN);
        assertThat(evidence.findById(TENANT, alreadyNarrowed.id()).orElseThrow().version())
                .as("未命中的行版本不动").isEqualTo(alreadyNarrowed.version());
        assertThat(evidence.findById(TENANT, stillLive.id()).orElseThrow().visibility())
                .isEqualTo(ErrandEvidence.VISIBILITY_PARTICIPANTS);
        assertThat(evidence.findById(TENANT, noDeadline.id()).orElseThrow().visibility())
                .as("没有保留期承诺的历史行不得被收窄掉").isEqualTo(ErrandEvidence.VISIBILITY_PARTICIPANTS);
    }

    @Test
    @DisplayName("收窄是幂等的：第二轮扫不到已收窄的行，返回 0 且不再写库")
    void restrictIsIdempotentAcrossRounds() {
        Instant expiredAt = T0.minus(Duration.ofDays(2));
        ErrandEvidence first = insert(row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS, expiredAt,
                ErrandEvidenceStatus.ACCEPTED));
        ErrandEvidence second = insert(row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS,
                expiredAt.plusSeconds(30), ErrandEvidenceStatus.ACCEPTED));

        assertThat(service.restrictExpiredEvidence(10)).isEqualTo(2);
        long firstVersion = evidence.findById(TENANT, first.id()).orElseThrow().version();
        long secondVersion = evidence.findById(TENANT, second.id()).orElseThrow().version();

        assertThat(service.restrictExpiredEvidence(10)).as("第二轮没有可收窄的行").isZero();
        assertThat(evidence.findById(TENANT, first.id()).orElseThrow().version()).isEqualTo(firstVersion);
        assertThat(evidence.findById(TENANT, second.id()).orElseThrow().version()).isEqualTo(secondVersion);
    }

    @Test
    @DisplayName("单轮批量上限：limit 之外的到期行留给下一轮，不会被静默丢掉")
    void restrictHonoursTheScanLimit() {
        for (int i = 0; i < 3; i++) {
            insert(row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS,
                    T0.minus(Duration.ofDays(3)).plusSeconds(i), ErrandEvidenceStatus.ACCEPTED));
        }

        assertThat(service.restrictExpiredEvidence(2)).isEqualTo(2);
        assertThat(service.restrictExpiredEvidence(2)).as("剩下的那一轮还看得见").isEqualTo(1);
        assertThat(service.restrictExpiredEvidence(2)).isZero();
    }

    @Test
    @DisplayName("非法批量在扫库之前就被拒（不得把 limit=0 变成「无事可做」的静默成功）")
    void restrictRejectsNonPositiveLimit() {
        for (int limit : new int[] {0, -1}) {
            assertThatThrownBy(() -> service.restrictExpiredEvidence(limit))
                    .isInstanceOf(V2Exception.class)
                    .extracting(thrown -> ((V2Exception) thrown).errorCode())
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
    }

    // ------------------------------------------------------------------ CAS 冲突语义

    @Test
    @DisplayName("收窄遇 CAS 冲突：跳过该行继续处理其余，计数不含被跳过的那条")
    void restrictSkipsOptimisticConflictsAndKeepsGoing() {
        ErrandEvidence a = row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS,
                T0.minus(Duration.ofDays(1)), ErrandEvidenceStatus.ACCEPTED);
        ErrandEvidence conflicted = row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS,
                T0.minus(Duration.ofDays(1)), ErrandEvidenceStatus.ACCEPTED);
        ErrandEvidence c = row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS,
                T0.minus(Duration.ofDays(1)), ErrandEvidenceStatus.ACCEPTED);
        List<ErrandEvidence> attempted = new java.util.ArrayList<>();

        ErrandEvidenceService scripted = serviceWithRepository(scriptedRepository(List.of(a, conflicted, c),
                next -> {
                    attempted.add(next);
                    if (next.id().equals(conflicted.id())) {
                        throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("这一行已被另一个副本收窄过");
                    }
                    return next;
                }));

        assertThat(scripted.restrictExpiredEvidence(10)).as("冲突行不计入，也不中断整批").isEqualTo(2);
        assertThat(attempted).as("三条都被尝试过——冲突不是提前退出").hasSize(3);
    }

    @Test
    @DisplayName("收窄遇非冲突错误码：原样上抛，不吞成「本轮没有可收窄的行」")
    void restrictPropagatesNonConflictFailures() {
        ErrandEvidence a = row(PublicId.random(), ErrandEvidence.VISIBILITY_PARTICIPANTS,
                T0.minus(Duration.ofDays(1)), ErrandEvidenceStatus.ACCEPTED);
        ErrandEvidenceService scripted = serviceWithRepository(scriptedRepository(List.of(a),
                next -> {
                    throw ErrorCode.INTERNAL_ERROR.of("存储层故障");
                }));

        Throwable thrown = catchThrowable(() -> scripted.restrictExpiredEvidence(10));
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    @DisplayName("收窄用当前时钟做谓词：过期判定不采信调用方传进来的时刻")
    void restrictScansWithTheCurrentClock() {
        List<Instant> scannedAt = new java.util.ArrayList<>();
        ErrandEvidenceService scripted = serviceWithRepository(scriptedRepository(List.of(), next -> next,
                scannedAt::add));
        time.set(T0.plus(Duration.ofDays(45)));

        scripted.restrictExpiredEvidence(7);

        assertThat(scannedAt).containsExactly(T0.plus(Duration.ofDays(45)));
    }

    // ------------------------------------------------------------------ 夹具

    /** 开一张真聚合（PAID 之前），只用作 {@code visibleEvidence} 的订单事实源。 */
    private PublicId openOrder() {
        PublicId orderId = PublicId.random();
        ErrandOrder order = ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, TENANT,
                "E" + orderId.value().substring(0, 13), publisherId, campusId, 1, 800,
                T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofHours(6)), "一号宿舍楼", "图书馆",
                "CATERING", null, null, Money.ofCnyMinor(1_500L), POLICY, T0));
        orders.put(order);
        return orderId;
    }

    private ErrandEvidence row(PublicId orderId, String visibility, Instant expiresAt,
                              ErrandEvidenceStatus status) {
        return new ErrandEvidence(PublicId.random(), TENANT, orderId, ErrandEvidenceStage.PICKUP,
                PublicId.random(), riderId, T0.minusSeconds(120), "sha256-fixture", status,
                status == ErrandEvidenceStatus.REJECTED ? "机审拒绝" : null, visibility, expiresAt, 1L, T0, T0);
    }

    private ErrandEvidence insert(ErrandEvidence value) {
        assertThat(evidence.insert(value)).as("夹具写入不得撞唯一键").isTrue();
        return value;
    }

    private boolean narrowed(ErrandEvidence before) {
        ErrandEvidence after = evidence.findById(TENANT, before.id()).orElseThrow();
        return ErrandEvidence.VISIBILITY_ADMIN.equals(after.visibility())
                && after.version() == before.version() + 1
                && after.updatedAt().equals(T0);
    }

    private ErrandEvidenceService serviceWithRepository(ErrandEvidenceRepository repository) {
        return new ErrandEvidenceService(orders, repository, media, idempotency, identifiers, time,
                UnitOfWork.passthrough());
    }

    /**
     * 脚本化仓储：只实现保留期循环真正用到的方法。
     *
     * <p>其余方法一律抛 {@link UnsupportedOperationException}——不是"顺手填上"，而是声明
     * "本用例不覆盖那些路径"。这样将来若有人在循环里新增一次仓储调用，用例会立刻失败而不是
     * 悄悄依赖一个从未被断言的替身行为。
     *
     * @param candidates {@code scanExpiredParticipants} 返回的候选（顺序即处理顺序）
     * @param onUpdate   每次 {@code update} 的行为；抛异常即模拟该行的失败
     * @param onScan     可选的扫描时刻观察点（收尾参数传 {@code null} 即可）
     */
    private static ErrandEvidenceRepository scriptedRepository(List<ErrandEvidence> candidates,
                                                               Function<ErrandEvidence, ErrandEvidence> onUpdate) {
        return scriptedRepository(candidates, onUpdate, null);
    }

    private static ErrandEvidenceRepository scriptedRepository(List<ErrandEvidence> candidates,
                                                               Function<ErrandEvidence, ErrandEvidence> onUpdate,
                                                               java.util.function.Consumer<Instant> onScan) {
        return new ErrandEvidenceRepository() {

            @Override
            public List<ErrandEvidence> scanExpiredParticipants(Instant now, int limit) {
                if (onScan != null) {
                    onScan.accept(now);
                }
                return candidates.stream().limit(limit).toList();
            }

            @Override
            public ErrandEvidence update(ErrandEvidence value) {
                return onUpdate.apply(value);
            }

            @Override
            public boolean insert(ErrandEvidence value) {
                throw new UnsupportedOperationException("不在保留期收口路径上");
            }

            @Override
            public Optional<ErrandEvidence> findById(long tenantId, PublicId evidenceId) {
                throw new UnsupportedOperationException("不在保留期收口路径上");
            }

            @Override
            public Optional<ErrandEvidence> findByMedia(long tenantId, PublicId orderId, PublicId mediaId) {
                throw new UnsupportedOperationException("不在保留期收口路径上");
            }

            @Override
            public boolean existsForMedia(PublicId mediaId) {
                throw new UnsupportedOperationException("不在保留期收口路径上");
            }

            @Override
            public List<ErrandEvidence> findByOrder(long tenantId, PublicId orderId, ErrandEvidenceStage stage) {
                throw new UnsupportedOperationException("不在保留期收口路径上");
            }

            @Override
            public int countAccepted(long tenantId, PublicId orderId, ErrandEvidenceStage stage,
                                     PublicId riderId) {
                throw new UnsupportedOperationException("不在保留期收口路径上");
            }

            @Override
            public CursorPage<ErrandEvidence> scanByReviewStatus(long tenantId, ErrandEvidenceStage stage,
                                                                 String reviewStatus, String cursor, int limit) {
                throw new UnsupportedOperationException("不在保留期收口路径上");
            }

            @Override
            public List<ErrandEvidence> scanPending(int limit) {
                throw new UnsupportedOperationException("不在保留期收口路径上");
            }
        };
    }
}
