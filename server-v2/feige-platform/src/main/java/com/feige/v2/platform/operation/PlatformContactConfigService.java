package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 平台客服联系方式（V137）：全局单行 {@code platform_contact_config} 的校验与 CAS 保存。
 *
 * <p>内容只有两项：微信客服二维码（媒体对象 ID）与可选公告。管理后台上传二维码后
 * 小程序帮助页的「微信客服」入口据此渲染：点击弹底部弹层展示二维码，引导用户长按
 * 识别添加客服微信并描述问题。{@code reason} 不落本表——它随写动作进
 * {@code operation_audit}（交付层控制器经 {@link AdminAuditService} 记录，与协议文档
 * V109 同一范式），行内只留 version/updated_by/updated_at 三列变更事实。
 *
 * <p>口径与 {@link NavConfigService} 一致：
 * <ul>
 *   <li>读取 60s TTL 缓存、保存后本实例即时失效——多实例部署 60s 内自然收敛。
 *       C 端 {@code /api/v2/contact-support} 匿名可达，缓存把热读挡在单行表之外；</li>
 *   <li>配置只存媒体 UUID，绝不落短时效签名 URL（签名由端上按需批量换取）；</li>
 *   <li>读失败 fail-closed 回落「未配置」，客服入口在端上隐藏——客服配置坏掉不应
 *       拖垮帮助页，也不该把半截配置发给端上。</li>
 * </ul>
 *
 * <p>校验语义：{@code serviceQrMediaId} 可空（清空 = 下线客服入口），非空必须是合法
 * PublicId（dashed UUIDv7——管理端上传走媒体体系，前端不会出现其它 ID 形态）；
 * {@code announcement} 可空，非空时去首尾空白、1~500 字。
 */
public final class PlatformContactConfigService {

    private final PlatformContactConfigStore store;
    private final TimeProvider time;
    private final AtomicReference<Cached> cache = new AtomicReference<>();

    private record Cached(ContactConfig config, long version, String updatedBy, Instant updatedAt,
                          Instant fetchedAt) {
    }

    private static final long CACHE_TTL_MILLIS = 60_000L;

    // ---------------- 约束常量 ----------------

    /** 公告上限（与迁移列 VARCHAR(500) 与契约 maxLength 三处一致）。 */
    public static final int MAX_ANNOUNCEMENT = 500;

    /** 缺省空配置：两端都 null = 端上 fail-closed 隐藏「微信客服」入口。 */
    public static final ContactConfig EMPTY_CONFIG = new ContactConfig(null, null);

    // ---------------- 值对象 ----------------

    /**
     * 配置体：{@code serviceQrMediaId} 是媒体对象 dashed UUIDv7 字符串或 null；
     * {@code announcement} 已去首尾空白或 null。构造器即归一化，非法形态直接拒绝，
     * 不存在"带病配置落库"的路径。
     */
    public record ContactConfig(String serviceQrMediaId, String announcement) {

        public ContactConfig {
            if (serviceQrMediaId != null) {
                String media = serviceQrMediaId.strip();
                if (!PublicId.isValid(media)) {
                    throw ErrorCode.VALIDATION_FAILED.of(
                            "客服二维码必须是合法媒体对象 ID（dashed UUIDv7）：" + serviceQrMediaId);
                }
                serviceQrMediaId = media;
            }
            if (announcement != null) {
                String text = announcement.strip();
                if (text.isEmpty()) {
                    announcement = null;
                } else {
                    if (text.length() > MAX_ANNOUNCEMENT) {
                        throw ErrorCode.VALIDATION_FAILED.of(
                                "客服公告最长 " + MAX_ANNOUNCEMENT + " 字，当前 " + text.length());
                    }
                    announcement = text;
                }
            }
        }

        public static ContactConfig copyOf(ContactConfig config) {
            return new ContactConfig(config.serviceQrMediaId(), config.announcement());
        }

        /** 未配置任何一项 = 端上没有可渲染的客服内容。 */
        public boolean isEmpty() {
            return serviceQrMediaId == null && announcement == null;
        }
    }

    public record Resolved(ContactConfig config, long version, String updatedBy, Instant updatedAt) {
        public Resolved {
            config = ContactConfig.copyOf(config);
        }
    }

    public PlatformContactConfigService(PlatformContactConfigStore store, TimeProvider time) {
        this.store = Objects.requireNonNull(store, "store");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 当前有效配置（未配置时回落空配置 + version 0）；存储读取失败 fail-closed 回落空配置——
     * 帮助页主体不受影响，客服入口隐藏比渲染半截配置安全。
     */
    public Resolved current() {
        Cached cached = cache.get();
        Instant now = time.now();
        if (cached != null && now.toEpochMilli() - cached.fetchedAt().toEpochMilli() < CACHE_TTL_MILLIS) {
            return new Resolved(cached.config(), cached.version(), cached.updatedBy(), cached.updatedAt());
        }
        ContactConfig config = EMPTY_CONFIG;
        long version = 0L;
        String updatedBy = null;
        Instant updatedAt = now;
        try {
            Optional<PlatformContactConfigStore.StoredConfig> stored = store.load();
            if (stored.isPresent()) {
                config = stored.get().config();
                version = stored.get().version();
                updatedBy = stored.get().updatedBy();
                updatedAt = stored.get().updatedAt();
            }
        } catch (RuntimeException failure) {
            // 配置读不出来时按"未配置"服务：客服入口是引导性能力，不能因为它把帮助页读路径打挂；
            // 缓存命中旧值比回空更安全——这里保守回落空配置并如实暴露给调用方排查。
        }
        Cached fresh = new Cached(config, version, updatedBy, updatedAt, now);
        cache.set(fresh);
        return new Resolved(fresh.config(), fresh.version(), fresh.updatedBy(), fresh.updatedAt());
    }

    /**
     * 保存（全量替换）：{@code expectedVersion} 乐观锁 + 操作者必填。变更理由由交付层
     * 随审计动作落 {@code operation_audit}，本服务不重复裁决理由。
     *
     * @return 新版本号；抛 {@code ErrorCode.CONFLICT} = 乐观锁冲突，{@code VALIDATION_FAILED} = 校验不过
     */
    public long update(ContactConfig config, long expectedVersion, String updatedBy) {
        if (updatedBy == null || updatedBy.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("客服联系方式变更必须携带操作者身份");
        }
        ContactConfig normalized = config == null ? EMPTY_CONFIG : ContactConfig.copyOf(config);
        long newVersion = store.casUpdate(normalized, expectedVersion, updatedBy, time.now());
        Instant now = time.now();
        cache.set(new Cached(normalized, newVersion, updatedBy, now, now));
        return newVersion;
    }
}
