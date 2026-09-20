package com.feige.v2.content.port;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容读缓存端口。
 *
 * <p>缓存的是<b>已脱敏投影</b>而不是原始内容，值里带着生成它时的 {@code policyVersion}、
 * {@code verificationClass} 与判定结果：读取时三者必须与当前判定一致，否则视为未命中。
 * 这样即使 key 拼错或历史 key 未清理，也不可能把"有权读者的高光投影"喂给无权读者。
 */
public interface ContentCachePort {

    Optional<CachedProjection> get(String key);

    void put(String key, CachedProjection value, Duration ttl);

    void evict(Collection<String> keys);

    /** @param allowed 判定结果本身也进缓存，避免用"文本等于占位符"这种脆弱推断复原权限 */
    record CachedProjection(PublicId contentId, long policyVersion, String verificationClass, boolean allowed,
                            boolean authorMasked, String projectedText, PublicId exposedAuthorId,
                            String authorHandle, String authorVerification, Instant cachedAt) {

        public CachedProjection {
            if (contentId == null) {
                throw ErrorCode.VALIDATION_FAILED.of("缓存投影必须携带内容标识");
            }
            if (allowed && exposedAuthorId == null) {
                throw ErrorCode.VALIDATION_FAILED.of("放行的投影缺少公开作者标识");
            }
            if (!allowed && (exposedAuthorId != null || authorHandle != null)) {
                throw ErrorCode.VALIDATION_FAILED.of("被拒的投影不得携带作者标识");
            }
            if (projectedText == null) {
                throw ErrorCode.VALIDATION_FAILED.of("缓存投影文本不得为 null（无权时为占位文案）");
            }
        }

        public boolean consistentWith(long currentPolicyVersion, String currentVerificationClass) {
            return policyVersion == currentPolicyVersion && verificationClass.equals(currentVerificationClass);
        }
    }
}
