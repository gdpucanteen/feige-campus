package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdSlot;

/**
 * {@code ad_slot} 仓储端口（V7）。
 *
 * <p>列对应：{@code id / tenant_id / placement / creative_ciphertext / target_url / start_at / end_at /
 * impressions_cap / state / version}。投放位计数的读模型是 {@code stats_counter}，
 * 端口这里只提供"当前在投"的读取与 CAS 更新，曝光累加走 {@link StatsCounterGateway}。
 */
public interface AdSlotRepository {

    boolean insert(AdSlot slot);

    Optional<AdSlot> findById(PublicId id);

    boolean update(AdSlot slot, long expectedVersion);

    /** 指定投放位当前时间在区间内且状态可投的素材。 */
    List<AdSlot> listLive(long tenantId, String placement, Instant now, int limit);

    Optional<AdSlot> findByPlacementAndId(long tenantId, String placement, PublicId id);
}
