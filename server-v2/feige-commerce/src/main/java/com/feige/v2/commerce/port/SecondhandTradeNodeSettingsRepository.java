package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手交易节点时限的租户级配置（运营后台自助填写，V183）。
 *
 * <p>fail-closed：读取抛错必须让调用失败，不得静默回落默认值——否则一次库故障就会把运营设过的
 * 兜底等待/举证时限悄悄改回代码常量，后台显示与实际判定不再是同一件事。
 */
public interface SecondhandTradeNodeSettingsRepository {

    Optional<SecondhandTradeNodeSettings> find(long tenantId);

    default Optional<Snapshot> findVersioned(long tenantId) {
        return find(tenantId).map(value -> new Snapshot(value, 0));
    }

    default boolean saveVersioned(long tenantId, SecondhandTradeNodeSettings settings, PublicId updatedBy,
                                  Instant at, long expectedVersion) {
        Optional<Snapshot> current = findVersioned(tenantId);
        if ((current.map(Snapshot::revision).orElse(0L)) != expectedVersion) { return false; }
        save(tenantId, settings, updatedBy, at);
        return true;
    }

    record Snapshot(SecondhandTradeNodeSettings settings, long revision) { }

    void save(long tenantId, SecondhandTradeNodeSettings settings, PublicId updatedBy, Instant at);
}
