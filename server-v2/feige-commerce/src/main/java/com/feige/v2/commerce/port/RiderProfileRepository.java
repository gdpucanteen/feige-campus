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

    // ------------------------------------------------------------------ 平台半区写路径（P0-1）

    /**
     * 管理员审批骑手：落 {@code approved_at}/{@code approved_by} 并推进 {@code version}。
     *
     * <p><b>谓词里带 {@code approved_at IS NULL}</b>，这是"审批"这件事的幂等条件：
     * 已审批的档案再执行一次受影响 0 行，返回 false——重复审批不是"改成新值"，而是"无事可做"。
     * 加上 {@code version = ?} 后，并发的两次审批只有一次能影响行，败方拿不到"我也审批成功了"的假象。
     *
     * <p>这两列<b>只有</b>本方法写：{@link #insert} 与 {@link #compareAndSet} 的 SET 清单里都没有它们，
     * 所以骑手自助路径在任何情况下都改不动审批位——这是 V1 越权面的结构级收口，不依赖任何一处
     * "记得别写"的自觉。
     *
     * @param expectVersion 调用方读档案时拿到的版本号（乐观锁）
     * @return 是否真的完成了审批；false = 行不存在 / 版本已被推进 / 已经审批过
     */
    boolean setApproval(long tenantId, PublicId riderId, PublicId approvedBy, Instant approvedAt,
                        long expectVersion);

    /**
     * 管理员停用或解除停用骑手：落 {@code suspendedUntil}（{@code null} = 解除）。
     *
     * <p>谓词带 {@code approved_at IS NOT NULL}：待审档案没有"停用"这一说——先审批，再停用。
     * 缺了这条守卫，停用会把一条从未审批的档案写成"停用中"，而 {@code stateAt} 对未审批一律返回
     * {@code PENDING}，于是库里躺着一条谁也看不见的停用事实（解除时也无从下手）。
     *
     * @return 是否真的完成了变更；false = 行不存在 / 版本已被推进 / 尚未审批
     */
    boolean setSuspension(long tenantId, PublicId riderId, Instant suspendedUntil, long expectVersion);

    // ------------------------------------------------------------------ 平台半区：驳回与重新审核（P0-1）

    /**
     * 管理员驳回骑手资质：落 {@code denied_at}/{@code denied_by}/{@code denied_reason}，派生态 {@code PENDING → DENIED}。
     *
     * <p><b>谓词带 {@code approved_at IS NULL AND denied_at IS NULL}</b>：驳回只对未审批档案有意义
     * （已审批档案取消资格走 {@code setSuspension}）；且一条已驳回的档案再驳回是空操作——重复驳回返回
     * false 由调用方翻译成 409，而不是"驳回成功"两次，也不会让审计记下一次从未发生的驳回。
     *
     * @return 是否真的完成了驳回；false = 行不存在 / 版本已被推进 / 已审批 / 已驳回
     */
    boolean setDenial(long tenantId, PublicId riderId, PublicId deniedBy, String deniedReason,
                      Instant deniedAt, long expectVersion);

    /**
     * 骑手驳回后重新提交材料 → 清除驳回事实（三列归零），派生态 {@code DENIED → PENDING}（重新审核中）。
     *
     * <p>这是唯一会写平台半区、却由骑手自助动作触发（{@code submitMyRiderEligibility}）的路径——
     * 它只清除"驳回"，动不到审批位，因此"重新提交即申请重新审核"不会发生越权提资质。
     * 谓词带 {@code denied_at IS NOT NULL}：未驳回的档案调它本就 0 行，幂等安全。
     *
     * @return 是否真的清除了驳回；false = 行不存在 / 版本已被推进 / 当前未处于驳回态
     */
    boolean clearDenial(long tenantId, PublicId riderId, Instant clearedAt, long expectVersion);
}
