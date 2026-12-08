package com.feige.v2.platform.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.TestDoubles;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.MediaMachineScanPort;
import com.feige.v2.platform.port.MediaObjectRepository;
import com.feige.v2.platform.port.ModerationQueueRepository;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import com.feige.v2.platform.moderation.ModerationItem;

/**
 * 媒体图片机审管线（CP-04）回归：上传受理点在送审裁决前的机审分流。
 *
 * <p>微信 imgSecCheck 同步通道三种结论（PASS/RISKY/ERROR）与显式降级边界
 * （超限大图/视频/开关关闭/端口缺席）的落点：PASS 必须自动过审且审核队列留 CLOSED 痕；
 * RISKY/ERROR/一切降级一律停在人工审核队列（绝不静默放行）；扫描通道故障按 ERROR 兜底。
 * 开关 {@code media.machineReviewEnabled} 关闭 = 全部走人工（与发帖机审开关同语义）。
 *
 * <p>机审桩 {@code available()=true}、结论可编程，判定逻辑全部走真实的
 * {@link MediaApplicationService} 送审裁决——测的是应用服务接线，不是桩自己。
 */
@DisplayName("媒体图片机审（CP-04）：受理点的机审分流与显式降级")
class MediaMachineReviewPipelineTest {

    private static final Instant T0 = Instant.parse("2026-04-01T08:00:00Z");

    private final PublicId owner = V2PlatformTestFakes.id();

    private FakeMediaRepository repository;
    private FakeBlobStorage storage;
    private TestDoubles.InMemoryJobs jobs;
    private V2PlatformTestFakes.FakeModerationQueue queue;
    private V2PlatformTestFakes.FakeMediaIdempotencyLog idempotency;
    private TimeProvider.MutableTimeProvider clock;
    private MediaApplicationService service;
    private ActiveTenant tenant;
    private RecordingMetrics metrics;
    private ProgrammableMediaScan machineScan;

    @BeforeEach
    void setUp() {
        repository = new FakeMediaRepository();
        storage = new FakeBlobStorage();
        jobs = new TestDoubles.InMemoryJobs();
        queue = new V2PlatformTestFakes.FakeModerationQueue();
        idempotency = new V2PlatformTestFakes.FakeMediaIdempotencyLog();
        clock = TimeProvider.mutable(T0);
        metrics = new RecordingMetrics();
        machineScan = new ProgrammableMediaScan();
        service = new MediaApplicationService(repository, storage, new AlwaysCleanScanner(), queue, jobs,
                new V2PlatformTestFakes.FakeAccessGateway(), MediaPolicy.defaults(), clock, idempotency);
        service.setMetrics(metrics);
        service.setMediaMachineScanPort(machineScan);
        tenant = new ActiveTenant(owner, V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A,
                ActorRole.STUDENT, 1L, java.util.Set.of());
    }

    /** 结构合法的 JPEG 夹具（同 MediaApplicationTest）：SOI + APP0(JFIF) + SOF0(16×16) + padding。 */
    private static byte[] jpeg(long paddingBytes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0xFF, (byte) 0xD8}, 0, 2);              // SOI
        out.write(new byte[] {(byte) 0xFF, (byte) 0xE0, 0x00, 0x10}, 0, 4);  // APP0，段长 16
        out.write("JFIF".getBytes(StandardCharsets.UTF_8), 0, 4);            // 标识
        out.write(new byte[10], 0, 10);                                     // 版本/密度/缩略图
        out.write(new byte[] {(byte) 0xFF, (byte) 0xC0, 0x00, 0x08}, 0, 4);  // SOF0，段长 8
        out.write(8);                                                       // 精度
        out.write(new byte[] {0x00, 0x10}, 0, 2);                           // 高 16
        out.write(new byte[] {0x00, 0x10}, 0, 2);                           // 宽 16
        out.write(0);                                                       // 分量数 0
        for (long i = 0; i < paddingBytes; i++) {
            out.write('x');
        }
        return out.toByteArray();
    }

    /** 魔数合法的最小 MP4：bytes 4~8 = "ftyp"（VIDEO_MP4 嗅探模式 ????????66747970）。 */
    private static byte[] minimalMp4() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {0x00, 0x00, 0x00, 0x18}, 0, 4);
        out.write("ftypisom".getBytes(StandardCharsets.US_ASCII), 0, 8);
        out.write(new byte[] {0x00, 0x00, 0x00, 0x00}, 0, 4);
        return out.toByteArray();
    }

    private MediaApplicationService.MediaUploadReceipt upload(byte[] payload, String fileName, String mime) {
        return service.upload(tenant, new MediaApplicationService.MediaUploadCommand(owner, fileName, mime,
                payload, "trace-cp04"));
    }

    private MediaApplicationService.MediaUploadReceipt completeViaThreeStep(byte[] payload) {
        MediaApplicationService.UploadPreparation prepared = service.prepareUpload(tenant,
                new MediaApplicationService.MediaUploadPreparation(owner, "photo.jpg", "image/jpeg",
                        payload.length, MediaApplicationService.sha256Hex(payload), false), null);
        service.storeProxiedUpload(tenant, prepared.mediaId(), payload);
        return service.completeUpload(tenant, prepared.mediaId());
    }

    @Test
    @DisplayName("机审 PASS（单步直传）：媒体自动过审 APPROVED，队列留 CLOSED/PASS 痕不占人工")
    void machinePassAutoApprovesOnUpload() {
        machineScan.willReturn(MediaMachineScanPort.ScanResult.pass("img-ok"));

        MediaApplicationService.MediaUploadReceipt receipt =
                upload(jpeg(32), "photo.jpg", "image/jpeg");

        assertThat(receipt.moderationState()).as("机审通过即 APPROVED，不等人工").isEqualTo(MediaObject.APPROVED);
        assertThat(receipt.requiresReview()).isFalse();
        assertThat(receipt.distributable()).isTrue();
        assertThat(repository.rows.get(receipt.mediaId()).moderationState()).isEqualTo(MediaObject.APPROVED);
        assertThat(queue.rows.values()).as("队列恰好一行，且是 CLOSED 的机审通过痕").hasSize(1);
        ModerationItem item = queue.rows.values().iterator().next();
        assertThat(item.machineDecision()).isEqualTo(ModerationItem.Machine.PASS);
        assertThat(item.decision()).isEqualTo(ModerationItem.Human.APPROVE);
        assertThat(item.reviewerId()).isEqualTo(ModerationItem.SYSTEM_REVIEWER);
        assertThat(item.closed()).isTrue();
        assertThat(machineScan.scanned).as("机审确实发生，图片字节原样进扫描").hasSize(1);
        assertThat(metrics.outcomes).containsExactly("pass");
    }

    @Test
    @DisplayName("机审 PASS（三步直传）：completeUpload 复核后同样自动过审，扫的是入库字节")
    void machinePassAutoApprovesOnCompleteUpload() {
        byte[] payload = jpeg(32);
        machineScan.willReturn(MediaMachineScanPort.ScanResult.pass("img-ok"));

        MediaApplicationService.MediaUploadReceipt receipt = completeViaThreeStep(payload);

        assertThat(receipt.moderationState()).isEqualTo(MediaObject.APPROVED);
        assertThat(receipt.distributable()).isTrue();
        assertThat(machineScan.scanned).hasSize(1);
        assertThat(machineScan.scanned.get(0)).as("扫描对象 = 入库字节（EXIF 剥离后的实际载荷）")
                .isEqualTo(payload);
        assertThat(metrics.outcomes).containsExactly("pass");
    }

    @Test
    @DisplayName("机审 RISKY：媒体停 PENDING 进人工队列，取链/挂载全部拒绝（机器不替人做决定）")
    void machineRiskyHoldsForHumanReview() {
        machineScan.willReturn(MediaMachineScanPort.ScanResult.risky("wx-img-87014"));

        MediaApplicationService.MediaUploadReceipt receipt =
                upload(jpeg(32), "photo.jpg", "image/jpeg");

        assertThat(receipt.moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(receipt.requiresReview()).isTrue();
        assertThat(receipt.distributable()).as("未过审不可分发").isFalse();
        assertThat(repository.rows.get(receipt.mediaId()).moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(queue.rows.values()).hasSize(1);
        ModerationItem item = queue.rows.values().iterator().next();
        assertThat(item.open()).isTrue();
        assertThat(item.machineDecision()).isEqualTo(ModerationItem.Machine.REVIEW);
        assertThat(metrics.outcomes).containsExactly("risky");

        // fail-closed 复核：未过审媒体取链与挂载都被拒
        assertThatThrownBy(() -> service.issueDownloadUrl(receipt.mediaId(), viewerOf(owner)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);
        assertThatThrownBy(() -> service.assertAttachable(tenant, receipt.mediaId()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_REVIEW_REQUIRED);
    }

    @Test
    @DisplayName("机审 ERROR（微信侧报错）：显式降级进人工队列，绝不静默放行")
    void machineErrorHoldsForHumanReview() {
        machineScan.willReturn(MediaMachineScanPort.ScanResult.error("wx-errcode-40006"));

        MediaApplicationService.MediaUploadReceipt receipt =
                upload(jpeg(32), "photo.jpg", "image/jpeg");

        assertThat(receipt.moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(receipt.requiresReview()).isTrue();
        assertThat(queue.rows.values().iterator().next().machineDecision())
                .isEqualTo(ModerationItem.Machine.REVIEW);
        assertThat(metrics.outcomes).containsExactly("error");
    }

    @Test
    @DisplayName("扫描通道抛异常：受理主链路不炸，按 ERROR 兜底进人工队列")
    void scanFailureFallsBackToErrorReviewQueue() {
        machineScan.willThrow(new IllegalStateException("微信网关 502"));

        MediaApplicationService.MediaUploadReceipt receipt =
                upload(jpeg(32), "photo.jpg", "image/jpeg");

        assertThat(receipt.moderationState()).as("机审故障不阻断受理").isEqualTo(MediaObject.PENDING);
        assertThat(receipt.requiresReview()).isTrue();
        assertThat(machineScan.scanned).hasSize(1);
        assertThat(metrics.outcomes).containsExactly("error");
    }

    @Test
    @DisplayName("超限大图（>1M）：不发同步请求，显式降级进人工队列")
    void oversizeImageDegradesToHumanQueueWithoutScan() {
        byte[] payload = jpeg(1024L * 1024L + 64);

        MediaApplicationService.MediaUploadReceipt receipt =
                upload(payload, "photo.jpg", "image/jpeg");

        assertThat(machineScan.scanned).as("超过 imgSecCheck 1M 边界的图片不发同步请求").isEmpty();
        assertThat(receipt.moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(receipt.requiresReview()).isTrue();
        assertThat(queue.rows.values().iterator().next().machineDecision())
                .isEqualTo(ModerationItem.Machine.REVIEW);
        assertThat(metrics.outcomes).containsExactly("oversize");
    }

    @Test
    @DisplayName("视频：同步通道不支持（mediaCheckAsync 本期禁入），显式降级进人工队列")
    void videoDegradesToHumanQueueWithoutScan() {
        MediaApplicationService.MediaUploadReceipt receipt =
                upload(minimalMp4(), "clip.mp4", "video/mp4");

        assertThat(machineScan.scanned).isEmpty();
        assertThat(receipt.moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(receipt.requiresReview()).isTrue();
        assertThat(queue.rows.values().iterator().next().machineDecision())
                .isEqualTo(ModerationItem.Machine.REVIEW);
        assertThat(metrics.outcomes).containsExactly("unsupported");
    }

    @Test
    @DisplayName("开关关闭（media.machineReviewEnabled=0）：不调机审，送审媒体照旧全部进人工队列")
    void switchOffSkipsScanAndKeepsHumanQueue() {
        service.setMediaMachineReviewEnabled(() -> false);

        MediaApplicationService.MediaUploadReceipt receipt =
                upload(jpeg(32), "photo.jpg", "image/jpeg");

        assertThat(machineScan.scanned).as("开关关闭不发任何机审请求").isEmpty();
        assertThat(receipt.moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(receipt.requiresReview()).isTrue();
        assertThat(queue.rows.values().iterator().next().machineDecision())
                .isEqualTo(ModerationItem.Machine.REVIEW);
        assertThat(metrics.outcomes).containsExactly("disabled");
    }

    @Test
    @DisplayName("端口缺席或 available()=false（微信未配置）：显式降级进人工队列（现行为回归）")
    void absentOrUnavailablePortDegradesToHumanQueue() {
        // 端口缺席（装配切片没有机审 Bean）
        service.setMediaMachineScanPort(null);
        MediaApplicationService.MediaUploadReceipt receipt =
                upload(jpeg(32), "photo.jpg", "image/jpeg");
        assertThat(receipt.moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(receipt.requiresReview()).isTrue();
        assertThat(metrics.outcomes).containsExactly("unavailable");

        // 端口在但凭据未配置（字节换一份：相同内容会命中内容寻址幂等复用，短路返回、不再走机审裁决）
        service.setMediaMachineScanPort(new UnavailableMediaScan());
        MediaApplicationService.MediaUploadReceipt second =
                upload(jpeg(33), "photo2.jpg", "image/jpeg");
        assertThat(second.moderationState()).isEqualTo(MediaObject.PENDING);
        assertThat(second.requiresReview()).isTrue();
        assertThat(metrics.outcomes).containsExactly("unavailable", "unavailable");
    }

    @Test
    @DisplayName("开关未注入默认为开：端口在场且 PASS 时照常自动过审")
    void defaultSwitchIsOn() {
        service = new MediaApplicationService(repository, storage, new AlwaysCleanScanner(), queue, jobs,
                new V2PlatformTestFakes.FakeAccessGateway(), MediaPolicy.defaults(), clock, idempotency);
        service.setMetrics(metrics);
        service.setMediaMachineScanPort(machineScan);
        machineScan.willReturn(MediaMachineScanPort.ScanResult.pass("img-ok"));

        MediaApplicationService.MediaUploadReceipt receipt =
                upload(jpeg(32), "photo.jpg", "image/jpeg");

        assertThat(machineScan.scanned).hasSize(1);
        assertThat(receipt.moderationState()).isEqualTo(MediaObject.APPROVED);
        assertThat(metrics.outcomes).containsExactly("pass");
    }

    private com.feige.v2.contracts.access.ViewerAccess viewerOf(PublicId actorId) {
        return new com.feige.v2.contracts.access.ViewerAccess(actorId, ActorRole.STUDENT,
                V2PlatformTestFakes.SCHOOL_A, com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                V2PlatformTestFakes.SCHOOL_A, 1L, java.util.Set.of());
    }

    // ------------------------------------------------------------------ 桩与假件

    /** 进程内机审桩：装配即 available，结论可编程；也可编程为扫描通道抛异常。 */
    private static final class ProgrammableMediaScan implements MediaMachineScanPort {

        final List<byte[]> scanned = new CopyOnWriteArrayList<>();
        private final AtomicReference<ScanResult> verdict = new AtomicReference<>();
        private volatile RuntimeException failure;

        void willReturn(ScanResult result) {
            this.failure = null;
            this.verdict.set(result);
        }

        void willThrow(RuntimeException boom) {
            this.failure = boom;
        }

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public ScanResult scanImage(PublicId mediaId, byte[] image) {
            scanned.add(image.clone());
            if (failure != null) {
                throw failure;
            }
            return verdict.get();
        }
    }

    /** 凭据未配置的端口：available()=false，任何调用都是 ERROR。 */
    private static final class UnavailableMediaScan implements MediaMachineScanPort {

        @Override
        public boolean available() {
            return false;
        }

        @Override
        public ScanResult scanImage(PublicId mediaId, byte[] image) {
            return ScanResult.error("wechat-not-configured");
        }
    }

    /** 病毒扫描恒 CLEAN：机审管线只关心机审分流，不叠加病毒隔离分支。 */
    private static final class AlwaysCleanScanner implements com.feige.v2.platform.port.VirusScanGateway {

        @Override
        public Verdict scan(PublicId mediaId, byte[] payload) {
            return Verdict.CLEAN;
        }
    }

    /** 只记媒体机审 outcome 的指标桩（其余事件与本卡无关）。 */
    private static final class RecordingMetrics implements com.feige.v2.kernel.observability.V2Metrics {

        final List<String> outcomes = new ArrayList<>();

        @Override public void mediaMachineReview(String outcome) {
            outcomes.add(outcome);
        }

        @Override public void contentRead(String surface) { }
        @Override public void contentVisibilityDenied() { }
        @Override public void cursorDecodeFailure() { }
        @Override public void ledgerImbalance() { }
        @Override public void paymentCallbackReceived(String channel) { }
        @Override public void paymentCallbackSignatureFailure(String channel) { }
        @Override public void tenantMismatch() { }
        @Override public void wsDelivery(String kind, java.time.Duration latency) { }
        @Override public void wsOnlineSessions(int count) { }
        @Override public void secondhandListingPublish(String outcome) { }
        @Override public void secondhandQuotaGuardDelist(long count) { }
        @Override public void secondhandQuotaGuardFailure() { }
        @Override public void secondhandQuotaGuardTruncated() { }
        @Override public void secondhandProfileAccessed() { }
        @Override public void contentPublish(String result, boolean anonymous) { }
        @Override public void errandOrderCreate(String result) { }
        @Override public void errandSourceOrder(String sourceKind) { }
        @Override public void errandSourceDuplicateBlocked() { }
        @Override public void errandSourceCounterpartyRejected() { }
        @Override public void authLogin(String method, String result) { }
        @Override public void riderApproval(String result) { }
        @Override public void paymentCallbackResult(String channel, String result) { }
        @Override public void contentReview(String result) { }
        @Override public void commentCreate(String result, boolean anonymous) { }
        @Override public void reaction(String kind, String result) { }
        @Override public void reactionDisplayAdjustment(String targetType, String outcome) { }
        @Override public void commentPin(String source, String action, String outcome) { }
        @Override public void refundRequest(String result) { }
        @Override public void notificationSend(String type, String result) { }
        @Override public void followAction(String action, String result) { }
        @Override public void search(String scope) { }
        @Override public void ledgerEntry(String sourceType, String direction) { }
        @Override public void ledgerBalanceNegative(String kind) { }
        @Override public void reconciliationDifference(String kind) { }
        @Override public void idempotentReplay(String scope) { }
        @Override public void quotaExceeded(String kind) { }
        @Override public void durableJobDuration(String jobType, java.time.Duration duration) { }
        @Override public void durableJobRevived(String jobType) { }
        @Override public void outboxAttempt(String queueName, int attempts) { }
        @Override public void accessPolicyCache(String outcome) { }
        @Override public void externalCall(String provider, String outcome, java.time.Duration duration) { }
        @Override public void externalCallCircuitOpen(String provider, boolean open) { }
        @Override public void aiUsageCharged(String outcome) { }
        @Override public void wsDeliveryDropped(String reason) { }
        @Override public void wsRelayCrossInstance(String outcome) { }
    }

    private static final class FakeMediaRepository implements MediaObjectRepository {

        final Map<PublicId, MediaObject> rows = new LinkedHashMap<>();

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
            rows.put(object.id(), current.rekeyedAfterCleanup(newObjectKey, newByteSize, newSha256));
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
            return List.of();
        }

        @Override
        public boolean hasLiveReferences(PublicId mediaId, PublicId excludedContentId) {
            return false;
        }

        @Override
        public List<MediaObject> findReclaimable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public int purge(PublicId id, Instant notBefore) {
            return rows.remove(id) == null ? 0 : 1;
        }

        @Override
        public List<MediaObject> findOrphaned(Instant olderThan, int limit) {
            return List.of();
        }
    }

    private static final class FakeBlobStorage implements BlobStorageGateway {

        final Map<String, byte[]> blobs = new LinkedHashMap<>();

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
            return new SignedUrl("https://cdn/signed/" + objectKey + "?e=" + expiresAt.getEpochSecond()
                    + "&acl=" + aclVersion, expiresAt, aclVersion, "sig-" + aclVersion);
        }

        @Override
        public Optional<MediaMetadata> stat(String objectKey) {
            byte[] payload = blobs.get(objectKey);
            return payload == null ? Optional.empty()
                    : Optional.of(new MediaMetadata(payload.length, "application/octet-stream", "etag"));
        }

        @Override
        public SignedUrl signPut(String objectKey, Instant expiresAt) {
            return new SignedUrl("https://cdn/upload/" + objectKey + "?e=" + expiresAt.getEpochSecond(),
                    expiresAt, "", "sig-put");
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
}
