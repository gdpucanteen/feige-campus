package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOfferRepository;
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
 * 不让过期报价出现在列表里；接受后的有效期重设为接受时刻 + 2h。
 */
public class SecondhandOfferApplicationService {

    private static final int MAX_PAGE_SIZE = 100;

    private final SecondhandOfferRepository offers;
    private final SecondhandListingRepository listings;
    private final SecondhandListingApplicationService listingService;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;

    public SecondhandOfferApplicationService(SecondhandOfferRepository offers, SecondhandListingRepository listings,
                                             SecondhandListingApplicationService listingService,
                                             UnitOfWork unitOfWork, TimeProvider time) {
        this.offers = Objects.requireNonNull(offers, "offers");
        this.listings = Objects.requireNonNull(listings, "listings");
        this.listingService = Objects.requireNonNull(listingService, "listingService");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
    }

    public record OfferView(SecondhandOffer offer, String listingTitle, Money listingPrice) {
    }

    public record OfferPage(List<OfferView> items, String nextCursor, boolean hasMore) {
    }

    /**
     * 买家还价：商品必须在售且不是自己的；金额必须低于商品价；一人一商品只能有一张有效报价。
     */
    public OfferView makeOffer(ActiveTenant buyer, PublicId listingId, long amountMinor, String currency,
                               String message) {
        Objects.requireNonNull(buyer, "buyer");
        Objects.requireNonNull(listingId, "listingId");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            offers.expireStale(buyer.tenantId(), now);
            SecondhandListing listing = listingService.detail(buyer, listingId);
            if (listing.sellerId().equals(buyer.actorId())) {
                throw ErrorCode.VALIDATION_FAILED.of("不能对自己的商品还价");
            }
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
            SecondhandOffer offer = SecondhandOffer.request(PublicId.random(), buyer.tenantId(), listingId,
                    buyer.actorId(), listing.sellerId(), Money.ofMinor(amountMinor, normalizedCurrency), message, now);
            if (!offers.insert(offer)) {
                throw ErrorCode.CONFLICT.of("你对该商品已有进行中的还价，请先撤销或等待过期");
            }
            return new OfferView(offer, listing.title(), listing.price());
        });
    }

    /** 按租户读取报价（订单下单前校验用）：跨校/不存在 404。 */
    public SecondhandOffer find(ActiveTenant actor, PublicId offerId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(offerId, "offerId");
        return requireOffer(actor.tenantId(), offerId);
    }

    public OfferView accept(ActiveTenant seller, PublicId offerId) {
        return decide(seller, offerId, true);
    }

    public OfferView reject(ActiveTenant seller, PublicId offerId) {
        return decide(seller, offerId, false);
    }

    public OfferView cancel(ActiveTenant buyer, PublicId offerId) {
        Objects.requireNonNull(buyer, "buyer");
        Objects.requireNonNull(offerId, "offerId");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            SecondhandOffer current = requireOffer(buyer.tenantId(), offerId);
            SecondhandOffer next = current.cancel(buyer.actorId(), now);
            if (!offers.update(next, current.version(), SecondhandOffer.State.PENDING)) {
                throw ErrorCode.CONFLICT.of("还价已被处理，请刷新后重试");
            }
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

    private OfferView decide(ActiveTenant seller, PublicId offerId, boolean accept) {
        Objects.requireNonNull(seller, "seller");
        Objects.requireNonNull(offerId, "offerId");
        Instant now = time.now();
        return unitOfWork.inTransaction(() -> {
            SecondhandOffer current = requireOffer(seller.tenantId(), offerId);
            SecondhandOffer next = accept ? current.accept(seller.actorId(), now)
                    : current.reject(seller.actorId(), now);
            if (!offers.update(next, current.version(), SecondhandOffer.State.PENDING)) {
                throw ErrorCode.CONFLICT.of("还价已被处理，请刷新后重试");
            }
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
