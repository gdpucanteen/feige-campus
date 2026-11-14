package com.feige.v2.commerce.fakes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandSellerDebtRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * V177 欠款台账的测试替身：内存即可覆盖"幂等记账 / 未清偿汇总 / 冲销"。
 *
 * <p>替身刻意保留实现里的关键语义，否则测试会替 bug 兜底：
 * {@link Debts#record} 对同单只抬金额、不抹已冲销。
 */
public final class SellerDebtFakes {

    private SellerDebtFakes() {
    }


    public static final class Debts implements SecondhandSellerDebtRepository {
        private final List<DebtRecord> rows = new ArrayList<>();

        @Override
        public DebtRecord record(DebtRecord debt) {
            Optional<DebtRecord> existing = find(debt.tenantId(), debt.orderId());
            if (existing.isEmpty()) {
                rows.add(debt);
                return debt;
            }
            // 同 (tenant, order) 只留一条：重投抬金额、已冲销额保留。
            DebtRecord merged = existing.get().maxOf(debt.amount(), debt.updatedAt());
            rows.remove(existing.get());
            rows.add(merged);
            return merged;
        }

        @Override
        public Optional<DebtRecord> find(long tenantId, PublicId orderId) {
            return rows.stream()
                    .filter(row -> row.tenantId() == tenantId && row.orderId().equals(orderId))
                    .findFirst();
        }

        @Override
        public Money outstandingByWallet(long tenantId, PublicId walletAccountId, String currency) {
            return sum(rows.stream()
                    .filter(row -> row.tenantId() == tenantId && row.walletAccountId().equals(walletAccountId))
                    .toList());
        }

        @Override
        public Money outstandingBySeller(long tenantId, PublicId sellerId, String currency) {
            return sum(rows.stream()
                    .filter(row -> row.tenantId() == tenantId && row.sellerId().equals(sellerId))
                    .toList());
        }

        @Override
        public DebtRecord settle(long tenantId, PublicId orderId, Money amount, Instant at) {
            DebtRecord existing = find(tenantId, orderId).orElseThrow();
            DebtRecord settled = existing.withRecovered(existing.recovered().add(amount), at);
            rows.remove(existing);
            rows.add(settled);
            return settled;
        }


        /** 未清偿余额（本金 − 已冲销），只对还挂着债的行求和。 */
        private static Money sum(List<DebtRecord> records) {
            long minor = 0;
            for (DebtRecord record : records) {
                minor += record.outstanding().minor();
            }
            return Money.ofCnyMinor(minor);
        }

        public int size() {
            return rows.size();
        }
    }

}
