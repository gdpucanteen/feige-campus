package com.feige.v2.money.domain.wallet;

import com.feige.v2.kernel.money.Money;

/**
 * 钱包读模型的四类变更，全部以"账本分录对 AVAILABLE / FROZEN 两个槽位的净影响"表达。
 *
 * <p>为什么不给 WalletAccount 一套独立的加减逻辑：钱包只是账本投影，投影必须与账本同源，
 * 否则又会出现 V1 的"余额表与流水不一致"。
 */
public enum WalletOperation {

    CREDIT {
        @Override
        public Money availableDelta(Money amount) {
            return amount;
        }
    },
    DEBIT {
        @Override
        public Money availableDelta(Money amount) {
            return amount.negate();
        }
    },
    FREEZE {
        @Override
        public Money availableDelta(Money amount) {
            return amount.negate();
        }

        @Override
        public Money frozenDelta(Money amount) {
            return amount;
        }
    },
    UNFREEZE {
        @Override
        public Money availableDelta(Money amount) {
            return amount;
        }

        @Override
        public Money frozenDelta(Money amount) {
            return amount.negate();
        }
    };

    public abstract Money availableDelta(Money amount);

    public Money frozenDelta(Money amount) {
        return Money.ofMinor(0L, amount.currency());
    }
}
