package com.feige.v2.web.rest.lowcode;

import java.util.regex.Pattern;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 低代码运行时拉取端点（契约 {@code GET /api/v2/lowcode/pages/{pageKey}/runtime}，工程手册 §7.3/§7.4）。
 *
 * <p>租户只读：scope 一律来自服务端身份上下文（{@code V2Requests.tenant}），不接受任何
 * 租户入参。响应是当前 PUBLISHED release 的不可变快照（pageKey/releaseId/revision/schema/
 * publishedAt）；H5 与小程序同构消费，缓存键由端侧按 releaseId 组织。没有线上版本按 404，
 * 端侧走"最近一次已验证有效版本 → 安全兜底"链。
 */
@RestController
@RequestMapping("/api/v2/lowcode")
public class V2LowcodeRuntimeController {

    private static final Pattern PAGE_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");

    private final PagePublisher pages;

    public V2LowcodeRuntimeController(PagePublisher pages) {
        this.pages = pages;
    }

    @GetMapping("/pages/{pageKey}/runtime")
    public LowcodeRuntimePage runtimePage(@PathVariable("pageKey") String pageKey, HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        if (pageKey == null || !PAGE_KEY.matcher(pageKey).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of("pageKey 形态非法（小写 kebab-case）");
        }
        PagePublisher.RuntimePage runtime = pages.publishedRuntimePage(actor, pageKey);
        return new LowcodeRuntimePage(runtime.pageKey(), runtime.releaseId(), runtime.revision(),
                runtime.schema(), runtime.publishedAt());
    }

    /** 与契约 components.schemas.LowcodeRuntimePage 同名同形（契约同步门禁 E 段比对）。 */
    public record LowcodeRuntimePage(String pageKey, String releaseId, int revision, String schema,
                                     java.time.Instant publishedAt) {
    }
}
