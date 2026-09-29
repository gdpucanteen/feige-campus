package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealRow;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 跑腿分层 SLA 救援任务 + 风险误判申诉（6.2 / 6.4）。
 *
 * <p>SLA 任务的不变量：
 * <ul>
 *   <li>同单同类型只有一个任务（{@code uk_sla_task_dedupe} 是最终裁决）：重复告警
 *       find-existing 原样返回既有行（幂等），并发同告警由 insert 冲突兜底后再查一次；</li>
 *   <li>层内升级只能升不能降（WARN→BREACH→CRITICAL，比较以 {@link ErrandSlaLayer#rank} 为准），
 *       推进走 {@code row_version} CAS；</li>
 *   <li>OPEN→DONE/CANCELLED 是终态迁移：已 DONE 的任务再关 = CONFLICT，救援处置不重放。</li>
 * </ul>
 *
 * <p>申诉的不变量：
 * <ul>
 *   <li>一单一申诉（{@code uk_risk_appeal_order}）：同单已有申诉行（无论结论）再提交 = CONFLICT，
 *       翻案之后不得重复申诉；</li>
 *   <li>裁决 PENDING→UPHELD（维持高风险）/OVERTURNED（误判翻案）走 CAS，并发裁决单胜；
 *       本服务只记录结论——风险列的改写仍走 {@code ErrandApplicationService.markRisk} 的
 *       既有审批与审计通道，不在裁决路径里隐式带一笔。</li>
 * </ul>
 */
public class ErrandSlaTaskService {

    private final ErrandSlaTaskRepository tasks;
    private final ErrandRiskAppealRepository appeals;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public ErrandSlaTaskService(ErrandSlaTaskRepository tasks, ErrandRiskAppealRepository appeals,
                                TimeProvider time, UnitOfWork unitOfWork) {
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.appeals = Objects.requireNonNull(appeals, "appeals");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    /** 建任务结果：{@code deduped=true} 表示同单同类型已有任务，返回的就是既有行。 */
    public record Opened(SlaTaskRow task, boolean deduped) {
    }

    // ------------------------------------------------------------------ SLA 任务写用例

    /**
     * 开任务：同单同类型已存在 → 原样返回既有任务（幂等，不覆盖层级/截止/处理人——
     * 重复告警不得把别人刚升上去的层打回去）。
     */
    public Opened openTask(long tenantId, PublicId orderId, ErrandSlaTaskKind kind, ErrandSlaLayer layer,
                           Instant dueAt, PublicId owner, PublicId creator) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(layer, "layer");
        return unitOfWork.inTransaction(() -> {
            Optional<SlaTaskRow> existing = tasks.findByDedupe(tenantId, orderId, kind);
            if (existing.isPresent()) {
                return new Opened(existing.get(), true);
            }
            Instant now = time.now();
            SlaTaskRow row = new SlaTaskRow(PublicId.random(), tenantId, orderId, kind, layer, owner,
                    dueAt, SlaTaskStatus.OPEN, null, creator, now, now, 1L);
            if (!tasks.insert(row)) {
                // 并发同告警输家：唯一键已裁决，改读既有行——语义与先到者一致。
                SlaTaskRow winner = tasks.findByDedupe(tenantId, orderId, kind)
                        .orElseThrow(() -> ErrorCode.CONFLICT.of("SLA 任务写入冲突且既有行不可见: "
                                + orderId + "/" + kind));
                return new Opened(winner, true);
            }
            return new Opened(row, false);
        });
    }

    /** 层内升级：目标层必须严格高于当前层（只能升不能降），可选顺延截止时刻；CAS 推进。 */
    public SlaTaskRow escalate(long tenantId, PublicId orderId, ErrandSlaTaskKind kind, ErrandSlaLayer layer,
                               Instant dueAt) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(layer, "layer");
        return unitOfWork.inTransaction(() -> {
            SlaTaskRow current = tasks.findByDedupe(tenantId, orderId, kind)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("SLA 任务不存在: " + orderId + "/" + kind));
            Invariant.check(current.status() == SlaTaskStatus.OPEN, ErrorCode.CONFLICT,
                    "只有 OPEN 任务可以升级（当前 " + current.status() + "）");
            Invariant.check(layer.rank() > current.layer().rank(), ErrorCode.CONFLICT,
                    "SLA 层级只能升不能降（当前 " + current.layer() + "，目标 " + layer + "）");
            SlaTaskRow next = new SlaTaskRow(current.id(), tenantId, current.orderId(), current.kind(),
                    layer, current.owner(), dueAt != null ? dueAt : current.dueAt(), current.status(),
                    current.result(), current.createdBy(), current.createdAt(), time.now(),
                    current.rowVersion() + 1);
            Invariant.check(tasks.compareAndSet(next, current.rowVersion()), ErrorCode.CONFLICT,
                    "SLA 任务已被并发修改，请重试");
            return next;
        });
    }

    /** 关单：OPEN→DONE，附处置结论；已 DONE 再关 = CONFLICT。 */
    public SlaTaskRow close(long tenantId, PublicId taskId, String result, PublicId closer) {
        return finish(tenantId, taskId, result, closer, SlaTaskStatus.DONE);
    }

    /** 取消：OPEN→CANCELLED，附结论；终态再动 = CONFLICT。 */
    public SlaTaskRow cancel(long tenantId, PublicId taskId, String result, PublicId closer) {
        return finish(tenantId, taskId, result, closer, SlaTaskStatus.CANCELLED);
    }

    private SlaTaskRow finish(long tenantId, PublicId taskId, String result, PublicId closer,
                              SlaTaskStatus target) {
        Objects.requireNonNull(closer, "closer");
        String text = requireText(result, "result");
        return unitOfWork.inTransaction(() -> {
            SlaTaskRow current = tasks.find(tenantId, taskId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("SLA 任务不存在: " + taskId));
            Invariant.check(current.status() == SlaTaskStatus.OPEN, ErrorCode.CONFLICT,
                    "只有 OPEN 任务可以" + (target == SlaTaskStatus.DONE ? "关闭" : "取消")
                            + "（当前 " + current.status() + "）");
            SlaTaskRow next = new SlaTaskRow(current.id(), tenantId, current.orderId(), current.kind(),
                    current.layer(), current.owner(), current.dueAt(), target, text, current.createdBy(),
                    current.createdAt(), time.now(), current.rowVersion() + 1);
            Invariant.check(tasks.compareAndSet(next, current.rowVersion()), ErrorCode.CONFLICT,
                    "SLA 任务已被并发修改，请重试");
            return next;
        });
    }

    // ------------------------------------------------------------------ SLA 任务读用例

    /**
     * 救援队列翻页：可按状态/层/类型收窄（{@code status=null} = 不限），按 {@code due_at}
     * 升序、NULL 最后；游标与排序事实同源（仓储 keyset 还原）。
     */
    public CursorPage<SlaTaskRow> list(long tenantId, SlaTaskStatus status, ErrandSlaLayer layer,
                                       ErrandSlaTaskKind kind, String cursor, int limit) {
        return tasks.page(tenantId, status, layer, kind, cursor, limit);
    }

    /** 敞开救援队列（不翻页的管理台首屏）：OPEN 按 {@code due_at} 升序、NULL 最后，至多 200 条。 */
    public List<SlaTaskRow> listOpen(long tenantId, ErrandSlaLayer layer, ErrandSlaTaskKind kind) {
        return tasks.page(tenantId, SlaTaskStatus.OPEN, layer, kind, null, 200).items();
    }

    // ------------------------------------------------------------------ 申诉用例

    /** 提交申诉：一单一申诉；同单已有行（无论结论）= CONFLICT（UNIQUE 兜底并发提交）。 */
    public AppealRow fileAppeal(long tenantId, PublicId orderId, PublicId appealedBy, String reason) {
        Objects.requireNonNull(appealedBy, "appealedBy");
        String text = requireText(reason, "reason");
        return unitOfWork.inTransaction(() -> {
            if (appeals.findByOrder(tenantId, orderId).isPresent()) {
                throw ErrorCode.CONFLICT.of("该订单已有申诉记录（一单一申诉，翻案后不得重复申诉）");
            }
            Instant now = time.now();
            AppealRow row = new AppealRow(PublicId.random(), tenantId, orderId, appealedBy, text,
                    AppealStatus.PENDING, null, null, null, now, now, 1L);
            if (!appeals.insert(row)) {
                // 并发提交输家：唯一键已裁决。
                throw ErrorCode.CONFLICT.of("该订单已有申诉记录（并发提交以先到者为准）");
            }
            return row;
        });
    }

    /** 裁决：PENDING→UPHELD/OVERTURNED；CAS 保证并发裁决单胜。 */
    public AppealRow resolveAppeal(long tenantId, PublicId appealId, boolean uphold, String resolution,
                                   PublicId resolver) {
        Objects.requireNonNull(resolver, "resolver");
        String text = requireText(resolution, "resolution");
        return unitOfWork.inTransaction(() -> {
            AppealRow current = appeals.find(tenantId, appealId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("申诉不存在: " + appealId));
            Invariant.check(current.status() == AppealStatus.PENDING, ErrorCode.CONFLICT,
                    "该申诉已被裁决（当前 " + current.status() + "），并发裁决单胜");
            Instant now = time.now();
            AppealRow next = new AppealRow(current.id(), tenantId, current.orderId(), current.appealedBy(),
                    current.reason(), uphold ? AppealStatus.UPHELD : AppealStatus.OVERTURNED, text,
                    resolver, now, current.createdAt(), now, current.rowVersion() + 1);
            Invariant.check(appeals.compareAndSet(next, current.rowVersion()), ErrorCode.CONFLICT,
                    "该申诉已被并发裁决");
            return next;
        });
    }

    public Optional<AppealRow> appealFor(long tenantId, PublicId orderId) {
        return appeals.findByOrder(tenantId, orderId);
    }

    /** 后台申诉列表：按状态收窄（null = 全部），提交时间升序。 */
    public List<AppealRow> listAppeals(long tenantId, AppealStatus status) {
        return appeals.list(tenantId, status);
    }

    /** 待裁决队列（PENDING），提交时间升序。 */
    public List<AppealRow> openAppeals(long tenantId) {
        return appeals.list(tenantId, AppealStatus.PENDING);
    }

    // ------------------------------------------------------------------ 内部

    /** 理由/结论文本闸：与契约 {@code minLength:2/max:500} 同源，服务层再判一遍（防绕过交付层）。 */
    private static String requireText(String raw, String field) {
        if (raw == null || raw.trim().length() < 2 || raw.trim().length() > 500) {
            throw ErrorCode.VALIDATION_FAILED.of(field + " 必填且长度必须落在 2~500");
        }
        return raw.trim();
    }
}
