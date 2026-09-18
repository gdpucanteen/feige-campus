package com.feige.v2.money.domain.ledger;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 不可变账本分录：账本只有"追加"和"红冲"两种语义，任何 update/delete 都不存在。
 *
 * <p>不变量（构造即校验，违反就是编程错误）：
 * <ul>
 *   <li>{@code businessEventId} 是全局唯一幂等键，同一业务事实的补发只会命中同一批分录；</li>
 *   <li>{@code amount} 恒为正数，方向由 {@code direction} + 账户性质表达，避免符号二义；</li>
 *   <li>{@code balanceAfter} 是这条分录写完后的槽位余额，必须非负，且与上一条构成连续链；</li>
 *   <li>{@code reversalOf} 只在红冲分录上非空，指向被冲销的原分录，原分录永远保留。</li>
 * </ul>
 */
public record LedgerEntry(
        PublicId entryId,
        String businessEventId,
        int sequenceNo,
        long tenantId,
        PublicId accountId,
        LedgerDirection direction,
        LedgerBalanceSlot slot,
        Money amount,
        Money balanceAfter,
        LedgerSourceType sourceType,
        PublicId sourceId,
        Instant occurredAt,
        PublicId operatorId,
        PublicId reversalOf) {

    public LedgerEntry {
        Objects.requireNonNull(entryId, "entryId");
        requireBusinessEventId(businessEventId);
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(balanceAfter, "balanceAfter");
        Objects.requireNonNull(sourceType, "sourceType");
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        // operatorId 允许为空：渠道回调 / worker 触发的分录没有"人"，此时由 businessEventId 与审计事实溯源。
        if (sequenceNo < 0) {
            throw new IllegalArgumentException("分录序号不得为负");
        }
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_MISMATCH.of("分录必须落在具体租户内: " + tenantId);
        }
        if (amount.isNegative()) {
            throw ErrorCode.LEDGER_IMBALANCE.of("分录金额必须为正，方向由 debit/credit 表达: " + amount);
        }
        if (balanceAfter.isNegative()) {
            throw ErrorCode.LEDGER_INSUFFICIENT_BALANCE.of(
                    "分录会使余额变为负数: " + accountId + " " + slot + " -> " + balanceAfter);
        }
        if (!balanceAfter.currency().equals(amount.currency())) {
            throw ErrorCode.LEDGER_IMBALANCE.of("分录金额与余额快照币种不一致");
        }
    }

    static void requireBusinessEventId(String businessEventId) {
        if (businessEventId == null || businessEventId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("账本分录必须携带 businessEventId 幂等键");
        }
        if (businessEventId.length() > 160) {
            throw ErrorCode.VALIDATION_FAILED.of("businessEventId 超长: " + businessEventId.length());
        }
    }

    public AccountSlot slotKey() {
        return new AccountSlot(accountId, slot);
    }

    public boolean isReversal() {
        return reversalOf != null;
    }

    /** 该分录对账户余额的作用（带符号），用于余额链推进与钱包投影。 */
    public Money delta(AccountNature nature) {
        boolean increases = nature.increasesWith(direction);
        return increases ? amount : amount.negate();
    }

    /** 幂等比对用的规范化文本：同一 businessEventId 重放时内容必须与此完全一致。 */
    public String canonicalForm() {
        return accountId + "|" + slot + "|" + direction + "|" + amount.currency() + ":" + amount.minor()
                + "|" + sourceType + "|" + sourceId;
    }

    /** 红冲时由原分录派生的反向腿；余额快照在重建分录时按当时的链重新计算。 */
    LedgerLeg toReversalLeg() {
        return new LedgerLeg(accountId, direction.opposite(), slot, amount,
                LedgerSourceType.REVERSAL, entryId, entryId);
    }
}
