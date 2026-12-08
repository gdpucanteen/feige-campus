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

    /**
     * 当前骑手已合格（ACCEPTED）的证据数，供策略满足性判定与自动完结资格评估。
     *
     * <p>按 {@code uploaded_by = riderId} 收窄：中转交接后旧骑手提交的照片不能满足新骑手的阶段门槛
     * （证据行是不可变历史，删不得，但也不能替新人充数）。
     */
    int countAccepted(long tenantId, PublicId orderId, ErrandEvidenceStage stage, PublicId riderId);

    /** 计算当前骑手本阶段占用快照张数的记录（PENDING + ACCEPTED）；REJECTED/EXPIRED 可补拍。 */
    default int countPendingOrAccepted(long tenantId, PublicId orderId, ErrandEvidenceStage stage, PublicId riderId) {
        return (int) findByOrder(tenantId, orderId, stage).stream()
                .filter(row -> row.uploadedBy().equals(riderId))
                .filter(row -> row.status() == com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus.PENDING
                        || row.status() == com.feige.v2.commerce.domain.errand.ErrandEvidenceStatus.ACCEPTED)
                .count();
    }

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

    /**
     * 扫描仍停留 {@code PENDING} 的证据（ER-4 审核回写的输入侧）。
     *
     * <p>为什么需要它：证据在提交时按媒体当时的审核事实定状态——媒体尚未过审就落 {@code PENDING}。
     * 此后媒体审核（机器或人工）出结论时，<b>没有任何回写点</b>把证据从 {@code PENDING} 推进到
     * {@code ACCEPTED}/{@code REJECTED}。结果是 REQUIRED 策略下证据永远不满足门槛、订单卡死，
     * 且 {@code REJECTED} 这个状态在证据表里永不出现。
     *
     * <p>与 {@link #scanExpiredParticipants(Instant, int)} 同类：系统级扫描，<b>刻意不带 tenant_id
     * 谓词</b>，租户归属由返回行自身的 {@code tenantId} 携带，回写的 CAS 里仍带 {@code tenant_id}。
     * 按 {@code created_at} 升序（先提交的先回写），带 {@code limit} 分批，避免一次扫全表。
     */
    List<ErrandEvidence> scanPending(int limit);
}
