package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.commerce.domain.policy.SecondhandTradeTiming;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOfferRepository;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 二手议价用例（V131）：买家还价、卖家接受/拒绝、买家撤销、双方查询。
 *
 * <p>有效期采用惰性收敛：每次读写前把本租户到期的 PENDING/ACCEPTED 批量置 EXPIRED，
 * 不让过期报价出现在列表里；接受后的有效期重设为接受时刻 + 接受窗口（默认 2h，V182 起按租户配置读）。
 *
 * <p>准入三闸（审查 P0-2，2026-11-06）：商品必须在售（{@code ON_SALE}）、买家必须已通过
 * 学生认证、写动作必须消费 {@code Idempotency-Key}（占键/业务/complete 同事务，
 * 重放口径与 {@code placeOrderInTx} 一致——同键同体重放返回首次事实，同键不同体
 * {@code IDEMPOTENT_KEY_REUSED}）。
 */
public class SecondhandOfferApplicationService {

    private static final int MAX_PAGE_SIZE = 100;

    private static final String ACTION_CREATE = "secondhand.offer.create";
    private static final String ACTION_ACCEPT = "secondhand.offer.accept";
    private static final String ACTION_REJECT = "secondhand.offer.reject";
    private static final String ACTION_CANCEL = "secondhand.offer.cancel";

    private final SecondhandOfferRepository offers;
    private final SecondhandListingRepository listings;
    private final SecondhandListingApplicationService listingService;
    private final StudentVerificationSnapshotPort verifications;
    private final IdempotentCommandRepository idempotency;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    /** 议价时限（V182）：可空 = 切片未装配时按领域默认 24h/2h，生产装配必接。 */
    private final SecondhandTradeTimingService timings;

    public SecondhandOfferApplicationService(SecondhandOfferRepository offers, SecondhandListingRepository listings,
                                             SecondhandListingApplicationService listingService,
                                             StudentVerificationSnapshotPort verifications,
                                             IdempotentCommandRepository idempotency,
                                             UnitOfWork unitOfWork, TimeProvider time) {
        this(offers, listings, listingService, verifications, idempotency, unitOfWork, time, null);
    }

    public SecondhandOfferApplicationService(SecondhandOfferRepository offers, SecondhandListingRepository listings,
                                             SecondhandListingApplicationService listingService,
                                             StudentVerificationSnapshotPort verifications,
                                             IdempotentCommandRepository idempotency,
                                             UnitOfWork unitOfWork, TimeProvider time,
                                             SecondhandTradeTimingService timings) {
        this.offers = Objects.requireNonNull(offers, "offers");
        this.listings = Objects.requireNonNull(listings, "listings");
        this.listingService = Objects.requireNonNull(listingService, "listingService");
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
        this.timings = timings;
    }

    /** 该租户当前生效的议价时限；未装配配置服务时退回领域默认（24h/2h）。 */
    private SecondhandTradeTiming timingOf(long tenantId) {
        return timings == null ? SecondhandTradeTiming.DEFAULTS : timings.settings(tenantId);
    }

    public record OfferView(SecondhandOffer offer, String listingTitle, Money listingPrice) {
    }

    public record OfferPage(List<OfferView> items, String nextCursor, boolean hasMore) {
        public OfferPage {
            // 读模型出站：调用方拿到的是副本，页面之外再 add/clear 不影响这一页的快照
            // （SpotBugs EI_EXPOSE_REP / EI_EXPOSE_REP2）。
            items = List.copyOf(items);
        }
    }

    /**
     * 买家还价：商品必须在售且不是自己的；金额必须低于商品价；买家必须已认证；
     * 一人一商品只能有一张有效报价；同键同体重放返回首次报价。
     */
    public OfferView makeOffer(ActiveTenant buyer, PublicId listingId, long amountMinor, String currency,
                               String message, IdempotencyKey key) {
        Objects.requireNonNull(buyer, "buyer");
        Objects.requireNonNull(listingId, "listingId");
        Objects.requireNonNull(key, "key");
        Instant now = time.now();
        String scopedKey = key.scopedTo(buyer.actorId(), ACTION_CREATE);
        String fingerprint = RequestFingerprint.of(listingId, amountMinor, currency, message);
        return unitOfWork.inTransaction(() -> {
            Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
            if (existing.isPresent()) {
                Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                        "同一幂等键的还价仍在执行中，请以同一键重试");
                RequestFingerprint.requireSame(existing.get(), fingerprint);
                return view(requireOffer(buyer.tenantId(), existing.get().resultId()));
            }
            offers.expireStale(buyer.tenantId(), now);
            SecondhandListing listing = listingService.detail(buyer, listingId);
            // 闸一（P0-2）：还价是对"可买的现在"的出价；LOCKED/SOLD 上积累的报价没有交易意义，
            // 与 want 用例同一口径（"只有 ON_SALE 可以想要"）。
            Invariant.check(listing.state() == SecondhandListing.State.ON_SALE, ErrorCode.CONFLICT,
                    "只有正在出售的商品可以还价，当前状态: " + listing.state());
            if (listing.sellerId().equals(buyer.actorId())) {
                throw ErrorCode.VALIDATION_FAILED.of("不能对自己的商品还价");
            }
            // 闸二（P0-2）：议价是购买链路的准入动作，与下单同一认证口径。
            SecondhandCertificationGuard.requireCertifiedBuyer(verifications, buyer, "making an offer");
            if (amountMinor <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("还价金额必须为正（最小货币单位分）");
            }
            if (amountMinor >= listing.price().minor()) {
                throw ErrorCode.VALIDATION_FAILED.of("还价必须低于商品价 " + listing.price().minor()
                        + " 分；按原价购买请直接下单");
            }
            String normalizedCurrency = currency == null || currency.isBlank()
                    ? listing.price().currency() : currency.trim().toUpperCase(java.util.Locale.ROOT);
            if (!normalizedCurrency.equals(listing.price().currency())) {
                throw ErrorCode.VALIDATION_FAILED.of("还价币种必须与商品一致: " + listing.price().currency());
            }
            if (offers.findActive(buyer.tenantId(), listingId, buyer.actorId()).isPresent()) {
                throw ErrorCode.CONFLICT.of("你对该商品已有进行中的还价，请先撤销或等待过期");
            }
            // 闸三（P0-2）：占键先行（resultId 预生成），业务失败靠同事务回滚清占位，
            // 崩溃后同键重放指向同一条报价。
            PublicId offerId = PublicId.random();
            if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, buyer.actorId(),
                    buyer.tenantId(), ACTION_CREATE, offerId, now, null, fingerprint))) {
                throw ErrorCode.CONFLICT.of("同一幂等键的还价仍在执行中，请以同一键重试");
            }
            SecondhandOffer offer = SecondhandOffer.request(offerId, buyer.tenantId(), listingId,
                    buyer.actorId(), listing.sellerId(), Money.ofMinor(amountMinor, normalizedCurrency), message,
                    timingOf(buyer.tenantId()).offerTtl(), now);
            if (!offers.insert(offer)) {
                throw ErrorCode.CONFLICT.of("你对该商品已有进行中的还价，请先撤销或等待过期");
            }
            idempotency.complete(scopedKey, offerId, now);
            return new OfferView(offer, listing.title(), listing.price());
        });
    }

    /** 按租户读取报价（订单下单前校验用）：跨校/不存在 404。 */
    public SecondhandOffer find(ActiveTenant actor, PublicId offerId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(offerId, "offerId");
        return requireOffer(actor.tenantId(), offerId);
    }

    public OfferView accept(ActiveTenant seller, PublicId offerId, IdempotencyKey key) {
        return decide(seller, offerId, true, ACTION_ACCEPT, key);
    }

    public OfferView reject(ActiveTenant seller, PublicId offerId, IdempotencyKey key) {
        return decide(seller, offerId, false, ACTION_REJECT, key);
    }

    public OfferView cancel(ActiveTenant buyer, PublicId offerId, IdempotencyKey key) {
        Objects.requireNonNull(buyer, "buyer");
        Objects.requireNonNull(offerId, "offerId");
        Objects.requireNonNull(key, "key");
        String scopedKey = key.scopedTo(buyer.actorId(), ACTION_CANCEL);
        String fingerprint = RequestFingerprint.of(offerId);
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Optional<IdempotentCommandRepository.Claim> existing = idempotency.lookup(scopedKey);
            if (existing.isPresent()) {
                Invariant.check(existing.get().completed(), ErrorCode.CONFLICT,
                        "同一幂等键的撤销仍在执行中，请以同一键重试");
                RequestFingerprint.requireSame(existing.get(), fingerprint);
                return view(requireOffer(buyer.tenantId(), existing.get().resultId()));
            }
            SecondhandOffer current = requireOffer(buyer.tenantId(), offerId);
            SecondhandOffer next = current.cancel(buyer.actorId(), now);
            if (!offers.update(next, current.version(), SecondhandOffer.State.PENDING)) {
                throw ErrorCode.CONFLICT.of("还价已被处理，请刷新后重试");
            }
            if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, buyer.actorId(),
                    buyer.tenantId(), ACTION_CANCEL, offerId, now, null, fingerprint))) {
                throw ErrorCode.CONFLICT.of("同一幂等键的撤销仍在执行中，请以同一键重试");
            }
            idempotency.complete(scopedKey, offerId, now);
            return view(next);
        });
    }

    public OfferPage mine(ActiveTenant buyer, SecondhandOffer.State state, PublicId cursor, int limit) {
        return page(buyer, state, cursor, limit, true);
    }

    public OfferPage received(ActiveTenant seller, SecondhandOffer.State state, PublicId cursor, int limit) {
        return page(seller, state, cursor, limit, false);
    }

    /** 订单消费入口：校验报价属于该买家/商品/金额且 ACCEPTED 未过期；真正的 CAS 在订单事务内。 */
    public SecondhandOffer requireAcceptedForOrder(long tenantId, PublicId offerId, PublicId listingId,
                                                   PublicId buyerId, Money amount, Instant now) {
        SecondhandOffer offer = requireOffer(tenantId, offerId);
        if (!offer.buyerId().equals(buyerId) || !offer.listingId().equals(listingId)) {
            throw ErrorCode.VALIDATION_FAILED.of("还价与本次下单的商品/买家不一致");
        }
        if (!offer.amount().equals(amount)) {
            throw ErrorCode.VALIDATION_FAILED.of("下单金额必须等于已接受的还价金额");
        }
        if (offer.expired(now)) {
            throw ErrorCode.CONFLICT.of("还价已过期，请重新还价");
        }
        if (offer.state() != SecondhandOffer.State.ACCEPTED) {
            throw ErrorCode.CONFLICT.of("还价尚未被卖家接受，不能用于下单");
        }
        return offer;
    }

    /**
     * 在订单事务内消费报价；失败由调用方回滚整单。传入的 {@code offer} 必须是
     * {@link #requireAcceptedForOrder} 读到的同一份（版本用于 CAS）。
     */
    public void consume(SecondhandOffer offer, PublicId orderId, Instant now) {
        Objects.requireNonNull(offer, "offer");
        // 幂等重放：同一报价已被同一订单消费 ⇒ 这次是弱网/幂等键重试，不是重复下单。
        if (offer.state() == SecondhandOffer.State.CONSUMED) {
            if (offer.orderId() != null && offer.orderId().equals(orderId)) {
                return;
            }
            throw ErrorCode.CONFLICT.of("该还价已被其他订单使用");
        }
        SecondhandOffer consumed = offer.consume(orderId, now);
        if (!offers.update(consumed, offer.version(), SecondhandOffer.State.ACCEPTED)) {
            throw ErrorCode.CONFLICT.of("还价已被其他下单使用，请刷新后重试");
        }
    }

    /** 订单事务内消费报价（用服务时钟）；幂等重放同单不重复写。 */
    public void consumeForOrder(SecondhandOffer offer, PublicId orderId) {
        consume(offer, orderId, time.now());
    }

    private OfferView decide(ActiveTenant seller, PublicId offerId, boolean accept, String action,
                             IdempotencyKey key) {
        Objects.requireNonNull(seller, "seller");
        Objects.requireNonNull(offerId, "offerId");
        Objects.requireNonNull(key, "key");
        String scopedKey = key.scopedTo(seller.actorId(), action);
        String fingerprint = RequestFingerprint.of(offerId);
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            Optional<IdempotentCommandRepository.Claim> replay = idempotency.lookup(scopedKey);
            if (replay.isPresent()) {
                Invariant.check(replay.get().completed(), ErrorCode.CONFLICT,
                        "同一幂等键的操作仍在执行中，请以同一键重试");
                RequestFingerprint.requireSame(replay.get(), fingerprint);
                return view(requireOffer(seller.tenantId(), replay.get().resultId()));
            }
            SecondhandOffer current = requireOffer(seller.tenantId(), offerId);
            // 接受议价前校验商品仍在售（2026-11-07 联动缺口）：商品已被卖家下架/被其他买家锁单时，
            // 接受一条悬空报价会让买家看到"还价被接受"却永远下不了单。拒绝路径不挡（拒绝一个已死报价是合法收尾）。
            if (accept) {
                SecondhandListing listing = listings
                        .findByIdInTenant(current.listingId(), seller.tenantId())
                        .orElseThrow(() -> ErrorCode.CONFLICT.of("商品已下架，无法接受还价"));
                Invariant.check(listing.state() == SecondhandListing.State.ON_SALE, ErrorCode.CONFLICT,
                        "商品当前状态 " + listing.state() + "，无法接受还价");
            }
            SecondhandOffer next = accept
                    ? current.accept(seller.actorId(), now, timingOf(seller.tenantId()).acceptedTtl())
                    : current.reject(seller.actorId(), now);
            if (!offers.update(next, current.version(), SecondhandOffer.State.PENDING)) {
                throw ErrorCode.CONFLICT.of("还价已被处理，请刷新后重试");
            }
            if (!idempotency.tryClaim(new IdempotentCommandRepository.Claim(scopedKey, seller.actorId(),
                    seller.tenantId(), action, offerId, now, null, fingerprint))) {
                throw ErrorCode.CONFLICT.of("同一幂等键的操作仍在执行中，请以同一键重试");
            }
            idempotency.complete(scopedKey, offerId, now);
            return view(next);
        });
    }

    private OfferPage page(ActiveTenant actor, SecondhandOffer.State state, PublicId cursor, int limit,
                           boolean asBuyer) {
        Objects.requireNonNull(actor, "actor");
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
        return unitOfWork.inTransaction(() -> {
            offers.expireStale(actor.tenantId(), time.now());
            CursorPage<SecondhandOffer> page = asBuyer
                    ? offers.pageForBuyer(actor.tenantId(), actor.actorId(), state, cursor, limit)
                    : offers.pageForSeller(actor.tenantId(), actor.actorId(), state, cursor, limit);
            List<OfferView> items = page.items().stream().map(this::view).toList();
            return new OfferPage(items, page.nextCursor(), page.hasMore());
        });
    }

    private OfferView view(SecondhandOffer offer) {
        Optional<SecondhandListing> listing = listings.findByIdInTenant(offer.listingId(), offer.tenantId());
        return new OfferView(offer, listing.map(SecondhandListing::title).orElse(null),
                listing.map(SecondhandListing::price).orElse(null));
    }

    private SecondhandOffer requireOffer(long tenantId, PublicId offerId) {
        return offers.findById(tenantId, offerId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("还价不存在或不属于当前学校"));
    }

}
