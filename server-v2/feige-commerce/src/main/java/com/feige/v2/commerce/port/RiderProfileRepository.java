package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderSelfService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 骑手档案仓储端口（{@code errand_rider_profile}）。
 *
 * <p><b>端口里没有写平台半区的方法，这是本文件最重要的一行契约</b>：
 * {@link #insert} 只收 {@link RiderSelfService}（不含资质等级/审批/停用字段，类型里就没有），
 * {@link #compareAndSet} 只改自助五列。V1 的越权面就是自助更新接口连 qualification_level 一起收，
 * 只要端口不接受那两个字段，用例层与适配器就都没有"顺手写回"的可能。
 *
 * <p>与 {@code RiderEligibilityPort} 的分工：那个端口只做<b>判定</b>（每次接单/每次补偿重放都要重跑），
 * 本端口只做<b>存取</b>。把判定塞进仓储会让"接单校验"与"看档案"走两条不同的事实路径。
 */
public interface RiderProfileRepository {

    /**
     * 按 (骑手, 租户) 读取整行档案：租户谓词在 SQL 里，而不是读回来再比——
     * 读回来再比会让"A 校的骑手档案在 B 校被读到"成为可探测差异。
     */
    Optional<RiderProfile> findByRider(long tenantId, PublicId riderId);

    /**
     * 自助建档。实现必须把资质半区写成"最低资质 + 未审批 + 未停用"，
     * 主键冲突（该用户已有平台侧档案行）返回 false，由调用方改走 {@link #compareAndSet}。
     */
    boolean insert(RiderSelfService selfService);

    /**
     * 自助改档的 CAS。
     *
     * <p>谓词是 {@code account_id = ? AND tenant_id = ? AND version = ?} 再叠加
     * <b>派生态守卫</b>：{@code expectedState} 由 {@code approved_at}/{@code suspended_until} 在
     * {@code stateEvaluatedAt} 那一刻推出，实现必须把同一组条件拼进 WHERE。
     * 这样"我读到的是待审档案"之后管理员刚点了审批、或刚把人停用时，本次写入会失败而不是
     * 把过期的状态判断带进新值里。状态本身仍不落库（见 {@link RiderProfile#stateAt}）。
     *
     * @param stateEvaluatedAt 调用方读取档案、推出 {@code expectedState} 所用的时刻
     */
    boolean compareAndSet(RiderSelfService next, RiderProfile.State expectedState, long expectVersion,
                          Instant stateEvaluatedAt);

    /**
     * 管理端骑手列表的分页读取（{@code GET /api/v2/admin/errand/riders}）。
     *
     * <p>租户谓词在 SQL 里；{@code state} 是派生条件的 SQL 翻译（与 {@link #compareAndSet} 的
     * stateGuard 同一语义：待审 = {@code approved_at IS NULL}，停用 = 停用期未过，
     * 可接单 = 已审批且停用期已过），{@code null} 表示不过滤。keyset 游标钉在
     * {@code account_id}（主键、稳定）；排序恒为 {@code account_id} 升序。
     * 读取时刻的状态判定用调用方传入的 {@code stateEvaluatedAt}，与单档读取同一口径。
     */
    CursorPage<RiderProfile> findAdminPage(long tenantId, RiderProfile.State state,
                                           Instant stateEvaluatedAt, String cursor, int limit);
}
