package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import java.util.List;

/** 预览只读取本动作实际依赖的已登记事实。所有查询均以认证租户定界。 */
public interface ErrandImpactReadPort {
    /** The source lock precedes the errand lock, matching source invalidation writers. */
    void lockSource(long tenant, PublicId sourceId);
    /** 收益操作先锁骑手，匹配接单的骑手→订单锁序。 */
    void lockRider(long tenant, PublicId rider);
    /** Current locking reads participate in the caller's UnitOfWork. */
    ErrandImpactReadPort forExecution();
    record AccessRoot(boolean fundsArrived, boolean riderCompensation) {}
    AccessRoot accessRoot(long tenant, PublicId order);
    record Dispute(String id, String status, long version) {}
    record Source(String id, Money feeShare, String paymentId, Money payment, String payerId) {}
    record Command(String kind, Money amount, String payer, String payee, String state) {}
    record Observed(String settlement, Money posted, boolean domainReceipt) {}
    Dispute dispute(long tenant, PublicId order, String kind);
    Source source(long tenant, PublicId order, boolean sourceTicket, boolean advance);
    String riderAccount(long tenant, PublicId rider, String currency);
    Command command(long tenant, PublicId order, String eventId);
    Observed observed(long tenant, PublicId order, String eventId, String currency);
}
