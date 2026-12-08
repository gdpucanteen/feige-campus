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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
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
    private V2PlatformTestFakes.FakeMediaIdempotencyLog idempotency;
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
        idempotency = new V2PlatformTestFakes.FakeMediaIdempotencyLog();
        clock = TimeProvider.mutable(T0);
        service = new MediaApplicationService(repository, storage, scanner, queue, jobs, access,
                MediaPolicy.defaults(), clock, idempotency);
        tenant = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    /**
     * 结构合法的 JPEG 夹具：SOI + APP0(JFIF) + SOF0(16×16) + salt + padding。
     *
     * <p>SOF0 不能省：受理时要按帧头解析宽高（像素炸弹防线），没有 SOF 的" JPEG"会被判
     * 无法解析宽高而拒绝——夹具必须模仿真实照相机的输出结构。
     */
    private static byte[] jpeg(long paddingBytes) {
        return jpeg(paddingBytes, 0);
    }

    /** salt 让"看起来同一类型同一大小"的文件内容真正不同，从而绕开内容寻址复用。 */
    private static byte[] jpeg(long paddingBytes, int salt) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0xFF, (byte) 0xD8}, 0, 2);              // SOI
        out.write(new byte[] {(byte) 0xFF, (byte) 0xE0, 0x00, 0x10}, 0, 4);  // APP0，段长 16
        out.write("JFIF".getBytes(StandardCharsets.UTF_8), 0, 4);            // 标识
        out.write(new byte[10], 0, 10);                                     // 版本/密度/缩略图（APP0 共 14 字节 payload）
        out.write(new byte[] {(byte) 0xFF, (byte) 0xC0, 0x00, 0x08}, 0, 4);  // SOF0，段长 8
        out.write(8);                                                       // 精度
        out.write(new byte[] {0x00, 0x10}, 0, 2);                           // 高 16
        out.write(new byte[] {0x00, 0x10}, 0, 2);                           // 宽 16
        out.write(0);                                                       // 分量数 0（夹具不需要分量）
        out.write(salt & 0xFF);
        for (int i = 0; i < paddingBytes - 1; i++) {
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
                        jpeg(18).length, checksum), null);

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
                        jpeg(18).length, checksum), null);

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
                        payload.length, MediaApplicationService.sha256Hex(payload)), null);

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
                        payload.length, MediaApplicationService.sha256Hex(payload)), null);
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
                        payload.length, MediaApplicationService.sha256Hex(payload)), null);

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
                        payload.length, MediaApplicationService.sha256Hex(payload)), null);
        String objectKey = repository.rows.get(prepared.mediaId()).objectKey();
        storage.blobs.put(objectKey, payload.clone());

        MediaApplicationService.MediaUploadReceipt receipt = service.completeUpload(tenant, prepared.mediaId());

        assertThat(receipt.distributable()).isFalse();
        assertThat(receipt.quarantined()).isFalse();
        assertThat(receipt.moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(repository.rows.get(prepared.mediaId()).quarantine()).isFalse();
    }

    /** 带 EXIF(APP1) 的最小 JPEG：用于验证入库前元数据剥离。 */
    private static byte[] jpegWithExif() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8});                    // SOI
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xE0, 0x00, 0x10});        // APP0 JFIF
        out.writeBytes("JFIF".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(new byte[10]);
        byte[] exif = "Exif\0\0FAKE-GPS-LAT-22.5-MODEL".getBytes(StandardCharsets.US_ASCII);
        int segLen = exif.length + 2;
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xE1, (byte) (segLen >> 8), (byte) segLen}); // APP1
        out.writeBytes(exif);
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xC0, 0x00, 0x08});        // SOF0
        out.write(8);
        out.writeBytes(new byte[] {0x00, 0x10});
        out.writeBytes(new byte[] {0x00, 0x10});
        out.write(3);
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xDA, 0x00, 0x02});        // SOS
        out.writeBytes("ENTROPY".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});                    // EOI
        return out.toByteArray();
    }

    @Test
    @DisplayName("公开图(stripExif=true)剥离 EXIF 并重算内容寻址 key；证件照(stripExif=false)保留原件")
    void stripsExifForPublicImagesButKeepsProofBytes() {
        byte[] original = jpegWithExif();
        String originalSha = MediaApplicationService.sha256Hex(original);

        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "post.jpg", "image/jpeg",
                        original.length, originalSha, true), null);
        String pendingKey = repository.rows.get(prepared.mediaId()).objectKey();
        storage.blobs.put(pendingKey, original.clone());

        service.completeUpload(tenant, prepared.mediaId());

        MediaObject row = repository.rows.get(prepared.mediaId());
        assertThat(row.objectKey()).isNotEqualTo(pendingKey).as("清洗后 key 按新内容重算");
        assertThat(row.sha256()).isNotEqualTo(originalSha).as("清洗后哈希变化");
        assertThat(storage.blobs).doesNotContainKey(pendingKey).as("带 EXIF 的原对象被替换");
        String stored = new String(storage.blobs.get(row.objectKey()), StandardCharsets.ISO_8859_1);
        assertThat(stored).doesNotContain("FAKE-GPS").doesNotContain("Exif");
        assertThat(stored).contains("JFIF").contains("ENTROPY").as("图像比特流与 JFIF 保留");

        // 证件照路径（5 参构造默认 stripExif=false）：原字节与 key 一律不动
        MediaApplicationService.UploadPreparation proof = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "id.jpg", "image/jpeg",
                        original.length, originalSha), null);
        String proofKey = repository.rows.get(proof.mediaId()).objectKey();
        storage.blobs.put(proofKey, original.clone());
        service.completeUpload(tenant, proof.mediaId());
        MediaObject proofRow = repository.rows.get(proof.mediaId());
        assertThat(proofRow.objectKey()).isEqualTo(proofKey).as("证件照不重算 key");
        assertThat(proofRow.sha256()).isEqualTo(originalSha);
        assertThat(new String(storage.blobs.get(proofRow.objectKey()), StandardCharsets.ISO_8859_1))
                .contains("FAKE-GPS").as("证件照 EXIF 原件保留");
    }

    @Test
    @DisplayName("EXIF 清洗结果已存在时拒绝完成公开图，不放行原件")
    void cleanedContentCollisionDoesNotPublishExif() {
        byte[] original = jpegWithExif();
        byte[] cleaned = ImageMetadataStripper.strip(MediaType.IMAGE_JPEG, original).orElseThrow();
        upload(cleaned, "clean.jpg", "image/jpeg");
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "public.jpg", "image/jpeg",
                        original.length, MediaApplicationService.sha256Hex(original), true), null);
        String originalKey = repository.rows.get(prepared.mediaId()).objectKey();
        storage.blobs.put(originalKey, original);

        assertThatThrownBy(() -> service.completeUpload(tenant, prepared.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(repository.rows.get(prepared.mediaId()).moderationState()).isEqualTo(MediaObject.PENDING_UPLOAD);
    }

    /** 最小 PNG：签名 + IHDR + eXIf(GPS) + IDAT + IEND（结构足以过魔数/宽高体检）。 */
    private static byte[] pngWithExif() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        byte[] ihdr = new byte[13];
        ihdr[3] = 16; // width 16
        ihdr[7] = 16; // height 16
        ihdr[8] = 8;  // bit depth
        ihdr[9] = 6;  // RGBA
        out.writeBytes(pngChunk("IHDR", ihdr));
        out.writeBytes(pngChunk("eXIf",
                "Exif\u0000\u0000FAKE-GPS-22.5".getBytes(StandardCharsets.ISO_8859_1)));
        out.writeBytes(pngChunk("IDAT", "PNG-PIXELS-KEEP".getBytes(StandardCharsets.ISO_8859_1)));
        out.writeBytes(pngChunk("IEND", new byte[0]));
        return out.toByteArray();
    }

    private static byte[] pngChunk(String type, byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int length = data.length;
        out.write((length >>> 24) & 0xFF);
        out.write((length >>> 16) & 0xFF);
        out.write((length >>> 8) & 0xFF);
        out.write(length & 0xFF);
        out.writeBytes(type.getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(data);
        out.writeBytes(new byte[4]);
        return out.toByteArray();
    }

    @Test
    @DisplayName("PNG 公开图同样剥离元数据：eXIf/GPS 不进库，IDAT 像素原样保留")
    void stripsPngMetadataForPublicImages() {
        byte[] original = pngWithExif();
        String originalSha = MediaApplicationService.sha256Hex(original);

        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "post.png", "image/png",
                        original.length, originalSha, true), null);
        String pendingKey = repository.rows.get(prepared.mediaId()).objectKey();
        storage.blobs.put(pendingKey, original.clone());

        service.completeUpload(tenant, prepared.mediaId());

        MediaObject row = repository.rows.get(prepared.mediaId());
        assertThat(row.objectKey()).as("清洗后 key 按新内容重算").isNotEqualTo(pendingKey);
        String stored = new String(storage.blobs.get(row.objectKey()), StandardCharsets.ISO_8859_1);
        assertThat(stored).doesNotContain("eXIf").doesNotContain("FAKE-GPS");
        assertThat(stored).contains("PNG-PIXELS-KEEP").contains("IHDR").contains("IEND");
    }

    @Test
    @DisplayName("隐私硬闸：保留元数据的用途登记过的同内容，不能复用为公开图（显式 409 而非静默复用）")
    void rejectsReusingNonStrippedMediaAsPublicImage() {
        byte[] original = jpegWithExif();
        String sha = MediaApplicationService.sha256Hex(original);

        // 第一步：按保留原件的用途（stripExif=false，如聊天/证据）登记并完成上传。
        MediaApplicationService.UploadPreparation proof = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "chat.jpg", "image/jpeg",
                        original.length, sha), null);
        storage.blobs.put(repository.rows.get(proof.mediaId()).objectKey(), original.clone());
        service.completeUpload(tenant, proof.mediaId());

        // 第二步：同字节以公开图用途（stripExif=true）复用 -> 拒绝，避免 EXIF 随内容公开发布。
        assertThatThrownBy(() -> service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "post.jpg", "image/jpeg",
                        original.length, sha, true), null))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("不能复用为公开图片")
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("直传完成哈希不一致时拒绝并保持隔离")
    void completeUploadRejectsChecksumMismatch() {
        byte[] declared = jpeg(18);
        byte[] uploaded = jpeg(18, 9);
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        declared.length, MediaApplicationService.sha256Hex(declared)), null);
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
                true, java.util.Set.of(MediaType.values()), 100_000_000L, 20_000);
        MediaApplicationService strict = new MediaApplicationService(repository, storage, scanner, queue, jobs,
                access, policy, clock, idempotency);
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
                1_000_000_000L, 1_500L, Duration.ofMinutes(10), Duration.ofDays(7), true, java.util.Set.of(),
                100_000_000L, 20_000);
        MediaApplicationService perOwner = new MediaApplicationService(repository, storage, scanner, queue, jobs,
                access, ownerTight, clock, idempotency);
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
                10_000L, 1_000_000L, Duration.ofMinutes(10), Duration.ofDays(7), true, java.util.Set.of(),
                100_000_000L, 20_000);
        MediaApplicationService perTenant = new MediaApplicationService(repository, storage, scanner, queue, jobs,
                access, tenantTight, clock, idempotency);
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
        assertThat(url.url()).isEqualTo("/api/v2/media/" + receipt.mediaId().value() + "/content");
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
    @DisplayName("显式退休仍被评论审计引用的媒体必须拒绝")
    void explicitRetireRejectsMediaStillReferencedByComment() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(33), "comment-evidence.jpg", "image/jpeg");
        service.applyModerationResult(receipt.mediaId(), true);
        repository.nonContentReferenceHits = 1;

        assertThatThrownBy(() -> service.retire(tenant, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(service.require(receipt.mediaId()).deletedAt()).isNull();
        assertThat(service.require(receipt.mediaId()).retentionUntil()).isNull();
    }

    @Test
    @DisplayName("同校其他用户不得显式退休上传者的媒体")
    void explicitRetireRequiresMediaOwner() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(34), "owner-only.jpg", "image/jpeg");
        ActiveTenant stranger = new ActiveTenant(otherOwner, V2PlatformTestFakes.SCHOOL_A,
                V2PlatformTestFakes.SCHOOL_A, ActorRole.STUDENT, 1L, java.util.Set.of());

        assertThatThrownBy(() -> service.retire(stranger, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(service.require(receipt.mediaId()).deletedAt()).isNull();
    }

    @Test
    @DisplayName("显式退休的锁定读取与引用检查持续处于同一事务")
    void explicitRetireHoldsMediaLockThroughReferenceCheck() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(35), "retire-lock.jpg", "image/jpeg");
        TrackingTransaction transactions = new TrackingTransaction();
        repository.transactionProbe = transactions::inTransaction;

        serviceWithTransactions(transactions).retire(tenant, receipt.mediaId());

        assertThat(repository.lockedReadInTransaction).as("媒体锁定读取需在事务内").isTrue();
        assertThat(repository.referenceCheckedInTransaction).as("引用检查需在同一事务内").isTrue();
    }

    private MediaApplicationService serviceWithTransactions(UnitOfWork transactions) {
        return new MediaApplicationService(repository, storage, scanner, queue, jobs, access,
                MediaPolicy.defaults(), clock, idempotency, transactions);
    }

    private static final class TrackingTransaction implements UnitOfWork {
        private final AtomicBoolean active = new AtomicBoolean();

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            active.set(true);
            try {
                return action.get();
            } finally {
                active.set(false);
            }
        }

        @Override
        public boolean inTransaction() {
            return active.get();
        }
    }

    @Test
    @DisplayName("PMX-P1-13 删帖级联：兄弟帖共用同一张图时删 A 不退休，B 仍可挂可签")
    void cascadeKeepsMediaWhileAnotherContentStillReferencesIt() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(30), "shared.jpg", "image/jpeg");
        PublicId contentA = V2PlatformTestFakes.id();
        PublicId contentB = V2PlatformTestFakes.id();
        repository.linkedContents.put(receipt.mediaId(), List.of(contentA, contentB));
        service.setForumAccess((reader, mediaId, targetId, comment) -> targetId.equals(contentB));

        assertThat(service.retireAfterContentDeletion(V2PlatformTestFakes.SCHOOL_A, receipt.mediaId(), contentA))
                .as("B 还在引用：一张字节都不许动")
                .isFalse();
        assertThat(service.require(receipt.mediaId()).deleted()).isFalse();

        ViewerAccess viewer = new ViewerAccess(owner, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, 7L);
        service.applyModerationResult(receipt.mediaId(), true);
        assertThat(service.issueDownloadUrl(receipt.mediaId(), viewer)).isNotNull();
    }

    @Test
    @DisplayName("PMX-P1-13 删帖级联：最后一张引用消失即进回收期，旧签名链接当场拒签")
    void cascadeRetiresTheLastReferenceAndKillsSignedReads() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(31), "last.jpg", "image/jpeg");
        service.applyModerationResult(receipt.mediaId(), true);
        PublicId contentA = V2PlatformTestFakes.id();
        repository.linkedContents.put(receipt.mediaId(), List.of(contentA));
        service.setForumAccess((reader, mediaId, targetId, comment) -> targetId.equals(contentA));
        ViewerAccess viewer = new ViewerAccess(owner, ActorRole.STUDENT, V2PlatformTestFakes.SCHOOL_A,
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, V2PlatformTestFakes.SCHOOL_A, 7L);
        String aclBefore = service.aclVersion(service.require(receipt.mediaId()));
        assertThat(service.issueDownloadUrl(receipt.mediaId(), viewer)).isNotNull();

        assertThat(service.retireAfterContentDeletion(V2PlatformTestFakes.SCHOOL_A, receipt.mediaId(), contentA))
                .isTrue();

        MediaObject retired = service.require(receipt.mediaId());
        assertThat(retired.deleted()).isTrue();
        assertThat(retired.retentionUntil()).as("保留期真源只有媒体上下文算得出（表上没有策略列）")
                .isEqualTo(T0.plus(MediaPolicy.defaults().retentionPeriod()));
        assertThat(service.aclVersion(retired)).as("ACL 版本必须立即变化，否则删后旧链接仍可读")
                .isNotEqualTo(aclBefore);
        assertThatThrownBy(() -> service.issueDownloadUrl(receipt.mediaId(), viewer))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_DELETED);
        assertThatThrownBy(() -> service.assertAttachable(tenant, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_DELETED);
        // 到期才成为物理删除候选，本轮一分都不删
        assertThat(repository.findReclaimable(T0, 10)).isEmpty();
        assertThat(service.reclaimExpired(10)).isZero();
        assertThat(storage.blobs).containsKey(retired.objectKey());
    }

    @Test
    @DisplayName("PMX-P1-13 删帖级联：非内容引用面（证据/私信/二手图…）命中即不退休")
    void cascadeRespectsNonContentReferenceSurfaces() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(32), "evidence.jpg", "image/jpeg");
        PublicId contentA = V2PlatformTestFakes.id();
        // 这条媒体的引用只有"被删的这条内容"自己，但履约证据仍在用同一份字节
        repository.linkedContents.put(receipt.mediaId(), List.of(contentA));
        repository.nonContentReferenceHits = 1;

        assertThat(service.retireAfterContentDeletion(V2PlatformTestFakes.SCHOOL_A, receipt.mediaId(), contentA))
                .as("只看 content_media 会把仍在用的证据图置入回收期——比删帖不删图更坏")
                .isFalse();
        assertThat(service.require(receipt.mediaId()).deleted()).isFalse();

        repository.nonContentReferenceHits = 0;
        assertThat(service.retireAfterContentDeletion(V2PlatformTestFakes.SCHOOL_A, receipt.mediaId(), contentA))
                .as("引用面清空后才允许退休")
                .isTrue();
    }

    @Test
    @DisplayName("PMX-P1-13 删帖级联：重复删除幂等；他校内容不得退休本校媒体")
    void cascadeIsIdempotentAndTenantScoped() {
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(33), "twice.jpg", "image/jpeg");
        PublicId contentA = V2PlatformTestFakes.id();
        repository.linkedContents.put(receipt.mediaId(), List.of(contentA));

        assertThat(service.retireAfterContentDeletion(V2PlatformTestFakes.SCHOOL_A, receipt.mediaId(), contentA))
                .isTrue();
        long versionAfterFirstRetire = service.require(receipt.mediaId()).version();
        assertThat(service.retireAfterContentDeletion(V2PlatformTestFakes.SCHOOL_A, receipt.mediaId(), contentA))
                .as("已退休的行原样返回 false，不二次写、不二次计时")
                .isFalse();
        assertThat(service.require(receipt.mediaId()).version()).isEqualTo(versionAfterFirstRetire);

        assertThatThrownBy(() -> service.retireAfterContentDeletion(V2PlatformTestFakes.SCHOOL_B,
                receipt.mediaId(), contentA))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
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
        assertThat(service.issueAdminAuditUrl(admin, receipt.mediaId(), clock.now().plusSeconds(2))
                .signed().expiresAt()).isEqualTo(clock.now().plusSeconds(2));
        int beforeExpiry = storage.issued.size();
        assertThatThrownBy(() -> service.issueAdminAuditUrl(admin, receipt.mediaId(), clock.now()))
                .isInstanceOf(V2Exception.class);
        assertThat(storage.issued).hasSize(beforeExpiry);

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
    @DisplayName("管理端批量预览签发（2026-11-20）：admin 语义逐条判定，失败进 rejected 不拖垮整批；空清单与超上限 400")
    void adminBatchPreviewUrlsFollowsAdminSemantics() {
        ActiveTenant admin = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        MediaApplicationService.MediaUploadReceipt good = upload(jpeg(10), "batch-g.jpg", "image/jpeg");
        service.applyModerationResult(good.mediaId(), true);
        MediaApplicationService.MediaUploadReceipt pending = upload(jpeg(11), "batch-p.jpg", "image/jpeg");

        // 过审的照常签发；待审的带 CONTENT_REVIEW_REQUIRED 进 rejected——admin 语义不因批量放宽
        MediaApplicationService.BatchDownloadUrls batch =
                service.issueAdminPreviewUrls(admin, List.of(good.mediaId(), pending.mediaId()));
        assertThat(batch.issued()).as("过审的那条照常签发").hasSize(1);
        assertThat(batch.issued().get(0).mediaId()).isEqualTo(good.mediaId());
        assertThat(batch.issued().get(0).signed().url()).isNotBlank();
        assertThat(batch.rejected()).as("待审的那条带错误码进 rejected").hasSize(1);
        assertThat(batch.rejected().get(0).mediaId()).isEqualTo(pending.mediaId());
        assertThat(batch.rejected().get(0).errorCode()).isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);

        // 跨租户媒体不进 urls 也不静默丢失
        ActiveTenant foreignAdmin = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_B, V2PlatformTestFakes.SCHOOL_B,
                ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        batch = service.issueAdminPreviewUrls(foreignAdmin, List.of(good.mediaId()));
        assertThat(batch.issued()).isEmpty();
        assertThat(batch.rejected()).hasSize(1);
        assertThat(batch.rejected().get(0).errorCode()).isEqualTo(ErrorCode.TENANT_MISMATCH);

        // 空清单与超上限在服务层被拒（不靠控制器兜底）
        assertThatThrownBy(() -> service.issueAdminPreviewUrls(admin, List.of()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        java.util.List<PublicId> tooMany = new java.util.ArrayList<>();
        for (int i = 0; i < MediaApplicationService.MAX_BATCH_DOWNLOAD_URLS + 1; i++) {
            tooMany.add(good.mediaId());
        }
        assertThatThrownBy(() -> service.issueAdminPreviewUrls(admin, tooMany))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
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
    @DisplayName("V161 内容位写入门禁：未过审 409、跨租户 403、已删除 410，过审后放行")
    void adminApprovedMediaGateMatchesPreviewRules() {
        ActiveTenant admin = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        MediaApplicationService.MediaUploadReceipt receipt = upload(jpeg(8), "cover.jpg", "image/jpeg");

        assertThatThrownBy(() -> service.requireAdminApprovedMedia(admin, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);
        service.applyModerationResult(receipt.mediaId(), true);
        service.requireAdminApprovedMedia(admin, receipt.mediaId());

        ActiveTenant other = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_B, V2PlatformTestFakes.SCHOOL_B,
                ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        assertThatThrownBy(() -> service.requireAdminApprovedMedia(other, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);

        service.retire(admin, receipt.mediaId());
        assertThatThrownBy(() -> service.requireAdminApprovedMedia(admin, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_DELETED);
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

        repository.linkedContents.put(receipt.mediaId(), List.of(V2PlatformTestFakes.id()));
        service.setForumAccess((reader, mediaId, targetId, comment) -> {
            throw new IllegalStateException("授权服务不可用");
        });

        assertThatThrownBy(() -> service.issueDownloadUrls(List.of(receipt.mediaId()), viewer))
                .as("非 V2Exception 必须原样抛出：吞掉它等于把基础设施故障伪装成'这条媒体不可读'")
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("授权服务不可用");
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
    @DisplayName("回收：对象删除失败时保留 key，租约到期后重试并清除行与字节")
    void reclaimStorageFailureKeepsRetryableKey() {
        byte[] payload = jpeg(20);
        MediaApplicationService.MediaUploadReceipt first = upload(payload, "gone.jpg", "image/jpeg");
        service.retire(tenant, first.mediaId());
        clock.advance(Duration.ofDays(8));

        storage.failDelete = new IllegalStateException("存储网关 503");
        assertThat(service.reclaimExpired(10)).as("存储失败本轮不计回收").isZero();
        assertThat(repository.rows).as("保留 object_key 供故障恢复重试").containsKey(first.mediaId());
        assertThat(storage.blobs).isNotEmpty();

        storage.failDelete = null;
        clock.advance(Duration.ofMinutes(6));
        assertThat(service.reclaimExpired(10)).isEqualTo(1);
        assertThat(repository.rows).isEmpty();
        assertThat(storage.blobs).isEmpty();
    }

    @Test
    @DisplayName("迟到的旧租约删除不能清除同内容重新上传的对象")
    void lateDeletionDoesNotRemoveNewUpload() {
        byte[] payload = jpeg(21);
        MediaApplicationService.MediaUploadReceipt old = upload(payload, "old.jpg", "image/jpeg");
        String oldKey = repository.rows.get(old.mediaId()).objectKey();
        service.retire(tenant, old.mediaId());
        clock.advance(Duration.ofDays(8));

        final MediaApplicationService.MediaUploadReceipt[] replacement = new MediaApplicationService.MediaUploadReceipt[1];
        storage.beforeDelete = () -> {
            clock.advance(Duration.ofMinutes(6));
            assertThat(service.reclaimExpired(10)).isEqualTo(1);
            replacement[0] = upload(payload, "new.jpg", "image/jpeg");
        };

        service.reclaimExpired(10);

        assertThat(replacement[0]).isNotNull();
        String replacementKey = repository.rows.get(replacement[0].mediaId()).objectKey();
        assertThat(replacementKey).isNotEqualTo(oldKey);
        assertThat(storage.blobs).containsKey(replacementKey);
    }

    @Test
    @DisplayName("并发去重命中其他账号时不返回其媒体回执")
    void concurrentForeignUploadDoesNotLeakMediaId() {
        byte[] payload = jpeg(23);
        String checksum = MediaApplicationService.sha256Hex(payload);
        String logicalKey = MediaApplicationService.objectKeyOf(tenant.tenantId(), checksum, MediaType.IMAGE_JPEG);
        PublicId foreignId = PublicId.random();
        PublicId foreignOwner = PublicId.random();
        storage.beforePut = () -> repository.insert(MediaObject.fresh(foreignId, tenant.tenantId(), foreignOwner,
                MediaObject.generationKey(logicalKey, foreignId), MediaType.IMAGE_JPEG,
                payload.length, checksum, clock.now()));

        assertThatThrownBy(() -> upload(payload, "raced.jpg", "image/jpeg"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(repository.rows).containsOnlyKeys(foreignId);
    }

    @Test
    @DisplayName("直传重新登记同内容时使用新物理键，仍按逻辑键复用")
    void preparedUploadUsesNewGenerationAfterPurge() {
        byte[] payload = jpeg(22);
        var command = new MediaApplicationService.MediaUploadPreparation(owner, "image.jpg", "image/jpeg",
                payload.length, MediaApplicationService.sha256Hex(payload));
        var old = service.prepareUpload(tenant, command, null);
        String oldKey = repository.rows.get(old.mediaId()).objectKey();
        repository.rows.put(old.mediaId(), repository.rows.get(old.mediaId())
                .markedDeleted(clock.now(), clock.now()));
        assertThat(service.reclaimExpired(10)).isEqualTo(1);

        var replacement = service.prepareUpload(tenant, command, null);
        assertThat(repository.rows.get(replacement.mediaId()).objectKey()).isNotEqualTo(oldKey);
        assertThat(service.prepareUpload(tenant, command, null).mediaId()).isEqualTo(replacement.mediaId());
    }

    @Test
    @DisplayName("孤儿认领后不允许迟到的直传完成重新激活媒体")
    void claimedOrphanCannotCompleteUpload() {
        byte[] payload = jpeg(24);
        var prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "late.jpg", "image/jpeg",
                        payload.length, MediaApplicationService.sha256Hex(payload)), null);
        storage.blobs.put(repository.rows.get(prepared.mediaId()).objectKey(), payload);
        clock.advance(Duration.ofHours(25));
        Instant now = clock.now();
        assertThat(repository.claimDeletion(prepared.mediaId(), now, now.plus(Duration.ofMinutes(5)),
                now.minus(Duration.ofHours(24)), PublicId.random())).isTrue();

        assertThatThrownBy(() -> service.completeUpload(tenant, prepared.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_DELETED);
        assertThat(repository.rows.get(prepared.mediaId()).deleted()).isTrue();
    }

    @Test
    @DisplayName("孤儿对象删除失败后由到期回收重试，保留持久物理键")
    void failedOrphanDeletionRetriesThroughReclaim() {
        byte[] payload = jpeg(26);
        var prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "orphan.jpg", "image/jpeg",
                        payload.length, MediaApplicationService.sha256Hex(payload)), null);
        String key = repository.rows.get(prepared.mediaId()).objectKey();
        storage.blobs.put(key, payload);
        clock.advance(Duration.ofHours(25));
        storage.failDelete = new IllegalStateException("存储网关 503");

        assertThat(service.sweepOrphaned(10)).isZero();
        assertThat(repository.rows.get(prepared.mediaId()).deleted()).isTrue();
        assertThat(repository.rows.get(prepared.mediaId()).objectKey()).isEqualTo(key);
        assertThat(storage.blobs).containsKey(key);

        storage.failDelete = null;
        clock.advance(Duration.ofMinutes(6));
        assertThat(service.reclaimExpired(10)).isEqualTo(1);
        assertThat(repository.rows).doesNotContainKey(prepared.mediaId());
        assertThat(storage.blobs).doesNotContainKey(key);
    }

    @Test
    @DisplayName("消息销毁后共享附件保留；最后引用消失时立即进入物理回收")
    void destroyedMessageAttachmentWaitsForOtherReferences() {
        var receipt = upload(jpeg(27), "message.jpg", "image/jpeg");
        repository.nonContentReferenceHits = 1;
        assertThat(service.retireAfterMessageDestruction(tenant.tenantId(), receipt.mediaId())).isFalse();
        assertThat(repository.rows.get(receipt.mediaId()).deleted()).isFalse();

        repository.nonContentReferenceHits = 0;
        assertThat(service.retireAfterMessageDestruction(tenant.tenantId(), receipt.mediaId())).isTrue();
        assertThat(repository.rows.get(receipt.mediaId()).retentionUntil()).isEqualTo(clock.now());
        assertThat(service.reclaimExpired(10)).isEqualTo(1);
        assertThat(service.retireAfterMessageDestruction(tenant.tenantId(), receipt.mediaId()))
                .as("并发任务已完成回收时仍能结束后续任务").isFalse();
    }

    @Test
    @DisplayName("消息销毁退休的媒体锁与引用检查共用事务")
    void destroyedMessageRetirementHoldsMediaLockThroughReferenceCheck() {
        var receipt = upload(jpeg(36), "message-lock.jpg", "image/jpeg");
        TrackingTransaction transactions = new TrackingTransaction();
        repository.transactionProbe = transactions::inTransaction;

        assertThat(serviceWithTransactions(transactions)
                .retireAfterMessageDestruction(tenant.tenantId(), receipt.mediaId())).isTrue();

        assertThat(repository.lockedReadInTransaction).as("消息附件媒体行锁需在事务内").isTrue();
        assertThat(repository.referenceCheckedInTransaction).as("消息附件引用检查需在同一事务内").isTrue();
    }

    @Test
    @DisplayName("消息附件定向回收不受旧候选积压影响，存储失败保留 key 供重试")
    void destroyedMessageAttachmentReclaimsByIdAndRetriesStorageFailure() {
        var older = upload(jpeg(28), "older.jpg", "image/jpeg");
        var target = upload(jpeg(29), "target.jpg", "image/jpeg");
        String targetKey = repository.rows.get(target.mediaId()).objectKey();
        assertThat(service.retireAfterMessageDestruction(tenant.tenantId(), older.mediaId())).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(service.retireAfterMessageDestruction(tenant.tenantId(), target.mediaId())).isTrue();

        storage.failDelete = new IllegalStateException("存储网关 503");
        assertThatThrownBy(() -> service.reclaimRetired(target.mediaId()))
                .hasMessageContaining("存储网关 503");
        assertThat(repository.rows).containsKeys(older.mediaId(), target.mediaId());
        assertThat(storage.blobs).containsKey(targetKey);

        storage.failDelete = null;
        clock.advance(Duration.ofMinutes(6));
        assertThat(service.reclaimRetired(target.mediaId())).isEqualTo(1);
        assertThat(repository.rows).containsKey(older.mediaId()).doesNotContainKey(target.mediaId());
        assertThat(storage.blobs).doesNotContainKey(targetKey);
    }

    @Test
    @DisplayName("像素炸弹：33 字节的 PNG 声明 65535×65535，受理时按头部宽高拒绝（CT-D3）")
    void rejectsPixelBombByHeaderDimensions() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 0, 8); // 签名
        out.write(new byte[] {0x00, 0x00, 0x00, 0x0D}, 0, 4);                             // IHDR 段长 13
        out.write("IHDR".getBytes(StandardCharsets.UTF_8), 0, 4);
        out.write(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}, 0, 4); // 宽 65535
        out.write(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}, 0, 4); // 高 65535
        out.write(new byte[] {8, 6, 0, 0, 0}, 0, 5);                                      // 位深/色深/压缩/滤波/隔行
        byte[] bomb = out.toByteArray();

        assertThat(bomb.length).as("炸弹本身只有几十字节，体积上限完全管不住").isLessThan(64);
        assertThatThrownBy(() -> upload(bomb, "bomb.png", "image/png"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_REJECTED);
        assertThat(storage.blobs).as("拒绝即不落字节").isEmpty();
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

    @Test
    @DisplayName("命令幂等：同键同体重放返回首次回执；同键不同体 409 IDEMPOTENT_KEY_REUSED")
    void prepareUploadConsumesIdempotencyKey() {
        byte[] payload = jpeg(18);
        com.feige.v2.contracts.idempotency.IdempotencyKey key =
                com.feige.v2.contracts.idempotency.IdempotencyKey.of("media-create-key-1");
        MediaApplicationService.MediaUploadPreparation command =
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        payload.length, MediaApplicationService.sha256Hex(payload));

        MediaApplicationService.UploadPreparation first = service.prepareUpload(tenant, command, key);
        MediaApplicationService.UploadPreparation replay = service.prepareUpload(tenant, command, key);

        assertThat(replay.mediaId()).as("重放返回首次受理的媒体，不产生第二行").isEqualTo(first.mediaId());
        assertThat(repository.rows).hasSize(1);
        assertThat(idempotency.rows).hasSize(1);

        // 同键换请求体：契约承诺 409，而不是把新体登记到旧键名下
        byte[] other = jpeg(18, 5);
        MediaApplicationService.MediaUploadPreparation differentBody =
                new MediaApplicationService.MediaUploadPreparation(owner, "other.jpg", "image/jpeg",
                        other.length, MediaApplicationService.sha256Hex(other));
        assertThatThrownBy(() -> service.prepareUpload(tenant, differentBody, key))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED);
    }

    @Test
    void historicalUploadReplayPreservesOriginalPurposeBoundary() {
        var key = com.feige.v2.contracts.idempotency.IdempotencyKey.of("historical-media-id");
        var hash = MediaApplicationService.sha256Hex(jpeg(25));
        var legacy = new MediaApplicationService.MediaUploadPreparation(owner, "legacy.jpg", "image/jpeg", 25, hash, true);
        var first = service.prepareUpload(tenant, legacy, key);
        var same = new MediaApplicationService.MediaUploadPreparation(owner, "legacy.jpg", "image/jpeg", 25, hash, true, "CONTENT_IMAGE");
        assertThat(service.prepareUpload(tenant, same, key).mediaId()).isEqualTo(first.mediaId());
        service.setForumUploadAccess(actor -> {});
        var forum = new MediaApplicationService.MediaUploadPreparation(owner, "legacy.jpg", "image/jpeg", 25, hash, true, "FORUM_IMAGE");
        assertThatThrownBy(() -> service.prepareUpload(tenant, forum, key)).isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED);
    }

    @Test
    @DisplayName("无键调用不读写幂等日志，行为与键位留空前一致")
    void prepareUploadWithoutKeySkipsIdempotency() {
        byte[] payload = jpeg(18);
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        payload.length, MediaApplicationService.sha256Hex(payload)), null);

        assertThat(prepared.mediaId()).isNotNull();
        assertThat(idempotency.rows).as("无键路径不落幂等记录").isEmpty();
    }

    // ------------------------------------------------------------------ 替身

    private static final class FakeMediaRepository implements MediaObjectRepository {

        final Map<PublicId, MediaObject> rows = new LinkedHashMap<>();
        final Map<PublicId, List<PublicId>> linkedContents = new LinkedHashMap<>();
        final Map<PublicId, Instant> deleteLeases = new LinkedHashMap<>();
        final Map<PublicId, PublicId> deleteTokens = new LinkedHashMap<>();
        BooleanSupplier transactionProbe = () -> false;
        boolean lockedReadInTransaction;
        boolean referenceCheckedInTransaction;

        @Override
        public boolean insert(MediaObject object) {
            boolean duplicate = rows.values().stream()
                    .anyMatch(row -> MediaObject.logicalKeyOf(row.objectKey())
                            .equals(MediaObject.logicalKeyOf(object.objectKey())));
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
        public Optional<MediaObject> findByIdForUpdate(PublicId id) {
            lockedReadInTransaction = transactionProbe.getAsBoolean();
            return findById(id);
        }

        @Override
        public Optional<MediaObject> findByObjectKey(String objectKey) {
            return rows.values().stream().filter(row -> row.objectKey().equals(objectKey)).findFirst();
        }

        @Override
        public Optional<MediaObject> findByLogicalKey(String logicalKey) {
            return rows.values().stream()
                    .filter(row -> MediaObject.logicalKeyOf(row.objectKey()).equals(logicalKey)).findFirst();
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
        public boolean rekeyAfterCleanup(MediaObject object, String newObjectKey, long newByteSize,
                                         String newSha256) {
            MediaObject current = rows.get(object.id());
            if (current == null || current.version() != object.version()) {
                return false;
            }
            if (rows.values().stream().anyMatch(row -> !row.id().equals(object.id())
                    && MediaObject.logicalKeyOf(row.objectKey())
                            .equals(MediaObject.logicalKeyOf(newObjectKey)))) return false;
            rows.put(object.id(),
                    current.rekeyedAfterCleanup(newObjectKey, newByteSize, newSha256));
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

        /**
         * 非内容引用面的命中数（评论/私信/二手图/履约证据/资质材料/课件/客服码）。
         * 生产实现逐面 EXISTS，替身按"有没有命中"等价表达。
         */
        int nonContentReferenceHits;

        @Override
        public boolean hasLiveReferences(PublicId mediaId, PublicId excludedContentId) {
            referenceCheckedInTransaction = transactionProbe.getAsBoolean();
            if (nonContentReferenceHits > 0) {
                return true;
            }
            // 与生产同口径：只要还有一条引用行在就不退休，被删内容自己那一行除外。
            return linkedContents.getOrDefault(mediaId, List.of()).stream()
                    .anyMatch(contentId -> !contentId.equals(excludedContentId));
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
        public boolean claimDeletion(PublicId id, Instant now, Instant leaseUntil,
                                     Instant orphanBefore, PublicId token) {
            MediaObject row = rows.get(id);
            if (row == null || (deleteLeases.containsKey(id) && deleteLeases.get(id).isAfter(now))) return false;
            if (orphanBefore == null ? !row.reclaimableAt(now)
                    : row.deleted() || row.retentionUntil() != null ||
                        !MediaObject.PENDING_UPLOAD.equals(row.moderationState()) || !row.createdAt().isBefore(orphanBefore)) {
                return false;
            }
            deleteLeases.put(id, leaseUntil);
            deleteTokens.put(id, token);
            if (orphanBefore != null) rows.put(id, row.markedDeleted(now, now));
            return true;
        }

        @Override
        public boolean completeDeletion(PublicId id, PublicId token, Instant now, Instant orphanBefore) {
            if (!token.equals(deleteTokens.get(id))) return false;
            MediaObject row = rows.get(id);
            if (row == null || !row.reclaimableAt(now)
                    || (orphanBefore != null && (
                            !MediaObject.PENDING_UPLOAD.equals(row.moderationState())
                            || !row.createdAt().isBefore(orphanBefore)))) return false;
            deleteTokens.remove(id);
            deleteLeases.remove(id);
            return rows.remove(id) != null;
        }

        @Override
        public List<MediaObject> findOrphaned(Instant olderThan, int limit) {
            return rows.values().stream()
                    .filter(row -> !row.deleted() && row.retentionUntil() == null
                            && MediaObject.PENDING_UPLOAD.equals(row.moderationState())
                            && row.createdAt().isBefore(olderThan))
                    .limit(limit).toList();
        }
    }

    private static final class FakeBlobStorage implements BlobStorageGateway {

        final Map<String, byte[]> blobs = new LinkedHashMap<>();
        final List<SignedUrl> issued = new ArrayList<>();

        @Override
        public void put(String objectKey, byte[] payload) {
            Runnable hook = beforePut;
            beforePut = null;
            if (hook != null) hook.run();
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
            Runnable hook = beforeDelete;
            beforeDelete = null;
            if (hook != null) hook.run();
            if (failDelete != null) {
                throw failDelete;
            }
            blobs.remove(objectKey);
        }

        /** 故障注入：非空时 {@link #delete} 直接抛它，证明回收失败不产生孤儿行/对象。 */
        RuntimeException failDelete;
        Runnable beforePut;
        Runnable beforeDelete;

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
