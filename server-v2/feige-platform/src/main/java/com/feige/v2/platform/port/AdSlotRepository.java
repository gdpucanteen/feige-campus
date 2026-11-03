package com.feige.v2.platform.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdSlot;

/**
 * {@code ad_slot} 仓储端口（V7）。
 *
 * <p>列对应：{@code id / tenant_id / placement / creative_ciphertext / target_url / start_at / end_at /
 * impressions_cap / state / version}。本端口只提供管理端 CRUD 与状态 CAS；
 * 读者侧"当前在投"读取与曝光累加（V-12）已按休眠面删除，{@code impressions_cap}
 * 仅作为配置事实随行读写，不存在曝光计数路径。
 */
public interface AdSlotRepository {

    boolean insert(AdSlot slot);

    Optional<AdSlot> findById(PublicId id);

    boolean update(AdSlot slot, long expectedVersion);
}
