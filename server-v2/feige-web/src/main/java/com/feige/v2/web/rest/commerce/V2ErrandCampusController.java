package com.feige.v2.web.rest.commerce;

import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.CampusAdminService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.id.SchoolCampusId;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 本校跑腿校区事实（契约 {@code GET /api/v2/errand/campus}）。
 *
 * <p>跑腿订单的 {@code campusId} 必须是服务端签发的稳定标识：小程序曾硬编码一个常量 UUID，
 * 后台按真实校区配置的区域永远匹配不上（"填了不生效"）。本端点把"学校级默认校区"作为
 * 唯一事实下发：{@link SchoolCampusId#of(long)} 由租户 ID 确定性派生，任何进程重建都一致；
 * 校区名取自学校公开目录，供发单页显示"当前校区"。
 *
 * <p>将来引入多校区实体时，本端点扩展为列表，订单的 {@code campusId} 仍由服务端校验；
 * 客户端在任何阶段都不自行发明校区标识。
 */
@RestController
@RequestMapping("/api/v2/errand/campus")
public class V2ErrandCampusController {

    private final CampusAdminService campuses;

    public V2ErrandCampusController(CampusAdminService campuses) {
        this.campuses = Objects.requireNonNull(campuses, "campuses");
    }

    @GetMapping
    public ErrandCampusView currentCampus(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        String name = campuses.publicDirectory().stream()
                .filter(row -> row.schoolId() == actor.tenantId())
                .map(CampusAdminService.PublicCampus::name)
                .findFirst()
                .orElse(null);
        return new ErrandCampusView(SchoolCampusId.of(actor.tenantId()), name);
    }

    /** 契约 {@code ErrandCampusView}；name 缺席 = 学校目录里读不到名称（不发编造值）。 */
    public record ErrandCampusView(PublicId campusId, String name) {
    }
}
