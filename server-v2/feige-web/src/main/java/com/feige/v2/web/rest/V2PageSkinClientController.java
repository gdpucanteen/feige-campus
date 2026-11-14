package com.feige.v2.web.rest;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.platform.operation.PageSkinService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 原生页皮肤下发（V160）：{@code GET /api/v2/page-skins}。
 *
 * <p>小程序启动/回前台拉取全量目录，按当前路由 pageKey 命中后写成 CSS 变量；
 * 未配置的页面不出现在 {@code skins} 里，端上按 design-tokens 缺省渲染。
 * 只回 C 端需要的 skins/version/updatedAt，不带 reason/updatedBy 管理面元数据。
 */
@RestController
public class V2PageSkinClientController {

    private final PageSkinService pageSkin;

    public V2PageSkinClientController(PageSkinService pageSkin) {
        this.pageSkin = Objects.requireNonNull(pageSkin, "pageSkin");
    }

    @GetMapping("/api/v2/page-skins")
    public PageSkinCatalogView get() {
        var resolved = pageSkin.current();
        return new PageSkinCatalogView(resolved.skins(), resolved.version(), resolved.updatedAt());
    }

    /** 契约 {@code PageSkinCatalog}：pageKey → 令牌覆盖。 */
    public record PageSkinCatalogView(Map<String, Map<String, String>> skins, long version, Instant updatedAt) {
    }
}
