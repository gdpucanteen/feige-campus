package com.feige.v2.web.rest.commerce;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.ErrandRiderInviteService;
import com.feige.v2.commerce.domain.errand.ErrandRiderInvite;
import com.feige.v2.commerce.port.ErrandRiderInviteRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 骑手端 · 定向邀约待办（V175）。
 *
 * <p>这里只解决"后台点名请我接单，我能不能看到、能不能说这次不接"：
 * <ul>
 *   <li><b>接单不在这里</b>：点"去接单"仍走 {@code POST /api/v2/errand/orders/{id}/accept}
 *       （定位同意、资质、配额、并发裁决一个不少），把接单入口在这里重开一条，就会绕过这些校验。</li>
 *   <li><b>拒绝只改邀约</b>：订单继续留在接单广场，别的骑手不受影响，管理员可以换人再请。</li>
 *   <li><b>不返回手机号/详细地址</b>：那两样仍走下单后的联系方式窗口，邀约列表不该提前泄露。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v2/errand/rider-invites")
public class V2ErrandRiderInviteController {

    private final ErrandRiderInviteService inviteService;

    public V2ErrandRiderInviteController(ErrandRiderInviteService inviteService) {
        this.inviteService = inviteService;
    }

    /** 待我回应的邀约（订单还没被接走、我没拒绝、没过期）。 */
    @GetMapping
    public RiderInvitePage listMyInvites(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        List<RiderInviteRow> rows = inviteService.inbox(actor.tenantId(), actor.actorId()).stream()
                .map(row -> new RiderInviteRow(
                        row.invite().inviteId().value(),
                        row.invite().orderId().value(),
                        row.orderNo(),
                        row.fee().minor(),
                        row.fee().currency(),
                        row.serviceWindowStart(),
                        row.serviceWindowEnd(),
                        row.pickUpPoint(),
                        row.distanceMeters(),
                        row.invite().expiresAt()))
                .toList();
        return new RiderInvitePage(rows);
    }

    /** 这次不接：只改邀约状态，不动订单、不动钱。 */
    @PostMapping("/{id}/decline")
    public RiderInviteDeclined decline(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        ErrandRiderInvite declined = inviteService.decline(actor.tenantId(), requireId(id), actor.actorId());
        return new RiderInviteDeclined(declined.inviteId().value(), declined.state().name());
    }

    private static PublicId requireId(String raw) {
        try {
            return PublicId.parse(raw);
        } catch (RuntimeException cause) {
            throw ErrorCode.VALIDATION_FAILED.of("ID 格式非法: " + raw);
        }
    }

    public record RiderInvitePage(List<RiderInviteRow> items) {
    }

    /**
     * 契约 {@code RiderInviteRow}（ER-10）：只给"够骑手判断接不接"的事实——取货点、距离、费用、
     * 时限。收件地址不下发（那要等接单成功后的联系方式窗口与订单详情），手机号同理。
     */
    public record RiderInviteRow(String inviteId, String orderId, String orderNo, long feeAmountMinor,
                                 String currency, Instant serviceWindowStart, Instant serviceWindowEnd,
                                 String pickupPoint, int distanceMeters,
                                 Instant expiresAt) {
    }

    public record RiderInviteDeclined(String inviteId, String state) {
    }
}
