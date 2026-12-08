package com.feige.v2.web.rest.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.content.application.AggregateSearchService;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentListItem;
import com.feige.v2.content.application.ContentOutletService;
import com.feige.v2.content.application.OutletProjection;
import com.feige.v2.content.domain.ContentOutlet;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.port.SearchIndexPort;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.AUTHOR;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.EXCERPT_TEXT;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.STUDENT;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.PSEUDONYM;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.TENANT_A;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.item;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.maskedAuthor;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.realAuthor;
import static com.feige.v2.web.rest.content.V2ContentEndpointHarness.snapshot;

/**
 * 分发与检索三条读路径的行为断言。重点在两件事：
 * 一是<b>领域已经过滤过的结果不再被本层过滤</b>（无权条目根本到不了视图），
 * 二是<b>匿名/脱敏口径由领域给出</b>——线上只能看到别名，真实作者 ID 不出现在任何一条响应里。
 */
@DisplayName("信息流 / 用户主页 / 内容检索交付面")
class V2ContentFeedControllerTest {

    private static final PublicId CONTENT = PublicId.random();
    private static final PublicId SECOND = PublicId.random();

    private ContentApplicationService contents;
    private ContentOutletService outlets;
    private StudentVerificationApplicationService profiles;
    private AggregateSearchService aggregateSearch;
    private MockMvc mvc;

    @Test
    void deniedGoodsGroupPreservesOtherSearchResults() throws Exception {
        var action = com.feige.v2.contracts.access.BusinessAction.SECONDHAND_LISTING_SEARCH;
        var denied = new com.feige.v2.contracts.access.SchoolActionDenied(
                new com.feige.v2.contracts.access.ActionDecision(action.key,
                        com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED, action.verified, 8),
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                com.feige.v2.contracts.access.SchoolActionDenied.Recovery.SCHOOL_HELP);
        org.mockito.Mockito.doThrow(denied).when(outlets).requireActions(any(), isNull(), eq(action));
        when(aggregateSearch.searchContents(any(), eq("bike"), isNull(), anyInt())).thenReturn(
                new CursorPage<>(List.of(item(CONTENT, ContentType.POST, ContentStatus.PUBLISHED, realAuthor())), null, false));
        mvc.perform(get("/api/v2/search").param("q", "bike").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contents.items[0].id").value(CONTENT.value()))
                .andExpect(jsonPath("$.users.items").isArray())
                .andExpect(jsonPath("$.goods.items").isEmpty())
                .andExpect(jsonPath("$.restrictions.goods.action").value(action.key))
                .andExpect(jsonPath("$.restrictions.goods.recovery").value("SCHOOL_HELP"));
        verify(aggregateSearch).searchUsers(any(), eq("bike"), isNull(), anyInt());
        verify(aggregateSearch, org.mockito.Mockito.never()).searchGoods(anyLong(), any(), any(), anyInt());
    }

    @Test
    void disablingSuggestionsStopsTheHotWordRead() throws Exception {
        org.mockito.Mockito.doThrow(com.feige.v2.kernel.error.ErrorCode.SCHOOL_ACTION_DENIED.of("本校暂停联想"))
                .when(outlets).requireActions(any(), isNull(), eq(com.feige.v2.contracts.access.BusinessAction.DISCOVERY_SUGGEST));
        mvc.perform(get("/api/v2/search/hot").header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SCHOOL_ACTION_DENIED"));
        verifyNoInteractions(aggregateSearch);
    }

    @BeforeEach
    void setUp() {
        contents = mock(ContentApplicationService.class);
        outlets = mock(ContentOutletService.class);
        profiles = mock(StudentVerificationApplicationService.class);
        aggregateSearch = mock(AggregateSearchService.class);
        when(profiles.snapshotFor(any(), anyLong())).thenReturn(snapshot());
        mvc = V2ContentEndpointHarness.mvc(
                new V2ContentFeedController(contents, outlets, profiles, aggregateSearch),
                V2ContentEndpointHarness.tenants());
    }

    // ------------------------------------------------------------------ GET /api/v2/feed

    @Test
    @DisplayName("GET /feed：领域过滤后的条目原样透出，被脱敏作者只出别名，租户字段不进 Content")
    void listsFeed() throws Exception {
        // tab 缺省 RECOMMEND 经 recommendFeed 路由（ON/OFF=时间线；COLD_START 另由 HOT 用例与
        // feige-content 的 FeedRecommendModeTest 锁定），本测试钉住交付面调到 recommendFeed。
        when(contents.recommendFeed(any(), anyLong(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(item(CONTENT, ContentType.POST, ContentStatus.PUBLISHED, maskedAuthor()),
                        item(SECOND, ContentType.REPOST, ContentStatus.UNDER_REVIEW, realAuthor())),
                null, false));

        mvc.perform(get("/api/v2/feed").header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(CONTENT.value()))
                .andExpect(jsonPath("$.items[0].author.authorId").value(PSEUDONYM.value()))
                .andExpect(jsonPath("$.items[0].author.handle").value(V2ContentEndpointHarness.MASKED_HANDLE))
                .andExpect(jsonPath("$.items[0].author.masked").value(true))
                .andExpect(jsonPath("$.items[1].author.authorId").value(AUTHOR.value()))
                .andExpect(jsonPath("$.items[1].kind").value("REPOST"))
                .andExpect(jsonPath("$.items[1].state").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.items[0].excerpt").value(EXCERPT_TEXT))
                .andExpect(jsonPath("$.items[0].tenantId").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false));

        // tab 缺省 = RECOMMEND，与 SCHOOL 同一个本校作用域；limit 原样透传，由领域钳制。
        verify(contents).recommendFeed(any(), eq(TENANT_A), isNull(), eq(20));
    }

    @Test
    @DisplayName("GET /feed?tab=FOLLOWING：按当前租户的关注关系查询并保持游标")
    void followingTabUsesTenantScopedCursorFeed() throws Exception {
        when(contents.followingFeed(any(), eq(TENANT_A), any(), eq("CURSOR_FIRST"), eq(5)))
                .thenReturn(new CursorPage<>(List.of(item(CONTENT, ContentType.POST, ContentStatus.PUBLISHED,
                        realAuthor())), "CURSOR_NEXT", true));

        mvc.perform(get("/api/v2/feed")
                        .header("Authorization", "Bearer student-token")
                        .param("tab", "FOLLOWING")
                        .param("cursor", "CURSOR_FIRST")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(CONTENT.value()))
                .andExpect(jsonPath("$.nextCursor").value("CURSOR_NEXT"))
                .andExpect(jsonPath("$.hasMore").value(true));
        verify(contents).followingFeed(any(), eq(TENANT_A), any(), eq("CURSOR_FIRST"), eq(5));
    }

    @Test
    @DisplayName("GET /feed?tab=HOT：走热门出口 hotFeed，随项 hotScore 下发；时间线出口不带 hotScore")
    void hotTabUsesHotFeedAndSerializesScore() throws Exception {
        ContentListItem scored = item(CONTENT, ContentType.POST, ContentStatus.PUBLISHED, realAuthor())
                .withHotScore(42L);
        when(contents.hotFeed(any(), eq(TENANT_A), eq("CURSOR_FIRST"), eq(5)))
                .thenReturn(new CursorPage<>(List.of(scored), "CURSOR_NEXT", true));

        mvc.perform(get("/api/v2/feed")
                        .header("Authorization", "Bearer student-token")
                        .param("tab", "HOT")
                        .param("cursor", "CURSOR_FIRST")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(CONTENT.value()))
                .andExpect(jsonPath("$.items[0].hotScore").value(42))
                .andExpect(jsonPath("$.nextCursor").value("CURSOR_NEXT"))
                .andExpect(jsonPath("$.hasMore").value(true));
        verify(contents).hotFeed(any(), eq(TENANT_A), eq("CURSOR_FIRST"), eq(5));
        // HOT 不得落到时间线/关注流/推荐路由出口：避免两个排序键混在一条候选链上
        verify(contents, org.mockito.Mockito.never()).feed(any(), anyLong(), any(), anyInt());
        verify(contents, org.mockito.Mockito.never()).recommendFeed(any(), anyLong(), any(), anyInt());
    }

    @Test
    @DisplayName("GET /feed?tab=FOLLOWING：没有关注内容时返回空页而不是 503")
    void followingTabReturnsEmptyPageWhenNoFollowedContent() throws Exception {
        when(contents.followingFeed(any(), eq(TENANT_A), any(), isNull(), eq(20)))
                .thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/feed")
                        .header("Authorization", "Bearer student-token")
                        .param("tab", "FOLLOWING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
        verify(contents).followingFeed(any(), eq(TENANT_A), any(), isNull(), eq(20));
    }

    @Test
    @DisplayName("GET /feed 未认证 401：契约声明该出口需要登录态")
    void feedRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/feed"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contents, outlets);
    }

    // ------------------------------------------------------------------ GET /api/v2/users/{id}/contents

    @Test
    @DisplayName("GET /users/{id}/contents：路径作者进 profileFeed，游标与页大小透传")
    void listsUserContents() throws Exception {
        when(contents.profileFeed(any(), anyLong(), any(), any(), anyInt()))
                .thenReturn(new CursorPage<>(List.of(item(CONTENT, ContentType.POST, ContentStatus.PUBLISHED,
                        realAuthor())), "CURSOR_NEXT", true));

        mvc.perform(get("/api/v2/users/" + AUTHOR.value() + "/contents")
                        .header("Authorization", "Bearer student-token")
                        .param("cursor", "CURSOR_FIRST")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(CONTENT.value()))
                .andExpect(jsonPath("$.items[0].author.authorId").value(AUTHOR.value()))
                .andExpect(jsonPath("$.items[0].author.masked").value(false))
                .andExpect(jsonPath("$.nextCursor").value("CURSOR_NEXT"))
                .andExpect(jsonPath("$.hasMore").value(true));

        verify(contents).profileFeed(any(), eq(TENANT_A), eq(AUTHOR), eq("CURSOR_FIRST"), eq(5));
    }

    @Test
    @DisplayName("GET /users/{id}/contents 非法作者 ID → 400，不打进领域")
    void userContentsRejectsMalformedId() throws Exception {
        mvc.perform(get("/api/v2/users/123/contents").header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(contents);
    }

    @Test
    @DisplayName("GET /users/{id}/contents 未认证 401")
    void userContentsRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v2/users/" + AUTHOR.value() + "/contents"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(contents);
    }

    // ------------------------------------------------------------------ GET /api/v2/search/contents

    @Test
    @DisplayName("GET /search/contents：检索词与服务端租户进 Query，无权条目由领域逐条丢弃")
    void searchesContents() throws Exception {
        when(outlets.search(any(), any())).thenReturn(new CursorPage<>(
                List.of(searchItem(SECOND, AccessDecision.MASKED_EXCERPT)), null, false));

        mvc.perform(get("/api/v2/search/contents")
                        .header("Authorization", "Bearer student-token")
                        .param("q", "失物招领")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(SECOND.value()))
                .andExpect(jsonPath("$.items[0].excerpt").value(AccessDecision.MASKED_EXCERPT))
                .andExpect(jsonPath("$.items[0].body").doesNotExist())
                .andExpect(jsonPath("$.items[0].tenantId").doesNotExist());

        ArgumentCaptor<SearchIndexPort.Query> query = ArgumentCaptor.forClass(SearchIndexPort.Query.class);
        verify(outlets).search(any(), query.capture());
        assertThat(query.getValue().tenantId()).isEqualTo(TENANT_A);
        assertThat(query.getValue().keyword()).isEqualTo("失物招领");
        assertThat(query.getValue().limit()).isEqualTo(10);
        assertThat(query.getValue().boardId()).isNull();
        // 单域检索也要落 search_log（热搜词的唯一事实源），否则按 tab 搜永远上不了热搜
        verify(aggregateSearch).recordSearch(eq(TENANT_A), eq(STUDENT.uuid()), eq("失物招领"));
    }

    @Test
    @DisplayName("GET /search/contents：q 缺失 400")
    void searchGuardsParameters() throws Exception {
        mvc.perform(get("/api/v2/search/contents").header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verifyNoInteractions(outlets);
    }

    @Test
    @DisplayName("GET /search/contents?q 超 64：仍按 SearchIndexPort 400，且失败检索不落 search_log")
    void searchRejectsOversizedKeywordWithoutLogging() throws Exception {
        mvc.perform(get("/api/v2/search/contents")
                        .header("Authorization", "Bearer student-token")
                        .param("q", "字".repeat(65)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(aggregateSearch);
        verifyNoInteractions(outlets);
    }

    @Test
    @DisplayName("GET /search/contents?limit=60：检索端口只允许 1~50 → 400，不在交付层偷偷改写")
    void searchRejectsOversizedPage() throws Exception {
        mvc.perform(get("/api/v2/search/contents")
                        .header("Authorization", "Bearer student-token")
                        .param("q", "关键词")
                        .param("limit", "60"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(outlets);
    }

    @Test
    @DisplayName("GET /search/contents 未认证 401")
    void searchRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/search/contents").param("q", "关键词"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(outlets);
    }

    // ------------------------------------------------------------------ 私有

    /**
     * 搜索摘要替身。注意 {@code ContentListItem} 的构造期不变式只禁止"被拒摘要带正文"，
     * 而降级链路（SQL 镜像无 filter）会把无权条目送进来由领域丢弃——这里构造的是<b>已被允许</b>
     * 的条目，文本恰好是占位文案，用来断言交付层不改写领域给的任何一项。
     */
    private static ContentListItem searchItem(PublicId contentId, String text) {
        OutletProjection excerpt = new OutletProjection(ContentOutlet.SEARCH_SUMMARY, true, null, text,
                PSEUDONYM, V2ContentEndpointHarness.MASKED_HANDLE, V2ContentEndpointHarness.POLICY_VERSION);
        return new ContentListItem(contentId, ContentType.POST, ContentStatus.PUBLISHED, excerpt, maskedAuthor(),
                null,
                V2ContentEndpointHarness.BOARD, V2ContentEndpointHarness.T0, V2ContentEndpointHarness.T0, false,
                V2ContentEndpointHarness.POLICY_VERSION,
                com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.SCHOOL_ONLY,
                java.util.List.of(), java.util.List.of(), null, null);
    }
}
