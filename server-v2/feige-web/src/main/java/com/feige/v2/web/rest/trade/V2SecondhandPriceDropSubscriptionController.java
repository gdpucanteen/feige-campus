package com.feige.v2.web.rest.trade;

import com.feige.v2.commerce.application.SecondhandPriceDropSubscriptionService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/secondhand/listings/{id}/price-drop-subscription")
public class V2SecondhandPriceDropSubscriptionController {
    private final SecondhandPriceDropSubscriptionService subscriptions;

    public V2SecondhandPriceDropSubscriptionController(SecondhandPriceDropSubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @GetMapping
    public ResponseEntity<PriceDropSubscriptionView> state(@PathVariable String id,
            HttpServletRequest request) {
        return privateState(PriceDropSubscriptionView.of(subscriptions.state(V2Requests.tenant(request), requireId(id))));
    }

    @PutMapping
    public ResponseEntity<PriceDropSubscriptionView> set(@PathVariable String id,
            @Valid @RequestBody Update body, HttpServletRequest request) {
        return privateState(PriceDropSubscriptionView.of(subscriptions.set(V2Requests.tenant(request), requireId(id),
                body.subscribed(), requireIdempotencyKey(request))));
    }

    private static ResponseEntity<PriceDropSubscriptionView> privateState(PriceDropSubscriptionView state) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).body(state);
    }

    public record Update(@NotNull Boolean subscribed) { }

    private static IdempotencyKey requireIdempotencyKey(HttpServletRequest request) {
        IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) throw ErrorCode.VALIDATION_FAILED.of("降价提醒订阅变更必须携带 Idempotency-Key 头");
        return key;
    }

    private static PublicId requireId(String id) {
        if (!PublicId.isValid(id)) throw ErrorCode.VALIDATION_FAILED.of("商品 ID 非法");
        return PublicId.parse(id);
    }

    public record PriceDropSubscriptionView(boolean subscribed, boolean canSubscribe, long currentPriceMinor,
                                            String currency, java.time.Instant expiresAt) {
        static PriceDropSubscriptionView of(SecondhandPriceDropSubscriptionService.State state) {
            return new PriceDropSubscriptionView(state.subscribed(), state.canSubscribe(), state.currentPriceMinor(),
                    com.feige.v2.kernel.money.Money.CNY, state.expiresAt());
        }
    }
}
