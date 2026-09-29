package com.feige.v2.commerce.port;

import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.kernel.id.PublicId;

/**
 * 争议/售后事实仓储端口。订单行只镜像"当前争议"的最小事实（状态/发起者/时刻），
 * 本表保留描述、结论、处理人等完整明细；同一订单同一类别只有一条（UNIQUE order_id+kind）。
 */
public interface ErrandDisputeRepository {

    boolean insert(ErrandOrder.Dispute dispute, PublicId orderId, long tenantId, String kind);

    /**
     * 裁决更新：结论文本与处理人只进本表。谓词是 {@code status='OPEN'} 而不是版本号——
     * 明细行的版本调用方不可知，"只有打开中的争议可被裁决"就是正确的互斥条件；
     * 返回 false 表示争议已被并发裁决，调用方翻译成 CONFLICT。
     */
    boolean update(ErrandOrder.Dispute dispute, PublicId orderId, long tenantId, String kind,
                   PublicId resolvedBy);

    Optional<ErrandOrder.Dispute> find(long tenantId, PublicId orderId, String kind);

    /** 详情投影（含描述与结论文本）：聚合镜像不带文本，后台详情从这里读。 */
    Optional<DisputeDetail> findDetail(long tenantId, PublicId orderId, String kind);

    /**
     * 用户档案投影（E09）：该用户在本校发起过的争议/售后条数（含已结）。
     * 租户 + {@code opened_by} 两把锁同时进 {@code WHERE}；"发起过几次争议"是档案事实，
     * 不按状态收窄——结掉的历史也是这个用户履约画像的一部分。
     */
    int countOpenedBy(long tenantId, PublicId openedBy);


    record DisputeDetail(ErrandOrder.Dispute dispute, String kind, PublicId resolvedBy) {
    }
}
