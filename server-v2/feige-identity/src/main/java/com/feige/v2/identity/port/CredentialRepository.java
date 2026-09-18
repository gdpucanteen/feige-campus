package com.feige.v2.identity.port;

import java.util.Optional;

import com.feige.v2.identity.domain.Credential;
import com.feige.v2.kernel.id.PublicId;

/**
 * 密码凭据仓储端口。
 *
 * <p>实现方注意：{@code password_digest} 列不得出现在任何查询返回值之外的地方
 * （不进 API、不进事件、不进日志），失败计数与锁定时刻必须与摘要同行更新，
 * 否则"失败计数写在 Redis"会让重启后的攻击者拿到新的预算。
 */
public interface CredentialRepository {

    /** 登录名已按 {@link Credential#normalize(String)} 归一化后查询。 */
    Optional<Credential> findByIdentifier(String identifier);

    Optional<Credential> findByAccountId(PublicId accountId);

    Optional<Credential> findById(PublicId credentialId);

    boolean identifierTaken(String identifier);

    /** 唯一索引冲突必须转成 {@code CONFLICT}，不能靠先查后插（并发注册会双双通过）。 */
    Credential insert(Credential credential);

    Credential update(Credential next, long expectedVersion);
}
