package com.feige.v2.contracts.identity;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;

/**
 * 作者只读快照：内容/社交上下文通过查询端口取得，禁止注入身份上下文的实现类。
 *
 * @param handle 对外展示名；匿名内容使用稳定别名，不携带真实用户 ID
 */
public record AuthorSnapshot(
        PublicId authorId,
        String handle,
        Long homeSchoolId,
        VerificationStatus verification,
        boolean disabled) {

    public static AuthorSnapshot masked(PublicId pseudonymId) {
        return new AuthorSnapshot(pseudonymId, "认证用户", null, VerificationStatus.VERIFIED, false);
    }

    public boolean active() {
        return !disabled;
    }
}
