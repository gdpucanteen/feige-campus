package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 货款售后冻结核销：一次放款记一条，到期解冻。
 *
 * <p>"看得见、提不走"靠这张表实现，不占用余额侧的 FROZEN 槽位——那个槽位是提现过程中的在途资金，
 * 两件事混在一个槽位会让"冻结中"这个数字对不上账（一个在等出账，一个在等售后窗口）。
 *
 * <p>幂等：同一订单重复放款重投（SETTLEMENT_FAILED 重试）只允许有一条核销，按 (tenant, order) 主键覆盖写。
 */
public interface SecondhandPayoutHoldRepository {

    void record(HoldRecord record);

    /**
     * 该钱包账户仍被冻着的合计金额（提现闸门用它算"可提现"）。
     *
     * <p>判据是<b>还没解冻</b>（{@code released_at IS NULL}），不是"还在天数窗口内"：
     * 到了天数但因为有未结仲裁被继续冻着的货款，同样不能提走——否则闸门放行、调度却拒绝解冻，
     * 卖家就能把平台还在替买家扣着的钱先提现。
     */
    Money heldFor(long tenantId, PublicId walletAccountId);

    /**
     * 到点但尚未解冻的核销（{@code released_at IS NULL AND hold_until <= now}）。
     *
     * <p>解冻不能整表 UPDATE：{@code owner} 的口径是"订单彻底完结前不放款"，还有未结仲裁的单必须跳过，
     * 所以先取到期清单，由应用服务逐笔判定后再解冻。
     */
    List<HoldRecord> dueOrders(Instant now);

    /** 单笔解冻（幂等：只解冻仍未解冻的那一行），返回影响行数。 */
    int releaseOne(long tenantId, PublicId orderId, Instant now);

    /**
     * 这一单的冻结核销（有 = 这单的货款已经出过账，担保户对它就空了）。
     *
     * <p>售后退款要用它回答"该从哪个账户出钱"：没出账的单退回担保户，已出账的单只能回冲卖家钱包。
     * {@code releasedAt} 非空只说明冻结窗口已结束，不代表这单没放过款——判"放过款"只看有没有这行。
     */
    Optional<HoldRecord> find(long tenantId, PublicId orderId);

    /**
     * 一批订单的"到账期截止时刻"（V179 只读投影，给订单列表/详情展示）。
     *
     * <p>只回<b>还没解冻</b>的行：解冻之后货款已经是可提现余额，再展示"到账期到某时"就是错的。
     * 一次 IN 查询，禁止在视图映射里逐单点查（一页 20 单会放大成 20 次）。
     */
    java.util.Map<PublicId, Instant> holdUntilOf(long tenantId, java.util.Collection<PublicId> orderIds);

    record HoldRecord(long tenantId, PublicId orderId, PublicId sellerId, PublicId walletAccountId,
                      Money amount, Instant holdUntil, Instant createdAt) {
    }
}
