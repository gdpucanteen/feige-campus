package com.feige.v2.commerce.port;

import java.time.Instant;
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

    /**
     * 扫描"过保留期但仍对参与方可见"的证据（P2-34 的输入侧）。
     *
     * <p>谓词是 {@code visibility = 'PARTICIPANTS' AND expires_at IS NOT NULL AND expires_at <= now}。
     * 三个条件缺一不可：
     * <ul>
     *   <li>{@code visibility} 过滤掉已经收窄过的行——没有它，每轮都会重复扫同一批已处理的行，
     *       白做 CAS、白记账，且日志里"本轮处理 N 条"永远不归零；</li>
     *   <li>{@code expires_at IS NOT NULL} 保住历史行（本字段落库前写入的证据没有保留期承诺，
     *       不能当成"已过期"收窄掉）；</li>
     *   <li>跨租户：系统任务没有租户上下文，所以这里<b>刻意不带 tenant_id 谓词</b>——
     *       与 {@code findReclaimable} 同类，返回的是全库到期行。调用方按行内 tenantId 处理即可。
     *       这一条要显式写出来，免得后来者以为漏了租户隔离。</li>
     * </ul>
     *
     * <p>按 {@code expires_at} 升序（最早过期的先处理）。
     */
    List<ErrandEvidence> scanExpiredParticipants(Instant now, int limit);
}
