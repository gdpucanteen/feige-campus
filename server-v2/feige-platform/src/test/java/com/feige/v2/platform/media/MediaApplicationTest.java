package com.feige.v2.platform.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.MediaObjectRepository;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.platform.TestDoubles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task 10 媒体验收：白名单 / 魔数 / 大小 / 配额 / 扫描 / 审核联动 / 签名 URL / 回收。
 */
@DisplayName("媒体受理：不信任客户端声明")
class MediaApplicationTest {

    private static final Instant T0 = Instant.parse("2026-04-01T08:00:00Z");

    private final PublicId owner = V2PlatformTestFakes.id();
    private final PublicId otherOwner = V2PlatformTestFakes.id();

    private FakeMediaRepository repository;
    private FakeBlobStorage storage;
    private FakeScanner scanner;
    private TestDoubles.InMemoryJobs jobs;
    private V2PlatformTestFakes.FakeModerationQueue queue;
    private V2PlatformTestFakes.FakeAccessGateway access;
    private TimeProvider.MutableTimeProvider clock;
    private MediaApplicationService service;
    private com.feige.v2.contracts.tenant.ActiveTenant tenant;

    @BeforeEach
    void setUp() {
        repository = new FakeMediaRepository();
        storage = new FakeBlobStorage();
        scanner = new FakeScanner();
        jobs = new TestDoubles.InMemoryJobs();
        queue = new V2PlatformTestFakes.FakeModerationQueue();
        access = new V2PlatformTestFakes.FakeAccessGateway();
        clock = TimeProvider.mutable(T0);
        service = new MediaApplicationService(repository, storage, scanner, queue, jobs, access,
                MediaPolicy.defaults(), clock);
        tenant = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    private static byte[] jpeg(long paddingBytes) {
        return jpeg(paddingBytes, 0);
    }

    /** salt 让"看起来同一类型同一大小"的文件内容真正不同，从而绕开内容寻址复用。 */
    private static byte[] jpeg(long paddingBytes, int salt) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}, 0, 4);
        out.write("JFIF".getBytes(StandardCharsets.UTF_8), 0, 4);
        out.write(salt & 0xFF);
        for (int i = 0; i < paddingBytes; i++) {
            out.write('x');
        }
        return out.toByteArray();
    }

    /** 扩展名叫 .jpg，字节其实是 MZ/PE。 */
    private static byte[] disguisedExecutable() {
        byte[] payload = new byte[64];
        payload[0] = 'M';
        payload[1] = 'Z';
        payload[2] = (byte) 0x90;
        payload[3] = 0x03;
        return payload;
    }

    private MediaApplicationService.MediaUploadReceipt upload(byte[] payload, String fileName, String mime) {
        return service.upload(tenant, new MediaApplicationService.MediaUploadCommand(owner, fileName, mime,
                payload, "trace-1"));
    }

    @Test
    @DisplayName("直传登记只签发绑定预期对象 key 的 PUT 地址")
    void prepareUploadSignsBoundPutUrl() {
        String checksum = MediaApplicationService.sha256Hex(jpeg(18));

        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        27L, checksum));

        assertThat(prepared.mediaId()).isNotNull();
        assertThat(prepared.uploadUrl().url()).contains(repository.rows.get(prepared.mediaId()).objectKey());
        assertThat(prepared.uploadUrl().expiresAt()).isAfter(clock.now());
        assertThat(prepared.expectedSha256()).isEqualTo(checksum);
        assertThat(repository.rows).containsKey(prepared.mediaId());
        assertThat(repository.rows.get(prepared.mediaId()).moderationState())
                .isEqualTo(MediaObject.PENDING_UPLOAD);
    }

    @Test
    @DisplayName("直传完成前对象不存在时拒绝，不能把未上传媒体变成可发布记录")
    void completeUploadRequiresObjectInStorage() {
        String checksum = MediaApplicationService.sha256Hex(jpeg(18));
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        27L, checksum));

        assertThatThrownBy(() -> service.completeUpload(tenant, prepared.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("H5 同源代理上传：服务端代写字节后 complete 可复核通过（直传的等价通道）")
    void proxiedUploadThenCompleteVerifies() {
        byte[] payload = jpeg(18);
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        payload.length, MediaApplicationService.sha256Hex(payload)));

        service.storeProxiedUpload(tenant, prepared.mediaId(), payload);

        assertThat(storage.blobs).containsKey(repository.rows.get(prepared.mediaId()).objectKey());
        MediaApplicationService.MediaUploadReceipt receipt = service.completeUpload(tenant, prepared.mediaId());
        assertThat(receipt.reused()).isFalse();
        assertThat(receipt.quarantined()).isFalse();
        assertThat(repository.rows.get(prepared.mediaId()).moderationState())
                .as("复核通过即离开 PENDING_UPLOAD（后续审核由审核队列推进）")
                .isEqualTo(MediaObject.PENDING);
    }

    @Test
    @DisplayName("H5 同源代理上传：非归属人不能代写，且不触碰对象存储")
    void proxiedUploadRejectsForeignOwner() {
        byte[] payload = jpeg(18);
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        payload.length, MediaApplicationService.sha256Hex(payload)));
        ActiveTenant intruder = new ActiveTenant(otherOwner, V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.SCHOOL_A, ActorRole.STUDENT, 1L, java.util.Set.of());

        assertThatThrownBy(() -> service.storeProxiedUpload(intruder, prepared.mediaId(), payload))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(storage.blobs).as("越权尝试不得写入任何对象").isEmpty();
    }

    @Test
    @DisplayName("H5 同源代理上传：字节数与登记值不一致时拒绝")
    void proxiedUploadRejectsSizeMismatch() {
        byte[] payload = jpeg(18);
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        payload.length, MediaApplicationService.sha256Hex(payload)));

        assertThatThrownBy(() -> service.storeProxiedUpload(tenant, prepared.mediaId(), jpeg(64)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_REJECTED);
        assertThat(storage.blobs).isEmpty();
    }

    @Test
    @DisplayName("直传完成以真实字节校验并解除隔离")
    void completeUploadVerifiesAndReleasesCleanObject() {
        byte[] payload = jpeg(18);
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        payload.length, MediaApplicationService.sha256Hex(payload)));
        String objectKey = repository.rows.get(prepared.mediaId()).objectKey();
        storage.blobs.put(objectKey, payload.clone());

        MediaApplicationService.MediaUploadReceipt receipt = service.completeUpload(tenant, prepared.mediaId());

        assertThat(receipt.distributable()).isFalse();
        assertThat(receipt.quarantined()).isFalse();
        assertThat(receipt.moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(repository.rows.get(prepared.mediaId()).quarantine()).isFalse();
    }

    @Test
    @DisplayName("直传完成哈希不一致时拒绝并保持隔离")
    void completeUploadRejectsChecksumMismatch() {
        byte[] declared = jpeg(18);
        byte[] uploaded = jpeg(18, 9);
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        declared.length, MediaApplicationService.sha256Hex(declared)));
        storage.blobs.put(repository.rows.get(prepared.mediaId()).objectKey(), uploaded);

        assertThatThrownBy(() -> service.completeUpload(tenant, prepared.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_REJECTED);
        assertThat(repository.rows.get(prepared.mediaId()).quarantine()).isTrue();
        assertThat(repository.rows.get(prepared.mediaId()).moderationState()).isEqualTo(MediaObject.REJECTED);
    }

    @Test
    @DisplayName("伪装扩展名被魔数拦下：MEDIA_REJECTED")
    void rejectsDisguisedExecutable() {
        assertThatThrownBy(() -> upload(disguisedExecutable(), "avatar.jpg", "image/jpeg"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_REJECTED);
        assertThat(storage.blobs).as("被拒绝的文件不允许落对象存储").isEmpty();
        assertThat(repository.rows).isEmpty();
    }

    @Test
    @DisplayName("声明 MIME 与真实类型不符也拒绝；无扩展名不加分也不减分")
    void rejectsMismatchedDeclaration() {
        assertThatThrownBy(() -> upload(jpeg(10), "photo.png", "image/png"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("不一致");
        MediaApplicationService.MediaUploadReceipt noExtension = upload(jpeg(10), "photo", null);
        assertThat(noExtension.mime()).isEqualTo("image/jpeg");
    }

    @Test
    @DisplayName("超过类型上限拒绝，且不落字节")
    void rejectsOversized() {
        // 单对象硬上限 500 字节：先于类型上限命中，避免把超大文件读进扫描器
        MediaPolicy policy = new MediaPolicy(java.util.Set.of(MediaType.values()), 500L,
                50L * 1024 * 1024 * 1024, 2L * 1024 * 1024 * 1024, Duration.ofMinutes(10), Duration.ofDays(7),
                true, java.util.Set.of(MediaType.values()));
        MediaApplicationService strict = new MediaApplicationService(repository, storage, scanner, queue, jobs,
                access, policy, clock);
        byte[] big = jpeg(1024);
        assertThatThrownBy(() -> strict.upload(tenant,
                new MediaApplicationService.MediaUploadCommand(owner, "big.jpg", "image/jpeg", big, "t")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("上限");
    }

    @Test
    @DisplayName("用户配额与学校配额分别触发 MEDIA_QUOTA_EXCEEDED")
    void enforcesQuotas() {
        // 用户线：个人 1500 字节，第二次 1000 字节就超
        MediaPolicy ownerTight = new MediaPolicy(java.util.Set.of(MediaType.values()), 1_000_000L,
                1_000_000_000L, 1_500L, Duration.ofMinutes(10), Duration.ofDays(7), true, java.util.Set.of());
        MediaApplicationService perOwner = new MediaApplicationService(repository, storage, scanner, queue, jobs,
                access, ownerTight, clock);
        assertThat(perOwner.upload(tenant, new MediaApplicationService.MediaUploadCommand(owner, "a.jpg",
                "image/jpeg", jpeg(1_000), "t")).mediaId()).isNotNull();
        assertThatThrownBy(() -> perOwner.upload(tenant, new MediaApplicationService.MediaUploadCommand(owner,
                "b.jpg", "image/jpeg", jpeg(1_000, 7), "t")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("用户媒体配额")
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_QUOTA_EXCEEDED);

        // 学校线：换用户也不行，学校总配额 10_000 已被第一次占用 2_000
        repository.rows.clear();
        storage.blobs.clear();
        MediaPolicy tenantTight = new MediaPolicy(java.util.Set.of(MediaType.values()), 1_000_000L,
                10_000L, 1_000_000L, Duration.ofMinutes(10), Duration.ofDays(7), true, java.util.Set.of());
        MediaApplicationService perTenant = new MediaApplicationService(repository, storage, scanner, queue, jobs,
                access, tenantTight, clock);
        perTenant.upload(tenant, new MediaApplicationService.MediaUploadCommand(owner, "t1.jpg",
                "image/jpeg", jpeg(4_000), "t"));
        assertThatThrownBy(() -> perTenant.upload(
                new ActiveTenant(otherOwner, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                        ActorRole.STUDENT, 1L, java.util.Set.of()),
                new MediaApplicationService.MediaUploadCommand(otherOwner, "t2.jpg", "image/jpeg",
                        jpeg(7_000), "t")))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("学校媒体配额")
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_QUOTA_EXCEEDED);
    }

    @Test
    @DisplayName("空内容与非法文件名映射 VALIDATION_FAILED")
    void rejectsMalformedRequest() {
        assertThatThrownBy(() -> upload(new byte[0], "a.jpg", "image/jpeg"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> upload(jpeg(4), "   ", "image/jpeg"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("上传者必须是当前安全租户操作者，不能冒用其他账号")
    void rejectsUploadForDifferentOwner() {
        PublicId forgedOwner = V2PlatformTestFakes.id();
        assertThatThrownBy(() -> service.upload(tenant,
                new MediaApplicationService.MediaUploadCommand(forgedOwner, "a.jpg", "image/jpeg",
                        jpeg(4), "t")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(storage.blobs).isEmpty();
        assertThat(repository.rows).isEmpty();
    }

    @Test
    @DisplayName("病毒扫描：命中即隔离并拒绝；引擎不可用按未完成处理，不放行")
    void virusScanGate() {
        scanner.verdict = com.feige.v2.platform.port.VirusScanGateway.Verdict.INFECTED;
        assertThatThrownBy(() -> upload(jpeg(16), "e.jpg", "image/jpeg"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_REJECTED);
        assertThat(repository.rows.values().iterator().next().quarantine()).isTrue();

        repository.rows.clear();
        storage.blobs.clear();
        scanner.verdict = com.feige.v2.platform.port.VirusScanGateway.Verdict.PENDING;
        MediaApplicationService.MediaUploadReceipt pending = upload(jpeg(16), "p.jpg", "image/jpeg");
        assertThat(pending.quarantined()).isTrue();
        assertThat(pending.distributable()).isFalse();
        assertThat(jobs.findByBusinessKey(MediaApplicationService.JOB_SCAN_RETRY, pending.mediaId().value()))
                .as("复检必须任务化，进程重启不丢").isPresent();

        repository.rows.clear();
        storage.blobs.clear();
        scanner.unavailable = true;
        MediaApplicationService.MediaUploadReceipt degraded = upload(jpeg(16), "d.jpg", "image/jpeg");
        assertThat(degraded.quarantined()).as("扫描器不可用不等于干净").isTrue();
    }

    @Test
    @DisplayName("未过审媒体不给签名 URL；审核通过后给出带过期时间与 ACL 版本的 URL")
    void signedUrlLifecycle() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(32), "ok.jpg", "image/jpeg");
        assertThat(receipt.requiresReview()).isTrue();
        assertThat(queue.rows).hasSize(1);

        ViewerAccess viewer = new ViewerAccess(owner, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, 7L);
        assertThatThrownBy(() -> service.issueDownloadUrl(receipt.mediaId(), viewer))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);

        service.applyModerationResult(receipt.mediaId(), true);
        BlobStorageGateway.SignedUrl url = service.issueDownloadUrl(receipt.mediaId(), viewer);
        assertThat(url.expiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(10)));
        assertThat(url.expiredAt(T0.plus(Duration.ofMinutes(9)))).isFalse();
        assertThat(url.expiredAt(T0.plus(Duration.ofMinutes(11)))).isTrue();

        String aclBeforeRetire = service.aclVersion(service.require(receipt.mediaId()));
        MediaObject afterRetire = service.retire(tenant, receipt.mediaId());
        assertThat(service.aclVersion(afterRetire)).as("删除后 ACL 版本必须变化")
                .isNotEqualTo(aclBeforeRetire);
        assertThatThrownBy(() -> service.issueDownloadUrl(receipt.mediaId(), viewer))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_DELETED);
    }

    @Test
    @DisplayName("审核预览（产品 2026-10-08 拍板）：待审媒体可签并回带审核态；跨租户拒绝；已删除仍拒绝")
    void adminAuditUrlLifecycle() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(20), "audit.jpg", "image/jpeg");
        assertThat(receipt.moderationState()).isEqualTo(MediaObject.PENDING);
        ActiveTenant admin = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());

        // 待审（非 APPROVED）即可签，签发结果携带当刻审核态（与契约 AdminMediaAuditUrl.moderationState 对齐）
        MediaApplicationService.AuditPreview preview = service.issueAdminAuditUrl(admin, receipt.mediaId());
        assertThat(preview.signed().url()).isNotBlank();
        assertThat(preview.moderationState()).isEqualTo(MediaObject.PENDING);

        // 跨租户拒绝（本租户约束与普通预览同源）：拒绝路径不产生新签发
        int issuedBefore = storage.issued.size();
        ActiveTenant foreignAdmin = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_B, V2PlatformTestFakes.SCHOOL_B,
                ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        assertThatThrownBy(() -> service.issueAdminAuditUrl(foreignAdmin, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThat(storage.issued).hasSize(issuedBefore);

        // 已删除（回收流程中）仍拒绝——审核通道不放行回收对象
        service.retire(tenant, receipt.mediaId());
        assertThatThrownBy(() -> service.issueAdminAuditUrl(admin, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_DELETED);
    }

    @Test
    @DisplayName("签名下载在应用服务层拒绝跨租户读取")
    void signedUrlRejectsForeignTenantAtServiceBoundary() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(12), "foreign.jpg", "image/jpeg");
        service.applyModerationResult(receipt.mediaId(), true);
        ViewerAccess foreignTenantViewer = new ViewerAccess(owner, ActorRole.STUDENT,
                V2PlatformTestFakes.SCHOOL_B, com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                V2PlatformTestFakes.SCHOOL_B, 7L);

        assertThatThrownBy(() -> service.issueDownloadUrl(receipt.mediaId(), foreignTenantViewer))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
        assertThat(storage.issued).isEmpty();
    }

    @Test
    @DisplayName("挂载内容前必须已过审；跨校与挂载可读性只走策略端口")
    void attachGateAndTenantCheck() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(8), "m.jpg", "image/jpeg");
        assertThatThrownBy(() -> service.assertAttachable(tenant, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);
        service.applyModerationResult(receipt.mediaId(), true);
        service.assertAttachable(tenant, receipt.mediaId());

        ActiveTenant other = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_B, V2PlatformTestFakes.SCHOOL_B,
                ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        assertThatThrownBy(() -> service.assertAttachable(other, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("挂载内容的媒体下载授权来自内容策略：非作者且策略拒绝即不可读")
    void downloadAuthorizationUsesStrategyPort() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(8), "c.jpg", "image/jpeg");
        service.applyModerationResult(receipt.mediaId(), true);
        PublicId contentId = V2PlatformTestFakes.id();
        repository.linkedContents.put(receipt.mediaId(), List.of(contentId));
        access.register(V2PlatformTestFakes.snapshot(contentId, V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.id(), com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                V2PlatformTestFakes.SCHOOL_A, false,
                com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.PUBLIC));
        access.withMode(com.feige.v2.contracts.access.SchoolAccessPolicyMode.VERIFIED_ONLY);

        ViewerAccess stranger = ViewerAccess.anonymous(V2PlatformTestFakes.SCHOOL_A, 7L);
        assertThatThrownBy(() -> service.issueDownloadUrl(receipt.mediaId(), stranger))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_VISIBILITY_DENIED);
        assertThat(access.decideCalls()).as("判定必须由策略端口给出").isPositive();

        ViewerAccess verified = new ViewerAccess(V2PlatformTestFakes.id(), ActorRole.STUDENT,
                V2PlatformTestFakes.SCHOOL_A, com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                V2PlatformTestFakes.SCHOOL_A, 7L);
        assertThat(service.issueDownloadUrl(receipt.mediaId(), verified).url()).isNotBlank();
    }

    // ------------------------------------------------------------------ 批量取链（P2-7）

    @Test
    @DisplayName("批量取链：逐条复用单条校验，坏的一条只进 rejected，不带垮整批")
    void batchDownloadUrlsRejectsOnlyTheBadOne() {
        MediaApplicationService.MediaUploadReceipt good = upload(jpeg(11), "good.jpg", "image/jpeg");
        service.applyModerationResult(good.mediaId(), true);
        MediaApplicationService.MediaUploadReceipt pending = upload(jpeg(12, 1), "pending.jpg", "image/jpeg");

        ViewerAccess viewer = new ViewerAccess(owner, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, 7L);

        MediaApplicationService.BatchDownloadUrls batch =
                service.issueDownloadUrls(List.of(good.mediaId(), pending.mediaId()), viewer);

        assertThat(batch.issued()).as("过审的那条照常签发").hasSize(1);
        assertThat(batch.issued().get(0).mediaId()).isEqualTo(good.mediaId());
        assertThat(batch.issued().get(0).signed().url()).isNotBlank();
        assertThat(batch.rejected()).as("未过审的那条带错误码进 rejected").hasSize(1);
        assertThat(batch.rejected().get(0).mediaId()).isEqualTo(pending.mediaId());
        assertThat(batch.rejected().get(0).errorCode()).isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);
    }

    @Test
    @DisplayName("批量取链：跨租户媒体不进 urls 也不静默丢失（TENANT_MISMATCH 落到 rejected）")
    void batchDownloadUrlsSurfacesTenantMismatch() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(13), "c.jpg", "image/jpeg");
        service.applyModerationResult(receipt.mediaId(), true);

        ViewerAccess foreign = new ViewerAccess(owner, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_B,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_B, 7L);

        MediaApplicationService.BatchDownloadUrls batch =
                service.issueDownloadUrls(List.of(receipt.mediaId()), foreign);

        assertThat(batch.issued()).isEmpty();
        assertThat(batch.rejected()).hasSize(1);
        assertThat(batch.rejected().get(0).errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    @Test
    @DisplayName("批量取链：空清单与超上限都在服务层被拒（不靠控制器兜底）")
    void batchDownloadUrlsGuardsSize() {
        ViewerAccess viewer = new ViewerAccess(owner, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, 7L);

        assertThatThrownBy(() -> service.issueDownloadUrls(List.of(), viewer))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        List<PublicId> tooMany = new ArrayList<>();
        for (int i = 0; i < MediaApplicationService.MAX_BATCH_DOWNLOAD_URLS + 1; i++) {
            tooMany.add(V2PlatformTestFakes.id());
        }
        assertThatThrownBy(() -> service.issueDownloadUrls(tooMany, viewer))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("批量取链：不可预期的异常不被吞成 rejected（那会静默掩盖 bug）")
    void batchDownloadUrlsDoesNotSwallowUnexpectedFailures() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(14), "c.jpg", "image/jpeg");
        service.applyModerationResult(receipt.mediaId(), true);
        ViewerAccess viewer = new ViewerAccess(owner, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, 7L);

        storage.failSign = new IllegalStateException("存储后端爆炸");

        assertThatThrownBy(() -> service.issueDownloadUrls(List.of(receipt.mediaId()), viewer))
                .as("非 V2Exception 必须原样抛出：吞掉它等于把基础设施故障伪装成'这条媒体不可读'")
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("存储后端爆炸");
    }

    @Test
    @DisplayName("同内容重复上传复用对象、不重复计配额；回收期外才允许 key 复用")
    void dedupeAndRetentionWindow() {
        byte[] payload = jpeg(20);
        MediaApplicationService.MediaUploadReceipt first = upload(payload, "one.jpg", "image/jpeg");
        service.applyModerationResult(first.mediaId(), true);
        MediaApplicationService.MediaUploadReceipt again = upload(payload, "two.jpg", "image/jpeg");
        assertThat(again.reused()).isTrue();
        assertThat(again.mediaId()).isEqualTo(first.mediaId());
        assertThat(repository.rows).hasSize(1);

        service.retire(tenant, first.mediaId());
        assertThatThrownBy(() -> upload(payload, "three.jpg", "image/jpeg"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        assertThat(service.reclaimExpired(10)).as("回收期内物理删除数为 0").isZero();

        clock.advance(Duration.ofDays(8));
        assertThat(service.reclaimExpired(10)).isEqualTo(1);
        assertThat(repository.rows).isEmpty();
        MediaApplicationService.MediaUploadReceipt afterPurge = upload(payload, "four.jpg", "image/jpeg");
        assertThat(afterPurge.reused()).as("回收期过后可以重新登记").isFalse();
    }

    @Test
    @DisplayName("不同用户上传相同字节不能复用前一位用户的媒体 ID")
    void dedupeDoesNotDiscloseOtherOwnersMedia() {
        byte[] payload = jpeg(18);
        MediaApplicationService.MediaUploadReceipt first = upload(payload, "original.jpg", "image/jpeg");
        ActiveTenant secondUser = new ActiveTenant(otherOwner, V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.SCHOOL_A, ActorRole.STUDENT, 1L, java.util.Set.of());

        assertThatThrownBy(() -> service.upload(secondUser,
                new MediaApplicationService.MediaUploadCommand(otherOwner, "copy.jpg", "image/jpeg",
                        payload, "t")))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(repository.rows).containsOnlyKeys(first.mediaId());
    }

    @Test
    @DisplayName("视频/音频投递转码任务，图片不投递")
    void transcodeJobDispatch() {
        MediaApplicationService.MediaUploadReceipt image = upload(jpeg(4), "i.jpg", "image/jpeg");
        assertThat(jobs.findByBusinessKey(MediaApplicationService.JOB_TRANSCODE, image.mediaId().value()))
                .isEmpty();
        byte[] mp4 = new byte[64];
        mp4[4] = 'f';
        mp4[5] = 't';
        mp4[6] = 'y';
        mp4[7] = 'p';
        MediaApplicationService.MediaUploadReceipt video = upload(mp4, "v.mp4", "video/mp4");
        assertThat(jobs.findByBusinessKey(MediaApplicationService.JOB_TRANSCODE, video.mediaId().value()))
                .isPresent();
    }

    // ------------------------------------------------------------------ 替身

    private static final class FakeMediaRepository implements MediaObjectRepository {

        final Map<PublicId, MediaObject> rows = new LinkedHashMap<>();
        final Map<PublicId, List<PublicId>> linkedContents = new LinkedHashMap<>();

        @Override
        public boolean insert(MediaObject object) {
            boolean duplicate = rows.values().stream()
                    .anyMatch(row -> row.objectKey().equals(object.objectKey()));
            if (duplicate) {
                return false;
            }
            rows.put(object.id(), object);
            return true;
        }

        @Override
        public Optional<MediaObject> findById(PublicId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<MediaObject> findByObjectKey(String objectKey) {
            return rows.values().stream().filter(row -> row.objectKey().equals(objectKey)).findFirst();
        }

        @Override
        public boolean update(MediaObject object, long expectedVersion) {
            MediaObject current = rows.get(object.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            rows.put(object.id(), object);
            return true;
        }

        @Override
        public long usedBytesByOwner(long tenantId, PublicId ownerId) {
            return rows.values().stream().filter(row -> row.tenantId() == tenantId
                    && row.ownerId().equals(ownerId) && !row.deleted()).mapToLong(MediaObject::byteSize).sum();
        }

        @Override
        public long usedBytesByTenant(long tenantId) {
            return rows.values().stream().filter(row -> row.tenantId() == tenantId && !row.deleted())
                    .mapToLong(MediaObject::byteSize).sum();
        }

        @Override
        public CursorPage<MediaObject> listByOwner(long tenantId, PublicId ownerId, PublicId cursor, int limit) {
            return new CursorPage<>(List.of(), null, false);
        }

        @Override
        public CursorPage<MediaObject> pageApprovedWithinTenant(long tenantId, PublicId cursor, int limit) {
            return new CursorPage<>(List.of(), null, false);
        }

        @Override
        public List<PublicId> linkedContentIds(PublicId mediaId) {
            return linkedContents.getOrDefault(mediaId, List.of());
        }

        @Override
        public List<MediaObject> findReclaimable(Instant now, int limit) {
            return rows.values().stream().filter(row -> row.reclaimableAt(now)).limit(limit).toList();
        }

        @Override
        public int purge(PublicId id, Instant notBefore) {
            MediaObject row = rows.get(id);
            if (row == null || !row.reclaimableAt(notBefore)) {
                return 0;
            }
            rows.remove(id);
            return 1;
        }

        @Override
        public List<MediaObject> findOrphaned(Instant olderThan, int limit) {
            return List.of();
        }
    }

    private static final class FakeBlobStorage implements BlobStorageGateway {

        final Map<String, byte[]> blobs = new LinkedHashMap<>();
        final List<SignedUrl> issued = new ArrayList<>();

        @Override
        public void put(String objectKey, byte[] payload) {
            if (blobs.putIfAbsent(objectKey, payload.clone()) != null) {
                throw new StorageConflictException(objectKey);
            }
        }

        @Override
        public byte[] readPrefix(String objectKey, int maxBytes) {
            byte[] payload = blobs.get(objectKey);
            if (payload == null) {
                return new byte[0];
            }
            byte[] prefix = new byte[Math.min(maxBytes, payload.length)];
            System.arraycopy(payload, 0, prefix, 0, prefix.length);
            return prefix;
        }

        @Override
        public boolean exists(String objectKey) {
            return blobs.containsKey(objectKey);
        }

        @Override
        public void delete(String objectKey) {
            blobs.remove(objectKey);
        }

        @Override
        public SignedUrl sign(String objectKey, Instant expiresAt, String aclVersion) {
            if (failSign != null) {
                throw failSign;
            }
            SignedUrl url = new SignedUrl("https://cdn/signed/" + objectKey + "?e="
                    + expiresAt.getEpochSecond() + "&acl=" + aclVersion, expiresAt, aclVersion, "sig-" + aclVersion);
            issued.add(url);
            return url;
        }

        /** 故障注入：非空时 {@link #sign} 直接抛它，用来证明批量不吞意外异常。 */
        RuntimeException failSign;

        @Override
        public Optional<MediaMetadata> stat(String objectKey) {
            byte[] payload = blobs.get(objectKey);
            return payload == null ? Optional.empty()
                    : Optional.of(new MediaMetadata(payload.length, "application/octet-stream", "etag"));
        }

        @Override
        public SignedUrl signPut(String objectKey, Instant expiresAt) {
            SignedUrl url = new SignedUrl("https://cdn/upload/" + objectKey + "?e=" + expiresAt.getEpochSecond(),
                    expiresAt, "", "sig-put");
            issued.add(url);
            return url;
        }

        @Override
        public byte[] readAll(String objectKey, long maxBytes) {
            byte[] payload = blobs.get(objectKey);
            if (payload == null) {
                return new byte[0];
            }
            if (payload.length > maxBytes) {
                throw new IllegalStateException("too large");
            }
            return payload.clone();
        }
    }

    private static final class FakeScanner implements com.feige.v2.platform.port.VirusScanGateway {

        Verdict verdict = Verdict.CLEAN;
        boolean unavailable;

        @Override
        public Verdict scan(PublicId mediaId, byte[] payload) {
            if (unavailable) {
                throw new ScannerUnavailableException("引擎超时", new IllegalStateException("timeout"));
            }
            return verdict;
        }
    }
}
