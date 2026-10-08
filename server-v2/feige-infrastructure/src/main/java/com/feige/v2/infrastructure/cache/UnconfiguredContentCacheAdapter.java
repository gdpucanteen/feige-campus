package com.feige.v2.infrastructure.cache;

import java.time.Duration;
import java.util.Collection;
import java.util.Optional;

import com.feige.v2.content.port.ContentCachePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link ContentCachePort} 的**拒绝式**实现：当前环境没有接入 Redis 时的 fail-closed。
 * 照 {@code identity} 的 {@code UnconfiguredVerificationEvidenceAdapter}：
 * 主路径显式返回 {@code CAPABILITY_NOT_CONFIGURED}(10_008)，绝不假装"缓存未命中"。
 *
 * <p>为什么读路径也要抛而不是返回 empty：返回 empty 会让"看起来能跑"的系统在没有 Redis
 * 的环境里静默退化成零缓存——热点学校的信息流每次都穿透到 MySQL，限流与慢查询告警
 * 都会对着一台毫无防备的数据库打。宁可显式 503 说清"该能力未配置"。
 * <b>2026-09-30 起读侧的最终口径变了（论坛 P1-11）</b>：{@code ContentOutletService} 的详情
 * 读路径把本类的 {@code CAPABILITY_NOT_CONFIGURED} 翻译成"跳过缓存直查库"的显式降级
 * （WARN 一次 + 穿透可观测），出厂配置下详情页不再 503；本类的拒绝语义不变，
 * 其余出口（列表/搜索不经缓存）与真 Redis 错误不受影响。
 *
 * <p>{@link #evict} 是唯一的例外（照 {@code schedulePurge} 先例）：被驱逐的 key 从未被写入过
 * （{@link #put} 抛错），驱逐是安全空操作，不需要为它阻断策略变更流程。
 *
 * <p><b>待接真 Redis</b>：实现 {@code RedisContentCacheAdapter}（值体 JSON 序列化
 * {@code CachedProjection}，TTL 透传 {@code SETEX}），装配处用带 {@code @Primary} 的真实现
 * 替换本类并删除本类注册；注册本类的装配位置必须同时打印 WARN。
 * 启用方式：配置 Redis 连接并在装配中按开关选择真实现（如 {@code FEIGE_V2_CACHE=redis}）。
 */
public final class UnconfiguredContentCacheAdapter implements ContentCachePort {

    private static final Logger log = LoggerFactory.getLogger(UnconfiguredContentCacheAdapter.class);
    private static final String WHY = "内容读缓存需要 Redis；当前环境未配置，拒绝读写而不是静默零缓存，"
            + "避免没有 Redis 的环境把每次详情/列表都打到 MySQL";

    static {
        log.warn("ContentCachePort 使用拒绝式实现：get/put 返回 CAPABILITY_NOT_CONFIGURED。"
                + "接入 Redis 后请替换为真实适配器。");
    }

    @Override
    public Optional<CachedProjection> get(String key) {
        throw refuse("get");
    }

    @Override
    public void put(String key, CachedProjection value, Duration ttl) {
        throw refuse("put");
    }

    @Override
    public void evict(Collection<String> keys) {
        // 缓存从未写入过（put 恒抛），驱逐是安全空操作；为它阻断策略变更反而放大故障面。
        log.warn("跳过内容缓存驱逐（Redis 未配置，无缓存可逐）: keys={}", keys);
    }

    private com.feige.v2.kernel.error.V2Exception refuse(String operation) {
        return com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED
                .of("内容读缓存不可用（" + operation + "）：" + WHY);
    }
}
