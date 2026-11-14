package com.feige.v2.commerce.fakes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.feige.v2.commerce.port.SecondhandPayoutHoldRepository;
import com.feige.v2.commerce.port.SecondhandPayoutHoldSettingsRepository;
import com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/** 售后冻结的两个仓储的测试替身：内存即可覆盖"天数配置 / 入冻 / 到期解冻 / 汇总"四条行为。 */
public final class PayoutHoldFakes {

    private PayoutHoldFakes() {
    }

    public static final class Settings implements SecondhandPayoutHoldSettingsRepository {
        private final Map<Long, SecondhandPayoutHoldSettings> rows = new HashMap<>();

        @Override
        public Optional<SecondhandPayoutHoldSettings> find(long tenantId) {
            return Optional.ofNullable(rows.get(tenantId));
        }

        @Override
        public void save(long tenantId, SecondhandPayoutHoldSettings settings, PublicId updatedBy, Instant at) {
            rows.put(tenantId, settings);
        }
    }

    public static final class Holds implements SecondhandPayoutHoldRepository {
        private final List<Entry> rows = new ArrayList<>();

        @Override
        public void record(HoldRecord record) {
            // 同 (tenant, order) 覆盖写：放款重投必须只留一条。
            rows.removeIf(row -> row.record.tenantId() == record.tenantId()
                    && row.record.orderId().equals(record.orderId()));
            rows.add(new Entry(record));
        }

        @Override
        public Money heldFor(long tenantId, PublicId walletAccountId) {
            long minor = 0;
            for (Entry row : rows) {
                HoldRecord record = row.record;
                if (record.tenantId() != tenantId || !record.walletAccountId().equals(walletAccountId)) {
                    continue;
                }
                if (row.releasedAt != null) {
                    continue;
                }
                minor += record.amount().minor();
            }
            return Money.ofCnyMinor(minor);
        }

        @Override
        public List<HoldRecord> dueOrders(Instant now) {
            List<HoldRecord> due = new ArrayList<>();
            for (Entry row : rows) {
                if (row.releasedAt == null && !now.isBefore(row.record.holdUntil())) {
                    due.add(row.record);
                }
            }
            return due;
        }

        @Override
        public int releaseOne(long tenantId, PublicId orderId, Instant now) {
            for (Entry row : rows) {
                if (row.releasedAt == null && row.record.tenantId() == tenantId
                        && row.record.orderId().equals(orderId) && !now.isBefore(row.record.holdUntil())) {
                    row.releasedAt = now;
                    return 1;
                }
            }
            return 0;
        }

        @Override
        public java.util.Map<PublicId, Instant> holdUntilOf(long tenantId,
                                                           java.util.Collection<PublicId> orderIds) {
            java.util.Map<PublicId, Instant> out = new java.util.LinkedHashMap<>();
            for (Entry row : rows) {
                if (row.releasedAt != null || row.record.tenantId() != tenantId) {
                    continue;
                }
                if (orderIds.contains(row.record.orderId())) {
                    out.put(row.record.orderId(), row.record.holdUntil());
                }
            }
            return out;
        }

        public Optional<HoldRecord> find(long tenantId, PublicId orderId) {
            return rows.stream().filter(row -> row.record.tenantId() == tenantId
                            && row.record.orderId().equals(orderId))
                    .map(row -> row.record).findFirst();
        }

        public int size() {
            return rows.size();
        }

        private static final class Entry {
            private final HoldRecord record;
            private Instant releasedAt;

            private Entry(HoldRecord record) {
                this.record = record;
            }
        }
    }
}
