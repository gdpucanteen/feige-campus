package com.feige.v2.web.rest.admin;

import java.util.List;
import java.util.Objects;

import com.feige.v2.content.application.TopicQueryService;
import com.feige.v2.content.application.TopicQueryService.TopicCreateResult;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.web.rest.content.V2TopicController.TopicListResponse;
import com.feige.v2.web.rest.content.V2TopicController.TopicView;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端话题维护（2026-10-06 话题管理）：创建（幂等）+ 全量列表。
 *
 * <p>此前话题只能经 DBA 直插（staging 种子），产品面缺管理入口。创建是幂等状态设置：
 * 同名 ACTIVE 话题重复创建返回既有行（created=false 如实回告）；列表与客户端
 * {@code GET /topics} 同一投影，管理端可见与 C 端一致的话题全集。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminTopicController {

    private final TopicQueryService topics;

    public V2AdminTopicController(TopicQueryService topics) {
        this.topics = Objects.requireNonNull(topics, "topics");
    }

    /** 话题创建（契约 {@code adminCreateTopic}）：同名 ACTIVE 已存在幂等返回既有。 */
    @PostMapping("/topics")
    public AdminTopicCreated create(@RequestBody @jakarta.validation.Valid TopicCreateRequest body,
                                    HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        TopicCreateResult result = topics.createTopic(admin.tenantId(), body.name());
        return new AdminTopicCreated(
                new TopicView(result.topic().id().value(), result.topic().name(), result.topic().contentCount()),
                result.created());
    }

    /** 话题全集（契约 {@code adminListTopics}）：与客户端广场同一投影，游标分页。 */
    @GetMapping("/topics")
    public TopicListResponse list(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "50") int limit,
                                  HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        var page = topics.listTopics(admin.tenantId(), blankToNull(cursor), limit);
        return new TopicListResponse(page.items().stream()
                .map(summary -> new TopicView(summary.id().value(), summary.name(), summary.contentCount()))
                .toList(), page.nextCursor(), page.hasMore());
    }

    // ------------------------------------------------------------------ 契约形状

    public record TopicCreateRequest(@jakarta.validation.constraints.NotBlank
                                     @jakarta.validation.constraints.Size(max = 64) String name) {
    }

    /** 创建回执：created=false = 同名 ACTIVE 话题已存在（幂等重放，非错误）。 */
    public record AdminTopicCreated(TopicView topic, boolean created) {
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
