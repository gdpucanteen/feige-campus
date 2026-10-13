package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.ErrandEvidenceMediaPort;
import com.feige.v2.commerce.port.ErrandEvidenceRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 阶段证据服务：提交、评估、可见性。
 *
 * <p>校验链条（任一失败整体拒绝，不留半提交）：订单快照策略（{@code DISABLED} 即拒绝上传）→
 * 媒体归属（上传人=提交人、同租户、审核通过、未删除/隔离）→ 跨订单复用拒绝 → 张数上限 →
 * 拍摄时刻新鲜度（现场拍摄语义）。评估结论独立于媒体对象状态：媒体被拒 ⇒ 证据 REJECTED；
 * provider 超时 ⇒ 停留 PENDING，不得视为合格。REJECTED 只能补拍新媒体，原证据不被覆盖。
 */
public class ErrandEvidenceService {

    static final String ACTION_SUBMIT = "errand.evidence.submit";

    /** 拍摄时刻与服务端时钟的最大偏差（现场拍摄语义：提交的不是相册旧图的时间戳）。 */
    static final Duration CAPTURED_AT_MAX_SKEW = Duration.ofMinutes(10);

    private final ErrandOrderRepository orders;
    private final ErrandEvidenceRepository evidence;
    private final ErrandEvidenceMediaPort media;
    private final com.feige.v2.commerce.port.IdempotentCommandRepository idempotency;
    private final com.feige.v2.commerce.port.OrderNumberGenerator identifiers;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public ErrandEvidenceService(ErrandOrderRepository orders,
                                 ErrandEvidenceRepository evidence,
                                 ErrandEvidenceMediaPort media,
                                 com.feige.v2.commerce.port.IdempotentCommandRepository idempotency,
                                 com.feige.v2.commerce.port.OrderNumberGenerator identifiers,
                                 TimeProvider time,
                                 UnitOfWork unitOfWork) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.media = Objects.requireNonNull(media, "media");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    public record EvidenceSubmission(long tenantId, PublicId orderId, ErrandEvidenceStage stage,
                                     List<PublicId> mediaIds, Instant capturedAt, String traceId) {
        public EvidenceSubmission {
            mediaIds = List.copyOf(mediaIds);
        }
    }

    /**
     * 策略评估结论：{@code transitionMayContinue} 回答"该阶段证据是否满足推进门槛"；
     * {@code rejectionReasons} 是面向骑手的稳定原因（词表化的 reason code），不泄漏内部规则细节。
     */
    public record EvidenceEvaluation(ErrandEvidencePolicy policy, int acceptedCount, int missingCount,
                                     List<String> rejectionReasons, boolean transitionMayContinue) {
        public EvidenceEvaluation {
            rejectionReasons = List.copyOf(rejectionReasons);
        }
    }

    public EvidenceEvaluation submit(EvidenceSubmission command, ActiveTenant actor, IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        actor.requireSameTenant(command.tenantId());
        return unitOfWork.inTransaction(() -> submitInTx(command, actor, idempotencyKey));
    }

    private EvidenceEvaluation submitInTx(EvidenceSubmission command, ActiveTenant actor,
                                          IdempotencyKey idempotencyKey) {
        String scopedKey = idempotencyKey.scopedTo(actor.actorId(), ACTION_SUBMIT);
        Optional<com.feige.v2.commerce.port.IdempotentCommandRepository.Claim> existing =
                idempotency.lookup(scopedKey);
        if (existing.isPresent()) {
            Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                    "同一幂等键的证据提交仍在处理中，请以同一键重试");
            return evaluate(command.tenantId(), command.orderId(), command.stage());
        }
        List<PublicId> mediaIds = List.copyOf(new LinkedHashSet<>(command.mediaIds()));
        Invariant.check(!mediaIds.isEmpty(), ErrorCode.VALIDATION_FAILED, "证据提交缺少媒体");
        PublicId claimId = identifiers.nextPublicId();
        Invariant.check(idempotency.tryClaim(new com.feige.v2.commerce.port.IdempotentCommandRepository.Claim(
                        scopedKey, actor.actorId(), command.tenantId(), ACTION_SUBMIT, claimId, time.now(), null)),
                ErrorCode.CONFLICT, "证据提交正在处理中，请以同一幂等键重试");

        ErrandOrder order = orders.findByIdInTenant(command.orderId(), command.tenantId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + command.orderId()));
        ErrandEvidencePolicy policy = order.policy().evidenceFor(command.stage());
        Invariant.check(policy.acceptsUploads(), ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED,
                "该订单" + stageLabel(command.stage()) + "照片策略为 DISABLED，不允许上传");

        if (command.capturedAt() != null) {
            Instant now = time.now();
            Invariant.check(!command.capturedAt().isAfter(now.plusSeconds(60))
                            && !command.capturedAt().isBefore(now.minus(CAPTURED_AT_MAX_SKEW)),
                    ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED, "拍摄时刻不在可信窗口内，疑似相册旧图");
        }

        int acceptedBefore = evidence.countAccepted(command.tenantId(), order.orderId(), command.stage());
        List<ErrandEvidence> staged = new ArrayList<>();
        Instant now = time.now();
        Instant expiresAt = now.plusSeconds(Duration.ofDays(order.policy().evidenceRetentionDays()).toSeconds());
        for (PublicId mediaId : mediaIds) {
            Invariant.check(evidence.findByMedia(command.tenantId(), order.orderId(), mediaId).isEmpty(),
                    ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED, "媒体已作为本订单证据登记，请勿重复提交");
            Invariant.check(!evidence.existsForMedia(mediaId), ErrorCode.ERRAND_EVIDENCE_NOT_OWNED,
                    "媒体已被其他订单证据引用，禁止跨订单复用");
            ErrandEvidenceMediaPort.MediaFacts facts = media.requireUsableEvidence(command.tenantId(), mediaId,
                    actor.actorId());
            ErrandEvidenceStatus status = facts.moderationApproved() && !facts.deleted()
                    ? ErrandEvidenceStatus.ACCEPTED : ErrandEvidenceStatus.PENDING;
            staged.add(new ErrandEvidence(identifiers.nextPublicId(), command.tenantId(), order.orderId(),
                    command.stage(), mediaId, actor.actorId(), command.capturedAt(), facts.sha256(), status,
                    null, ErrandEvidence.VISIBILITY_PARTICIPANTS, expiresAt, 1L, now, now));
        }
        Invariant.check(acceptedBefore + staged.size() <= policy.maxCount(),
                ErrorCode.ERRAND_EVIDENCE_POLICY_VIOLATED,
                "证据张数超出快照上限 " + policy.maxCount() + "（已有 " + acceptedBefore + "）");
        staged.forEach(evidence::insert);
        idempotency.complete(scopedKey, order.orderId(), time.now());
        return evaluate(command.tenantId(), command.orderId(), command.stage());
    }

    public EvidenceEvaluation evaluate(long tenantId, PublicId orderId, ErrandEvidenceStage stage) {
        ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
        ErrandEvidencePolicy policy = order.policy().evidenceFor(stage);
        int accepted = evidence.countAccepted(tenantId, orderId, stage);
        int missing = 0;
        List<String> reasons = new ArrayList<>();
        if (policy.requirement() == com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement.REQUIRED
                && accepted < policy.minCount()) {
            missing = policy.minCount() - accepted;
            reasons.add(ErrandEvidenceStatus.MISSING.name());
        }
        boolean mayContinue = policy.satisfied(accepted);
        return new EvidenceEvaluation(policy, accepted, missing, reasons, mayContinue);
    }

    /**
     * 用户/骑手可见证据：只返回合格（ACCEPTED）记录；管理员走 {@link #allEvidence}。
     *
     * <p><b>过滤在读路径上独立成立，不依赖后台回收是否跑过</b>：{@code visibility}（授权面）与
     * {@code expiresAt}（承诺的保留期）都在这里判一次。此前这两个字段写了却从不被读——
     * 保留期承诺不执行、可见范围形同虚设（ADMIN 与 PARTICIPANTS 无差别）。
     * 把判据放在读路径上，{@code ErrandEvidenceRetentionWorker} 没跑或跑挂时也不会漏放。
     */
    public List<ErrandEvidence> visibleEvidence(long tenantId, PublicId orderId, ActiveTenant viewer) {
        ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
        boolean participant = order.publisherId().equals(viewer.actorId())
                || (order.riderId() != null && order.riderId().equals(viewer.actorId()));
        Invariant.check(participant || viewer.role().administrative(), ErrorCode.ACCESS_DENIED,
                "只有订单参与方可以查看证据");
        Instant now = time.now();
        return evidence.findByOrder(tenantId, orderId, null).stream()
                .filter(ErrandEvidence::qualified)
                .filter(item -> item.visibleToParticipantsAt(now))
                .toList();
    }

    /** 管理员完整历史（含 REJECTED/PENDING 与拒绝原因）；调用方负责 capability 与审计。 */
    public List<ErrandEvidence> allEvidence(long tenantId, PublicId orderId) {
        return evidence.findByOrder(tenantId, orderId, null);
    }

    /**
     * 过保留期的证据收窄到仅管理员可见（P2-34），返回本轮收窄条数。
     *
     * <p>为什么要有这个后台动作，既然 {@link #visibleEvidence} 已经按 {@code expiresAt} 过滤了：
     * 读路径的过滤只保证"看不到"，但<b>数据里没有留下为什么看不到</b>——管理员事后翻看会以为
     * 这条证据本来就不对参与方开放。扫描把 {@code visibility} 落成 ADMIN，
     * 让"这条过期了"成为可查询的事实，而不是要靠时间戳重新推演。
     *
     * <p>收窄用 CAS（{@code expectVersion}）：多副本并发时只有一个副本的版本号对得上，
     * 另一个的更新返回 false，跳过——不会重复计数，也不会把别人的并发修改覆盖掉。
     *
     * <p><b>本轮不做媒体字节的回收</b>：证据的 {@code mediaId} 指向媒体上下文的媒体对象，
     * 其物理回收由媒体域的回收期规则决定（见 {@code MediaReclaimWorker}）。让证据过期直接删媒体
     * 会把"证据保留期"与"媒体回收期"两套承诺混成一套——同一张图可能同时被别的订单引用（虽然
     * 提交时禁止跨订单复用，但媒体本身可以属于其他场景）。两者各自到期、各自收敛。
     */
    public int restrictExpiredEvidence(int limit) {
        Invariant.check(limit > 0, ErrorCode.VALIDATION_FAILED, "扫描批量必须为正");
        Instant now = time.now();
        int restricted = 0;
        for (ErrandEvidence candidate : evidence.scanExpiredParticipants(now, limit)) {
            ErrandEvidence next = candidate.restrictedToAdmin(candidate.version() + 1, now);
            try {
                evidence.update(next);
                restricted++;
            } catch (com.feige.v2.kernel.error.V2Exception conflict) {
                // 版本对不上 = 这一行已被并发修改（另一个副本收窄过、或参与方刚提交了补充）。
                // 跳过它，不是本轮该处理的；整批扫描不该因为一行冲突而停下。
                // 其它错误码照常上抛：把真实故障吞成"本轮没有可收窄的行"会让问题静默。
                if (conflict.errorCode() != ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                    throw conflict;
                }
            }
        }
        return restricted;
    }

    private static String stageLabel(ErrandEvidenceStage stage) {
        return stage == ErrandEvidenceStage.PICKUP ? "取货" : "送达";
    }
}
