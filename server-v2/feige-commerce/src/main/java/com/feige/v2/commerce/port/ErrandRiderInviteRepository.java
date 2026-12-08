package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandRiderInvite;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 定向邀约仓储端口。
 *
 * <p>写路径只有 upsert 一种语义：唯一键是 {@code (tenant_id, order_id, rider_id)}，
 * 同一单对同一骑手重复邀约只刷新有效期，不新增行（见 V175 注释）。
 */
public interface ErrandRiderInviteRepository {

    Optional<ErrandRiderInvite> find(long tenantId, PublicId inviteId);

    List<ErrandRiderInvite> listByOrder(long tenantId, PublicId orderId);

    /**
     * 骑手待处理邀约（供骑手端列表）：
     * 只返回 {@code PENDING} + 未过期 + <b>订单还没有骑手</b>的邀约；
     * 订单已被别人接走（或已被我接走）的邀约不再出现——接单事实在订单上，本表不回写。
     */
    List<InboxRow> listPendingForRider(long tenantId, PublicId riderId, Instant now, int limit);

    /** 精确判定指定订单的待回应邀约，不受骑手收件箱分页上限影响。 */
    boolean hasActiveInvite(long tenantId, PublicId orderId, PublicId riderId, Instant now);

    /** 按唯一键写回：不存在则插入，存在则按传入值更新（含 DECLINED→PENDING 的重新邀约）。 */
    void upsert(ErrandRiderInvite invite);

    /**
     * 骑手端列表行：邀约 + 够骑手判断"要不要跑这一趟"的订单事实。
     * 不含发布者手机号与收件地址（ER-10）——那两样仍走接单成功后的联系方式窗口与订单详情。
     */
    record InboxRow(
            ErrandRiderInvite invite,
            String orderNo,
            Money fee,
            Instant serviceWindowStart,
            Instant serviceWindowEnd,
            String pickUpPoint,
            int distanceMeters) {
    }
}
