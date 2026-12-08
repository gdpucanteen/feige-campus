package com.feige.v2.web.rest.commerce;

import com.feige.v2.commerce.application.ErrandUrgeService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跑腿催单（P1）：发单人对履约中订单催骑手加快；冷却窗（本校配置）内 429。
 * 幂等键按契约 (vi) 声明但服务端不消费——重复裁决由催单冷却 CAS 承担。
 */
@RestController
@RequestMapping("/api/v2/errand/orders")
public class V2ErrandUrgeController {

    /** 契约 {@code ErrandUrgeView}。 */
    public record ErrandUrgeView(int urgeCount, java.time.Instant urgedAt, java.time.Instant cooldownUntil) {
    }

    private final ErrandUrgeService urges;

    public V2ErrandUrgeController(ErrandUrgeService urges) {
        this.urges = urges;
    }

    @PostMapping("/{id}/urge")
    @ResponseStatus(HttpStatus.CREATED)
    public ErrandUrgeView urge(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        if (V2Requests.idempotencyKey(request) == null) {
            throw ErrorCode.VALIDATION_FAILED.of("催单必须携带 Idempotency-Key 头");
        }
        if (!PublicId.isValid(id)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        ErrandUrgeService.UrgeResult result = urges.urge(actor, PublicId.parse(id),
                V2Requests.idempotencyKey(request));
        return new ErrandUrgeView(result.urgeCount(), result.urgedAt(), result.cooldownUntil());
    }
}
