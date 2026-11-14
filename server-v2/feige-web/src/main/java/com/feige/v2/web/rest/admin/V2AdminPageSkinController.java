package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.platform.operation.PageSkinService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 原生页皮肤管理端（V160）：{@code GET/PUT /api/v2/admin/page-skins}。
 *
 * <p>保存走乐观锁（expectedVersion）+ 变更理由必填（进 version/reason/updated_by/
 * updated_at 四列的自留审计）。权限键复用 {@code miniapp.editor}（页面外观与发布同岗）；
 * 服务端逐 token 校验，非法项整单 400，绝不静默过滤。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminPageSkinController {

    private final PageSkinService pageSkin;

    public V2AdminPageSkinController(PageSkinService pageSkin) {
        this.pageSkin = Objects.requireNonNull(pageSkin, "pageSkin");
    }

    @GetMapping("/page-skins")
    public AdminPageSkinCatalogView get(HttpServletRequest request) {
        V2AdminRequests.administrator(request);
        var resolved = pageSkin.current();
        return AdminPageSkinCatalogView.from(resolved, null, null);
    }

    @PutMapping("/page-skins")
    public AdminPageSkinCatalogView update(@RequestBody @Valid AdminPageSkinUpdateRequest body,
                                           HttpServletRequest request) {
        var admin = V2AdminRequests.administrator(request);
        pageSkin.update(body.skins(), body.expectedVersion(), body.reason(), admin.actorId().value());
        var resolved = pageSkin.current();
        return AdminPageSkinCatalogView.from(resolved, body.reason(), admin.actorId().value());
    }

    /** 契约 {@code AdminPageSkinCatalog} = PageSkinCatalog + 最近变更元数据。 */
    public record AdminPageSkinCatalogView(Map<String, Map<String, String>> skins, long version,
                                           String reason, String updatedBy, Instant updatedAt) {

        static AdminPageSkinCatalogView from(PageSkinService.Resolved resolved, String reason, String updatedBy) {
            return new AdminPageSkinCatalogView(resolved.skins(), resolved.version(),
                    reason, updatedBy, resolved.updatedAt());
        }
    }

    /** 契约 {@code AdminPageSkinUpdateRequest}：全量替换 + 乐观锁 + 理由。 */
    public record AdminPageSkinUpdateRequest(
            @NotNull Long expectedVersion,
            @NotBlank @Size(min = 2, max = 200) String reason,
            @NotNull Map<String, Map<String, String>> skins) {
    }
}
