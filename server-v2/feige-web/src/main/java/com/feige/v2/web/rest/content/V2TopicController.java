package com.feige.v2.web.rest.content;

import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;

import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.content.application.TopicQueryService;
import com.feige.v2.content.port.TopicQueryPort;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.web.rest.content.V2ContentController.ContentPage;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 话题读交付面（契约 {@code listTopics} / {@code listTopicContents}，话题系统 v1）。
 *
 * <p>话题流复用 {@link V2ContentController} 的内容视图与映射——"话题里的一条内容"和
 * "feed 里的一条内容"不可能长得不一样；本类不新增任何策略判断，
 * 话题 404 与分页口径都在 {@link TopicQueryService}。
 */
@RestController
@RequestMapping("/api/v2")
public class V2TopicController {

    private final ActionDecisionPort actions;
    private final TopicQueryService topics;
    private final StudentVerificationApplicationService profiles;

    public V2TopicController(TopicQueryService topics, StudentVerificationApplicationService profiles, ActionDecisionPort actions) {
        this.actions = Objects.requireNonNull(actions, "actions");
        this.topics = Objects.requireNonNull(topics, "topics");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    /** 话题广场（契约 {@code GET /api/v2/topics}）：ACTIVE 话题，新创建在前。 */
    @GetMapping("/topics")
    public TopicListResponse list(@RequestParam(required = false) String cursor,
                                  @RequestParam(defaultValue = "20") int limit,
                                  HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        actions.require(actor, null, null, BusinessAction.FORUM_TOPIC_READ);
        CursorPage<TopicQueryPort.TopicSummary> page =
                topics.listTopics(actor.tenantId(), blankToNull(cursor), limit);
        return new TopicListResponse(page.items().stream().map(V2TopicController::viewOf).toList(),
                page.nextCursor(), page.hasMore());
    }

    /** 话题内容流（契约 {@code GET /api/v2/topics/{id}/contents}）：与 feed 同口径的列表出口。 */
    @GetMapping("/topics/{id}/contents")
    public ContentPage topicContents(@PathVariable String id,
                                     @RequestParam(required = false) String cursor,
                                     @RequestParam(defaultValue = "20") int limit,
                                     HttpServletRequest request) {
        ViewerAccess viewer = viewer(request);
        return V2ContentController.pageOf(topics.topicFeed(viewer, viewer.activeTenantId(), requireId(id),
                blankToNull(cursor), limit));
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code TopicSummary}。 */
    public record TopicView(String id, String name, long contentCount) {
    }

    /** 契约 {@code TopicListResponse}。 */
    public record TopicListResponse(List<TopicView> items, String nextCursor, boolean hasMore) {
    }

    private static TopicView viewOf(TopicQueryPort.TopicSummary summary) {
        return new TopicView(summary.id().value(), summary.name(), summary.contentCount());
    }

    // ------------------------------------------------------------------ 私有

    /** 读路径的读者快照：与 V2ContentFeedController 同一构造，认证状态由服务端解析。 */
    private ViewerAccess viewer(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new ViewerAccess(actor.actorId(), actor.role(), actor.tenantId(), snapshot.status(),
                snapshot.verificationSchoolId(), snapshot.policyVersion(), actor.viewScope());
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }

    private static boolean notBlank(String raw) {
        return raw != null && !raw.isBlank();
    }

    private static String blankToNull(String raw) {
        return notBlank(raw) ? raw : null;
    }
}
