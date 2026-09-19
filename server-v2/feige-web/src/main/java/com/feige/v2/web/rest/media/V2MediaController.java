package com.feige.v2.web.rest.media;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.StudentVerificationApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 媒体交付面（契约 {@code POST /api/v2/media} 与 {@code GET /api/v2/media/{id}/download-url}）。
 *
 * <p><b>下载签名地址是真实用例</b>：读请求带上的租户与认证快照全部来自服务端
 * （{@link V2Requests#tenant} + {@link StudentVerificationApplicationService#snapshotFor}），
 * 判定（归属人放行、非归属人只能经挂载内容的策略闸门、隔离/未过审/已删除一律不外发）留在
 * {@link MediaApplicationService#issueDownloadUrl}，交付层只把它给出的
 * {@link BlobStorageGateway.SignedUrl} 收成契约的三个字段——签名串与 ACL 版本都不出交付层。
 *
 * <p><b>登记换直传地址（POST）今天做不了，且不是"对象存储没配"这一条能盖过去的</b>：
 * 契约的形状是"提交文件名/MIME/字节数/SHA-256 → 换 {@code uploadUrl} 让客户端直传"，而
 * <ol>
 *   <li>{@link BlobStorageGateway} 只有签<b>读取</b> URL 的 {@code sign(objectKey, expiresAt, aclVersion)}，
 *       没有任何"签发上传凭据"的操作，{@link com.feige.v2.platform.media.MediaPolicy} 里也只有
 *       {@code signedUrlTtl}（读取有效期）——{@code uploadUrl} / {@code uploadExpiresAt} 两个响应字段
 *       在平台侧不存在产生路径；</li>
 *   <li>{@link MediaApplicationService#upload} 的前提是<b>字节已经在服务端手里</b>：类型判定读魔数、
 *       病毒扫描吃字节、配额按真实字节数计算、SHA-256 由服务端自己算。契约的 JSON 请求体里没有字节，
 *       把 {@code sizeBytes} / {@code checksumSha256} 当字节喂进去只会得到"声明即事实"的假登记——
 *       之后审核看到的是无图内容、扫描器什么都没扫、配额按客户端自报数计算。</li>
 * </ol>
 * 因此本路由先按契约校验请求形状（含枚举与长度上限），再显式 {@code CAPABILITY_NOT_CONFIGURED}。
 * 补法是给 {@link BlobStorageGateway} 增加上传凭据操作（带 key 约束与过期）、给媒体应用服务增加
 * "受理登记 → 签发直传 → 回调后复校"的用例，并把 {@code media_object} 的状态机扩到
 * {@code PENDING_UPLOAD}；在那之前返回 201 就是在骗客户端"文件已经有地方放了"。
 *
 * <p>两条路由都要求登录：匿名请求在 {@code V2AuthenticationFilter} 就 401；进到方法里的
 * 再由 {@link V2Requests#tenant} 复核已验签租户，客户端提交的任何学校字段都不参与判定。
 */
@RestController
@RequestMapping("/api/v2/media")
public class V2MediaController {

    private final MediaApplicationService media;
    private final StudentVerificationApplicationService profiles;

    public V2MediaController(MediaApplicationService media, StudentVerificationApplicationService profiles) {
        this.media = Objects.requireNonNull(media, "media");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    /**
     * 登记媒体并换取直传地址（契约 {@code createMedia}）。见类注释：直传凭据在平台侧没有产生路径。
     *
     * <p>{@code @ResponseStatus(CREATED)} 与契约的 201 对齐，接线后不需要改签名。
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MediaView createMedia(@RequestBody @Valid MediaCreateRequest body, HttpServletRequest request) {
        refuseUnauthenticated(request);
        // 契约 required 的六个字段已由 @Valid 挡住；到这里只剩能力问题。
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("媒体直传地址未装配：对象存储端口只有读取签名，"
                + "没有签发上传凭据的操作，而媒体受理用例要求字节已在服务端（魔数判定/病毒扫描/配额均按真实字节计算）");
    }

    /**
     * 换取短时效签名下载地址（契约 {@code getMediaDownloadUrl}）。
     *
     * <p><b>租户收窄在签名的第一件事</b>：{@code MediaObjectRepository#findById} 不带 {@code tenant_id}
     * 谓词，而 {@link MediaApplicationService#issueDownloadUrl} 的放行条件是"归属人 或 挂载内容可读"——
     * 归属人这条分支不看学校（同一账号在 A 校上传的媒体，切到 B 校后仍自认为是 owner）。因此这里先读出
     * 对象行并用 {@link ActiveTenant#requireSameTenant(long)} 断言它属于当前签名租户，跨校直接 403
     * {@code TENANT_MISMATCH}，不发签名。该断言的正确归宿是应用服务（和
     * {@link MediaApplicationService#assertAttachable} 同款），下沉之后本行即可删除。
     */
    @GetMapping("/{id}/download-url")
    public MediaDownloadUrlView downloadUrl(@PathVariable String id, HttpServletRequest request) {
        ActiveTenant tenant = V2Requests.tenant(request);
        PublicId mediaId = requireId(id);
        tenant.requireSameTenant(media.require(mediaId).tenantId());
        BlobStorageGateway.SignedUrl signed = media.issueDownloadUrl(mediaId, viewer(tenant));
        return new MediaDownloadUrlView(mediaId.value(), signed.url(), signed.expiresAt());
    }

    // ------------------------------------------------------------------ 契约形状

    /**
     * 契约 {@code MediaCreateRequest}：取值域逐条对齐（文件名 1~200、MIME ≤64、字节数 1~1 GiB、
     * SHA-256 十六进制小写 64 位、长宽 0~20000）。
     */
    public record MediaCreateRequest(@NotBlank @Size(max = 200) String fileName,
                                     @NotBlank @Size(max = 64) String mimeType,
                                     @Min(1) @Max(1_073_741_824L) long sizeBytes,
                                     @NotBlank @Pattern(regexp = "^[0-9a-f]{64}$") String checksumSha256,
                                     @NotNull Purpose purpose,
                                     @Min(0) @Max(20_000L) Integer width,
                                     @Min(0) @Max(20_000L) Integer height) {
    }

    /** 契约 {@code MediaCreateRequest.purpose} / {@code Media.purpose} 取值域。 */
    public enum Purpose {
        CONTENT_IMAGE, AVATAR, VERIFICATION_PROOF, ERRAND_PROOF, CHAT_MEDIA, AI_DOCUMENT
    }

    /**
     * 契约 {@code Media}——POST 的目标形状，今天没有一条路径能构造它（见类注释）。
     *
     * <p>刻意保留声明而不是随手抛 {@code Object}：接线时要补的事实就写在这里。特别注意两处
     * "领域有、契约要，但语义不同"的字段：领域状态只有
     * {@code PENDING/APPROVED/REJECTED} + 隔离位 + 删除位，没有 {@code PENDING_UPLOAD}（服务端从未
     * 等过客户端直传）；{@code checksumSha256} 是服务端算的，不是客户端声明的那个。
     */
    public record MediaView(String id, String state, String mimeType, long sizeBytes, String checksumSha256,
                            String purpose, String uploadUrl, Instant uploadExpiresAt, String moderationVerdict,
                            String rejectionReason, Instant createdAt) {
    }

    /**
     * 契约 {@code MediaDownloadUrl}。
     *
     * <p>{@code mediaId} 是本次被签名的 ID（{@link BlobStorageGateway.SignedUrl} 不回带 ID，
     * 也不回带对象状态）；签名串与 ACL 版本属于发放凭据，不进响应。
     */
    public record MediaDownloadUrlView(String mediaId, String url, Instant expiresAt) {
    }

    // ------------------------------------------------------------------ 私有

    /**
     * 读取者快照：与内容出口同一份组装口径（{@code activeTenantId} 取服务端签发的当前租户，
     * 认证状态/认证校/策略版本取身份上下文快照）。媒体侧的非归属人放行判定要靠它过内容闸门，
     * 所以这里不能塞一个"看起来能用"的认证状态。
     */
    private ViewerAccess viewer(ActiveTenant tenant) {
        StudentVerificationApplicationService.VerificationSnapshot snapshot =
                profiles.snapshotFor(tenant.actorId(), tenant.tenantId());
        return new ViewerAccess(tenant.actorId(), tenant.role(), tenant.tenantId(), snapshot.status(),
                snapshot.verificationSchoolId(), snapshot.policyVersion());
    }

    private static void refuseUnauthenticated(HttpServletRequest request) {
        V2Requests.tenant(request);
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("媒体 ID 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
