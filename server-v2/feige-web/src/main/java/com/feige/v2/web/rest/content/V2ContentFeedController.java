package com.feige.v2.web.rest.content;

import java.util.Objects;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentOutletService;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.rest.content.V2ContentController.ContentPage;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 内容分发与检索的交付面（契约 {@code listFeed} / {@code listUserContents} / {@code searchContents}）。
 *
 * <p>三条读路径共用 {@link V2ContentController} 的视图与映射函数，所以"信息流里的一条内容"和
 * "详情里的一条内容"在线上不可能长得不一样。响应形状与三条路径的语义：
 * <ul>
 *   <li>候选集合由领域（{@code canList} / 搜索链路里的逐条 {@code canRead}）决定，本类不再过滤；</li>
 *   <li>匿名作者的 {@code author.authorId} 是领域给出的稳定别名，被脱敏时 {@code author.masked=true}；
 *       本类不重新判断谁该被匿名——那需要正文之外的身份事实，而交付层刻意没有它们；</li>
 *   <li>搜索在 ES 缺席时由 {@code SearchIndexPort} 的实现自行降级；本类<b>不写</b>"搜索不可用"分支，
 *       端口实现已经用 {@code CAPABILITY_NOT_CONFIGURED} 表达未装配状态，再加一层判断就是第二套口径。</li>
 * </ul>
 *
 * <p>契约 {@code limit} 是 1~100；信息流与用户主页两条路径经
 * {@code ContentPolicyConfiguration.clampPageSize} 静默压到 50，搜索路径则由
 * {@link SearchIndexPort.Query} 的构造期校验拒到 400（它只允许 1~50）。差异在领域内，
 * 本类原样透传，不在交付层抹平成第三种口径。
 */
@RestController
@RequestMapping("/api/v2")
public class V2ContentFeedController {

    private final ContentApplicationService contents;
    private final ContentOutletService outlets;
    private final StudentVerificationApplicationService profiles;

    public V2ContentFeedController(ContentApplicationService contents, ContentOutletService outlets,
                                   StudentVerificationApplicationService profiles) {
        this.contents = Objects.requireNonNull(contents, "contents");
        this.outlets = Objects.requireNonNull(outlets, "outlets");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    /**
     * 动态流（契约 {@code GET /api/v2/feed}）。
     *
     * <p>{@code tab} 的 {@code RECOMMEND} 与 {@code SCHOOL} 由同一个作用域实现
     * （{@code ContentListQuery.Scope.FEED} = 本校信息流）：候选生成里没有任何个性化端口参与，
     * 把两个标签翻成同一份按时间倒序的本校内容是当前事实，如实写在注释里而不是在交付层假装排序不同。
     * {@code FOLLOWING} 需要"按关注关系取候选"的作用域，内容域没有它，因此显式 503，
     * 而不是静默返回全校内容冒充关注流。
     */
    @GetMapping("/feed")
    public ContentPage listFeed(@RequestParam(required = false) String cursor,
                                @RequestParam(defaultValue = "20") int limit,
                                @RequestParam(defaultValue = "RECOMMEND") FeedTab tab,
                                HttpServletRequest request) {
        ViewerAccess viewer = viewer(request);
        if (tab == FeedTab.FOLLOWING) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("关注流未装配：内容列表没有按关注关系取候选的作用域");
        }
        return V2ContentController.pageOf(contents.feed(viewer, viewer.activeTenantId(), blankToNull(cursor), limit));
    }

    /**
     * 用户主页内容（契约 {@code GET /api/v2/users/{id}/contents}）。
     *
     * <p>租户仍是<b>浏览者</b>的安全租户：主页列表只在该租户内取候选，跨校作者的公开内容不会
     * 经这条路出现（同校/认证闸门由内容域判定）。匿名内容在此出口同样返回别名快照。
     */
    @GetMapping("/users/{id}/contents")
    public ContentPage listUserContents(@PathVariable String id,
                                        @RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit,
                                        HttpServletRequest request) {
        ViewerAccess viewer = viewer(request);
        return V2ContentController.pageOf(contents.profileFeed(viewer, viewer.activeTenantId(), requireId(id),
                blankToNull(cursor), limit));
    }

    /**
     * 内容搜索（契约 {@code GET /api/v2/search/contents}）。
     *
     * <p>检索作用域只带租户、关键词、板块与游标：{@code q} 缺失按 400（契约 required），
     * 超过 64 码点由 {@link SearchIndexPort.Query} 的构造期校验按 400。
     * 契约的 {@code kind}/{@code from}/{@code to} 三个筛选条件在该 Query 里没有对应字段
     * （类型谓词与时间范围都在索引侧），静默忽略等于返回比用户所求更大的集合，所以显式 503。
     */
    @GetMapping("/search/contents")
    public ContentPage searchContents(@RequestParam(required = false) String q,
                                      @RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(required = false) String kind,
                                      @RequestParam(required = false) String from,
                                      @RequestParam(required = false) String to,
                                      HttpServletRequest request) {
        ViewerAccess viewer = viewer(request);
        if (q == null || q.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("q 必填：内容检索不接受空关键词");
        }
        if (notBlank(kind) || notBlank(from) || notBlank(to)) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("检索的 kind/from/to 筛选未装配："
                    + "SearchIndexPort.Query 只承载关键词与板块");
        }
        return V2ContentController.pageOf(outlets.search(viewer, new SearchIndexPort.Query(
                viewer.activeTenantId(), q, null, blankToNull(cursor), limit)));
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code listFeed.tab} 的取值集合。 */
    public enum FeedTab {
        RECOMMEND, FOLLOWING, SCHOOL
    }

    // ------------------------------------------------------------------ 私有

    /** 读路径的读者快照：认证状态、认证学校与策略版本一律由服务端解析。 */
    private ViewerAccess viewer(HttpServletRequest request) {
        ActiveTenant actor = V2Requests.tenant(request);
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(actor.actorId(), actor.tenantId());
        return new ViewerAccess(actor.actorId(), actor.role(), actor.tenantId(), snapshot.status(),
                snapshot.verificationSchoolId(), snapshot.policyVersion());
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
