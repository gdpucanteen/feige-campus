package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.Account;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 账号仓储端口（实现在 feige-infrastructure）。
 *
 * <p>CAS 契约：{@link #update(Account, long)} 必须以 {@code WHERE account_id = ? AND version = ?} 落库，
 * 影响行数为 0 时抛 {@link ErrorCode#OPTIMISTIC_LOCK_CONFLICT}。领域方法的"读—改—写"若无此约束，
 * 两个管理员并发封禁/解封会以后写覆盖先写。
 */
public interface AccountRepository {

    Optional<Account> findById(PublicId accountId);

    /** 登录链路只有凭据 ID（由 identifier 查得），需要反查账号以判定状态与归属学校。 */
    Optional<Account> findByCredentialId(PublicId credentialId);

    Account insert(Account account);

    Account update(Account next, long expectedVersion);

    /** 管理端按学校翻页；游标是上一页最后一条的 accountId，禁止 offset 分页。 */
    CursorPage<Account> listByTenant(long tenantId, PublicId afterAccountId, int limit);

    /** 已到期的限时封禁（status=DISABLED 且 banned_until <= now）：自动解封任务只处理这批。 */
    List<Account> findExpiredBans(Instant now, int limit);
}
