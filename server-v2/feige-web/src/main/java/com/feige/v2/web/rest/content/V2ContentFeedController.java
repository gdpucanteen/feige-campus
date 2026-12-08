package com.feige.v2.web.rest.content;

import com.feige.v2.contracts.access.BusinessAction;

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
    private final com.feige.v2.content.application.AggregateSearchService aggregateSearch;

    public V2ContentFeedController(ContentApplicationService contents, ContentOutletService outlets,
                                   StudentVerificationApplicationService profiles,
                                   com.feige.v2.content.application.AggregateSearchService aggregateSearch) {
        this.contents = Objects.requireNonNull(contents, "contents");
        this.outlets = Objects.requireNonNull(outlets, "outlets");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.aggregateSearch = Objects.requireNonNull(aggregateSearch, "aggregateSearch");
    }

    /**
     * 动态流（契约 {@code GET /api/v2/feed}）。
     *
     * <p>{@code tab} 的 {@code RECOMMEND} 与 {@code SCHOOL} 由同一个作用域实现
     * （{@code ContentListQuery.Scope.FEED} = 本校信息流）：候选生成里没有任何个性化端口参与，
     * 把两个标签翻成同一份按时间倒序的本校内容是当前事实，如实写在注释里而不是在交付层假装排序不同。
     * {@code FOLLOWING} 按当前租户内的有效关注关系取候选，并复用同一套游标分页与可见性策略。
     * {@code HOT} 走 {@code ContentListQuery.Scope.HOT}：近 14 天已发布内容按实时热度分倒序，
     * 逐条策略判定与时间线同链；响应项随附 {@code hotScore}（仅此出口下发）。
     */
    @GetMapping("/feed")
    public ContentPage listFeed(@RequestParam(required = false) String cursor,
                                @RequestParam(defaultValue = "20") int limit,
                                @RequestParam(defaultValue = "RECOMMEND") FeedTab tab,
                                HttpServletRequest request) {
        ViewerAccess viewer = viewer(request);
        if (tab == FeedTab.FOLLOWING) {
            return V2ContentController.pageOf(contents.followingFeed(viewer, viewer.activeTenantId(),
                    viewer.actorId(), blankToNull(cursor), limit));
        }
        if (tab == FeedTab.HOT) {
            return V2ContentController.pageOf(contents.hotFeed(viewer, viewer.activeTenantId(),
                    blankToNull(cursor), limit));
        }
        // RECOMMEND / SCHOOL：按设置中心 feed.recommendMode 路由（ON/OFF=时间线，COLD_START=热门回退）。
        return V2ContentController.pageOf(contents.recommendFeed(viewer, viewer.activeTenantId(),
                blankToNull(cursor), limit));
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
     * <p>检索作用域只带租户、关键词、游标和页大小：{@code q} 缺失按 400（契约 required），
     * 超过 64 码点由 {@link SearchIndexPort.Query} 的构造期校验按 400。此前暴露的
     * {@code kind}/{@code from}/{@code to} 筛选条件已从公开契约移除，因为当前索引和 SQL
     * 镜像没有持久化这些维度；需要这些维度时必须提供完整实现的专用接口。
     */
    @GetMapping("/search/contents")
    public ContentPage searchContents(@RequestParam(required = false) String q,
                                      @RequestParam(required = false) String cursor,
                                       @RequestParam(defaultValue = "20") int limit,
                                       HttpServletRequest request) {
        ViewerAccess viewer = viewer(request);
        if (q == null || q.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("q 必填：内容检索不接受空关键词");
        }
        // 单域检索同样是"真实搜索"：热搜词只认 search_log，不能只有聚合端点落库，
        // 否则小程序按 tab 检索时热搜永远为空。检索仍用原始 q（保留 SearchIndexPort 的
        // >64 码点 400 口径），落库用与聚合端点同一套归一化；先检后记，失败的检索不刷热搜。
        ContentPage page = V2ContentController.pageOf(outlets.search(viewer, new SearchIndexPort.Query(
                viewer.activeTenantId(), q, null, blankToNull(cursor), limit)));
        aggregateSearch.recordSearch(viewer.activeTenantId(), viewer.actorId().uuid(),
                com.feige.v2.content.application.AggregateSearchService.normalize(q));
        return page;
    }

    /**
     * 聚合搜索（契约 {@code GET /api/v2/search}）：内容/用户/商品三域分组结果，各自游标分页。
     *
     * <p>三域同租户谓词（跨校候选绝不下发）；关键词归一化在 {@link AggregateSearchService#normalize}
     * 完成一次。每次真实搜索先落 {@code search_log}（幂等合并写，同一账号同词 10 分钟窗合并）——
     * 热搜词榜只从这张表聚合，不接受客户端自报热度。用户/商品域各取 limit+1 探测页，
     * hasMore/nextCursor 按本域本页末条 ID 还原。
     */
    @GetMapping("/search")
    public AggregateSearchResponse searchAggregate(@RequestParam(required = false) String q,
                                                  @RequestParam(required = false) String cursor,
                                                  @RequestParam(required = false) String usersCursor,
                                                  @RequestParam(required = false) String goodsCursor,
                                                  @RequestParam(defaultValue = "20") int limit,
                                                  HttpServletRequest request) {
        ViewerAccess viewer = viewer(request);
        outlets.requireActions(viewer, null, BusinessAction.DISCOVERY_SEARCH);
        String normalized = com.feige.v2.content.application.AggregateSearchService.normalize(q);
        aggregateSearch.recordSearch(viewer.activeTenantId(), viewer.actorId().uuid(), normalized);
        var restrictions = new java.util.LinkedHashMap<String, java.util.Map<String, Object>>();
        ContentPage contents;
        try {
            outlets.requireActions(viewer, null, BusinessAction.FORUM_SEARCH);
            contents = V2ContentController.pageOf(aggregateSearch.searchContents(viewer, normalized, blankToNull(cursor), limit));
        } catch (com.feige.v2.contracts.access.SchoolActionDenied denied) {
            restrictions.put("contents", denied.details());
            contents = new ContentPage(java.util.List.of(), null, false);
        }
        UserSearchGroup users;
        try {
            outlets.requireActions(viewer, null, BusinessAction.DIRECTORY_SEARCH);
            users = slice(aggregateSearch.searchUsers(viewer, normalized, uuidOrNull(usersCursor), limit), limit);
        } catch (com.feige.v2.contracts.access.SchoolActionDenied denied) {
            restrictions.put("users", denied.details());
            users = new UserSearchGroup(java.util.List.of(), null, false);
        }
        GoodsSearchGroup goods;
        try {
            outlets.requireActions(viewer, null, BusinessAction.SECONDHAND_LISTING_SEARCH);
            goods = sliceGoods(aggregateSearch.searchGoods(viewer.activeTenantId(), normalized,
                    uuidOrNull(goodsCursor), limit), limit);
        } catch (com.feige.v2.contracts.access.SchoolActionDenied denied) {
            restrictions.put("goods", denied.details());
            goods = new GoodsSearchGroup(java.util.List.of(), null, false);
        }
        return new AggregateSearchResponse(contents, users, goods, restrictions);
    }

    /** 热搜词（契约 {@code GET /api/v2/search/hot}）：近 7 天搜索次数 TOP，只下发词与次数。 */
    @GetMapping("/search/hot")
    public HotWordsResponse searchHotWords(@RequestParam(defaultValue = "10") int limit,
                                            HttpServletRequest request) {
        ViewerAccess viewer = viewer(request);
        outlets.requireActions(viewer, null, BusinessAction.DISCOVERY_SUGGEST);
        return new HotWordsResponse(aggregateSearch.hotWords(viewer.activeTenantId(), limit).stream()
                .map(word -> new HotWordItem(word.keyword(), word.hitCount()))
                .toList());
    }

    private static UserSearchGroup slice(
            java.util.List<com.feige.v2.content.port.AggregateSearchPort.UserHit> hits, int limit) {
        boolean hasMore = hits.size() > limit;
        var items = (hasMore ? hits.subList(0, limit) : hits).stream()
                .map(hit -> new SearchUserHit(hit.accountId().toString(), hit.displayName()))
                .toList();
        String nextCursor = hasMore ? hits.get(limit - 1).accountId().toString() : null;
        return new UserSearchGroup(items, nextCursor, hasMore);
    }

    private static GoodsSearchGroup sliceGoods(
            java.util.List<com.feige.v2.content.port.AggregateSearchPort.GoodsHit> hits, int limit) {
        boolean hasMore = hits.size() > limit;
        var items = (hasMore ? hits.subList(0, limit) : hits).stream()
                .map(hit -> new SearchGoodsHit(hit.listingId().toString(), hit.title(), hit.priceMinor(),
                        hit.currency()))
                .toList();
        String nextCursor = hasMore ? hits.get(limit - 1).listingId().toString() : null;
        return new GoodsSearchGroup(items, nextCursor, hasMore);
    }

    private static java.util.UUID uuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return java.util.UUID.fromString(raw.trim());
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("游标不是合法的账号/商品 ID：" + raw);
        }
    }

    // ------------------------------------------------------------------ 聚合搜索契约形状

    /** 契约 {@code AggregateSearchResponse}：三域分组，各自分页。 */
    public record AggregateSearchResponse(ContentPage contents, UserSearchGroup users,
                                          GoodsSearchGroup goods, java.util.Map<String, java.util.Map<String, Object>> restrictions) {
    }

    /** 契约 {@code UserSearchGroup}：用户域游标分页组。 */
    public record UserSearchGroup(java.util.List<SearchUserHit> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code GoodsSearchGroup}：商品域游标分页组。 */
    public record GoodsSearchGroup(java.util.List<SearchGoodsHit> items, String nextCursor, boolean hasMore) {
    }

    /** 契约 {@code SearchUserHit}：用户域命中行（只回显账号 ID 与展示名）。 */
    public record SearchUserHit(String userId, String displayName) {
    }

    /** 契约 {@code SearchGoodsHit}：商品域命中行（在售二手商品标题与挂牌价）。 */
    public record SearchGoodsHit(String listingId, String title, long priceMinor, String currency) {
    }

    /** 契约 {@code HotWordsResponse}：热搜词列表。 */
    public record HotWordsResponse(java.util.List<HotWordItem> items) {
    }

    /** 契约 {@code HotWordItem}：归一化关键词与近 7 天累计命中次数。 */
    public record HotWordItem(String keyword, long hitCount) {
    }

    /**
     * 串文追加帖（契约 {@code GET /api/v2/contents/{id}/thread}，串文 v1）：
     * 任意一环进来看整条串的后续帖（id 升序 = 叙事正序；根帖由详情自携）。
     * 先能读：读不到该环正文的人不允许借串枚举兄弟帖。
     */
    @GetMapping("/contents/{id}/thread")
    public ContentPage listContentThread(@PathVariable String id,
                                         @RequestParam(required = false) String cursor,
                                         @RequestParam(defaultValue = "20") int limit,
                                         HttpServletRequest request) {
        ViewerAccess viewer = viewer(request);
        return V2ContentController.pageOf(contents.contentThread(viewer, viewer.activeTenantId(),
                requireId(id), blankToNull(cursor), limit));
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code listFeed.tab} 的取值集合。 */
    public enum FeedTab {
        /** 推荐/本校：本租户已发布内容时间线（pinned 优先 + id 倒序）。 */
        RECOMMEND, FOLLOWING, SCHOOL,
        /** 热门：近 14 天已发布内容按实时互动热度分（浏览 + 3×表态 + 5×回复）倒序。 */
        HOT
    }

    // ------------------------------------------------------------------ 私有

    /** 读路径的读者快照：认证状态、认证学校与策略版本一律由服务端解析。 */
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
