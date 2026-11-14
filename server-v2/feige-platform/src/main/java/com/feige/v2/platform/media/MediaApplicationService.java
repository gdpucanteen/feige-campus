package com.feige.v2.platform.media;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.jobs.DurableJob;
import com.feige.v2.platform.port.BlobStorageGateway;
import com.feige.v2.platform.port.ContentAccessGateway;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.MediaIdempotencyLog;
import com.feige.v2.platform.port.MediaMachineScanPort;
import com.feige.v2.platform.port.MediaObjectRepository;
import com.feige.v2.platform.port.ModerationQueueRepository;
import com.feige.v2.platform.port.VirusScanGateway;
import com.feige.v2.platform.moderation.ModerationItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 媒体应用服务：受理、校验、配额、扫描、审核联动、签名 URL、回收。
 *
 * <p>安全基线（主执行文档 附录B Task 10）：
 * <ol>
 *   <li><b>不信任客户端</b>：扩展名与 {@code Content-Type} 只参与交叉验证，类型判定来自
 *       {@link MediaTypeSniffer} 读到的字节前缀；不一致即 {@code MEDIA_REJECTED}；</li>
 *   <li><b>配额</b>按"租户 + 用户"两级判定，超出为 {@code MEDIA_QUOTA_EXCEEDED}；</li>
 *   <li><b>扫描未完成即隔离</b>：扫描器给出 PENDING 或不可用都不等于干净；</li>
 *   <li><b>签名 URL</b> 带过期时间与 ACL 版本，媒体状态一变旧签名立即失效；</li>
 *   <li><b>删除是可回收的</b>：先逻辑删除并写 {@code retention_until}，到期才物理删除；
 *       回收期内同一内容 key 不允许被复用。</li>
 *   <li><b>图片过宽高体检</b>：体积上限管不住像素炸弹（几十字节的 PNG 也能声明 65535×65535），
 *       受理时按格式解析头部宽高，超 {@link MediaPolicy#maxImagePixels()} 即拒绝；</li>
 *   <li><b>同源代理上传先限后读</b>：请求体按单对象硬上限封顶后再进堆，
 *       超限请求在读第一个超限字节时就地拒绝，不全量缓冲。</li>
 *   <li><b>图片机审（CP-04）</b>：送审图片在过审前过微信 imgSecCheck 同步机审（≤1M），
 *       PASS 自动过审（队列留 CLOSED 痕）；RISKY/ERROR/超限/视频/开关关闭/通道未配置
 *       一律显式降级进人工审核队列，绝不静默放行。</li>
 * </ol>
 *
 * <p>内容可见性只通过 {@link ContentAccessGateway} 读取结论，本类不出现任何认证状态判断。
 */
public final class MediaApplicationService {

    private static final Logger log = LoggerFactory.getLogger(MediaApplicationService.class);

    public static final String TARGET_TYPE_MEDIA = "MEDIA";
    public static final String JOB_TRANSCODE = "media.transcode";
    public static final String JOB_SCAN_RETRY = "media.virusScanRetry";

    /**
     * 微信 imgSecCheck 同步机审的单图上限（1M，微信侧硬约束，台账 CP-04）：
     * 超限图片不发同步请求，显式降级进人工审核队列（见 {@link #scanImageQuietly}）。
     */
    static final long MACHINE_SYNC_SCAN_MAX_IMAGE_BYTES = 1024L * 1024L;

    private final MediaObjectRepository media;
    private final BlobStorageGateway storage;
    private final VirusScanGateway virusScanner;
    private final ModerationQueueRepository moderationQueue;
    private final DurableJobRepository jobs;
    private final ContentAccessGateway access;
    private final MediaPolicy policy;
    private final TimeProvider time;
    private final MediaIdempotencyLog idempotency;
    private com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();
    /** 图片机审端口（CP-04）：缺席 = 未接入，送审媒体全部进人工队列（显式降级，不阻断装配）。 */
    private MediaMachineScanPort machineScan;
    /**
     * 媒体图片机审开关供给器（forum_setting {@code media.machineReviewEnabled}，热读）：
     * 0 = 管理员显式关闭微信机审，送审媒体照旧全部进人工队列。未注入 = 默认开（与文本链
     * content.machineReviewEnabled 出厂语义一致）。
     */
    private java.util.function.BooleanSupplier mediaMachineReviewEnabled = () -> true;

    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = java.util.Objects.requireNonNull(metrics, "metrics");
    }

    /** 注入图片机审端口（CP-04）；不注入 = 机审未接入，全部送审媒体进人工队列。 */
    public void setMediaMachineScanPort(MediaMachineScanPort machineScan) {
        this.machineScan = machineScan;
    }

    /** 注入机审开关供给器（装配层从设置中心热读）；null 拒绝——开关语义不允许被静默吞掉。 */
    public void setMediaMachineReviewEnabled(java.util.function.BooleanSupplier enabled) {
        this.mediaMachineReviewEnabled = java.util.Objects.requireNonNull(enabled, "enabled");
    }

    public MediaApplicationService(MediaObjectRepository media,
                                  BlobStorageGateway storage,
                                  VirusScanGateway virusScanner,
                                  ModerationQueueRepository moderationQueue,
                                  DurableJobRepository jobs,
                                  ContentAccessGateway access,
                                  MediaPolicy policy,
                                  TimeProvider time,
                                  MediaIdempotencyLog idempotency) {
        this.media = Objects.requireNonNull(media, "media");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.virusScanner = Objects.requireNonNull(virusScanner, "virusScanner");
        this.moderationQueue = Objects.requireNonNull(moderationQueue, "moderationQueue");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.access = Objects.requireNonNull(access, "access");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
    }

    /** 上传受理。 */
    public MediaUploadReceipt upload(ActiveTenant tenant, MediaUploadCommand command) {
        Objects.requireNonNull(tenant, "tenant");
        require(command != null, ErrorCode.VALIDATION_FAILED, "上传命令缺失");
        byte[] payload = command.payload();
        require(payload.length > 0, ErrorCode.VALIDATION_FAILED, "上传内容为空");
        require(command.ownerId() != null, ErrorCode.VALIDATION_FAILED, "上传者缺失");
        if (tenant.actorId() == null || !tenant.actorId().equals(command.ownerId())) {
            throw ErrorCode.ACCESS_DENIED.of("上传者必须是当前登录操作者");
        }
        require(command.declaredFileName() != null && !command.declaredFileName().isBlank()
                        && command.declaredFileName().length() <= 255,
                ErrorCode.VALIDATION_FAILED, "文件名缺失或超长");
        // 写路径一律使用服务端签发的租户上下文，客户端声明的 schoolId 不参与
        long tenantId = tenant.tenantId();

        if (payload.length > policy.maxObjectBytes()) {
            throw ErrorCode.MEDIA_REJECTED.of("超出单对象硬上限 " + policy.maxObjectBytes()
                    + " 字节，实际 " + payload.length);
        }
        MediaType sniffed = MediaTypeSniffer.sniff(prefixOf(payload))
                .orElseThrow(() -> ErrorCode.MEDIA_REJECTED.of(
                        "无法识别的文件头: " + MediaTypeSniffer.describeKnownDanger(prefixOf(payload))));
        if (!policy.typeAllowed(sniffed)) {
            throw ErrorCode.MEDIA_REJECTED.of("类型不在白名单内: " + sniffed.mime());
        }
        crossCheckAgainstDeclaration(command, sniffed, payload);
        if (payload.length > policy.effectiveLimitFor(sniffed)) {
            throw ErrorCode.MEDIA_REJECTED.of(sniffed.mime() + " 大小上限 "
                    + policy.effectiveLimitFor(sniffed) + " 字节，实际 " + payload.length);
        }
        // 像素炸弹防线：体积小不等于安全——几十字节也能声明 65535×65535（CT-D3）
        MediaImageInspector.requireWithinLimits(sniffed, payload,
                policy.maxImagePixels(), policy.maxImageDimension());

        String sha256 = sha256Hex(payload);
        String objectKey = objectKeyOf(tenantId, sha256, sniffed);
        Optional<MediaObject> existing = media.findByObjectKey(objectKey);
        if (existing.isPresent()) {
            MediaObject hit = existing.get();
            if (hit.tenantId() != tenantId) {
                // 内容寻址跨租户命中：既不能把他人 key 暴露出去，也不能计入本校配额
                throw ErrorCode.MEDIA_REJECTED.of("相同内容已在平台其它租户登记，本次上传不予复用");
            }
            if (!hit.ownerId().equals(command.ownerId())) {
                // 不把同校其他用户的媒体 ID 当作幂等结果泄露给当前用户。
                throw ErrorCode.CONFLICT.of("相同内容已由其他用户登记，不能复用其媒体记录");
            }
            if (hit.deleted()) {
                if (!hit.reclaimableAt(time.now())) {
                    throw ErrorCode.CONFLICT.of("对象处于回收期内（至 " + hit.retentionUntil()
                            + "），同一内容暂不可复用");
                }
                storage.delete(hit.objectKey());
                media.purge(hit.id(), time.now());
            } else {
                return MediaUploadReceipt.reused(hit);
            }
        }
        enforceQuota(tenantId, command.ownerId(), payload.length);

        PublicId mediaId = PublicId.random();
        Instant now = time.now();
        MediaObject object = MediaObject.fresh(mediaId, tenantId, command.ownerId(), objectKey, sniffed,
                payload.length, sha256, now);
        VirusScanGateway.Verdict verdict = scanQuietly(mediaId, payload);

        if (verdict == VirusScanGateway.Verdict.INFECTED) {
            // 命中特征：留证但隔离，永不签发可读 URL
            storage.put(objectKey, payload);
            media.insert(object.rejected());
            throw ErrorCode.MEDIA_REJECTED.of("病毒扫描不通过，对象已隔离: " + objectKey);
        }
        if (verdict != VirusScanGateway.Verdict.CLEAN) {
            // PENDING 或扫描器不可用：隔离 + 复检任务，绝不按干净放行
            MediaObject quarantined = object.quarantinedForScan();
            storage.put(objectKey, payload);
            media.insert(quarantined);
            schedule(JOB_SCAN_RETRY, mediaId.value(), Duration.ofMinutes(2));
            return MediaUploadReceipt.pendingScan(quarantined);
        }

        storage.put(objectKey, payload);
        if (!media.insert(object)) {
            return media.findByObjectKey(objectKey)
                    .map(MediaUploadReceipt::reused)
                    .orElseThrow(() -> ErrorCode.CONFLICT.of("对象登记失败，请重试: " + objectKey));
        }
        MediaObject effective = object;
        boolean requiresReview = policy.needsModeration(sniffed);
        if (requiresReview) {
            // 机审 + 送审裁决（CP-04）：PASS 自动过审，其余（RISKY/ERROR/超限/未配置）进人工
            MachineModerationOutcome outcome = resolveModerationWithMachineScan(object, sniffed, payload, now);
            effective = outcome.object();
            requiresReview = outcome.requiresHuman();
        } else {
            // 无需送审的类型（如音频）病毒扫描通过即视为已通过，否则会永久卡在 PENDING 无法分发。
            MediaObject approved = object.approved(now);
            if (!media.update(approved, object.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体登记冲突，请重试: " + objectKey);
            }
            effective = approved;
        }
        if (sniffed.needsTranscode()) {
            schedule(JOB_TRANSCODE, mediaId.value(), Duration.ZERO);
        }
        return MediaUploadReceipt.accepted(effective, requiresReview);
    }

    /**
     * 受理直传：先登记隔离的媒体行，再签发只允许写入该对象 key 的 PUT 凭据。
     *
     * <p>命令幂等（2026-10-18，H5 报告第 19 条登记缺口的修复）：{@code idempotencyKey} 非空时按
     * identity.register 同款 find/record 口径消费客户端键——同键同体重放返回首次回执，
     * 同键不同体 409 {@code IDEMPOTENT_KEY_REUSED}。此前键被整体丢弃，客户端
     * client.ts「重试不会二次提交」的承诺在 media 创建上不成立（重复行靠回收 worker 兜底）。
     * 作用域 = 租户 + 操作者 + 动作 + 键值，跨租户/跨用户重放不可能互相命中。
     * 内容寻址（objectKey 唯一索引）继续作为并发/崩溃兜底：落键失败时重试走复用分支而非二行。
     */
    public UploadPreparation prepareUpload(ActiveTenant tenant, MediaUploadPreparation command,
                                           com.feige.v2.contracts.idempotency.IdempotencyKey idempotencyKey) {
        Objects.requireNonNull(tenant, "tenant");
        require(command != null, ErrorCode.VALIDATION_FAILED, "上传登记命令缺失");
        require(command.ownerId() != null, ErrorCode.VALIDATION_FAILED, "上传者缺失");
        if (tenant.actorId() == null || !tenant.actorId().equals(command.ownerId())) {
            throw ErrorCode.ACCESS_DENIED.of("上传者必须是当前登录操作者");
        }
        require(command.fileName() != null && !command.fileName().isBlank() && command.fileName().length() <= 255,
                ErrorCode.VALIDATION_FAILED, "文件名缺失或超长");
        String checksum = command.checksumSha256();
        if (checksum == null || !checksum.matches("[0-9a-f]{64}")) {
            throw ErrorCode.VALIDATION_FAILED.of("checksumSha256 必须是 64 位小写十六进制");
        }
        MediaType declared = MediaType.byMime(command.mimeType());
        if (declared == null || !policy.typeAllowed(declared)) {
            throw ErrorCode.MEDIA_REJECTED.of("MIME 不在媒体白名单内: " + command.mimeType());
        }
        require(command.sizeBytes() > 0 && command.sizeBytes() <= policy.effectiveLimitFor(declared),
                ErrorCode.MEDIA_REJECTED, "媒体大小超过类型上限");
        long tenantId = tenant.tenantId();
        String scoped = idempotencyKey == null ? null
                : idempotencyKey.scopedTo(tenantId + ":" + command.ownerId().value(), "media.create");
        if (scoped != null) {
            MediaIdempotencyLog.RecordedResult recorded = idempotency.find(scoped).orElse(null);
            if (recorded != null) {
                return replayedPreparation(tenantId, command, recorded);
            }
        }
        String objectKey = objectKeyOf(tenantId, checksum, declared);
        Optional<MediaObject> existing = media.findByObjectKey(objectKey);
        UploadPreparation result;
        if (existing.isPresent()) {
            MediaObject hit = existing.get();
            if (hit.tenantId() != tenantId) {
                throw ErrorCode.MEDIA_REJECTED.of("相同内容已登记在其他租户");
            }
            if (!hit.ownerId().equals(command.ownerId())) {
                throw ErrorCode.CONFLICT.of("相同内容已由其他用户登记");
            }
            if (hit.deleted()) {
                throw ErrorCode.CONFLICT.of("媒体处于回收期，暂不能复用");
            }
            // 隐私硬闸（安全批次）：stripExif 是"这份内容按什么用途登记"的既成事实。
            // 同一份字节先按聊天/证据等保留元数据的用途登记过，再以公开图用途申请复用时，
            // 直接复用会绕过 EXIF 剥离（公开内容带 GPS/机型）。这里显式拒绝而不是静默复用：
            // 客户端可换图或先删除原登记；不把原不可见用途的媒体变成公开图。
            if (command.stripExif() && !hit.stripExif()) {
                throw ErrorCode.CONFLICT.of(
                        "相同内容已按保留元数据的用途登记过，不能复用为公开图片（应先按公开用途重新上传）");
            }
            result = preparationForExisting(hit);
        } else {
            enforceQuota(tenantId, command.ownerId(), command.sizeBytes());
            PublicId mediaId = PublicId.random();
            MediaObject pending = MediaObject.pendingUpload(mediaId, tenantId, command.ownerId(), objectKey, declared,
                    command.sizeBytes(), checksum, command.stripExif(), time.now());
            UploadPreparation prepared = issueUploadPreparation(pending);
            if (!media.insert(pending)) {
                result = media.findByObjectKey(objectKey).map(this::preparationForExisting)
                        .orElseThrow(() -> ErrorCode.CONFLICT.of("媒体登记冲突，请重试"));
            } else {
                result = prepared;
            }
        }
        if (scoped != null) {
            idempotency.record(scoped, uploadFingerprint(command), result.mediaId().value(), time.now());
        }
        return result;
    }

    /** 重放：指纹一致返回首次受理结果；不一致说明同键被用于不同请求体，按契约 409。 */
    private UploadPreparation replayedPreparation(long tenantId, MediaUploadPreparation command,
                                                  MediaIdempotencyLog.RecordedResult recorded) {
        if (!recorded.requestFingerprint().equals(uploadFingerprint(command))) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键已被不同的媒体登记请求体使用");
        }
        PublicId mediaId = PublicId.parse(recorded.resultRef());
        MediaObject hit = media.findById(mediaId)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("幂等记录指向的媒体不存在: " + recorded.resultRef()));
        if (hit.tenantId() != tenantId) {
            throw ErrorCode.CONFLICT.of("幂等记录指向其他租户的媒体");
        }
        return preparationForExisting(hit);
    }

    /** 请求体规范化摘要：参与幂等判定的全部字段进指纹，防止同键套用不同体。 */
    private static String uploadFingerprint(MediaUploadPreparation command) {
        return "owner=" + command.ownerId().value()
                + ";fileName=" + command.fileName()
                + ";mime=" + command.mimeType()
                + ";size=" + command.sizeBytes()
                + ";checksum=" + command.checksumSha256()
                + ";stripExif=" + command.stripExif();
    }

    /**
     * 同源代理上传：把客户端字节经应用进程写入已登记 PENDING_UPLOAD 对象的存储 key。
     *
     * <p>为浏览器端（H5）准备的独立通道。浏览器直传对象存储签名地址会被页面 CSP
     * （{@code connect-src 'self'}）拦下，且还要额外给存储桶配 CORS；由服务端代写则完全
     * 走同源 {@code /api/v2}，不触碰任何跨域面。写入完成后由调用方继续走
     * {@link #completeUpload} 复核（三步契约不变，仅"上传"这一步换了执行者）。
     *
     * <p>幂等：对象已上传或已处理时直接返回，不重复写入；重试命中内容寻址同 key 时也视为已写入。
     */
    public void storeProxiedUpload(ActiveTenant tenant, PublicId mediaId, byte[] payload) {
        Objects.requireNonNull(tenant, "tenant");
        require(payload != null && payload.length > 0, ErrorCode.VALIDATION_FAILED, "上传内容为空");
        MediaObject object = require(mediaId);
        tenant.requireSameTenant(object.tenantId());
        if (tenant.actorId() == null || !tenant.actorId().equals(object.ownerId())) {
            throw ErrorCode.ACCESS_DENIED.of("只有媒体所有者可以上传");
        }
        if (!MediaObject.PENDING_UPLOAD.equals(object.moderationState())) {
            // 已上传/已在扫描/已复核：重复调用无副作用，交由 complete 幂等处理
            return;
        }
        if (payload.length != object.byteSize()) {
            throw ErrorCode.MEDIA_REJECTED.of("上传字节数与登记值不一致：登记 " + object.byteSize()
                    + "，实际 " + payload.length);
        }
        try {
            storage.put(object.objectKey(), payload);
        } catch (BlobStorageGateway.StorageConflictException alreadyStored) {
            // 内容寻址不允许覆盖：重试时对象已在，视为已写入，交由 complete 复核
        }
    }

    /**
     * 同源代理上传（流式入口）：按单对象硬上限封顶后读取，再走 {@link #storeProxiedUpload}。
     *
     * <p>为什么必须流式：{@code @RequestBody byte[]} 由 Spring 在进入业务代码前把整个请求体
     * 读进堆——客户端声称 10GB 就能把应用进程 OOM，服务层的大小校验根本轮不到执行。
     * 这里多读一个字节只为判定超限，任何超大请求都在第一个超限字节处就地拒绝（CT-D2）。
     */
    public void storeProxiedUpload(ActiveTenant tenant, PublicId mediaId, InputStream payload) {
        Objects.requireNonNull(payload, "payload");
        storeProxiedUpload(tenant, mediaId, readCapped(payload, policy.maxObjectBytes()));
    }

    /** 同源代理上传的请求体上限 = 单对象硬上限：没有类型能超过它，先于此拒绝不误伤合法上传。 */
    public long maxUploadBytes() {
        return policy.maxObjectBytes();
    }

    /**
     * 封顶读取：{@code limit + 1} 字节内读完；超过limit即抛，任何字节都不完整进堆。
     * public 供其它代理写入端点（如认证证据）复用同一防线。
     *
     * @throws ErrorCode VALIDATION_FAILED（400，代理端点契约均已声明）——与超限语义匹配
     */
    public static byte[] readCapped(InputStream body, long limit) {
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(
                    (int) Math.min(limit + 1, 1 << 20));
            byte[] chunk = new byte[64 * 1024];
            int read;
            while ((read = body.read(chunk)) != -1) {
                out.write(chunk, 0, read);
                if (out.size() > limit) {
                    throw ErrorCode.VALIDATION_FAILED.of("上传内容超过上限 " + limit + " 字节");
                }
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("读取上传内容失败: " + ex.getMessage());
        }
    }

    /** 上传完成回调：以对象存储中的真实字节为准，完成哈希、魔数和病毒扫描校验。 */
    public MediaUploadReceipt completeUpload(ActiveTenant tenant, PublicId mediaId) {
        Objects.requireNonNull(tenant, "tenant");
        MediaObject object = require(mediaId);
        tenant.requireSameTenant(object.tenantId());
        if (!tenant.actorId().equals(object.ownerId())) {
            throw ErrorCode.ACCESS_DENIED.of("只有媒体所有者可以完成上传");
        }
        if (!MediaObject.PENDING_UPLOAD.equals(object.moderationState())) {
            return MediaUploadReceipt.reused(object);
        }
        Optional<BlobStorageGateway.MediaMetadata> metadata = storage.stat(object.objectKey());
        if (metadata.isEmpty()) {
            throw ErrorCode.CONFLICT.of("对象尚未上传完成");
        }
        if (metadata.get().byteSize() != object.byteSize()) {
            rejectPendingUpload(object, "对象大小与登记值不一致");
        }
        byte[] payload;
        try {
            payload = storage.readAll(object.objectKey(), object.byteSize());
        } catch (BlobStorageGateway.StorageCapabilityException ex) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("对象存储未提供完成校验能力");
        }
        if (payload.length != object.byteSize() || !object.sha256().equals(sha256Hex(payload))) {
            rejectPendingUpload(object, "对象 SHA-256 与登记值不一致");
        }
        MediaType sniffed = MediaTypeSniffer.sniff(prefixOf(payload)).orElse(null);
        if (sniffed == null) {
            rejectPendingUpload(object, "无法识别对象魔数");
        }
        if (!object.mimeType().equals(sniffed.mime()) || !policy.typeAllowed(sniffed)) {
            rejectPendingUpload(object, "对象 MIME 与登记值不一致");
        }
        // 直传与代理上传都以此为最终闸门：真实字节过宽高体检（CT-D3）
        MediaImageInspector.requireWithinLimits(sniffed, payload,
                policy.maxImagePixels(), policy.maxImageDimension());
        // 配额以“已完成上传的字节”为准：PENDING_UPLOAD 不占额度（见 JooqMediaObjectRepository），
        // 因此必须在完成时按真实字节再判一次；否则并发空登记可绕过 prepare 阶段的额度检查。
        enforceQuota(object.tenantId(), object.ownerId(), object.byteSize());

        // 隐私闸门：公开可见图（发帖/头像）入库前剥离元数据（JPEG EXIF、PNG eXIf/XMP、WebP EXIF/XMP）。
        // 证件类用途（VERIFICATION_PROOF）stripExif=false，保留原件供审核。
        // 清洗会改变字节 → 内容寻址 key/size/sha 全部重算并 CAS 换身份；失败则回退原字节，绝不影响上传。
        MediaObject current = object;
        byte[] activePayload = payload;
        if (current.stripExif() && sniffed.isImage()) {
            var cleanedOpt = ImageMetadataStripper.strip(sniffed, payload);
            if (cleanedOpt.isPresent()) {
                byte[] cleaned = cleanedOpt.get();
                String newSha = sha256Hex(cleaned);
                String newKey = objectKeyOf(tenant.tenantId(), newSha, sniffed);
                boolean written = false;
                try {
                    storage.put(newKey, cleaned);
                    written = true;
                } catch (BlobStorageGateway.StorageConflictException alreadyThere) {
                    // 新 key 已被占用（极少见的同内容并发）：放弃剥离，沿用原始带 EXIF 字节
                    log.warn("EXIF 剥离：清洗后内容 key 已存在，保留原字节 mediaId={} newKey={}",
                            mediaId.value(), newKey);
                }
                if (written) {
                    boolean rekeyed = media.rekeyAfterCleanup(current, newKey, cleaned.length, newSha);
                    if (!rekeyed) {
                        // 并发改动：丢弃刚写入的清洗对象，按原字节让客户端重试
                        storage.delete(newKey);
                        throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体 EXIF 清理时发生并发冲突，请重试");
                    }
                    String oldKey = current.objectKey();
                    current = current.rekeyedAfterCleanup(newKey, cleaned.length, newSha);
                    activePayload = cleaned;
                    try {
                        storage.delete(oldKey);
                    } catch (RuntimeException ex) {
                        log.warn("EXIF 剥离：原对象删除失败（清洗对象已落库），旧 key={} 留待回收", oldKey, ex);
                    }
                }
            }
        }

        VirusScanGateway.Verdict verdict = scanQuietly(current.id(), activePayload);
        if (verdict == VirusScanGateway.Verdict.INFECTED) {
            rejectPendingUpload(current, "病毒扫描未通过");
        }
        if (verdict != VirusScanGateway.Verdict.CLEAN) {
            MediaObject pendingScan = current.uploadedForScan(sniffed);
            if (!media.update(pendingScan, current.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体完成上传时发生并发冲突");
            }
            schedule(JOB_SCAN_RETRY, mediaId.value(), Duration.ofMinutes(2));
            return MediaUploadReceipt.pendingScan(pendingScan);
        }
        MediaObject completed = current.uploadedClean(sniffed);
        if (!media.update(completed, current.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体完成上传时发生并发冲突");
        }
        MediaObject effective = completed;
        boolean requiresReview = policy.needsModeration(sniffed);
        if (requiresReview) {
            // 机审 + 送审裁决（CP-04）：扫的是入库字节（EXIF 剥离后的 activePayload），与存储一致
            MachineModerationOutcome outcome =
                    resolveModerationWithMachineScan(completed, sniffed, activePayload, time.now());
            effective = outcome.object();
            requiresReview = outcome.requiresHuman();
        } else {
            // 无需送审的类型（如音频）扫描通过即置为已通过，否则会永久卡在 PENDING 无法签发读取 URL。
            MediaObject approved = completed.approved(time.now());
            if (!media.update(approved, completed.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体完成上传时发生并发冲突");
            }
            effective = approved;
        }
        if (sniffed.needsTranscode()) {
            schedule(JOB_TRANSCODE, mediaId.value(), Duration.ZERO);
        }
        return MediaUploadReceipt.accepted(effective, requiresReview);
    }

    private UploadPreparation issueUploadPreparation(MediaObject pending) {
        try {
            BlobStorageGateway.SignedUrl signed = storage.signPut(pending.objectKey(),
                    time.now().plus(policy.signedUrlTtl()));
            return new UploadPreparation(pending.id(), pending.mimeType(), pending.byteSize(), pending.sha256(),
                    signed, pending.moderationState(), pending.quarantine());
        } catch (BlobStorageGateway.StorageCapabilityException ex) {
            throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("对象存储未装配上传签名能力");
        }
    }

    private UploadPreparation preparationForExisting(MediaObject object) {
        return MediaObject.PENDING_UPLOAD.equals(object.moderationState())
                ? issueUploadPreparation(object)
                : new UploadPreparation(object.id(), object.mimeType(), object.byteSize(), object.sha256(), null,
                        object.moderationState(), object.quarantine());
    }

    private void rejectPendingUpload(MediaObject object, String detail) {
        MediaObject rejected = object.rejected();
        if (!media.update(rejected, object.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体拒绝时发生并发冲突");
        }
        throw ErrorCode.MEDIA_REJECTED.of(detail);
    }

    /**
     * 声明与魔数交叉验证：任一方向不符即视为伪装。
     * 未声明扩展名（无 {@code .}）是允许的——判定本来就只依赖魔数。
     */
    private void crossCheckAgainstDeclaration(MediaUploadCommand command, MediaType sniffed, byte[] payload) {
        String declaredMime = command.declaredMimeType();
        if (declaredMime != null && !declaredMime.isBlank()) {
            MediaType declared = MediaType.byMime(declaredMime);
            if (declared == null) {
                throw ErrorCode.MEDIA_REJECTED.of("未登记的声明 MIME: " + declaredMime);
            }
            if (declared != sniffed) {
                throw ErrorCode.MEDIA_REJECTED.of("声明 MIME " + declared.mime() + " 与服务端识别 "
                        + sniffed.mime() + " 不一致");
            }
        }
        String extension = extensionOf(command.declaredFileName());
        if (!extension.isEmpty() && !sniffed.acceptsExtension(extension)) {
            // .jpg 实为 exe 的两种结局都在这里拦住：要么魔数根本不在白名单，要么扩展名与真实类型不符
            throw ErrorCode.MEDIA_REJECTED.of("扩展名 ." + extension + " 与实际内容 " + sniffed.mime() + " 不符");
        }
        require(payload.length >= 1, ErrorCode.VALIDATION_FAILED, "上传内容为空");
    }

    private void submitForModeration(MediaObject object, MediaType sniffed, Instant now) {
        if (moderationQueue.findOpenByTarget(TARGET_TYPE_MEDIA, object.id()).isPresent()) {
            return;
        }
        moderationQueue.insert(ModerationItem.queued(object.id(), object.tenantId(), TARGET_TYPE_MEDIA,
                object.id(), moderationPolicyCode(sniffed), ModerationItem.Machine.REVIEW, now));
    }

    private static String moderationPolicyCode(MediaType sniffed) {
        return "media." + sniffed.name().toLowerCase(Locale.ROOT);
    }

    /** 机审 + 送审裁决结果：PASS 时携带已 APPROVED 的媒体行；其余照常停在 PENDING 等人工。 */
    private record MachineModerationOutcome(MediaObject object, boolean requiresHuman) {
    }

    /**
     * 送审裁决（CP-04 图片机审）：需要送审的媒体在过审前先过微信 imgSecCheck 同步机审——
     * <ul>
     *   <li><b>PASS</b> → 机审自动过审：媒体置 APPROVED，审核队列落 CLOSED/PASS 留痕
     *       （审核人记系统主体，与文本链 AUTO_MODEL 同款可追溯口径），不再占人工；</li>
     *   <li><b>RISKY</b>（微信判违规）→ 留人工审核队列，机器不替人做最终决定
     *       （与文本链 applyMachineOutcome 同口径取舍）；</li>
     *   <li><b>ERROR / 超限 / 视频 / 开关关闭 / 通道未配置</b> → 显式降级进人工审核队列，
     *       绝不静默放行、绝不伪装已扫描。</li>
     * </ul>
     *
     * <p>机审按媒体类型触发（与 {@link MediaPolicy#needsModeration} 同口径），不按上传 purpose
     * 细分：凡是会被送审的图片都在受理点过机审——ERRAND_PROOF/CHAT_MEDIA 等用途同样是用户生成
     * 内容，机审覆盖面宁大勿小。
     */
    private MachineModerationOutcome resolveModerationWithMachineScan(MediaObject object, MediaType sniffed,
                                                                     byte[] payload, Instant now) {
        MediaMachineScanPort.ScanResult scan = scanImageQuietly(object, sniffed, payload);
        if (scan != null && scan.verdict() == MediaMachineScanPort.Verdict.PASS) {
            MediaObject approved = object.approved(now);
            if (!media.update(approved, object.version())) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体机审过审登记冲突，请重试: " + object.objectKey());
            }
            if (moderationQueue.findOpenByTarget(TARGET_TYPE_MEDIA, object.id()).isEmpty()) {
                // 自动过审也留一行 CLOSED 队列记录：机审结论可追溯，审计不因"没人看"断链。
                moderationQueue.insert(ModerationItem.autoApproved(object.id(), object.tenantId(), TARGET_TYPE_MEDIA,
                        object.id(), moderationPolicyCode(sniffed), now));
            }
            return new MachineModerationOutcome(approved, false);
        }
        submitForModeration(object, sniffed, now);
        return new MachineModerationOutcome(object, true);
    }

    /**
     * 图片机审单次尝试：返回 null = 本次没有机审事实（开关关/通道缺/能力边界之外），由调用方
     * 显式降级进人工队列；通道异常兜底 ERROR——机审挂了不阻断受理主链路，也绝不静默放行。
     * （applyScanClean 的隔离复检放行路径不在此列：字节不在手，保持纯人工，方向仍是 fail-closed。）
     */
    private MediaMachineScanPort.ScanResult scanImageQuietly(MediaObject object, MediaType sniffed, byte[] payload) {
        if (!mediaMachineReviewEnabled.getAsBoolean()) {
            metrics.mediaMachineReview("disabled");
            return null;
        }
        MediaMachineScanPort port = this.machineScan;
        if (port == null || !port.available()) {
            metrics.mediaMachineReview("unavailable");
            return null;
        }
        if (!sniffed.isImage()) {
            // 视频/PDF：imgSecCheck 只认图片；mediaCheckAsync 需回调契约端点（本期禁入）→ 显式降级人工
            metrics.mediaMachineReview("unsupported");
            return null;
        }
        if (payload.length > MACHINE_SYNC_SCAN_MAX_IMAGE_BYTES) {
            // 大图超出同步通道能力边界：显式降级人工，不静默放行也不伪装已扫描
            metrics.mediaMachineReview("oversize");
            return null;
        }
        try {
            MediaMachineScanPort.ScanResult result = port.scanImage(object.id(), payload);
            metrics.mediaMachineReview(outcomeOf(result));
            if (result.verdict() != MediaMachineScanPort.Verdict.PASS) {
                log.info("媒体机审未自动过审 mediaId={} verdict={} detail={}",
                        object.id().value(), result.verdict(), result.detail());
            }
            return result;
        } catch (RuntimeException failure) {
            metrics.mediaMachineReview("error");
            log.info("媒体机审通道故障，显式降级人工 mediaId={} reason={}",
                    object.id().value(), failure.toString());
            return MediaMachineScanPort.ScanResult.error("scan-failed");
        }
    }

    private static String outcomeOf(MediaMachineScanPort.ScanResult result) {
        return switch (result.verdict()) {
            case PASS -> "pass";
            case RISKY -> "risky";
            case ERROR -> "error";
        };
    }

    private void enforceQuota(long tenantId, PublicId ownerId, long incoming) {
        long ownerUsed = media.usedBytesByOwner(tenantId, ownerId);
        if (ownerUsed + incoming > policy.ownerQuotaBytes()) {
            metrics.quotaExceeded("media_owner");
            throw ErrorCode.MEDIA_QUOTA_EXCEEDED.of("用户媒体配额已满：已用 " + ownerUsed + "，上限 "
                    + policy.ownerQuotaBytes());
        }
        long tenantUsed = media.usedBytesByTenant(tenantId);
        if (tenantUsed + incoming > policy.tenantQuotaBytes()) {
            metrics.quotaExceeded("media_tenant");
            throw ErrorCode.MEDIA_QUOTA_EXCEEDED.of("学校媒体配额已满：已用 " + tenantUsed + "，上限 "
                    + policy.tenantQuotaBytes());
        }
    }

    /** 扫描器故障按"未完成"处理（返回 null），既不放行也不让基础设施抖动变成用户可见失败。 */
    private VirusScanGateway.Verdict scanQuietly(PublicId mediaId, byte[] payload) {
        try {
            return virusScanner.scan(mediaId, payload);
        } catch (VirusScanGateway.ScannerUnavailableException ex) {
            return null;
        }
    }

    /**
     * 签发读取 URL。
     *
     * <p>顺序：对象状态（删除/隔离/未过审）→ 归属或内容策略结论。
     * 内容策略只读取 {@link ContentAccessGateway#decideBatch} 的结论，媒体侧不判断读者身份细节。
     */
    public BlobStorageGateway.SignedUrl issueDownloadUrl(PublicId mediaId, ViewerAccess viewer) {
        Objects.requireNonNull(viewer, "viewer");
        MediaObject object = require(mediaId);
        if (viewer.activeTenantId() != object.tenantId()) {
            throw ErrorCode.TENANT_MISMATCH.of("媒体不属于当前活动租户: " + mediaId);
        }
        if (object.deleted()) {
            throw ErrorCode.CONTENT_DELETED.of("媒体已进入回收流程: " + mediaId);
        }
        if (object.quarantine() || !MediaObject.APPROVED.equals(object.moderationState())) {
            throw ErrorCode.CONTENT_REVIEW_REQUIRED.of("媒体尚未通过审核，不可分发: " + mediaId);
        }
        boolean owner = viewer.actorId() != null && viewer.actorId().equals(object.ownerId());
        if (!owner && !readableViaLinkedContent(object, viewer)) {
            throw ErrorCode.CONTENT_VISIBILITY_DENIED.of("读者无权读取该媒体: " + mediaId);
        }
        return storage.sign(object.objectKey(), time.now().plus(policy.signedUrlTtl()), aclVersion(object));
    }

    /**
     * 履约证据读取链：调用方必须先完成「订单参与方」授权（{@code ErrandEvidenceService.visibleEvidence}），
     * 本方法只复核媒体租户/生命周期，不再做读者归属判定——证据不是内容关联媒体，上传者之外的另一方
     * 也需要看到同一张图。绝不能把它当普通下载链接暴露给任意调用方。
     */
    public BlobStorageGateway.SignedUrl issueEvidenceReadUrl(long tenantId, PublicId mediaId) {
        MediaObject object = require(mediaId);
        if (object.tenantId() != tenantId) {
            throw ErrorCode.TENANT_MISMATCH.of("证据媒体不属于当前租户: " + mediaId);
        }
        if (object.deleted()) {
            throw ErrorCode.CONTENT_DELETED.of("证据媒体已进入回收流程: " + mediaId);
        }
        if (object.quarantine() || !MediaObject.APPROVED.equals(object.moderationState())) {
            throw ErrorCode.CONTENT_REVIEW_REQUIRED.of("证据媒体尚未通过审核，不可分发: " + mediaId);
        }
        return storage.sign(object.objectKey(), time.now().plus(policy.signedUrlTtl()), aclVersion(object));
    }

    /**
     * 管理端素材预览：租户内 APPROVED、未隔离、未删除的媒体，管理角色可换短时效签名地址。
     * 学生端属主/内容可见性语义（{@link #issueDownloadUrl}）保持不变——本方法只服务管理工具
     * （低代码编辑器素材预览等），且对象仍须已过审。
     */
    public BlobStorageGateway.SignedUrl issueAdminPreviewUrl(ActiveTenant admin, PublicId mediaId) {
        MediaObject object = requireAdminApprovedMediaObject(admin, mediaId);
        return storage.sign(object.objectKey(), time.now().plus(policy.signedUrlTtl()), aclVersion(object));
    }

    /**
     * 「这个媒体能否作为对外内容位（活动封面等）」的写入门禁：不看文件本身，只校验归属与审核态。
     *
     * <p>写路径必须在落库前调用：指向别校媒体 → {@code TENANT_MISMATCH}；已进回收 → {@code CONTENT_DELETED}；
     * 待审/已拒/隔离 → {@code CONTENT_REVIEW_REQUIRED}。预览签发与写入门禁共用同一套判定，
     * 避免"能存但签不出 URL"或"能签 URL 但存不进去"两套口径。
     */
    public void requireAdminApprovedMedia(ActiveTenant admin, PublicId mediaId) {
        requireAdminApprovedMediaObject(admin, mediaId);
    }

    private MediaObject requireAdminApprovedMediaObject(ActiveTenant admin, PublicId mediaId) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(mediaId, "mediaId");
        MediaObject object = require(mediaId);
        admin.requireSameTenant(object.tenantId());
        if (object.deleted()) {
            throw ErrorCode.CONTENT_DELETED.of("媒体已进入回收流程: " + mediaId);
        }
        if (object.quarantine() || !MediaObject.APPROVED.equals(object.moderationState())) {
            throw ErrorCode.CONTENT_REVIEW_REQUIRED.of("媒体尚未通过审核，不可分发: " + mediaId);
        }
        return object;
    }

    /**
     * 管理端审核预览（契约 {@code GET /api/v2/admin/media/{mediaId}/audit-url}）：不限 APPROVED——
     * 待审/已拒/隔离的媒体在审核语境下可看（产品 2026-10-08 拍板）。调用方（管理角色）与本租户
     * 约束不变；已删除（回收流程中）仍拒绝。审计留痕由 Web 层在签发成功后写入（平台模块不依赖
     * 身份侧审计端口），这里是纯签发。
     */
    public AuditPreview issueAdminAuditUrl(ActiveTenant admin, PublicId mediaId) {
        MediaObject object = require(mediaId);
        admin.requireSameTenant(object.tenantId());
        if (object.deleted()) {
            throw ErrorCode.CONTENT_DELETED.of("媒体已进入回收流程: " + mediaId);
        }
        return new AuditPreview(
                storage.sign(object.objectKey(), time.now().plus(policy.signedUrlTtl()), aclVersion(object)),
                object.moderationState());
    }

    /** 审核预览签发结果：签名地址 + 签发时刻的审核态（供审计与前端状态徽标）。 */
    public record AuditPreview(BlobStorageGateway.SignedUrl signed, String moderationState) {
    }

    /** 批量条目：一条成功的签发。 */
    public record IssuedUrl(PublicId mediaId, BlobStorageGateway.SignedUrl signed) {
    }

    /** 批量条目：一条被拒绝的媒体及其错误码（前端据此显示占位或提示）。 */
    public record RejectedMedia(PublicId mediaId, ErrorCode errorCode) {
    }

    /**
     * 批量签发读取 URL（契约 {@code POST /api/v2/media/download-urls}，论坛审查 2026-10-12 P2-7）。
     *
     * <p><b>校验语义与单条 {@link #issueDownloadUrl} 完全一致</b>——逐条复用同一方法，
     * 不因批量而放宽任何一条（租户归属、已删除、未过审/隔离、可见性）。
     *
     * <p><b>部分失败不拖垮整批</b>：单条校验抛 {@link V2Exception} 时该条进 {@code rejected}，
     * 其余继续签发。这样首屏上一张已删除/未过审的图不会让整批取链失败。
     * 非 {@link V2Exception} 的意外异常照抛——那是 bug，不能静默吞成 rejected。
     *
     * <p>返回顺序与入参一致；重复 ID 由调用方去重后传入（此处仍逐条签发，键天然去重）。
     */
    public BatchDownloadUrls issueDownloadUrls(List<PublicId> mediaIds, ViewerAccess viewer) {
        Objects.requireNonNull(mediaIds, "mediaIds");
        Objects.requireNonNull(viewer, "viewer");
        if (mediaIds.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("mediaIds 不能为空");
        }
        if (mediaIds.size() > MAX_BATCH_DOWNLOAD_URLS) {
            throw ErrorCode.VALIDATION_FAILED.of("单次批量取链上限 " + MAX_BATCH_DOWNLOAD_URLS + " 条");
        }
        List<IssuedUrl> issued = new ArrayList<>(mediaIds.size());
        List<RejectedMedia> rejected = new ArrayList<>();
        for (PublicId mediaId : mediaIds) {
            try {
                issued.add(new IssuedUrl(mediaId, issueDownloadUrl(mediaId, viewer)));
            } catch (V2Exception ex) {
                // 领域校验结论（租户不符/已删除/未过审/隔离/无可见性）→ 转 rejected 条目。
                rejected.add(new RejectedMedia(mediaId, ex.errorCode()));
            }
        }
        return new BatchDownloadUrls(List.copyOf(issued), List.copyOf(rejected));
    }

    /** 批量签发结果：成功条目与拒绝条目，两者合起来穷尽入参（不许静默丢失）。 */
    public record BatchDownloadUrls(List<IssuedUrl> issued, List<RejectedMedia> rejected) {

        /** 防御性拷贝：结果是只读快照（SpotBugs EI_EXPOSE_REP/REP2）。 */
        public BatchDownloadUrls {
            issued = List.copyOf(issued);
            rejected = List.copyOf(rejected);
        }

        @Override
        public List<IssuedUrl> issued() {
            return List.copyOf(issued);
        }

        @Override
        public List<RejectedMedia> rejected() {
            return List.copyOf(rejected);
        }
    }

    /** 批量取链上限：与契约 {@code mediaIds} 的 {@code maxItems} 同源，改一处要改两处。 */
    public static final int MAX_BATCH_DOWNLOAD_URLS = 50;

    /** 挂载到内容后按内容策略判定：任一挂载内容对该读者可读即可读。 */
    private boolean readableViaLinkedContent(MediaObject object, ViewerAccess viewer) {
        List<PublicId> contentIds = media.linkedContentIds(object.id());
        if (contentIds.isEmpty()) {
            return false;
        }
        Map<PublicId, AccessDecision> decisions = access.decideBatch(viewer, contentIds);
        return contentIds.stream()
                .map(decisions::get)
                .filter(Objects::nonNull)
                .anyMatch(AccessDecision::allowed);
    }

    /** 内容上下文挂载媒体前的强校验：未通过审核的媒体不得出现在已发布内容里。 */
    public void assertAttachable(ActiveTenant tenant, PublicId mediaId) {
        Objects.requireNonNull(tenant, "tenant");
        MediaObject object = require(mediaId);
        tenant.requireSameTenant(object.tenantId());
        if (object.deleted()) {
            throw ErrorCode.CONTENT_DELETED.of("媒体已删除，不能挂载: " + mediaId);
        }
        if (MediaObject.REJECTED.equals(object.moderationState()) || object.quarantine()) {
            throw ErrorCode.MEDIA_REJECTED.of("媒体被拒绝或隔离，不能挂载: " + mediaId);
        }
        if (!MediaObject.APPROVED.equals(object.moderationState())) {
            throw ErrorCode.CONTENT_REVIEW_REQUIRED.of("媒体审核未完成，不能挂载: " + mediaId);
        }
    }

    /** 审核联动：审核结论回写媒体状态（CAS，冲突即已被并发改过）。 */
    public MediaObject applyModerationResult(PublicId mediaId, boolean approved) {
        MediaObject object = require(mediaId);
        MediaObject next = approved ? object.approved(time.now()) : object.rejected();
        if (!media.update(next, object.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体 " + mediaId + " 状态并发变更，请重读");
        }
        return next;
    }

    /** 复检通过回执：解除隔离并重新进入待审。 */
    public MediaObject applyScanClean(PublicId mediaId) {
        MediaObject object = require(mediaId);
        if (!object.quarantine() || !MediaObject.PENDING.equals(object.moderationState())) {
            return object;
        }
        MediaObject released = new MediaObject(object.id(), object.tenantId(), object.ownerId(), object.objectKey(),
                object.mimeType(), object.byteSize(), object.sha256(), object.magicSniffed(),
                MediaObject.PENDING, false, object.retentionUntil(), object.createdAt(), object.deletedAt(),
                object.stripExif(), object.version() + 1);
        if (!media.update(released, object.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体 " + mediaId + " 复检并发冲突");
        }
        submitForModeration(released, MediaType.byMime(object.magicSniffed()), time.now());
        return released;
    }

    /** 逻辑删除：进入回收期，ACL 版本立即变化使既有签名失效。 */
    public MediaObject retire(ActiveTenant tenant, PublicId mediaId) {
        Objects.requireNonNull(tenant, "tenant");
        MediaObject object = require(mediaId);
        tenant.requireSameTenant(object.tenantId());
        if (object.deleted()) {
            return object;
        }
        Instant now = time.now();
        MediaObject deleted = object.markedDeleted(now, now.plus(policy.retentionPeriod()));
        if (!media.update(deleted, object.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体 " + mediaId + " 并发变更，请重读");
        }
        return deleted;
    }

    /**
     * 内容删除后的媒体退休级联（D5 拍板：tombstone + 保留期，字节由回收 worker 到期才清）。
     *
     * <p>判据只有一个：<b>没有任何引用面还指着它</b>（{@link MediaObjectRepository#hasLiveReferences}，
     * 排除被删内容自己那一行）。命中评论/私信/二手图/履约证据/资质材料/课件/客服码任意一面就不退休——
     * 同一份字节被内容寻址复用是常态，把别人仍在用的图置入回收期会让证据读不出来。
     *
     * <p>留在原位（仍有引用）不是失败：那是"这张图还有人在用"的正常事实，因此返回而非抛错。
     * 已退休的行原样返回 {@code false}，重复删除同一内容因此是幂等的。
     *
     * @return {@code true} = 本次删除让该媒体进入回收期；{@code false} = 一个字节都没动
     */
    public boolean retireAfterContentDeletion(long tenantId, PublicId mediaId, PublicId deletedContentId) {
        MediaObject object = require(mediaId);
        if (object.tenantId() != tenantId) {
            throw ErrorCode.TENANT_MISMATCH.of("媒体不属于当前租户: " + mediaId);
        }
        if (object.deleted()) {
            return false;
        }
        if (media.hasLiveReferences(mediaId, deletedContentId)) {
            return false;
        }
        Instant now = time.now();
        MediaObject deleted = object.markedDeleted(now, now.plus(policy.retentionPeriod()));
        if (!media.update(deleted, object.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("媒体 " + mediaId + " 并发变更，请重读");
        }
        return true;
    }

    /**
     * 回收任务：物理删除已过回收期的对象（行 + bytes）。
     *
     * <p>顺序是<b>先 purge 后删字节</b>，以 purge 的 CAS 结果做并发闸：purge 返回 0 = 另一副本
     * 已回收同一对象，此时绝不能再去删同一 key 的字节（多副本下同一对象只删一次）。purge 赢了
     * 之后存储删除失败，行已不在、字节成孤儿——只能 WARN 留痕，靠桶侧生命周期策略兜底清捞；
     * 单项失败只跳过自己，不中断整轮回收。
     *
     * @return 本轮物理删除数量
     */
    public int reclaimExpired(int limit) {
        Instant now = time.now();
        int reclaimed = 0;
        for (MediaObject candidate : media.findReclaimable(now, limit)) {
            if (!candidate.reclaimableAt(now)) {
                continue;
            }
            if (media.purge(candidate.id(), now) <= 0) {
                continue;
            }
            try {
                storage.delete(candidate.objectKey());
                reclaimed++;
            } catch (RuntimeException ex) {
                log.warn("媒体回收：存储删除失败，行已删、字节成孤儿 key={} mediaId={}",
                        candidate.objectKey(), candidate.id(), ex);
            }
        }
        return reclaimed;
    }

    /**
     * 孤儿媒体清扫（论坛审查 P2：此前 {@code findOrphaned} 是死代码——prepare 后从未
     * complete 的 PENDING_UPLOAD 行与已 PUT 到桶但未完成的字节无限累积）。谓词：
     * {@code retention_until IS NULL AND deleted_at IS NULL AND created_at < TTL 前}——
     * 即"从未走完登记→确认生命周期、也没进回收站"的悬空行。TTL 取回收期同源常量
     * （复用 {@code reclaimableAt} 的保留期口径），给正常上传留足确认窗口。
     *
     * <p>与 {@link #reclaimExpired} 同一删除机制（purge 行 + storage.delete 字节）：
     * 行级 CAS 保证多副本不重复删同一行；字节删除失败只记 WARN（行已删，字节由
     * 对象存储生命周期策略兜底）。
     *
     * @return 本轮物理删除的孤儿行数
     */
    public int sweepOrphaned(int limit) {
        Instant now = time.now();
        Instant ttlBefore = now.minus(ORPHAN_TTL);
        int swept = 0;
        for (MediaObject candidate : media.findOrphaned(ttlBefore, limit)) {
            if (media.purge(candidate.id(), now) <= 0) {
                continue;
            }
            try {
                storage.delete(candidate.objectKey());
                swept++;
            } catch (RuntimeException ex) {
                log.warn("孤儿清扫：存储删除失败，行已删、字节成孤儿 key={} mediaId={}",
                        candidate.objectKey(), candidate.id(), ex);
            }
        }
        return swept;
    }

    /**
     * 孤儿判定 TTL：悬空 PENDING_UPLOAD 行的宽限窗。取 24h——远大于直传凭证 10 分钟
     * TTL 与客户端重试间隔，真在传的大文件也早已 complete；超过 24h 仍是 PENDING_UPLOAD
     * 的行已无任何存活路径会再 complete。
     */
    private static final java.time.Duration ORPHAN_TTL = java.time.Duration.ofHours(24);

    public MediaObject require(PublicId mediaId) {
        return media.findById(mediaId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("媒体不存在: " + mediaId));
    }

    /**
     * 管理端素材库列表：本租户、APPROVED、未隔离、未删除（游标 keyset，id 升序）。
     * 供低代码编辑器素材选择等场景；只出元数据，内容读取仍走短时效签名 URL 授权。
     */
    public CursorPage<MediaObject> approvedLibrary(ActiveTenant tenant, PublicId cursor, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        if (limit < 1 || limit > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1~100");
        }
        return media.pageApprovedWithinTenant(tenant.tenantId(), cursor, limit);
    }

    /**
     * ACL 版本：审核状态 + 隔离位 + 删除态 + 行版本的指纹。
     * 任一变化都会使既有签名 URL 失效，杜绝"删除后旧链接仍可读"。
     */
    public String aclVersion(MediaObject object) {
        String raw = object.moderationState() + "|" + (object.quarantine() ? "q" : "-") + "|"
                + (object.deletedAt() == null ? "live" : "gone") + "|" + object.version();
        return sha256Hex(raw.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private void schedule(String jobType, String businessKey, Duration delay) {
        // businessKey 唯一即任务幂等：同一媒体的同类任务不重复排队。
        // O-03：appendIfAbsent 的返回值必须消费——false 且既有行已终态（SUCCEEDED/FAILED/BLOCKED，
        // FAILED 的仓储复活分支也没接到）时这次排期没有发生，任务不会执行，必须留可判的 WARN；
        // 既有行仍在 READY/RUNNING/RETRY 时属正常幂等重提，不打扰。
        if (!jobs.appendIfAbsent(DurableJob.schedule(jobType + "#" + businessKey, jobType, businessKey,
                time.now().plus(delay)))) {
            DurableJob.State existing = jobs.findByBusinessKey(jobType, businessKey)
                    .map(DurableJob::state)
                    .orElse(null);
            boolean live = existing == DurableJob.State.READY || existing == DurableJob.State.RUNNING
                    || existing == DurableJob.State.RETRY;
            if (!live) {
                log.warn("媒体任务占键未排入 jobType={} businessKey={} existingState={} —— 本次任务不会执行",
                        jobType, businessKey, existing);
            }
        }
    }

    private static byte[] prefixOf(byte[] payload) {
        byte[] prefix = new byte[MediaTypeSniffer.MIN_PREFIX_BYTES];
        for (int i = 0; i < prefix.length; i++) {
            prefix[i] = i < payload.length ? payload[i] : 0;
        }
        return prefix;
    }

    /** 内容寻址 key：同内容同租户复用同一 key；跨租户不复用（配额与审计不串线）。 */
    static String objectKeyOf(long tenantId, String sha256, MediaType type) {
        return "t" + tenantId + "/" + sha256.substring(0, 2) + "/" + sha256.substring(2, 4) + "/"
                + sha256 + "." + type.canonicalExtension();
    }

    static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static String sha256Hex(byte[] payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return MediaTypeSniffer.toHex(digest.digest(payload));
        } catch (NoSuchAlgorithmException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("SHA-256 不可用", ex);
        }
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    /** 上传命令；{@code declaredFileName} / {@code declaredMimeType} 来自客户端，仅用于交叉验证。 */
    public record MediaUploadCommand(PublicId ownerId, String declaredFileName, String declaredMimeType,
                                     byte[] payload, String traceId) {

        public MediaUploadCommand {
            payload = payload == null ? new byte[0] : payload.clone();
        }

        @Override
        public byte[] payload() {
            return payload.clone();
        }
    }

    public record MediaUploadPreparation(PublicId ownerId, String fileName, String mimeType, long sizeBytes,
                                         String checksumSha256, boolean stripExif) {

        /** 向后兼容构造：未声明用途的调用方默认不剥离（证件类/测试夹具）。 */
        public MediaUploadPreparation(PublicId ownerId, String fileName, String mimeType, long sizeBytes,
                                      String checksumSha256) {
            this(ownerId, fileName, mimeType, sizeBytes, checksumSha256, false);
        }
    }

    public record UploadPreparation(PublicId mediaId, String mimeType, long sizeBytes, String expectedSha256,
                                    BlobStorageGateway.SignedUrl uploadUrl, String state, boolean quarantined) {
    }

    /**
     * 受理结果。
     *
     * @param quarantined    隔离中：不可分发，等待复检/审核
     * @param requiresReview 需要人工审核（进了审核队列）
     */
    public record MediaUploadReceipt(
            PublicId mediaId,
            String objectKey,
            String mime,
            long byteSize,
            String sha256,
            boolean reused,
            boolean requiresReview,
            boolean quarantined,
            String moderationState) {

        static MediaUploadReceipt accepted(MediaObject object, boolean requiresReview) {
            return new MediaUploadReceipt(object.id(), object.objectKey(), object.mimeType(), object.byteSize(),
                    object.sha256(), false, requiresReview, object.quarantine(), object.moderationState());
        }

        static MediaUploadReceipt pendingScan(MediaObject object) {
            return new MediaUploadReceipt(object.id(), object.objectKey(), object.mimeType(), object.byteSize(),
                    object.sha256(), false, true, true, object.moderationState());
        }

        static MediaUploadReceipt reused(MediaObject object) {
            return new MediaUploadReceipt(object.id(), object.objectKey(), object.mimeType(), object.byteSize(),
                    object.sha256(), true, !MediaObject.APPROVED.equals(object.moderationState()),
                    object.quarantine(), object.moderationState());
        }

        public boolean distributable() {
            return !quarantined && MediaObject.APPROVED.equals(moderationState);
        }
    }
}
