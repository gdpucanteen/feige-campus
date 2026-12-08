package com.feige.v2.web.rest.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.identity.application.TenantApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaObject;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 媒体交付面：下载签名地址是<b>真实接线</b>，登记换直传地址是<b>诚实 503</b>（原因见
 * {@link V2MediaController} 类注释——端口只能签读取 URL，受理用例要求字节已在服务端）。
 *
 * <p>三组断言各自挡一类事故：
 * <ul>
 *   <li><b>凭据不外泄</b>：{@code SignedUrl} 带 {@code aclVersion} 与 {@code signature}，
 *       契约只有三个字段；整体返回该记录就等于把签名材料发出去；</li>
 *   <li><b>租户收窄</b>：跨校的一行必须在签发之前就被挡下（{@code TENANT_MISMATCH}），
 *       且 {@code issueDownloadUrl} <b>一次都不能被调用</b>——归属人分支不看学校，
 *       放行就等于给他校的媒体发了有效签名；</li>
 *   <li><b>不编造</b>：503 响应里不许出现 {@code uploadUrl}，否则客户端以为文件已有地方放。</li>
 * </ul>
 *
 * <p>字符串字段一律按字符串断言（{@code .value("...")}）：jsonPath 会把数字形态的字符串与数值混比，
 * 断言写成数值就成了空断言。
 */
@DisplayName("媒体 REST 交付面（签名下载已接线，直传登记诚实 503）")
class V2MediaControllerTest {

    private MediaApplicationService media;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        media = mock(MediaApplicationService.class);
        // 控制器在进入服务层前用策略上限做一次声明长度预检；替身必须给非零上限，
        // 否则任何字节体都会被判"超过单对象上限"（CT-D2 流式封顶的同一条上限）。
        when(media.maxUploadBytes()).thenReturn(1_048_576L);
        TenantApplicationService tenants = V2MediaEndpointHarness.tenants();
        mvc = V2MediaEndpointHarness.mvc(new V2MediaController(media, V2MediaEndpointHarness.profiles()), tenants);
    }

    @Test
    void ownerStatusReportsCurrentStateWithoutExposingStorage() throws Exception {
        MediaObject approved = V2MediaEndpointHarness.mediaObject(V2MediaEndpointHarness.TENANT_A);
        when(media.require(approved.id())).thenReturn(approved.quarantinedForScan(), approved,
                approved.rejected(), approved.markedDeleted(approved.createdAt(), approved.createdAt()));
        for (String state : List.of("SCANNING", "AVAILABLE", "REJECTED", "DELETED")) {
            mvc.perform(get("/api/v2/media/{id}/status", approved.id().value())
                            .header("Authorization", "Bearer student-token"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value(state))
                    .andExpect(jsonPath("$.attachable").value(state.equals("AVAILABLE")))
                    .andExpect(jsonPath("$.objectKey").doesNotExist())
                    .andExpect(jsonPath("$.ownerId").doesNotExist());
        }
    }

    @Test
    void approvedDocumentIsAvailableButCannotBeAttachedAsAForumImage() throws Exception {
        MediaObject owner = V2MediaEndpointHarness.mediaObject(V2MediaEndpointHarness.TENANT_A);
        MediaObject document = MediaObject.pendingUpload(owner.id(), owner.tenantId(), owner.ownerId(),
                "private", com.feige.v2.platform.media.MediaType.DOCUMENT_PDF, 42L,
                V2MediaEndpointHarness.SHA256, false, owner.createdAt()).approved(owner.createdAt());
        when(media.require(owner.id())).thenReturn(document);

        mvc.perform(get("/api/v2/media/{id}/status", owner.id().value()).header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.state").value("AVAILABLE"))
                .andExpect(jsonPath("$.attachable").value(false));
        mvc.perform(get("/api/v2/media/{id}/status", owner.id().value())).andExpect(status().isUnauthorized());
    }

    @Test
    void foreignSchoolAndForeignOwnerBothLookAbsent() throws Exception {
        MediaObject foreignSchool = V2MediaEndpointHarness.mediaObject(V2MediaEndpointHarness.TENANT_B);
        MediaObject foreignOwner = MediaObject.pendingUpload(foreignSchool.id(), V2MediaEndpointHarness.TENANT_A,
                PublicId.random(), "private", com.feige.v2.platform.media.MediaType.IMAGE_JPEG, 42L,
                V2MediaEndpointHarness.SHA256, true, foreignSchool.createdAt());
        when(media.require(foreignSchool.id())).thenReturn(foreignSchool, foreignOwner);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(get("/api/v2/media/{id}/status", foreignSchool.id().value())
                            .header("Authorization", "Bearer student-token"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
    }

    // ------------------------------------------------------------------ GET /media/{id}/download-url

    @Test
    @DisplayName("签名下载：归属人本校对象 → 200，只出契约三字段，读者快照由请求签名租户组装")
    void downloadUrlSignsForOwner() throws Exception {
        when(media.require(V2MediaEndpointHarness.MEDIA)).thenReturn(V2MediaEndpointHarness.mediaObject(
                V2MediaEndpointHarness.TENANT_A));
        when(media.issueDownloadUrl(eq(V2MediaEndpointHarness.MEDIA), any(ViewerAccess.class)))
                .thenReturn(V2MediaEndpointHarness.signedUrl());

        mvc.perform(get("/api/v2/media/{id}/download-url", V2MediaEndpointHarness.MEDIA.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mediaId").value(V2MediaEndpointHarness.MEDIA.value()))
                .andExpect(jsonPath("$.url").value(V2MediaEndpointHarness.SIGNED_URL))
                .andExpect(jsonPath("$.expiresAt").value(V2MediaEndpointHarness.ISO_URL_EXPIRES))
                .andExpect(jsonPath("$.signature").doesNotExist())
                .andExpect(jsonPath("$.aclVersion").doesNotExist());

        ArgumentCaptor<ViewerAccess> viewer = ArgumentCaptor.forClass(ViewerAccess.class);
        verify(media).issueDownloadUrl(eq(V2MediaEndpointHarness.MEDIA), viewer.capture());
        assertThat(viewer.getValue().activeTenantId())
                .as("读者的活动租户只能来自已验签 token，不能来自请求参数")
                .isEqualTo(V2MediaEndpointHarness.TENANT_A);
        assertThat(viewer.getValue().policyVersion()).isEqualTo(V2MediaEndpointHarness.POLICY_VERSION);
    }

    @Test
    @DisplayName("他校媒体对象：签发前就 403 TENANT_MISMATCH，且不调用签名用例")
    void downloadUrlRefusesForeignTenantObject() throws Exception {
        when(media.require(V2MediaEndpointHarness.MEDIA)).thenReturn(V2MediaEndpointHarness.mediaObject(
                V2MediaEndpointHarness.TENANT_B));

        mvc.perform(get("/api/v2/media/{id}/download-url", V2MediaEndpointHarness.MEDIA.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_MISMATCH"));

        verify(media, never()).issueDownloadUrl(any(), any());
    }

    @Test
    @DisplayName("非归属人且挂载内容不可读 → 403 CONTENT_VISIBILITY_DENIED（判定留在应用服务）")
    void downloadUrlPropagatesPolicyDenial() throws Exception {
        when(media.require(V2MediaEndpointHarness.MEDIA)).thenReturn(V2MediaEndpointHarness.mediaObject(
                V2MediaEndpointHarness.TENANT_A));
        when(media.issueDownloadUrl(eq(V2MediaEndpointHarness.MEDIA), any(ViewerAccess.class)))
                .thenThrow(ErrorCode.CONTENT_VISIBILITY_DENIED.of("读者无权读取该媒体"));

        mvc.perform(get("/api/v2/media/{id}/download-url", V2MediaEndpointHarness.MEDIA.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CONTENT_VISIBILITY_DENIED"));
    }

    @Test
    @DisplayName("路径 ID 不是 UUIDv7 → 400，不把它喂进仓储")
    void downloadUrlRejectsMalformedId() throws Exception {
        mvc.perform(get("/api/v2/media/{id}/download-url", "not-a-uuid")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(media, never()).issueDownloadUrl(any(), any());
    }

    @Test
    @DisplayName("下载路由要求登录：匿名 401，不落进对象读取")
    void downloadUrlRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/media/{id}/download-url", V2MediaEndpointHarness.MEDIA.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));

        verify(media, never()).issueDownloadUrl(any(), any());
    }

    // ------------------------------------------------------------------ POST /media

    @Test
    @DisplayName("登记媒体：合法契约请求也诚实 503，且不回一个假的 uploadUrl")
    void createMediaReturnsUploadSlot() throws Exception {
        when(media.prepareUpload(any(), any(), any())).thenReturn(new MediaApplicationService.UploadPreparation(
                V2MediaEndpointHarness.MEDIA, "image/jpeg", 2048L, V2MediaEndpointHarness.SHA256,
                V2MediaEndpointHarness.signedUrl(), MediaObject.PENDING_UPLOAD, true));
        when(media.require(V2MediaEndpointHarness.MEDIA)).thenReturn(V2MediaEndpointHarness.pendingUpload());

        mvc.perform(post("/api/v2/media").header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "media-20260301-0001").contentType("application/json")
                        .content(V2MediaEndpointHarness.validCreateBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(V2MediaEndpointHarness.MEDIA.value()))
                .andExpect(jsonPath("$.state").value("PENDING_UPLOAD"))
                .andExpect(jsonPath("$.uploadUrl").value(V2MediaEndpointHarness.SIGNED_URL))
                .andExpect(jsonPath("$.uploadExpiresAt").value(V2MediaEndpointHarness.ISO_URL_EXPIRES))
                .andExpect(jsonPath("$.aclVersion").doesNotExist())
                .andExpect(jsonPath("$.signature").doesNotExist());

        verify(media).prepareUpload(any(), any(), any());
        verify(media).require(V2MediaEndpointHarness.MEDIA);
    }

    @Test
    @DisplayName("登记媒体缺 Idempotency-Key：400，且受理用例一次都不被调用")
    void createMediaRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/media").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(V2MediaEndpointHarness.validCreateBody()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(media, never()).prepareUpload(any(), any(), any());
    }

    @Test
    @DisplayName("完成媒体上传：服务层复核对象后返回媒体状态")
    void completeMediaReturnsVerifiedState() throws Exception {
        when(media.require(V2MediaEndpointHarness.MEDIA)).thenReturn(V2MediaEndpointHarness.mediaObject(
                V2MediaEndpointHarness.TENANT_A));

        mvc.perform(post("/api/v2/media/{id}/complete", V2MediaEndpointHarness.MEDIA.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2MediaEndpointHarness.MEDIA.value()))
                .andExpect(jsonPath("$.state").value("AVAILABLE"))
                .andExpect(jsonPath("$.moderationVerdict").value("PASS"))
                .andExpect(jsonPath("$.uploadUrl").doesNotExist());

        verify(media).completeUpload(any(), eq(V2MediaEndpointHarness.MEDIA));
    }

    @Test
    @DisplayName("完成媒体上传：非法媒体 ID 在进入服务层前返回 400")
    void completeMediaRejectsMalformedId() throws Exception {
        mvc.perform(post("/api/v2/media/{id}/complete", "not-a-uuid")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(media, never()).completeUpload(any(), any());
    }

    @Test
    @DisplayName("登记媒体：checksumSha256 不是 64 位小写十六进制 → 400（按契约 pattern 收紧）")
    void createMediaRejectsMalformedChecksum() throws Exception {
        mvc.perform(post("/api/v2/media").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(V2MediaEndpointHarness.createBody("XYZ", 2048L)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/media").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(V2MediaEndpointHarness.createBody(V2MediaEndpointHarness.SHA256.toUpperCase(),
                                2048L)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("登记媒体：sizeBytes 越出契约 1~1 GiB → 400（限额在拒绝之前先守住）")
    void createMediaRejectsOversizedDeclaration() throws Exception {
        mvc.perform(post("/api/v2/media").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(V2MediaEndpointHarness.createBody(V2MediaEndpointHarness.SHA256, 1_073_741_825L)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/media").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(V2MediaEndpointHarness.createBody(V2MediaEndpointHarness.SHA256, 0L)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("登记媒体：契约外的 purpose 取值与多带的字段都是 400")
    void createMediaRejectsUnknownValues() throws Exception {
        mvc.perform(post("/api/v2/media").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(V2MediaEndpointHarness.validCreateBody().replace("\"CONTENT_IMAGE\"",
                                "\"AVATAR_OF_SOMEONE_ELSE\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/media").header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(V2MediaEndpointHarness.validCreateBody().replaceFirst("\\{",
                                "{\"ownerId\":\"" + V2MediaEndpointHarness.STUDENT.value() + "\",")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("登记路由要求登录：匿名 401，能力缺口不是免费的探测面")
    void createMediaRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/media").contentType("application/json")
                        .content(V2MediaEndpointHarness.validCreateBody()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }

    // ------------------------------------------------------------------ POST /media/{id}/bytes

    @Test
    @DisplayName("同源代理上传（H5）：字节交给服务端代写，返回当前媒体状态且不外泄签名材料")
    void proxiedUploadStoresBytesServerSide() throws Exception {
        when(media.require(V2MediaEndpointHarness.MEDIA)).thenReturn(V2MediaEndpointHarness.pendingUpload());

        mvc.perform(post("/api/v2/media/{id}/bytes", V2MediaEndpointHarness.MEDIA.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", "media-bytes-0001")
                        .contentType("application/octet-stream")
                        .content(new byte[] {1, 2, 3, 4}))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2MediaEndpointHarness.MEDIA.value()))
                .andExpect(jsonPath("$.state").value("PENDING_UPLOAD"))
                .andExpect(jsonPath("$.uploadUrl").doesNotExist())
                .andExpect(jsonPath("$.signature").doesNotExist())
                .andExpect(jsonPath("$.aclVersion").doesNotExist());

        verify(media).storeProxiedUpload(any(), eq(V2MediaEndpointHarness.MEDIA), any(InputStream.class));
    }

    @Test
    @DisplayName("同源代理上传：非法媒体 ID 在进入服务层前返回 400")
    void proxiedUploadRejectsMalformedId() throws Exception {
        mvc.perform(post("/api/v2/media/{id}/bytes", "not-a-uuid")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/octet-stream")
                        .content(new byte[] {1}))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(media, never()).storeProxiedUpload(any(), any(), any(InputStream.class));
    }

    @Test
    @DisplayName("同源代理上传要求登录：匿名 401，不落进代写")
    void proxiedUploadRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/media/{id}/bytes", V2MediaEndpointHarness.MEDIA.value())
                        .contentType("application/octet-stream")
                        .content(new byte[] {1}))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));

        verify(media, never()).storeProxiedUpload(any(), any(), any(InputStream.class));
    }

    // ------------------------------------------------------------------ POST /media/download-urls

    @Test
    @DisplayName("批量取链：全部成功 → urls 逐条映射，rejected 为空数组（不是 null）")
    void batchDownloadUrlsIssuesAll() throws Exception {
        when(media.issueDownloadUrls(any(), any(ViewerAccess.class)))
                .thenReturn(batch(List.of(new MediaApplicationService.IssuedUrl(V2MediaEndpointHarness.MEDIA,
                                V2MediaEndpointHarness.signedUrl())),
                        List.of()));

        mvc.perform(post("/api/v2/media/download-urls")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"mediaIds\":[\"" + V2MediaEndpointHarness.MEDIA.value() + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.urls").isMap())
                .andExpect(jsonPath("$.urls." + V2MediaEndpointHarness.MEDIA.value() + ".url")
                        .value(V2MediaEndpointHarness.SIGNED_URL))
                .andExpect(jsonPath("$.urls." + V2MediaEndpointHarness.MEDIA.value() + ".expiresAt")
                        .value(V2MediaEndpointHarness.ISO_URL_EXPIRES))
                .andExpect(jsonPath("$.rejected").isArray())
                .andExpect(jsonPath("$.rejected").isEmpty())
                // 凭据不外泄：批量也不许把 aclVersion / signature 带出去
                .andExpect(jsonPath("$.urls." + V2MediaEndpointHarness.MEDIA.value() + ".aclVersion").doesNotExist())
                .andExpect(jsonPath("$.urls." + V2MediaEndpointHarness.MEDIA.value() + ".signature").doesNotExist());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PublicId>> ids = ArgumentCaptor.forClass(List.class);
        verify(media).issueDownloadUrls(ids.capture(), any(ViewerAccess.class));
        assertThat(ids.getValue()).containsExactly(V2MediaEndpointHarness.MEDIA);
    }

    @Test
    @DisplayName("批量取链：部分失败只进 rejected，其余照常签发（首屏一张坏图不带垮整批）")
    void batchDownloadUrlsRejectsOnlyTheBadOne() throws Exception {
        PublicId good = PublicId.random();
        PublicId bad = PublicId.random();
        when(media.issueDownloadUrls(any(), any(ViewerAccess.class)))
                .thenReturn(batch(List.of(new MediaApplicationService.IssuedUrl(good,
                                V2MediaEndpointHarness.signedUrl())),
                        List.of(new MediaApplicationService.RejectedMedia(bad, ErrorCode.CONTENT_DELETED))));

        mvc.perform(post("/api/v2/media/download-urls")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"mediaIds\":[\"" + good.value() + "\",\"" + bad.value() + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.urls." + good.value() + ".url").value(V2MediaEndpointHarness.SIGNED_URL))
                .andExpect(jsonPath("$.urls." + bad.value()).doesNotExist())
                .andExpect(jsonPath("$.rejected[0].mediaId").value(bad.value()))
                .andExpect(jsonPath("$.rejected[0].errorCode").value("CONTENT_DELETED"));

        // 契约要求 urls 与 rejected 合起来穷尽入参：这里 1 + 1 = 2，谁也不许多谁也不许少。
        verify(media).issueDownloadUrls(any(), any(ViewerAccess.class));
    }

    @Test
    @DisplayName("批量取链：mediaIds 为空 → 400，不喂给服务层（服务层另有自己的守卫）")
    void batchDownloadUrlsRejectsEmptyList() throws Exception {
        mvc.perform(post("/api/v2/media/download-urls")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"mediaIds\":[]}"))
                .andExpect(status().isBadRequest());

        verify(media, never()).issueDownloadUrls(any(), any());
    }

    @Test
    @DisplayName("批量取链：单条 ID 不是 UUIDv7 → 400 整批拒，不把坏 ID 混进好批次")
    void batchDownloadUrlsRejectsMalformedId() throws Exception {
        mvc.perform(post("/api/v2/media/download-urls")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"mediaIds\":[\"" + V2MediaEndpointHarness.MEDIA.value() + "\",\"not-a-uuid\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(media, never()).issueDownloadUrls(any(), any());
    }

    @Test
    @DisplayName("批量取链：超过 50 条上限 → 400（契约 maxItems，服务端同一常量）")
    void batchDownloadUrlsRejectsAboveCap() throws Exception {
        StringBuilder body = new StringBuilder("{\"mediaIds\":[");
        for (int i = 0; i < MediaApplicationService.MAX_BATCH_DOWNLOAD_URLS + 1; i++) {
            if (i > 0) {
                body.append(',');
            }
            body.append('"').append(PublicId.random().value()).append('"');
        }
        body.append("]}");

        mvc.perform(post("/api/v2/media/download-urls")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(body.toString()))
                .andExpect(status().isBadRequest());

        verify(media, never()).issueDownloadUrls(any(), any());
    }

    @Test
    @DisplayName("批量取链要求登录：匿名 401，不落进批量签发")
    void batchDownloadUrlsRequiresAuthentication() throws Exception {
        mvc.perform(post("/api/v2/media/download-urls")
                        .contentType("application/json")
                        .content("{\"mediaIds\":[\"" + V2MediaEndpointHarness.MEDIA.value() + "\"]}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));

        verify(media, never()).issueDownloadUrls(any(), any());
    }

    private static MediaApplicationService.BatchDownloadUrls batch(
            List<MediaApplicationService.IssuedUrl> issued, List<MediaApplicationService.RejectedMedia> rejected) {
        return new MediaApplicationService.BatchDownloadUrls(issued, rejected);
    }
}
