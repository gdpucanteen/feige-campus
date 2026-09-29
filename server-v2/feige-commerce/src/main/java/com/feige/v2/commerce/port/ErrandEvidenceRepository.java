package com.feige.v2.commerce.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandEvidence;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 阶段证据仓储端口。写路径由应用服务做归属/策略校验后落库；
 * 媒体本体的 ACL 与签名 URL 永远留在媒体上下文，本表只存引用与审核事实。
 */
public interface ErrandEvidenceRepository {

    boolean insert(ErrandEvidence evidence);

    ErrandEvidence update(ErrandEvidence evidence);

    Optional<ErrandEvidence> findById(long tenantId, PublicId evidenceId);

    Optional<ErrandEvidence> findByMedia(long tenantId, PublicId orderId, PublicId mediaId);

    /** 同一媒体被任何订单的证据引用过都算"已复用"：跨订单复用照片是证据造假信号。 */
    boolean existsForMedia(PublicId mediaId);

    List<ErrandEvidence> findByOrder(long tenantId, PublicId orderId, ErrandEvidenceStage stage);

    /** 已合格（ACCEPTED）的证据数，供策略满足性判定与自动完结资格评估。 */
    int countAccepted(long tenantId, PublicId orderId, ErrandEvidenceStage stage);

    CursorPage<ErrandEvidence> scanByReviewStatus(long tenantId, ErrandEvidenceStage stage,
                                                  String reviewStatus, String cursor, int limit);
}
