package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;
import com.feige.v2.commerce.domain.policy.SecondhandTradeTiming;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手议价时限的租户级配置（运营后台自助填写，V182）。
 *
 * <p>fail-closed：读取抛错必须让调用失败，不得静默回落默认值——否则一次库故障就会把运营设过的
 * 24/2 小时悄悄改回代码常量，买卖双方看到的有效期与后台显示的不再是同一件事。
 */
public interface SecondhandTradeTimingRepository {

    Optional<SecondhandTradeTiming> find(long tenantId);

    default Optional<Snapshot> findVersioned(long tenantId) {
        return find(tenantId).map(value -> new Snapshot(value, 0));
    }

    default boolean saveVersioned(long tenantId, SecondhandTradeTiming timing, PublicId updatedBy,
                                  Instant at, long expectedVersion) {
        Optional<Snapshot> current = findVersioned(tenantId);
        if ((current.map(Snapshot::revision).orElse(0L)) != expectedVersion) { return false; }
        save(tenantId, timing, updatedBy, at);
        return true;
    }

    record Snapshot(SecondhandTradeTiming timing, long revision) { }

    void save(long tenantId, SecondhandTradeTiming timing, PublicId updatedBy, Instant at);
}

