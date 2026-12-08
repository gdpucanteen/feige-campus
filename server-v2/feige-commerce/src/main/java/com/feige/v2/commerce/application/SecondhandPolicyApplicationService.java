package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.PublishDecision;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandMembershipEntitlementRepository;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import java.util.List;

/**
 * 二手准入与额度策略（执行文档 §0/§4.1/§4.3）：
 * <ul>
 *   <li>发布、编辑、上架、购买、私聊、议价、下单、支付、交付、售后、评价入口统一调用
 *       {@link #requireCertified}；策略只读可信认证上下文与服务端状态，请求体不参与判定；</li>
 *   <li>配额口径服务端唯一解释：在线计数 + 配置额度 + 会员加成 + 毕业季覆盖，前端只渲染决策；</li>
 *   <li>配置读取失败必须让操作失败（fail-closed）——涉及权限与收费的操作不允许拿未知默认值放行。
 *       只有"租户从未配置过"（读不到行）才使用 {@link SecondhandGlobalSettings#defaults()}；
 *       这是文档登记过的初始口径，不是未知默认值。</li>
 * </ul>
 */
public class SecondhandPolicyApplicationService {

    private final SecondhandListingRepository listings;
    private final SecondhandGlobalSettingRepository settingsStore;
    private final SecondhandMembershipEntitlementRepository entitlements;
    private final StudentVerificationSnapshotPort verifications;
    private final TimeProvider time;

    public SecondhandPolicyApplicationService(SecondhandListingRepository listings,
                                              SecondhandGlobalSettingRepository settingsStore,
                                              SecondhandMembershipEntitlementRepository entitlements,
                                              StudentVerificationSnapshotPort verifications,
                                              TimeProvider time) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.settingsStore = Objects.requireNonNull(settingsStore, "settingsStore");
        this.entitlements = Objects.requireNonNull(entitlements, "entitlements");
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 校园二手总开关热读桥（2026-11-15 外显缺口补齐）：装配层把
     * {@code commerce.secondhandPublishEnabled}（ForumSettingRegistry）桥进来；
     * 未装配（单测直构）恒 true——与"未配置即默认开放"的服务端口径一致。
     */
    private volatile java.util.function.BooleanSupplier publishEnabledSupplier = () -> true;

    public void setPublishEnabledSupplier(java.util.function.BooleanSupplier supplier) {
        this.publishEnabledSupplier = supplier == null ? () -> true : supplier;
    }

    /** 契约 {@code SecondhandPublishPolicy} 新外显的开关事实。 */
    public record PublishSwitches(boolean publishEnabled, boolean reviewRequired) {
    }

    /**
     * 发布页两枚开关（2026-11-15 外显缺口补齐）：
     * <ul>
     *   <li>{@code publishEnabled}——校园总开关，false = 发布统一拒绝，前端前置禁用表单；</li>
     *   <li>{@code reviewRequired}——审核开关，true = 发布进 REVIEWING，前端预提示。</li>
     * </ul>
     * 总开关读失败按关闭处理（fail-closed，与发布命令闸同一口径）；审核开关随全局设置读取。
     */
    public PublishSwitches publishSwitches(long tenantId) {
        boolean publishEnabled;
        try {
            publishEnabled = publishEnabledSupplier.getAsBoolean();
        } catch (RuntimeException failure) {
            publishEnabled = false;
        }
        // reviewRequired 是预提示（advisory）：设置读失败不拖垮整个 policy 端点，
        // 降级为"不提示"——发布命令闸仍会在服务端按 REVIEWING 语义强制走审核，不会漏放。
        boolean reviewRequired;
        try {
            reviewRequired = resolve(tenantId).settings().moderation().reviewEnabled();
        } catch (RuntimeException failure) {
            reviewRequired = false;
        }
        return new PublishSwitches(publishEnabled, reviewRequired);
    }

    private com.feige.v2.contracts.access.ActionDecisionPort actions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actions) {
        this.actions = Objects.requireNonNull(actions);
    }

    // ------------------------------------------------------------------ 查询

    /** 发布资格决策（契约 {@code GET /api/v2/secondhand/publish-policy}）。 */
    public PublishDecision.Result publishPolicy(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        StudentVerificationSnapshotPort.Snapshot snapshot = verifications.snapshot(actor.actorId(),
                actor.tenantId());
        boolean admitted;
        if (actions == null) {
            admitted = snapshot.certifiedAt(actor.tenantId());
        } else {
            actions.require(actor, null, null, com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_PUBLISH);
            admitted = true;
        }
        return PublishDecision.evaluate(snapshot.status(), admitted, onlineCount(actor),
                settings(actor.tenantId()), activeEntitlement(actor), time.now());
    }

    /** 上架后只复核在线配额，重上架有独立学校动作。 */
    boolean exceedsOnlineQuota(ActiveTenant actor) {
        var quota = settings(actor.tenantId()).effectiveQuotaAt(time.now());
        var member = activeEntitlement(actor);
        return !quota.unlimited() && onlineCount(actor) > quota.freeQuota() + (member == null ? 0 : member.bonusQuota());
    }

    /** 当前生效配置（读不到行 = 未配置，返回文档默认口径）。 */
    public SecondhandGlobalSettings settings(long tenantId) {
        return resolve(tenantId).settings();
    }

    // ------------------------------------------------------------------ 准入

    /**
     * 认证准入：未认证/Pending/过期/撤销一律拒绝并返回结构化错误码，前端据此弹认证引导。
     *
     * @param action 动作名，仅用于错误消息定位入口
     */
    public void requireCertified(ActiveTenant actor, String action) {
        Objects.requireNonNull(actor, "actor");
        StudentVerificationSnapshotPort.Snapshot snapshot = verifications.snapshot(actor.actorId(),
                actor.tenantId());
        if (snapshot.certifiedAt(actor.tenantId())) {
            return;
        }
        verificationError(snapshot.status(), action);
    }

    /** 发布准入：认证 + 额度。额度超限按配置决定是"引导买会员"还是直接拒绝。 */
    public PublishDecision.Result assertCanPublish(ActiveTenant actor) {
        if (actions == null) requireCertified(actor, "发布二手商品");
        PublishDecision.Result decision = publishPolicy(actor);
        if (!decision.canPublish()) {
            if ("MEMBERSHIP_REQUIRED".equals(decision.reasonCode())) {
                throw ErrorCode.QUOTA_EXCEEDED.of("免费在线额度已用完（" + decision.onlineCount() + "/"
                        + decision.effectiveQuota() + "），购买会员可继续发布");
            }
            throw ErrorCode.QUOTA_EXCEEDED.of("在线商品数已达额度上限（" + decision.onlineCount() + "/"
                    + decision.effectiveQuota() + "）");
        }
        return decision;
    }

    /**
     * 会员到期/额度回落影响预览（执行文档 §8.8"提前通知"）：只读，不做任何处理动作。
     * 口径：回落后的免费额度（毕业季窗口覆盖）；受影响清单 = 在线商品从旧到新超出
     * "免费额度 + keepRecentN 扩底"的部分；KEEP_ALL 策略恒为空（全部保留豁免）。
     */
    public ExpiryPreview expiryPreview(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        SecondhandGlobalSettings settings = settings(actor.tenantId());
        Instant now = time.now();
        var entitlement = entitlements.findActive(actor.tenantId(), actor.actorId(), now).orElse(null);
        Instant expiresAt = entitlement == null ? Instant.EPOCH : entitlement.expiresAt();
        long onlineCount = onlineCount(actor);

        SecondhandGlobalSettings.EffectiveQuota effective = settings.effectiveQuotaAt(now);
        int freeQuotaAfter = effective.freeQuota();
        var handling = settings.expiryHandling();
        boolean delist = handling.overQuotaStrategy() == SecondhandGlobalSettings.ExpiryHandling.Strategy.DELIST_OLDEST;
        int retained = freeQuotaAfter + (delist ? handling.keepRecentN() : 0);
        // "免费不限制"口径下没有回落、没有超额：预览受影响清单必须为空（与下架守卫同一口径）。
        long over = effective.unlimited() ? 0 : Math.max(0, onlineCount - retained);

        // 契约口径：KEEP_ALL(全部保留豁免)恒为空——只有 DELIST_OLDEST 才有"将受影响清单"
        List<ExpiryAffected> affected = over == 0 || !delist ? List.of()
                : listings.findOnlineBySellerOrdered(actor.tenantId(), actor.actorId(),
                        (int) Math.min(over, 20)).stream()
                        .map(listing -> new ExpiryAffected(listing.listingId(), listing.title(),
                                listing.state(), listing.createdAt()))
                        .toList();
        return new ExpiryPreview(handling.overQuotaStrategy().name(), expiresAt, freeQuotaAfter, onlineCount,
                affected);
    }

    /** 契约 {@code SecondhandExpiryPreview} 的领域形状（affected 有界 20，从旧到新）。 */
    public record ExpiryPreview(String strategy, Instant membershipExpiresAt, int freeQuotaAfterExpiry,
                                long onlineCount, List<ExpiryAffected> affected) {

        public ExpiryPreview {
            Objects.requireNonNull(strategy, "strategy");
            Objects.requireNonNull(membershipExpiresAt, "membershipExpiresAt");
            Objects.requireNonNull(affected, "affected");
            affected = List.copyOf(affected);
        }
    }

    public record ExpiryAffected(PublicId id, String title,
                                 SecondhandListing.State state, Instant createdAt) {

        public ExpiryAffected {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(createdAt, "createdAt");
        }
    }

    // ------------------------------------------------------------------ 内部

    private long onlineCount(ActiveTenant actor) {
        return listings.countOnlineBySeller(actor.tenantId(), actor.actorId());
    }

    private SecondhandMembershipEntitlementRepository.Entitlement activeEntitlement(ActiveTenant actor) {
        return entitlements.findActive(actor.tenantId(), actor.actorId(), time.now()).orElse(null);
    }

    /** 读不到行 = 该租户从未配置：返回文档默认口径。行存在则原样返回；读失败由仓储异常向上传播。 */
    private SecondhandGlobalSettingRepository.Saved resolve(long tenantId) {
        Optional<SecondhandGlobalSettingRepository.Saved> saved = settingsStore.find(tenantId);
        if (saved.isPresent()) {
            return saved.get();
        }
        return new SecondhandGlobalSettingRepository.Saved(0, SecondhandGlobalSettings.defaults(),
                SYSTEM_PROVISIONER, Instant.EPOCH);
    }

    /** 系统初始化者：默认口径展示用的占位操作者，与超时任务系统账号同一治理口径。 */
    public static final com.feige.v2.kernel.id.PublicId SYSTEM_PROVISIONER =
            com.feige.v2.kernel.id.PublicId.parse("01988880-8888-7000-8000-0000000000c0");

    private static void verificationError(VerificationStatus status, String action) {
        ErrorCode code = switch (status) {
            case PENDING -> ErrorCode.STUDENT_VERIFICATION_PENDING;
            case REJECTED -> ErrorCode.STUDENT_VERIFICATION_REJECTED;
            case EXPIRED -> ErrorCode.STUDENT_VERIFICATION_EXPIRED;
            case REVOKED -> ErrorCode.STUDENT_VERIFICATION_REVOKED;
            default -> ErrorCode.STUDENT_VERIFICATION_REQUIRED;
        };
        throw code.of(action + "需要完成学生认证（当前状态 " + status + "）");
    }
}
