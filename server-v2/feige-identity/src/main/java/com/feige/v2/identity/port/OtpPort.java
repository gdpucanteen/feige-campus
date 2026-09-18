package com.feige.v2.identity.port;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 管理员二次因子端口：TOTP 计算完全在 infrastructure，domain 不实现算法。
 *
 * <p>原因有二：一是 {@code javax.crypto}/{@code HmacSHA1} 属于框架依赖，ArchUnit 门禁不允许进入 domain；
 * 二是时间窗、漂移容忍与密钥托管都是会被安全评审逐条追问的实现细节，留在端口后面便于替换（短信/硬件密钥）。
 */
public interface OtpPort {

    /**
     * 生成待确认的绑定票据；票据过期即作废，必须重新发起，避免长期挂着的待绑定密钥被补录。
     *
     * <p>{@code tenantId} 必须由调用方从 {@code ActiveTenant} 显式传入：票据行是 TENANT_OWNED，
     * 让适配器自己去"猜"当前租户，等于把租户归属下沉到了基础设施层。
     */
    Enrollment begin(PublicId accountId, long tenantId, String issuerLabel, Instant now, Duration ttl);

    /** @return 校验码是否正确；实现方须自带重放保护（同一码在窗口内只能用一次） */
    boolean verify(String secretRef, String code, Instant now);

    /**
     * 未确认的绑定票据是否仍然有效且属于该账号。
     *
     * <p>有效期由实现方记住而不是让客户端回传到期时间：否则攻击者可以拿一张过期票据配对自己
     * 已知的 secretRef 完成绑定。
     */
    boolean pendingTicketValid(String secretRef, PublicId accountId, Instant now);

    /** 票据确认成功后必须消费掉，同一 secretRef 不得二次绑定。 */
    void confirmBinding(String secretRef, PublicId accountId);

    /** 撤销绑定/作废未确认票据。 */
    void invalidate(String secretRef, String reason);

    /** {@code provisioningUri} 含共享密钥，等价于口令：toString 必须掩码。 */
    record Enrollment(String secretRef, String provisioningUri, Instant expiresAt) {

        public Enrollment {
            DomainGuard.requireText(secretRef, ErrorCode.INTERNAL_ERROR, "MFA 密钥引用");
            Objects.requireNonNull(expiresAt, "expiresAt");
        }

        public boolean expiredAt(Instant now) {
            return !now.isBefore(expiresAt);
        }

        @Override
        public String toString() {
            return "Enrollment{secretRef=" + secretRef + ", provisioningUri=***, expiresAt=" + expiresAt + '}';
        }
    }
}
