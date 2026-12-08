package com.feige.v2.web.rest.admin;

import java.util.Objects;

import com.feige.v2.content.application.TopicQueryService;
import com.feige.v2.content.application.TopicQueryService.TopicCreateResult;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.content.V2TopicController.TopicListResponse;
import com.feige.v2.web.rest.content.V2TopicController.TopicView;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端话题维护（2026-10-06 话题管理；2026-10-24 补齐改名/停用）：
 * 创建（幂等）+ 全量列表 + 改名 + 停用（软删除）。
 *
 * <p>此前话题只能经 DBA 直插（staging 种子），产品面缺管理入口。创建是幂等状态设置：
 * 同名 ACTIVE 话题重复创建返回既有行（created=false 如实回告）；列表与客户端
 * {@code GET /topics} 同一投影，管理端可见与 C 端一致的话题全集。
 * 停用是软删除（state=ARCHIVED）：C 端广场/详情/发布可选集立即不可见，关联
 * {@code content_topic} 行保留，不物理删数据。三个写动作各落一行 operation_audit
 * （契约 description 一直声称"创建写入 admin 审计"，实现此前是缺席的，本轮补齐）。
 */
@RestController
@RequestMapping("/api/v2/admin")
public class V2AdminTopicController {

    private final TopicQueryService topics;
    private final AdminAuditService adminAudit;

    public V2AdminTopicController(TopicQueryService topics, AdminAuditService adminAudit) {
        this.topics = Objects.requireNonNull(topics, "topics");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    /** 话题创建（契约 {@code adminCreateTopic}）：同名 ACTIVE 已存在幂等返回既有。 */
    @PostMapping("/topics")
    public AdminTopicCreated create(@RequestBody @jakarta.validation.Valid TopicCreateRequest body,
                                    HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        TopicCreateResult result = topics.createTopic(admin.tenantId(), body.name());
        adminAudit.record(admin, AdminAuditService.SensitiveAction.TOPIC_CREATE, "topic", result.topic().id(),
                "话题创建：" + result.topic().name(), null, null,
                "created=" + result.created(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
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

    /** 话题改名（契约 {@code adminUpdateTopic}）：不存在/已停用 404，同名 ACTIVE 冲突 409。 */
    @PatchMapping("/topics/{topicId}")
    public AdminTopicUpdated rename(@PathVariable String topicId,
                                    @RequestBody @jakarta.validation.Valid TopicUpdateRequest body,
                                    HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        PublicId id = requireTopicId(topicId);
        // 旧名进审计 before_summary；跨租户/已停用的话题在 topicDetail 就 404，不会多读。
        var before = topics.topicDetail(admin.tenantId(), id);
        var after = topics.renameTopic(admin.tenantId(), id, body.name());
        adminAudit.record(admin, AdminAuditService.SensitiveAction.TOPIC_RENAME, "topic", id,
                "话题改名：" + before.name() + " → " + after.name(), null,
                before.name(), after.name(), V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminTopicUpdated(new TopicView(after.id().value(), after.name(), after.contentCount()));
    }

    /** 话题停用（契约 {@code adminDeleteTopic}）：软删除；理由必填（审计）。 */
    @DeleteMapping("/topics/{topicId}")
    public AdminTopicArchived archive(@PathVariable String topicId,
                                      @RequestParam(name = "reason") String reason,
                                      HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.administrator(request);
        if (reason == null || reason.strip().length() < 2) {
            throw ErrorCode.VALIDATION_FAILED.of("停用理由必填（至少 2 字，随操作审计落库）");
        }
        // 契约 reason 2..512：此前只闸了下限，超长理由会整段进审计（本轮补齐）。
        String trimmedReason = reason.strip();
        if (trimmedReason.length() > 512) {
            throw ErrorCode.VALIDATION_FAILED.of("停用理由过长（最多 512 字）");
        }
        PublicId id = requireTopicId(topicId);
        var before = topics.topicDetail(admin.tenantId(), id);
        boolean archived = topics.archiveTopic(admin.tenantId(), id);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.TOPIC_ARCHIVE, "topic", id,
                trimmedReason, null, "name=" + before.name(), "archived=" + archived,
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new AdminTopicArchived(
                new TopicView(before.id().value(), before.name(), before.contentCount()), archived);
    }

    // ------------------------------------------------------------------ 契约形状

    public record TopicCreateRequest(@jakarta.validation.constraints.NotBlank
                                     @jakarta.validation.constraints.Size(max = 64) String name) {
    }

    public record TopicUpdateRequest(@jakarta.validation.constraints.NotBlank
                                     @jakarta.validation.constraints.Size(max = 64) String name) {
    }

    /** 创建回执：created=false = 同名 ACTIVE 话题已存在（幂等重放，非错误）。 */
    public record AdminTopicCreated(TopicView topic, boolean created) {
    }

    /** 改名回执。 */
    public record AdminTopicUpdated(TopicView topic) {
    }

    /** 停用回执：archived=false = 该话题已是停用状态（幂等空操作）。 */
    public record AdminTopicArchived(TopicView topic, boolean archived) {
    }

    private static PublicId requireTopicId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("topicId 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw;
    }
}
