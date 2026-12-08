package com.feige.v2.web.rest.lowcode;

import java.util.regex.Pattern;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.PagePublisher;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
 *
 * <p>缓存语义（P2-2）：{@code ETag = "<releaseId>"}——releaseId 指向不可变快照，换版即换 ETag，
 * 端侧/网关可用 {@code If-None-Match} 换 304；{@code Cache-Control: private, max-age=60}，
 * private 因为同一 URL 在不同租户下内容不同，不能进共享缓存。60 秒与仓储层明文缓存的 TTL 同档，
 * 换版最迟 60 秒被端侧感知，避免"刚发布用户还看到旧页"的长尾。
 */
@RestController
@RequestMapping("/api/v2/lowcode")
public class V2LowcodeRuntimeController {

    private static final Pattern PAGE_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final String CACHE_CONTROL = "private, max-age=60";

    private final PagePublisher pages;

    public V2LowcodeRuntimeController(PagePublisher pages) {
        this.pages = pages;
    }

    @GetMapping("/pages/{pageKey}/runtime")
    public ResponseEntity<LowcodeRuntimePage> runtimePage(@PathVariable("pageKey") String pageKey,
                                                          HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        if (pageKey == null || !PAGE_KEY.matcher(pageKey).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of("pageKey 形态非法（小写 kebab-case）");
        }
        PagePublisher.RuntimePage runtime = pages.publishedRuntimePage(actor, pageKey);
        String etag = "\"" + runtime.releaseId() + "\"";
        if (matchesIfNoneMatch(request.getHeader(HttpHeaders.IF_NONE_MATCH), etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(etag)
                    .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
                    .build();
        }
        return ResponseEntity.ok()
                .eTag(etag)
                .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
                .body(new LowcodeRuntimePage(runtime.pageKey(), runtime.releaseId(), runtime.revision(),
                        runtime.schema(), runtime.publishedAt()));
    }

    /** 只认强 ETag 精确匹配与 {@code *}；多值、空格按 RFC 允许的写法逐个比。 */
    private static boolean matchesIfNoneMatch(String header, String etag) {
        if (header == null || header.isBlank()) {
            return false;
        }
        for (String token : header.split(",")) {
            String candidate = token.trim();
            if (candidate.equals("*") || candidate.equals(etag)) {
                return true;
            }
        }
        return false;
    }

    /** 与契约 components.schemas.LowcodeRuntimePage 同名同形（契约同步门禁 E 段比对）。 */
    public record LowcodeRuntimePage(String pageKey, String releaseId, int revision, String schema,
                                     java.time.Instant publishedAt) {
    }
}
