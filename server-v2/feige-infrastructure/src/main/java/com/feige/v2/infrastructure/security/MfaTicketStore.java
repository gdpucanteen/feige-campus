package com.feige.v2.infrastructure.security;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * MFA 绑定票据存储：{@code mfa_enrollment_ticket} 的端口，也是 TOTP 共享密钥的落库位置。
 *
 * <p>两个 CAS 入口是全部并发风险所在：
 * <ul>
 *   <li>{@link #consumeCode}：只有当 {@code lastUsedCodeHash} 仍是读取时的值才写入新值，
 *       否则同一时间步的校验码可以被两个并发请求同时用掉——重放保护形同虚设；</li>
 *   <li>{@link #transition}：状态机迁移按"期望态"收窄，PENDING→CONFIRMED 只会成功一次。</li>
 * </ul>
 */
public interface MfaTicketStore {

    Optional<Ticket> find(String secretRef);

    void insert(Ticket ticket);

    boolean transition(String secretRef, Ticket.State expected, Ticket.State target, Instant at, String reason);

    /** @param expectedPrevious 读取时看到的 {@code lastUsedCodeHash}；无值时传 null，实现须做 NULL 安全比较 */
    boolean consumeCode(String secretRef, String expectedPrevious, String newCodeHash);

    /**
     * @param secretCiphertext AES-256-GCM 容器，AAD 绑定 {@code secretRef}，防止密文在行间搬运
     */
    record Ticket(String secretRef,
                  PublicId accountId,
                  long tenantId,
                  byte[] secretCiphertext,
                  String provisioningUriDigest,
                  State state,
                  Instant createdAt,
                  Instant expiresAt,
                  Instant confirmedAt,
                  String lastUsedCodeHash,
                  String invalidatedReason) {

        public Ticket {
            Objects.requireNonNull(secretRef, "secretRef");
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(secretCiphertext, "secretCiphertext");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(createdAt, "createdAt");
            Objects.requireNonNull(expiresAt, "expiresAt");
            // 数组两头都要拷：这里放的是 TOTP 共享密钥的密文，调用方若复用一个 byte[] 做缓冲，
            // 不克隆就会把上一张票据的密钥就地改掉（写时不报错，确认阶段才表现为"验证码不对"）。
            secretCiphertext = secretCiphertext.clone();
        }

        /** 密文同样按引用交出去就等于把可变量留在外面，读一次拷一次。 */
        public byte[] secretCiphertext() {
            return secretCiphertext.clone();
        }

        public boolean expiredAt(Instant now) {
            return !now.isBefore(expiresAt);
        }

        public Ticket withState(State next, Instant at, String reason) {
            return new Ticket(secretRef, accountId, tenantId, secretCiphertext, provisioningUriDigest, next,
                    createdAt, expiresAt, next == State.CONFIRMED ? at : confirmedAt, lastUsedCodeHash,
                    next == State.INVALIDATED ? reason : invalidatedReason);
        }

        public Ticket withUsedCode(String codeHash) {
            return new Ticket(secretRef, accountId, tenantId, secretCiphertext, provisioningUriDigest, state,
                    createdAt, expiresAt, confirmedAt, codeHash, invalidatedReason);
        }

        /** provisioning_uri 与共享密钥等价，摘要也不进日志：只保留可判同的定长前缀。 */
        @Override
        public String toString() {
            return "Ticket{secretRef=" + secretRef + ", account=" + accountId + ", tenant=" + tenantId
                    + ", state=" + state + ", expiresAt=" + expiresAt + '}';
        }

        public enum State {
            PENDING, CONFIRMED, EXPIRED, INVALIDATED;

            public boolean canTransitionTo(State target) {
                return switch (this) {
                    case PENDING -> target == CONFIRMED || target == EXPIRED || target == INVALIDATED;
                    case CONFIRMED -> target == INVALIDATED;
                    case EXPIRED, INVALIDATED -> false;
                };
            }

            public static State require(String raw) {
                try {
                    return valueOf(Objects.requireNonNull(raw, "state"));
                } catch (IllegalArgumentException ex) {
                    throw ErrorCode.INTERNAL_ERROR.of("未知的 MFA 票据状态: " + raw, ex);
                }
            }
        }
    }

    /** 单实例/测试实现；生产使用 jOOQ 实现（重启后未确认的票据必须仍然有效或按规则过期）。 */
    final class InMemory implements MfaTicketStore {

        private final Map<String, Ticket> rows = new ConcurrentHashMap<>();

        @Override
        public Optional<Ticket> find(String secretRef) {
            return Optional.ofNullable(rows.get(secretRef));
        }

        @Override
        public void insert(Ticket ticket) {
            if (rows.putIfAbsent(ticket.secretRef(), ticket) != null) {
                throw ErrorCode.CONFLICT.of("绑定票据引用重复: " + ticket.secretRef());
            }
        }

        @Override
        public boolean transition(String secretRef, Ticket.State expected, Ticket.State target, Instant at,
                                  String reason) {
            Ticket current = rows.get(secretRef);
            if (current == null || current.state() != expected) {
                return false;
            }
            rows.put(secretRef, current.withState(target, at, reason));
            return true;
        }

        @Override
        public boolean consumeCode(String secretRef, String expectedPrevious, String newCodeHash) {
            Ticket current = rows.get(secretRef);
            if (current == null || !Objects.equals(current.lastUsedCodeHash(), expectedPrevious)) {
                return false;
            }
            rows.put(secretRef, current.withUsedCode(newCodeHash));
            return true;
        }

        public int size() {
            return rows.size();
        }
    }
}
