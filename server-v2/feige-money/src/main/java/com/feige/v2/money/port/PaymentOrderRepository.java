package com.feige.v2.money.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;

/**
 * 支付订单仓储。写入一律"条件更新 + version"，因此并发回调/关单/退款只有一方成功。
 */
public interface PaymentOrderRepository {

    Optional<PaymentOrder> findById(PublicId orderId);

    default PaymentOrder requireById(PublicId orderId) {
        return findById(orderId).orElseThrow(
                () -> ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + orderId));
    }

    Optional<PaymentOrder> findByChannelTransaction(PaymentChannel channel, String channelTransactionId);

    /**
     * 落库新订单。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code CONFLICT} 订单号重复
     */
    PaymentOrder insert(PaymentOrder order);

    /**
     * 条件更新：仅当库中版本仍是 {@code expectedVersion} 且状态仍与迁移前一致时生效。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code OPTIMISTIC_LOCK_CONFLICT}
     */
    PaymentOrder save(PaymentOrder order, long expectedVersion);

    /** 供超时关单 worker 使用：仍未支付且已过期的订单。 */
    List<PublicId> findExpiredPayable(Instant now, int limit);

    /**
     * 某租户在半开区间 [from, to) 内收款成功的订单（对账导入侧用：账单日 D 的对账对象
     * 是"D 当天 paidAt 落库"的订单——渠道账单缺失一单时差异才找得回来）。
     *
     * <p><b>必须支持 keyset 分页</b>：单租户单日收款单数没有业务上限，只取前 limit 条会让
     * 超出部分的订单永远不进对账，"渠道漏一单"这种最危险的差异恰恰只能靠本地兜底发现。
     * 排序固定为 {@code (paid_at, id)} 升序；下一页用上一页最后一条的
     * {@code afterPaidAt + afterId} 续取，首页两者都为 {@code null}。
     *
     * @param afterPaidAt  上一页最后一条的 paidAt；与 afterOrderId 必须同时为 null 或同时非 null
     * @param afterOrderId 上一页最后一条的订单号
     */
    List<PaymentOrder> findPaidBetween(long tenantId, Instant from, Instant to,
                                       Instant afterPaidAt, PublicId afterOrderId, int limit);

    CursorPage<PaymentOrder> findByUser(long tenantId, PublicId userId, String cursor, int pageSize);

    /**
     * 同一业务订单（bizType+bizId）名下尚未终结（非 final 态）的支付单，
     * 受理闸用它拒绝重复下单（fullaudit-20261006 D-FA-012）。bizId 为 null 的业务
     * （部分充值形态）不在查询范围。
     */
    List<PaymentOrder> findLiveByBiz(long tenantId, String bizType, PublicId bizId);
}
