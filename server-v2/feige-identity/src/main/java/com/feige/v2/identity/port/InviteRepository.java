package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.InviteCode;
import com.feige.v2.identity.domain.InviteRedemption;
import com.feige.v2.identity.domain.InviteTierAward;
import com.feige.v2.identity.domain.InviterRank;
import com.feige.v2.kernel.id.PublicId;

/**
 * 邀请码 / 邀请兑换 / 邀请阶梯奖励 / 邀请排行榜仓储端口（V133 + V136 + V140，TENANT_OWNED）。
 *
 * <p><b>为什么次数裁决必须是一条条件 UPDATE</b>：{@code max_uses=20} 的码在并发兑换下，
 * 若应用层先读 {@code used_count} 再判断，两个事务会各自读到 19 然后都放行，超发一次。
 * 真裁决只能落在 {@link #claimUse} 的 affected rows 上，预读只用来生成错误消息。
 *
 * <p>兑换行与次数自增必须在同一事务：任一步失败靠回滚把次数还回去，不写补偿代码。
 * 阶梯奖励同理，判重落在 {@link #insertTierAward} 的唯一键上。
 * 排行榜是纯读聚合，没有任何裁决（{@link #rankInviters} 三条读方法都只在 {@code tenant_id}
 * 已钉住的行集上分组，见下面那组方法的注释）。
 */
public interface InviteRepository {

    /** 我的有效码（同校同邀请人至多一张；含已用尽/过期但未作废的 ACTIVE 行）。 */
    Optional<InviteCode> findActiveByInviter(long tenantId, PublicId inviterId);

    /** 按码查（全局唯一；跨校过滤由服务层裁决）。 */
    Optional<InviteCode> findByCode(String code);

    /**
     * 加锁读（V136）：与 {@link #findByCode} 同一行集，但带 {@code FOR UPDATE}。
     *
     * <p>兑换必须用它开头：读视图是在第一条**普通** SELECT 上建立的，先普通读再条件 UPDATE
     * 会让本事务的后续计数停留在"对手事务提交之前"的旧快照上——阶梯达成判定就会偏旧。
     * 唯一键上的等值锁读只锁这一条记录，不锁间隙。
     */
    Optional<InviteCode> lockByCode(String code);

    /** 落码；撞 {@code uk_invite_code}（碰撞）或 {@code uk_invite_active_inviter}（并发建码）返回 false。 */
    boolean insertCode(InviteCode code);

    /** 按版本 CAS 更新（作废/自增后的回写）。 */
    boolean updateCode(InviteCode code, long expectedVersion);

    /**
     * 原子消耗一次：{@code UPDATE invite_code SET used_count = used_count + 1 ...
     * WHERE id=? AND tenant_id=? AND state='ACTIVE' AND used_count < max_uses
     *   AND (expires_at IS NULL OR expires_at > ?)}。返回 true = 本次用掉一次。
     */
    boolean claimUse(PublicId codeId, long tenantId, Instant now);

    /** 落兑换行；撞 {@code uk_invite_invitee}（已被邀请过/并发双击）返回 false。 */
    boolean insertRedemption(InviteRedemption redemption);

    /** 某人被邀请的事实（终身至多一条）。 */
    Optional<InviteRedemption> findRedemptionByInvitee(PublicId inviteeId);

    /**
     * 某邀请人在本校的全部兑换事实，按兑换时间升序（V137 被邀请人进度视图的数据源）。
     * 行数 = 已成功邀请的人数（append-only，无分页必要：上限受码次数约束，量级很小）。
     */
    List<InviteRedemption> listRedemptionsByInviter(long tenantId, PublicId inviterId);

    /** 某邀请人成功邀请的人数。 */
    long countRedemptions(long tenantId, PublicId inviterId);

    /** 某邀请人累计获得的邀请积分。 */
    long sumInviterPoints(long tenantId, PublicId inviterId);

    /**
     * 落一行阶梯达成（V136）；撞 {@code uk_tier_award(tenant_id, account_id, tier)}
     * （这一档已经发过）返回 false。
     *
     * <p>这一档发没发过只能由唯一键裁决：并发兑换下应用层读到的邀请人数可能偏旧，
     * 先查后插会发两遍。返回 false 时调用方必须不发放积分。
     */
    boolean insertTierAward(InviteTierAward award);

    /** 某账号在本校已达成的阶梯，按档位编号升序（视图据此画进度，不再猜）。 */
    List<InviteTierAward> listTierAwards(long tenantId, PublicId accountId);

    /**
     * 本校排行榜前 {@code limit} 行（V140）：窗口内成功邀请人数倒序，同数则先达成者在前。
     *
     * <p>名次不在这里算，也不在这里给：见 {@link InviterRank}。窗口内没有任何兑换时返回空列表。
     */
    List<InviterRank> rankInviters(long tenantId, Instant fromInclusive, int limit);

    /** 某个邀请人在窗口内的成绩；窗口内一次都没邀请成功时返回空（不是 0 人的行）。 */
    Optional<InviterRank> inviterRankOf(long tenantId, PublicId inviterId, Instant fromInclusive);

    /**
     * 窗口内成绩<b>严格大于</b> {@code invitedCount} 的邀请人数——"我的名次"就是它加一。
     *
     * <p>并列同名次（competition ranking）由这个定义直接给出，不需要读全表再在内存里数：
     * 两个人都是 5 人时彼此都不"严格大于"，于是同号。榜单侧用同一套算法在已排序的前
     * {@code limit} 行上就地推名次，两边必须给出同一个数（服务层有回归测试钉住）。
     */
    long countInvitersAbove(long tenantId, long invitedCount, Instant fromInclusive);
}
