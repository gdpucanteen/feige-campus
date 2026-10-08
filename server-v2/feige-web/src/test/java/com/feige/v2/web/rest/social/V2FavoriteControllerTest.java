package com.feige.v2.web.rest.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.application.FavoriteApplicationService;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.domain.FavoriteFolder;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.ReactionTargetType;

/**
 * 收藏夹交付面行为：{@code GET/POST /api/v2/favorites/folders}、
 * {@code PATCH/DELETE /api/v2/favorites/folders/{id}} 与
 * {@code POST /api/v2/favorites/folders/{id}/items} 各覆盖 happy path、未认证 401、一条领域错误。
 *
 * <p>另外钉住两件事：可变聚合 {@link FavoriteFolder} 的字段是逐个映射的（契约声明的
 * {@code visibility} 自 updateFavoriteFolder 起投影；契约未声明的 {@code ownerId/updatedAt}
 * 与领域里没有的 {@code isDefault} 不得出现在响应里），以及契约允许但领域尚未接入的
 * COURSE 收藏目标以 503 显式拒绝（LISTING 自 V65 批次起是合法目标）。
 */
@DisplayName("社交 · 收藏夹")
class V2FavoriteControllerTest {

    private static final PublicId FOLDER_ID = PublicId.random();
    private static final PublicId OTHER_FOLDER_ID = PublicId.random();
    private static final PublicId TARGET_ID = PublicId.random();
    private static final PublicId ITEM_ID = PublicId.random();

    private FavoriteApplicationService favorites;
    private StudentVerificationApplicationService profiles;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        favorites = mock(FavoriteApplicationService.class);
        profiles = V2SocialEndpointHarness.profiles();
        mvc = V2SocialEndpointHarness.mvc(new V2FavoriteController(favorites, profiles));
    }

    private static FavoriteFolder folder(PublicId id, String name, int itemCount) {
        return FavoriteFolder.restore(id, V2SocialEndpointHarness.STUDENT, V2SocialEndpointHarness.TENANT_A, name,
                FavoriteFolder.Visibility.PRIVATE, itemCount, V2SocialEndpointHarness.T0,
                V2SocialEndpointHarness.T0.plusSeconds(60), 3L);
    }

    // ------------------------------------------------------------------ PATCH / DELETE 自己的收藏夹

    @Test
    @DisplayName("PATCH /folders/{id}：改名 200 回新夹（含 visibility 投影），幂等键必带")
    void renamesFolder() throws Exception {
        when(favorites.foldersOf(any())).thenReturn(List.of(folder(FOLDER_ID, "考研资料", 4)));
        when(favorites.rename(any(), eq(FOLDER_ID), eq("考研资料·新"))).thenReturn(folder(FOLDER_ID, "考研资料·新", 4));

        mvc.perform(patch("/api/v2/favorites/folders/{id}", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"name\":\"考研资料·新\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("考研资料·新"))
                .andExpect(jsonPath("$.visibility").value("PRIVATE"));

        verify(favorites).rename(any(), eq(FOLDER_ID), eq("考研资料·新"));
    }

    @Test
    @DisplayName("PATCH 别人的收藏夹：预检 404（收藏夹存在性是隐私），领域未触")
    void patchesForeignFolderNotFound() throws Exception {
        when(favorites.foldersOf(any())).thenReturn(List.of());
        mvc.perform(patch("/api/v2/favorites/folders/{id}", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"name\":\"改你的夹子\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        verify(favorites, org.mockito.Mockito.never()).rename(any(), eq(FOLDER_ID), eq("改你的夹子"));
    }

    @Test
    @DisplayName("DELETE /folders/{id}：204 软删，幂等键直送领域")
    void deletesFolder() throws Exception {
        when(favorites.foldersOf(any())).thenReturn(List.of(folder(FOLDER_ID, "考研资料", 4)));

        mvc.perform(delete("/api/v2/favorites/folders/{id}", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isNoContent());
        verify(favorites).delete(any(), eq(FOLDER_ID));
    }

    @Test
    @DisplayName("PATCH 全空请求体：400，不进领域")
    void emptyPatchRejected() throws Exception {
        mvc.perform(patch("/api/v2/favorites/folders/{id}", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(favorites);
    }

    // ------------------------------------------------------------------ GET 列表

    @Test
    @DisplayName("GET /favorites/folders：完整集合 + 恒为终页（nextCursor 被省略、hasMore=false）")
    void listsOwnFolders() throws Exception {
        when(favorites.foldersOf(any())).thenReturn(List.of(folder(FOLDER_ID, "考研资料", 4),
                folder(OTHER_FOLDER_ID, "竞赛", 0)));

        mvc.perform(get("/api/v2/favorites/folders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(FOLDER_ID.value()))
                .andExpect(jsonPath("$.items[0].id").isString())
                .andExpect(jsonPath("$.items[0].name").value("考研资料"))
                .andExpect(jsonPath("$.items[0].itemCount").value(4))
                .andExpect(jsonPath("$.items[0].itemCount").isNumber())
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.items[1].id").value(OTHER_FOLDER_ID.value()))
                .andExpect(jsonPath("$.items[0].visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.items[0].ownerId").doesNotExist())
                .andExpect(jsonPath("$.items[0].updatedAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].isDefault").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ViewerAccess> viewer = ArgumentCaptor.forClass(ViewerAccess.class);
        verify(favorites).foldersOf(viewer.capture());
        assertThat(viewer.getValue().actorId()).isEqualTo(V2SocialEndpointHarness.STUDENT);
        assertThat(viewer.getValue().activeTenantId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
        assertThat(viewer.getValue().policyVersion()).isEqualTo(7L);
    }

    @Test
    @DisplayName("GET /favorites/folders：领域抛 TENANT_CONTEXT_MISSING 时不兜成空列表，原样 401")
    void folderListKeepsDomainError() throws Exception {
        when(favorites.foldersOf(any())).thenThrow(ErrorCode.TENANT_CONTEXT_MISSING.of("未登录不能查看收藏夹列表"));

        mvc.perform(get("/api/v2/favorites/folders")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }

    // ------------------------------------------------------------------ POST 新建

    @Test
    @DisplayName("POST /favorites/folders：201 返回新文件夹，itemCount 从 0 起")
    void createsFolder() throws Exception {
        when(favorites.create(any(), any())).thenReturn(folder(FOLDER_ID, "考研资料", 0));

        mvc.perform(post("/api/v2/favorites/folders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"name\":\"考研资料\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(FOLDER_ID.value()))
                .andExpect(jsonPath("$.name").value("考研资料"))
                .andExpect(jsonPath("$.itemCount").value(0))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"));

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(favorites).create(ctx.capture(), eq("考研资料"));
        assertThat(ctx.getValue().tenantId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
        assertThat(ctx.getValue().idempotencyKey()).isNotNull();
        assertThat(ctx.getValue().traceId()).isNotBlank();
    }

    @Test
    @DisplayName("POST /favorites/folders：超配额 → 领域 QUOTA_EXCEEDED 出 409")
    void folderQuotaKeepsDomainError() throws Exception {
        when(favorites.create(any(), any())).thenThrow(ErrorCode.QUOTA_EXCEEDED.of("收藏夹数量已达上限"));

        mvc.perform(post("/api/v2/favorites/folders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"name\":\"第 N+1 个\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("QUOTA_EXCEEDED"));
    }

    @Test
    @DisplayName("POST /favorites/folders：契约上限 32 字，交付层不加更严的本地限制（30 字限制归聚合）")
    void contractNameLimitIsRespectedAtTheEdge() throws Exception {
        String name31 = "1234567890123456789012345678901";
        assertThat(name31).hasSize(31);
        when(favorites.create(any(), any())).thenThrow(ErrorCode.VALIDATION_FAILED.of("收藏夹名称不得超过 30 字"));

        mvc.perform(post("/api/v2/favorites/folders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"name\":\"" + name31 + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 边界放行、聚合拒绝：证明 400 来自领域口径而不是交付层自己另写了一套长度
        verify(favorites).create(any(), eq(name31));
    }

    @Test
    @DisplayName("POST /favorites/folders：name 缺失 → 400，不进领域")
    void blankFolderNameIsRejected() throws Exception {
        mvc.perform(post("/api/v2/favorites/folders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(favorites);
    }

    // ------------------------------------------------------------------ POST 收藏条目

    @Test
    @DisplayName("POST /favorites/folders/{id}/items：201 返回收藏事实，folderId 取路径")
    void addsFavoriteItem() throws Exception {
        when(favorites.favoriteItem(any(), any(), any(), any())).thenReturn(
                new FavoriteApplicationService.FavoriteItemView(ITEM_ID, FOLDER_ID, ReactionTargetType.CONTENT,
                        TARGET_ID, V2SocialEndpointHarness.T0, true));

        mvc.perform(post("/api/v2/favorites/folders/{id}/items", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ITEM_ID.value()))
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.folderId").value(FOLDER_ID.value()))
                .andExpect(jsonPath("$.folderId").isString())
                .andExpect(jsonPath("$.targetId").value(TARGET_ID.value()))
                .andExpect(jsonPath("$.targetType").value("CONTENT"))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.created").doesNotExist());

        ArgumentCaptor<SocialCommandContext> ctx = ArgumentCaptor.forClass(SocialCommandContext.class);
        verify(favorites).favoriteItem(ctx.capture(), eq(FOLDER_ID), eq(ReactionTargetType.CONTENT), eq(TARGET_ID));
        assertThat(ctx.getValue().actorId()).isEqualTo(V2SocialEndpointHarness.STUDENT);
    }

    @Test
    @DisplayName("POST /favorites/folders/{id}/items(targetType=LISTING)：合法目标（V65），按 LISTING 维度落事实")
    void listingFavoriteTargetIsAccepted() throws Exception {
        when(favorites.favoriteItem(any(), any(), any(), any())).thenReturn(
                new FavoriteApplicationService.FavoriteItemView(ITEM_ID, FOLDER_ID, ReactionTargetType.LISTING,
                        TARGET_ID, V2SocialEndpointHarness.T0, true));

        mvc.perform(post("/api/v2/favorites/folders/{id}/items", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"LISTING\",\"targetId\":\"" + TARGET_ID.value() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.targetType").value("LISTING"))
                .andExpect(jsonPath("$.targetId").value(TARGET_ID.value()));

        verify(favorites).favoriteItem(any(), org.mockito.ArgumentMatchers.eq(FOLDER_ID),
                org.mockito.ArgumentMatchers.eq(ReactionTargetType.LISTING), org.mockito.ArgumentMatchers.eq(TARGET_ID));
    }

    @Test
    @DisplayName("POST /favorites/folders/{id}/items：收藏夹不是自己的 → 领域 ACCESS_DENIED 出 403")
    void foreignFolderIsDeniedByDomain() throws Exception {
        when(favorites.favoriteItem(any(), any(), any(), any()))
                .thenThrow(ErrorCode.ACCESS_DENIED.of("只能操作自己的收藏夹"));

        mvc.perform(post("/api/v2/favorites/folders/{id}/items", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"COMMENT\",\"targetId\":\"" + TARGET_ID.value() + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    // ------------------------------------------------------------------ 横切：认证与幂等

    @Test
    @DisplayName("未认证：三条路由都 401 TENANT_CONTEXT_MISSING，不进 Controller")
    void unauthenticatedIsRejectedOnEveryRoute() throws Exception {
        mvc.perform(get("/api/v2/favorites/folders"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(post("/api/v2/favorites/folders")
                        .contentType("application/json").content("{\"name\":\"匿名建夹\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(post("/api/v2/favorites/folders/{id}/items", FOLDER_ID.value())
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(get("/api/v2/favorites/folders/{id}/items", FOLDER_ID.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(favorites);
    }

    @Test
    @DisplayName("缺 Idempotency-Key：两条写路由都 400 VALIDATION_FAILED")
    void writesRequireIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/favorites/folders")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json").content("{\"name\":\"没有幂等键\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/favorites/folders/{id}/items", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(favorites);
    }

    @Test
    @DisplayName("路径 ID 非 UUIDv7 → 400，不把非法 ID 透传进领域")
    void malformedPathIdIsRejected() throws Exception {
        mvc.perform(post("/api/v2/favorites/folders/{id}/items", "00000000-0000-0000-0000-000000000000")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2SocialEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"targetType\":\"CONTENT\",\"targetId\":\"" + TARGET_ID.value() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(favorites);
    }

    // ------------------------------------------------------------------ GET 条目列表

    @Test
    @DisplayName("GET /folders/{id}/items：条目游标分页（items/nextCursor/hasMore），游标与 limit 原样进用例")
    void listsFolderItems() throws Exception {
        when(favorites.items(any(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(new FavoriteApplicationService.FavoriteItemView(ITEM_ID, FOLDER_ID,
                        ReactionTargetType.CONTENT, TARGET_ID, V2SocialEndpointHarness.T0, false),
                        new FavoriteApplicationService.FavoriteItemView(PublicId.random(), FOLDER_ID,
                                ReactionTargetType.COMMENT, PublicId.random(),
                                V2SocialEndpointHarness.T0.plusSeconds(60), false)),
                null, false));

        mvc.perform(get("/api/v2/favorites/folders/{id}/items", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(ITEM_ID.value()))
                .andExpect(jsonPath("$.items[0].id").isString())
                .andExpect(jsonPath("$.items[0].folderId").value(FOLDER_ID.value()))
                .andExpect(jsonPath("$.items[0].targetType").value("CONTENT"))
                .andExpect(jsonPath("$.items[0].targetId").value(TARGET_ID.value()))
                .andExpect(jsonPath("$.items[0].createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.items[1].targetType").value("COMMENT"))
                .andExpect(jsonPath("$.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ViewerAccess> viewer = ArgumentCaptor.forClass(ViewerAccess.class);
        verify(favorites).items(viewer.capture(), org.mockito.ArgumentMatchers.eq(FOLDER_ID),
                org.mockito.ArgumentMatchers.eq((String) null), org.mockito.ArgumentMatchers.eq(20));
        assertThat(viewer.getValue().actorId()).isEqualTo(V2SocialEndpointHarness.STUDENT);
        assertThat(viewer.getValue().activeTenantId()).isEqualTo(V2SocialEndpointHarness.TENANT_A);
    }

    @Test
    @DisplayName("GET /folders/{id}/items：翻页游标继续传给用例，hasMore=true 带出 nextCursor")
    void listsFolderItemsWithCursor() throws Exception {
        when(favorites.items(any(), any(), any(), anyInt())).thenReturn(new CursorPage<>(
                List.of(new FavoriteApplicationService.FavoriteItemView(ITEM_ID, FOLDER_ID,
                        ReactionTargetType.CONTENT, TARGET_ID, V2SocialEndpointHarness.T0, false)),
                ITEM_ID.value(), true));

        mvc.perform(get("/api/v2/favorites/folders/{id}/items", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token")
                        .param("cursor", ITEM_ID.value()).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.nextCursor").value(ITEM_ID.value()))
                .andExpect(jsonPath("$.hasMore").value(true));

        verify(favorites).items(any(), any(), org.mockito.ArgumentMatchers.eq(ITEM_ID.value()),
                org.mockito.ArgumentMatchers.eq(1));
    }

    @Test
    @DisplayName("GET /folders/{id}/items：他人（含不存在）的夹子按领域口径 404，不确认存在性")
    void foreignFolderItemsAreNotFound() throws Exception {
        when(favorites.items(any(), any(), any(), anyInt()))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("收藏夹不存在"));

        mvc.perform(get("/api/v2/favorites/folders/{id}/items", FOLDER_ID.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /folders/{id}/items：路径 ID 非 UUIDv7 → 400，不进领域")
    void itemsRejectMalformedFolderId() throws Exception {
        mvc.perform(get("/api/v2/favorites/folders/{id}/items", "00000000-0000-0000-0000-000000000000")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(favorites);
    }
}
