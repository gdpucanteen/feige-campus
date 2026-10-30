package com.feige.v2.web.rest.commerce;

import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.ErrandHandoffService;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 骑手中转交接的"收件箱"（发现入口）。
 *
 * <p>承接人确认之前并不在订单参与方之列：没有这条端点，被指定的骑手在 App 里永远看不到
 * "别人要把单转给我"。列表只回当前账号（token 身份）作为 {@code toRider} 且仍 OFFERED 的行，
 * 不接受任何请求体/查询参数指定账号——不给枚举他人的入口。
 */
@RestController
@RequestMapping("/api/v2/errand/handoffs")
public class V2ErrandHandoffInboxController {

    private final ErrandHandoffService handoffs;

    public V2ErrandHandoffInboxController(ErrandHandoffService handoffs) {
        this.handoffs = Objects.requireNonNull(handoffs, "handoffs");
    }

    @GetMapping("/incoming")
    public IncomingHandoffsView incoming(HttpServletRequest request) {
        ActiveTenant viewer = V2Requests.tenant(request);
        List<V2ErrandFulfillmentController.ErrandHandoffView> items = handoffs
                .incoming(viewer.tenantId(), viewer.actorId()).stream()
                .map(V2ErrandFulfillmentController::handoffViewOf)
                .toList();
        return new IncomingHandoffsView(items);
    }

    /** 契约 {@code ErrandIncomingHandoffList}：量级小（个人待接要约），不做游标分页。 */
    public record IncomingHandoffsView(List<V2ErrandFulfillmentController.ErrandHandoffView> items) {
    }
}
