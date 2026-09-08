package com.feige.service.mq;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

/**
 * MQ-2修复: 消息幂等性服务
 * <p>
 * 基于 Redis SETNX 实现消息幂等检查，防止消息重复消费。
 * <p>
 * 设计:
 * - 每条消息在消费前调用 {@link #checkAndMark(String)} 检查是否已处理
 * - 使用 Redis SETNX + TTL 实现原子性检查与标记
 * - TTL 默认 24 小时，超过后自动清理（避免无限占用 Redis 内存）
 * - 若消息没有 messageId，自动生成一个（基于消息体哈希）
 * <p>
 * 优势（相比DB表方案）:
 * - 性能更高: Redis SETNX O(1) vs DB INSERT + 唯一约束
 * - 无需额外建表和Mapper扫描配置
 * - TTL自动过期，无需手动清理
 * - 原子性保证: SETNX是原子操作，不会出现并发问题
 * <p>
 * 注意: 此实现等价于计划中的 mq_message_log 表（messageId唯一约束），
 * 但使用Redis替代DB以获得更好的性能和更简单的实现。
 */
@Slf4j
@Service
public class MqIdempotentService {

    private final StringRedisTemplate redisTemplate;

    /** Redis Key 前缀: 消息幂等标记 */
    private static final String IDEMPOTENT_KEY_PREFIX = "feige:mq:idempotent:";

    /** 幂等标记TTL: 24小时 */
    private static final Duration IDEMPOTENT_TTL = Duration.ofHours(24);

    /**
     * BUG-11修复: 幂等检查结果三态。
     * 原布尔返回值把"消息重复"与"Redis 故障降级拒绝(fail-close)"混为一谈，
     * 导致关键消息在 Redis 故障期间被消费者当作重复消息直接 ACK 丢弃（不进 DLQ、无人知晓）。
     */
    public enum CheckResult {
        /** 首次处理（含非关键消息 fail-open 降级放行），允许消费 */
        FIRST,
        /** 重复消息，应跳过并 ACK */
        DUPLICATE,
        /** 关键消息在 Redis 故障时被 fail-close 拒绝，应 NACK 送死信队列并告警 */
        DEGRADED_REJECT
    }

    public MqIdempotentService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 检查消息是否已处理，若未处理则标记为已处理。
     * <p>
     * 使用 Redis SETNX 原子操作: 只有当key不存在时才设置成功。
     * - 返回 true: 消息未处理过，可以继续消费
     * - 返回 false: 消息已处理过，应跳过（幂等保护）
     *
     * @param messageId 消息唯一ID（若为null则使用消息体哈希生成）
     * @return true=首次处理（允许消费）, false=已处理过（应跳过）
     */
    public boolean checkAndMark(String messageId) {
        return checkAndMarkStatus(messageId, false) == CheckResult.FIRST;
    }

    /**
     * BUG-P2-42修复: 检查消息是否已处理，支持关键消息 fail-close 模式
     * <p>
     * @param messageId 消息唯一ID
     * @param critical 是否为关键消息（支付/积分/退款等）
     *                 true: Redis故障时拒绝消费（fail-close），防止重复履约
     *                 false: Redis故障时允许消费（fail-open），仅用于通知/推送等非关键消息
     */
    public boolean checkAndMark(String messageId, boolean critical) {
        return checkAndMarkStatus(messageId, critical) == CheckResult.FIRST;
    }

    /**
     * BUG-11修复: 三态幂等检查 — 区分"重复消息"与"Redis 故障降级拒绝"。
     * <p>
     * 消费者必须依据 {@link CheckResult} 区分处理:
     * <ul>
     *   <li>{@code FIRST}: 继续消费;</li>
     *   <li>{@code DUPLICATE}: 视为重复消息，直接 ACK 跳过;</li>
     *   <li>{@code DEGRADED_REJECT}: 关键消息在 Redis 故障期间被 fail-close 拒绝，
     *       必须 basicNack(requeue=false) 送入死信队列并告警，绝不能当重复消息 ACK 丢弃。</li>
     * </ul>
     *
     * @param messageId 消息唯一ID
     * @param critical 是否为关键消息（fail-close / fail-open 降级策略）
     * @return 三态检查结果，绝不为 null
     */
    public CheckResult checkAndMarkStatus(String messageId, boolean critical) {
        if (messageId == null || messageId.isEmpty()) {
            // 没有messageId的消息不做幂等检查（兼容旧消息格式）
            return CheckResult.FIRST;
        }
        String key = IDEMPOTENT_KEY_PREFIX + messageId;
        try {
            // SETNX: key不存在时设置成功返回true，已存在返回false
            Boolean result = redisTemplate.opsForValue().setIfAbsent(key, "1", IDEMPOTENT_TTL);
            if (Boolean.TRUE.equals(result)) {
                log.debug("消息幂等检查通过（首次处理）: messageId={}", messageId);
                return CheckResult.FIRST;
            } else {
                log.info("消息幂等检查拦截（重复消费）: messageId={}", messageId);
                return CheckResult.DUPLICATE;
            }
        } catch (Exception e) {
            // BUG-P2-42修复: 区分关键消息和非关键消息的降级策略
            // SVC-MQ-IDEM-02注释: Redis 故障时区分异常类型：
            // - 连接超时/网络异常 (RedisConnectionFailureException): 临时故障，可重试
            // - 数据访问异常 (RedisDataAccessException): 可能是 Redis 内部错误
            // 当前实现: 关键消息 fail-close 防止重复履约，非关键消息 fail-open 允许消费
            boolean isConnectionError = e instanceof org.springframework.data.redis.RedisConnectionFailureException
                    || e instanceof java.net.ConnectException
                    || e instanceof java.net.SocketTimeoutException;
            if (critical) {
                log.error("消息幂等检查异常，关键消息拒绝消费(fail-close，应送死信队列): messageId={}, isConnErr={}, err={}",
                        messageId, isConnectionError, e.getMessage());
                return CheckResult.DEGRADED_REJECT;
            } else {
                log.warn("消息幂等检查异常，非关键消息降级为允许消费(fail-open): messageId={}, isConnErr={}, err={}",
                        messageId, isConnectionError, e.getMessage());
                return CheckResult.FIRST;
            }
        }
    }

    /**
     * 生成消息ID（用于没有messageId的消息）
     * 基于消息体内容的SHA-256哈希，确保相同内容的消息生成相同的ID，实现真正的幂等保护。
     *
     * @param messageBody 消息体
     * @return 消息ID（确定性：相同内容 → 相同ID）
     */
    public static String generateMessageId(String messageBody) {
        if (messageBody == null || messageBody.isEmpty()) {
            return UUID.randomUUID().toString();
        }
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(messageBody.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            // 将字节数组转为十六进制字符串
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                hexString.append(String.format("%02x", b));
            }
            return "msg-" + hexString.substring(0, 32); // 取前128bit作为ID
        } catch (Exception e) {
            // SVC-MQ-IDEM-01修复: 降级方案从 hashCode() 改为 MD5 摘要，避免碰撞
            // hashCode() 可能碰撞导致不同消息体生成相同 ID，合法消息被误判重复
            try {
                java.security.MessageDigest md5Digest = java.security.MessageDigest.getInstance("MD5");
                byte[] hash = md5Digest.digest(messageBody.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                StringBuilder hexString = new StringBuilder();
                for (byte b : hash) {
                    hexString.append(String.format("%02x", b));
                }
                return "msg-" + hexString.substring(0, 32);
            } catch (Exception md5Ex) {
                // 最终降级: 使用 UUID + messageBody 长度作为区分
                return "msg-fallback-" + UUID.randomUUID();
            }
        }
    }

    /**
     * 清除消息的幂等标记（用于消息需要重新消费的场景，如手动重试）
     *
     * @param messageId 消息ID
     */
    public void clearMark(String messageId) {
        if (messageId == null || messageId.isEmpty()) return;
        try {
            redisTemplate.delete(IDEMPOTENT_KEY_PREFIX + messageId);
            log.info("消息幂等标记已清除: messageId={}", messageId);
        } catch (Exception e) {
            log.warn("清除消息幂等标记失败: messageId={}, err={}", messageId, e.getMessage());
        }
    }
}
