package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.identity.domain.Credential;
import com.feige.v2.kernel.id.PublicId;

/**
 * 密码凭据仓储端口。
 *
 * <p>实现方注意：{@code password_digest} 列不得出现在任何查询返回值之外的地方
 * （不进 API、不进事件、不进日志）；失败计数与锁定时刻归
 * {@link LoginStateRepository}（{@code principal_login_state}）所有，本端口不得写它们。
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

    /**
     * 成功登录只刷新 {@code last_used_at}：它是访问时刻的记录事实，不是凭据变更，
     * 因此<b>不递增</b> {@code version}——否则两个并发登录会以假乐观锁冲突互踢
     * （HANDOFF §2.1）。行不存在时静默返回（凭据刚被删除的竞态无害）。
     */
    void markUsed(PublicId credentialId, Instant usedAt);
}
