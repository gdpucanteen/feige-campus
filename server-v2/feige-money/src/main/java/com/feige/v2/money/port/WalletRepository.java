package com.feige.v2.money.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.domain.wallet.WalletOperation;

/**
 * 钱包读模型仓储。
 *
 * <p>{@link #save(WalletAccount, long)} 是唯一的写入通道且必须带 CAS；
 * {@link #firstTimeMutation} 以 {@code (businessEventId, accountId)} 唯一索引给投影变更去重，
 * 保证同一业务事实重放时余额只被投影一次。
 */
public interface WalletRepository {

    Optional<WalletAccount> find(PublicId accountId);

    default WalletAccount require(PublicId accountId) {
        return find(accountId).orElseThrow(
                () -> ErrorCode.RESOURCE_NOT_FOUND.of("钱包读模型不存在: " + accountId));
    }

    Optional<WalletAccount> findByOwner(long tenantId, PublicId ownerId);

    /** 幂等建档：账本账户首次被触达时建立投影。 */
    WalletAccount open(PublicId accountId, long tenantId, PublicId ownerId, String currency, Instant openedAt);

    /**
     * 条件更新。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code OPTIMISTIC_LOCK_CONFLICT}
     */
    WalletAccount save(WalletAccount wallet, long expectedVersion);

    /** @return {@code true} 表示这是该业务事实首次投影到该钱包；{@code false} 表示重复，需跳过增量 */
    boolean firstTimeMutation(PublicId accountId, String businessEventId, WalletOperation operation, Money amount);
}
