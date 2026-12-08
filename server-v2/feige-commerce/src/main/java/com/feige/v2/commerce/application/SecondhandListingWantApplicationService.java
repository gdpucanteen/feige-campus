package com.feige.v2.commerce.application;

import java.util.Objects;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.SecondhandListingWantRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手商品"想要"用例（契约 {@code getSecondhandWantState} / {@code wantSecondhandListing} /
 * {@code unwantSecondhandListing}，V65 批次）。
 *
 * <p>"想要"是交易意图事实：同租户校验复用 {@link SecondhandListingApplicationService} 的
 * 404 口径——想要/查询要求商品对校内公开可见（走 {@code detail}，跨校 404、同校不可见 403），
 * 而取消想要只要求"本校存在"（走 {@code requireExists}，已下架也允许收回想取消），
 * 可见性判定不在这里复述第二份。
 *
 * <p>三条不可让的口径：
 * <ol>
 *   <li><b>只有 {@code ON_SALE} 商品可想要</b>（其余状态 {@code CONFLICT}）：想要是对
 *       "可买的现在"表达的意图，对着已售出/已下架商品积累想要数没有交易意义；</li>
 *   <li><b>卖家本人不能想要自己的商品</b>（{@code ACCESS_DENIED}）：没有交易意义的事实
 *       不允许制造，也不会通过"取消想要"反向确认卖家身份；</li>
 *   <li><b>重复想要与重复取消都幂等</b>：唯一键冲突返回当前状态而非报错，前端 Toggle
 *       不必先查后删；已下架商品也允许取消想要（weaknet 里挂着取消的用户不该被 409 卡住）。</li>
 * </ol>
 */
public class SecondhandListingWantApplicationService {

    private final SecondhandListingApplicationService listings;
    private final SecondhandListingWantRepository wants;
    private final com.feige.v2.kernel.time.TimeProvider time;
    private final java.util.function.LongFunction<SecondhandGlobalSettings.WantControls> controls;
    private final com.feige.v2.kernel.tx.UnitOfWork unitOfWork;
    private volatile com.feige.v2.contracts.access.ActionDecisionPort actionDecisions;

    public void setActionDecisions(com.feige.v2.contracts.access.ActionDecisionPort actionDecisions) {
        this.actionDecisions = Objects.requireNonNull(actionDecisions, "actionDecisions");
    }

    public SecondhandListingWantApplicationService(SecondhandListingApplicationService listings,
                                                   SecondhandListingWantRepository wants,
                                                   com.feige.v2.kernel.time.TimeProvider time) {
        this(listings, wants, time, tenantId -> SecondhandGlobalSettings.WantControls.defaults(),
                com.feige.v2.kernel.tx.UnitOfWork.passthrough());
    }

    public SecondhandListingWantApplicationService(SecondhandListingApplicationService listings,
                                                   SecondhandListingWantRepository wants,
                                                   com.feige.v2.kernel.time.TimeProvider time,
                                                   java.util.function.LongFunction<SecondhandGlobalSettings.WantControls> controls,
                                                   com.feige.v2.kernel.tx.UnitOfWork unitOfWork) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.wants = Objects.requireNonNull(wants, "wants");
        this.time = Objects.requireNonNull(time, "time");
        this.controls = Objects.requireNonNull(controls, "controls");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 契约 {@code SecondhandWantState}。 */
    public record WantState(PublicId listingId, boolean wanted, long wantCount) {

        public WantState {
            Objects.requireNonNull(listingId, "listingId");
        }
    }

    /** 表达"想要"。重复想要幂等返回当前状态（含已被并发方抢先登记的情形）。 */
    public WantState want(ActiveTenant actor, PublicId listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        SecondhandListing listing = listings.detail(actor, listingId);
        Invariant.check(listing.state() == SecondhandListing.State.ON_SALE, ErrorCode.CONFLICT,
                "只有正在出售的商品可以想要，当前状态: " + listing.state());
        Invariant.check(!listing.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED,
                "不能想要自己发布的商品");
        if (actionDecisions != null) {
            actionDecisions.require(actor, listingId, null,
                    com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_WANT);
        }
        return unitOfWork.inTransaction(() -> {
            SecondhandGlobalSettings.WantControls control = controls.apply(actor.tenantId());
            Invariant.check(control.enabled(), ErrorCode.CONFLICT, "当前租户已关闭想要功能");
            var admission = wants.reserveWant(actor.tenantId(), listingId, actor.actorId(), time.now(),
                    control.unlimited(), control.dailyLimit(), control.cooldownSeconds());
            if (admission == SecondhandListingWantRepository.Admission.COOLDOWN) {
                throw ErrorCode.CONFLICT.of("想要操作过于频繁，请稍后再试");
            }
            if (admission == SecondhandListingWantRepository.Admission.DAILY_LIMIT) {
                throw ErrorCode.CONFLICT.of("今日想要次数已达上限");
            }
            if (admission == SecondhandListingWantRepository.Admission.ALLOWED) {
                // 唯一键仍负责最后一道事实去重；事务失败会同时回滚频控租约。
                wants.insertWant(actor.tenantId(), listingId, actor.actorId(), time.now());
            }
            return new WantState(listingId, true, wants.countWant(actor.tenantId(), listingId));
        });
    }

    /**
     * 取消"想要"。不要求商品仍在售：已下架/已售出商品也允许取消——挂着的意图该能被收回，
     * 否则弱网里的取消请求会被 409 永久卡住。未想要时取消同样返回当前状态（幂等，不 404/409）。
     */
    public WantState unwant(ActiveTenant actor, PublicId listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        // 取消只要"本校存在"：商品已被下架（REMOVED）/进入审核也不该挡住收回想要
        // （不走 detail 的公开可见性，否则本校非卖家访客会被 403 永久卡住）。
        listings.requireExists(actor, listingId);
        wants.deleteWant(actor.tenantId(), listingId, actor.actorId());
        return new WantState(listingId, false, wants.countWant(actor.tenantId(), listingId));
    }

    /** 查询当前查看者的想要状态。 */
    public WantState stateOf(ActiveTenant actor, PublicId listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        listings.detail(actor, listingId);
        boolean wanted = wants.existsWant(actor.tenantId(), listingId, actor.actorId());
        return new WantState(listingId, wanted, wants.countWant(actor.tenantId(), listingId));
    }

    /**
     * 单条计数（detail/PATCH 响应的 wantCount）：可见性由同一请求内的详情用例裁决过，
     * 计数本身是公开事实，不再重复一次详情加载。列表路径走批量端口（{@code wantCountsIn}）。
     */
    public long countFor(ActiveTenant actor, PublicId listingId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(listingId, "listingId");
        return wants.countWant(actor.tenantId(), listingId);
    }
}
