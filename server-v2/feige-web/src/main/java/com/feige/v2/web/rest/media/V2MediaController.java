package com.feige.v2.web.rest.media;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** REST endpoints for the media upload, completion, and download flows. */
@RestController
@RequestMapping("/api/v2/media")
public class V2MediaController {

    private final MediaApplicationService media;
    private final StudentVerificationApplicationService profiles;

    public V2MediaController(MediaApplicationService media, StudentVerificationApplicationService profiles) {
        this.media = Objects.requireNonNull(media, "media");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MediaView createMedia(@RequestBody @Valid MediaCreateRequest body, HttpServletRequest request) {
        ActiveTenant tenant = V2Requests.tenant(request);
        // 命令幂等（2026-10-18）：契约对 createMedia 声明了必填 Idempotency-Key，此前键被
        // 整体丢弃——client.ts「重试不会二次提交」的承诺在这条路径上是假的。缺键即 400，
        // 与管理端裁决端点同款口径；作用域（租户+操作者+动作）由服务侧计算。
        com.feige.v2.contracts.idempotency.IdempotencyKey key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("创建媒体必须携带 Idempotency-Key（命令型幂等，重放返回首次回执）");
        }
        // 隐私：公开可见图（发帖 CONTENT_IMAGE、头像 AVATAR；二手商品图复用 CONTENT_IMAGE）
        // 入库前剥离 JPEG EXIF（GPS/机型/拍摄时间）。证件类 VERIFICATION_PROOF 保留原件供审核，
        // 跑腿凭证/聊天/AI 文档暂不剥离（证据或非公开场景）。
        boolean stripExif = body.purpose() == Purpose.FORUM_IMAGE || body.purpose() == Purpose.CONTENT_IMAGE
                || body.purpose() == Purpose.AVATAR || body.purpose() == Purpose.AGREEMENT_IMAGE;
        MediaApplicationService.UploadPreparation prepared = media.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(tenant.actorId(), body.fileName(), body.mimeType(),
                        body.sizeBytes(), body.checksumSha256(), stripExif, body.purpose().name()), key);
        MediaObject object = media.require(prepared.mediaId());
        BlobStorageGateway.SignedUrl upload = prepared.uploadUrl();
        return new MediaView(prepared.mediaId().value(), mediaState(object), prepared.mimeType(), prepared.sizeBytes(),
                prepared.expectedSha256(), body.purpose().name(), upload == null ? null : upload.url(),
                upload == null ? null : upload.expiresAt(), moderationVerdict(object), null, object.createdAt());
    }

    @GetMapping("/{id}/status")
    public MediaStatusView ownStatus(@PathVariable String id, HttpServletRequest request,
                                     jakarta.servlet.http.HttpServletResponse response) {
        ActiveTenant tenant = V2Requests.tenant(request);
        PublicId mediaId = requireId(id);
        MediaObject object = media.require(mediaId);
        if (object.tenantId() != tenant.tenantId() || !object.ownerId().equals(tenant.actorId())) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("媒体不存在: " + mediaId);
        }
        response.setHeader("Cache-Control", "private, no-store");
        return new MediaStatusView(id, mediaState(object),
                object.distributable() && object.mimeType() != null && object.mimeType().startsWith("image/"));
    }

    public record MediaStatusView(String id, String state, boolean attachable) {}

    @PostMapping("/{id}/complete")
    public MediaView completeMedia(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant tenant = V2Requests.tenant(request);
        PublicId mediaId = requireId(id);
        media.completeUpload(tenant, mediaId);
        MediaObject object = media.require(mediaId);
        return new MediaView(mediaId.value(), mediaState(object), object.mimeType(), object.byteSize(), object.sha256(),
                null, null, null, moderationVerdict(object),
                MediaObject.REJECTED.equals(object.moderationState()) ? "媒体校验未通过" : null, object.createdAt());
    }

    /**
     * 同源代理上传（H5）：客户端把字节 POST 到本端点，由服务端代写对象存储。
     *
     * <p>原因：浏览器直传存储签名地址会被 H5 页面 CSP（{@code connect-src 'self'}）拦下。
     * 本端点让上传走同源 {@code /api/v2}，不扩大 CSP、不需要存储桶 CORS。写入完成后由客户端
     * 照常调用 {@code /complete} 复核——三步契约不变，仅"上传"这一步换了执行者。
     *
     * <p>请求体按流封顶后读取（{@code Resource} 而非 {@code byte[]}）：{@code byte[]} 会让
     * Spring 在进入业务前把整个请求体读进堆，服务层校验根本轮不到执行（CT-D2）。声明
     * Content-Length 超限的请求在读第一个字节前就被拒；chunked 请求在第一个超限字节处拒绝。
     */
    @PostMapping(value = "/{id}/bytes", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public MediaView uploadMediaBytes(@PathVariable String id, @RequestBody Resource payload,
                                      HttpServletRequest request) {
        ActiveTenant tenant = V2Requests.tenant(request);
        PublicId mediaId = requireId(id);
        long limit = media.maxUploadBytes();
        long declared = request.getContentLengthLong();
        if (declared > limit) {
            throw ErrorCode.VALIDATION_FAILED.of("上传内容超过单对象上限 " + limit + " 字节");
        }
        try (InputStream body = payload.getInputStream()) {
            media.storeProxiedUpload(tenant, mediaId, body);
        } catch (IOException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("读取上传内容失败: " + ex.getMessage());
        }
        MediaObject object = media.require(mediaId);
        return new MediaView(mediaId.value(), mediaState(object), object.mimeType(), object.byteSize(), object.sha256(),
                null, null, null, moderationVerdict(object), null, object.createdAt());
    }

    @GetMapping("/{id}/content")
    public org.springframework.http.ResponseEntity<Resource> readImage(@PathVariable String id, HttpServletRequest request) {
        var image = media.readImage(requireId(id), viewer(V2Requests.tenant(request)));
        return org.springframework.http.ResponseEntity.ok()
                .header("Cache-Control", "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(image.mimeType())).contentLength(image.size())
                .body(new org.springframework.core.io.InputStreamResource(image.body()));
    }

    @GetMapping("/{id}/download-url")
    public MediaDownloadUrlView downloadUrl(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant tenant = V2Requests.tenant(request);
        PublicId mediaId = requireId(id);
        tenant.requireSameTenant(media.require(mediaId).tenantId());
        BlobStorageGateway.SignedUrl signed = media.issueDownloadUrl(mediaId, viewer(tenant));
        return new MediaDownloadUrlView(mediaId.value(), signed.url(), signed.expiresAt());
    }

    /**
     * 批量取链（契约 {@code POST /api/v2/media/download-urls}，论坛审查 2026-10-12 P2-7）。
     *
     * <p>校验与单条 {@link #downloadUrl} 同一套：批量不换取任何放宽。单条失败的媒体
     * 进 {@code rejected}（带错误码），其余照常签发——首屏上一张已删除/未过审的图
     * 不会让整批取链失败。上限见 {@link MediaApplicationService#MAX_BATCH_DOWNLOAD_URLS}。
     *
     * <p>{@code urls} 是 <b>map</b>（mediaId → {url, expiresAt}）而非数组：契约就这个形状，
     * 客户端按 id 直接取、不必自己线性查找。LinkedHashMap 保序，便于与入参顺序对照排查。
     */
    @PostMapping("/download-urls")
    public MediaDownloadUrlBatchView downloadUrls(@RequestBody @Valid MediaDownloadUrlsRequest body,
                                                 HttpServletRequest request) {
        ActiveTenant tenant = V2Requests.tenant(request);
        ViewerAccess viewer = viewer(tenant);
        MediaApplicationService.BatchDownloadUrls batch =
                media.issueDownloadUrls(body.mediaIds().stream().map(V2MediaController::requireId).toList(), viewer);
        Map<String, MediaDownloadUrlEntryView> urls = new LinkedHashMap<>();
        for (MediaApplicationService.IssuedUrl entry : batch.issued()) {
            urls.put(entry.mediaId().value(), new MediaDownloadUrlEntryView(entry.signed().url(),
                    entry.signed().expiresAt()));
        }
        List<RejectedMediaView> rejected = new ArrayList<>();
        for (MediaApplicationService.RejectedMedia entry : batch.rejected()) {
            rejected.add(new RejectedMediaView(entry.mediaId().value(), entry.errorCode().name()));
        }
        return new MediaDownloadUrlBatchView(urls, List.copyOf(rejected));
    }

    public record MediaDownloadUrlsRequest(@NotEmpty @Size(max = MediaApplicationService.MAX_BATCH_DOWNLOAD_URLS)
                                           List<String> mediaIds) {
    }

    /** 契约 {@code MediaDownloadUrlBatch.urls} 的值形状：只有 url 与 expiresAt，不含签名凭据。 */
    public record MediaDownloadUrlEntryView(String url, Instant expiresAt) {
    }

    public record RejectedMediaView(String mediaId, String errorCode) {
    }

    public record MediaDownloadUrlBatchView(Map<String, MediaDownloadUrlEntryView> urls,
                                            List<RejectedMediaView> rejected) {
    }

    public record MediaCreateRequest(@NotBlank @Size(max = 200) String fileName,
                                     @NotBlank @Size(max = 64) String mimeType,
                                     @Min(1) @Max(1_073_741_824L) long sizeBytes,
                                     @NotBlank @Pattern(regexp = "^[0-9a-f]{64}$") String checksumSha256,
                                     @NotNull Purpose purpose,
                                     @Min(0) @Max(20_000L) Integer width,
                                     @Min(0) @Max(20_000L) Integer height) {
    }

    public enum Purpose {
        FORUM_IMAGE, CONTENT_IMAGE, AVATAR, VERIFICATION_PROOF, ERRAND_PROOF, CHAT_MEDIA, AI_DOCUMENT, AGREEMENT_IMAGE
    }

    public record MediaView(String id, String state, String mimeType, long sizeBytes, String checksumSha256,
                            String purpose, String uploadUrl, Instant uploadExpiresAt, String moderationVerdict,
                            String rejectionReason, Instant createdAt) {
    }

    public record MediaDownloadUrlView(String mediaId, String url, Instant expiresAt) {
    }

    private static String mediaState(MediaObject object) {
        if (object.deleted()) {
            return "DELETED";
        }
        if (MediaObject.REJECTED.equals(object.moderationState())) {
            return "REJECTED";
        }
        if (MediaObject.PENDING_UPLOAD.equals(object.moderationState())) {
            return "PENDING_UPLOAD";
        }
        if (MediaObject.APPROVED.equals(object.moderationState()) && !object.quarantine()) {
            return "AVAILABLE";
        }
        if (object.quarantine()) {
            return "SCANNING";
        }
        return "UPLOADED";
    }

    private static String moderationVerdict(MediaObject object) {
        if (MediaObject.APPROVED.equals(object.moderationState())) {
            return "PASS";
        }
        if (MediaObject.REJECTED.equals(object.moderationState())) {
            return "REJECT";
        }
        return "PENDING";
    }

    private ViewerAccess viewer(ActiveTenant tenant) {
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(tenant.actorId(), tenant.tenantId());
        return new ViewerAccess(tenant.actorId(), tenant.role(), tenant.tenantId(), snapshot.status(),
                snapshot.verificationSchoolId(), snapshot.policyVersion(), tenant.viewScope());
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("媒体 ID 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
