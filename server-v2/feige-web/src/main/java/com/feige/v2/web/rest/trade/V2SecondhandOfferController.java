package com.feige.v2.web.rest.trade;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandOfferApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandOffer;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手议价（契约 {@code /api/v2/secondhand/offers**}）：买家还价、卖家接受/拒绝、买家撤销、双方查询。
 *
 * <p>权限与可见性由服务层按订单/商品当事人收口：还价只能由在售商品的非卖家发起；
 * 接受/拒绝只认卖家；撤销只认买家。跨校/他人一律 404。
 */
@RestController
@RequestMapping("/api/v2/secondhand")
public class V2SecondhandOfferController {

    private static final int DEFAULT_LIMIT = 20;

    private final SecondhandOfferApplicationService offers;

    public V2SecondhandOfferController(SecondhandOfferApplicationService offers) {
        this.offers = offers;
    }

    @PostMapping("/listings/{id}/offers")
    @ResponseStatus(HttpStatus.CREATED)
    public OfferView create(@PathVariable String id, @RequestBody @Valid OfferCreateRequest body,
                            HttpServletRequest request) {
        com.feige.v2.contracts.idempotency.IdempotencyKey key = requireIdempotencyKey(request);
        ActiveTenant buyer = V2Requests.tenant(request);
        if (body.listingVersion() == null) {
            throw ErrorCode.CLIENT_UPGRADE_REQUIRED.of("请升级客户端，查看当前商品信息后再发起还价");
        }
        return view(offers.makeOffer(buyer, requireId(id), body.amountMinor(),
                body.currency(), body.message(), body.listingVersion(), key));
    }

    @GetMapping("/offers/mine")
    public OfferPageView mine(@RequestParam(required = false) String state,
                              @RequestParam(required = false) String cursor,
                              @RequestParam(defaultValue = "" + DEFAULT_LIMIT) int limit,
                              @RequestParam(required = false) String listingId,
                              HttpServletRequest request) {
        ActiveTenant buyer = V2Requests.tenant(request);
        var filter = parseState(state);
        var after = parseCursor(cursor);
        return pageView(listingId == null
                ? offers.mine(buyer, filter, after, limit)
                : offers.mineForListing(buyer, requireId(listingId), filter, after, limit));
    }

    @GetMapping("/offers/received")
    public OfferPageView received(@RequestParam(required = false) String state,
                                  @RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "" + DEFAULT_LIMIT) int limit,
                                  HttpServletRequest request) {
        ActiveTenant seller = V2Requests.tenant(request);
        return pageView(offers.received(seller, parseState(state), parseCursor(cursor), limit));
    }

    @PostMapping("/offers/{id}/accept")
    public OfferView accept(@PathVariable String id, HttpServletRequest request) {
        com.feige.v2.contracts.idempotency.IdempotencyKey key = requireIdempotencyKey(request);
        return view(offers.accept(V2Requests.tenant(request), requireId(id), key));
    }

    @PostMapping("/offers/{id}/reject")
    public OfferView reject(@PathVariable String id, HttpServletRequest request) {
        com.feige.v2.contracts.idempotency.IdempotencyKey key = requireIdempotencyKey(request);
        return view(offers.reject(V2Requests.tenant(request), requireId(id), key));
    }

    @PostMapping("/offers/{id}/cancel")
    public OfferView cancel(@PathVariable String id, HttpServletRequest request) {
        com.feige.v2.contracts.idempotency.IdempotencyKey key = requireIdempotencyKey(request);
        return view(offers.cancel(V2Requests.tenant(request), requireId(id), key));
    }

    // ------------------------------------------------------------------ 视图

    public record OfferCreateRequest(@NotNull @Positive Long amountMinor, @Size(max = 3) String currency,
                                     @Size(max = 200) String message, @Positive Long listingVersion) {
    }

    public record OfferView(String id, String listingId, String listingTitle, Long listingPriceMinor,
                            String buyerId, String sellerId, long amountMinor, String currency, String message,
                            String state, Instant createdAt, Instant expiresAt, Instant respondedAt,
                            String orderId, boolean exclusiveReservation, Long listingVersion) {
    }

    public record OfferPageView(List<OfferView> items, String nextCursor, boolean hasMore) {
    }

    private static OfferView view(SecondhandOfferApplicationService.OfferView view) {
        SecondhandOffer offer = view.offer();
        return new OfferView(offer.id().value(), offer.listingId().value(), view.listingTitle(),
                view.listingPrice() == null ? null : view.listingPrice().minor(),
                offer.buyerId().value(), offer.sellerId().value(), offer.amount().minor(),
                offer.amount().currency(), offer.message(), offer.state().name(), offer.createdAt(),
                offer.expiresAt(), offer.respondedAt(),
                offer.orderId() == null ? null : offer.orderId().value(), offer.exclusiveReservation(), offer.listingVersion());
    }

    private static OfferPageView pageView(SecondhandOfferApplicationService.OfferPage page) {
        return new OfferPageView(page.items().stream().map(V2SecondhandOfferController::view).toList(),
                page.nextCursor(), page.hasMore());
    }

    private static SecondhandOffer.State parseState(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return SecondhandOffer.State.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of("state 只支持 PENDING/ACCEPTED/REJECTED/CANCELLED/EXPIRED/CONSUMED",
                    unknown);
        }
    }

    private static PublicId parseCursor(String raw) {
        return raw == null || raw.isBlank() ? null : requireId(raw);
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static com.feige.v2.contracts.idempotency.IdempotencyKey requireIdempotencyKey(HttpServletRequest request) {
        com.feige.v2.contracts.idempotency.IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("管理端/交易写操作必须携带 Idempotency-Key 头");
        }
        return key;
    }
}
