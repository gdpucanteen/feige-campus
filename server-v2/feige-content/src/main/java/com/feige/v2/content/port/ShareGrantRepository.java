package com.feige.v2.content.port;

import java.util.Optional;

import com.feige.v2.content.domain.ShareGrant;
import com.feige.v2.kernel.id.PublicId;

/**
 * 分享令牌仓储端口。令牌→内容映射只存服务端，令牌字符串本身不编码 contentId。
 */
public interface ShareGrantRepository {

    void issue(ShareGrant grant);

    Optional<ShareGrant> findByToken(PublicId token);

    Optional<ShareGrant> findById(PublicId grantId);

    void revoke(PublicId grantId, ShareGrant revoked);

    /**
     * 内容删除/下架后作废其全部链接。
     *
     * <p>链接有效期可以很长，权限判断不能：策略版本一变就要整体作废，兑换时仍会再过一次策略。
     */
    int revokeAllForContent(PublicId contentId, long beforePolicyVersion);

    /** 学校级策略变更使用：返回作废条数供 worker 记录。 */
    int revokeAllForTenant(long tenantId, long beforePolicyVersion);
}
