package com.feige.v2.commerce;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandSlaTaskService;
import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealRow;
import com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskRow;
import com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 分层 SLA 救援 + 风险申诉（6.2/6.4）服务级测试：同单同类型去重幂等、层级只升不降、
 * 关单终态冲突、一单一申诉约束、并发裁决单胜。
 */
class ErrandSlaTaskServiceTest {

    private static final long TENANT = 101L;
    private static final long OTHER_TENANT = 202L;
    private static final Instant T0 = Instant.parse("2026-09-29T08:00:00Z");
    private static final PublicId ORDER = PublicId.parse("018f0000-0000-7000-8000-000000000001");
    private static final PublicId ADMIN = PublicId.parse("018f0000-0000-7000-8000-000000000002");
    private static final PublicId OTHER_ORDER = PublicId.parse("018f0000-0000-7000-8000-000000000003");

    private final Map<String, SlaTaskRow> taskStore = new LinkedHashMap<>();
    private final Map<String, AppealRow> appealStore = new LinkedHashMap<>();

    private final ErrandSlaTaskRepository tasks = new ErrandSlaTaskRepository() {
        @Override
        public java.util.List<SlaTaskRow> openForOrders(long tenantId, java.util.List<PublicId> orderIds) {
            return taskStore.values().stream().filter(row -> row.tenantId() == tenantId
                    && row.status() == SlaTaskStatus.OPEN && orderIds.contains(row.orderId())).toList();
        }

        @Override
        public boolean insert(SlaTaskRow row) {
            // (tenant, order, kind) 唯一裁决在 fake 里同样生效
            if (taskStore.values().stream().anyMatch(existing -> existing.status() == SlaTaskStatus.OPEN && existing.tenantId() == row.tenantId()
                    && existing.orderId().equals(row.orderId()) && existing.kind() == row.kind())) {
                return false;
            }
            taskStore.put(row.id().value(), row);
            return true;
        }

        @Override
        public boolean compareAndSet(SlaTaskRow next, long expectRowVersion) {
            SlaTaskRow current = taskStore.get(next.id().value());
            if (current == null || current.rowVersion() != expectRowVersion) {
                return false;
            }
            taskStore.put(next.id().value(), next);
            return true;
        }

        @Override
        public Optional<SlaTaskRow> findSummary(long tenantId, PublicId id) {
            return find(tenantId, id).map(SlaTaskRow::withoutResult);
        }

        @Override
        public Optional<SlaTaskRow> find(long tenantId, PublicId id) {
            return Optional.ofNullable(taskStore.get(id.value())).filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public Optional<SlaTaskRow> findByDedupe(long tenantId, PublicId orderId, ErrandSlaTaskKind kind) {
            return taskStore.values().stream().filter(row -> row.tenantId() == tenantId
                    && row.orderId().equals(orderId) && row.kind() == kind)
                    .sorted(Comparator.comparing(row -> row.status() != SlaTaskStatus.OPEN)).findFirst();
        }

        @Override
        public CursorPage<SlaTaskRow> history(SlaTaskRow anchor, PublicId before, int limit, boolean includeResult) {
            var rows = taskStore.values().stream()
                    .filter(row -> row.tenantId() == anchor.tenantId() && row.orderId().equals(anchor.orderId())
                            && row.kind() == anchor.kind())
                    .filter(row -> before == null || row.id().value().compareTo(before.value()) < 0)
                    .sorted(java.util.Comparator.comparing((SlaTaskRow row) -> row.id().value()).reversed())
                    .limit((long) limit + 1).map(row -> includeResult ? row : row.withoutResult()).toList();
            var items = rows.subList(0, Math.min(rows.size(), limit));
            return CursorPage.of(items, rows.size() > limit ? items.getLast().id().value() : null);
        }

        @Override
        public CursorPage<SlaTaskRow> page(long tenantId, SlaTaskStatus status, ErrandSlaLayer layer,
                                           ErrandSlaTaskKind kind, String cursor, int limit, boolean includeResult) {
            var result = page(tenantId, status, layer, kind, cursor, limit);
            return includeResult ? result : new CursorPage<>(result.items().stream().map(SlaTaskRow::withoutResult).toList(),
                    result.nextCursor(), result.hasMore());
        }

        @Override
        public CursorPage<SlaTaskRow> page(long tenantId, SlaTaskStatus status, ErrandSlaLayer layer,
                                           ErrandSlaTaskKind kind, String cursor, int limit) {
            List<SlaTaskRow> rows = taskStore.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> status == null || row.status() == status)
                    .filter(row -> layer == null || row.layer() == layer)
                    .filter(row -> kind == null || row.kind() == kind)
                    .sorted(Comparator.comparing(SlaTaskRow::dueAt,
                                    Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(row -> row.id().value()))
                    .toList();
            // 简化游标：内存实现按"取游标之后"的线性位置切页（服务级测试不盯 keyset，盯排序与 hasMore）。
            int from = 0;
            if (cursor != null && !cursor.isBlank()) {
                String cursorId = cursor.substring(cursor.indexOf('|') + 1);
                for (int i = 0; i < rows.size(); i++) {
                    if (rows.get(i).id().value().equals(cursorId)) {
                        from = i + 1;
                        break;
                    }
                }
            }
            List<SlaTaskRow> rest = rows.subList(from, rows.size());
            boolean hasMore = rest.size() > limit;
            List<SlaTaskRow> items = hasMore ? new ArrayList<>(rest.subList(0, limit)) : new ArrayList<>(rest);
            String nextCursor = hasMore ? "n|" + items.get(items.size() - 1).id().value() : null;
            return new CursorPage<>(items, nextCursor, hasMore);
        }
    };

    private final ErrandRiskAppealRepository appeals = new ErrandRiskAppealRepository() {
        @Override
        public boolean insert(AppealRow row) {
            if (appealStore.values().stream().anyMatch(existing -> existing.tenantId() == row.tenantId()
                    && existing.orderId().equals(row.orderId()))) {
                return false;
            }
            appealStore.put(row.id().value(), row);
            return true;
        }

        @Override
        public boolean compareAndSet(AppealRow next, long expectRowVersion) {
            AppealRow current = appealStore.get(next.id().value());
            if (current == null || current.rowVersion() != expectRowVersion
                    || current.status() != AppealStatus.PENDING) {
                return false;
            }
            appealStore.put(next.id().value(), next);
            return true;
        }

        @Override
        public Optional<AppealRow> find(long tenantId, PublicId appealId) {
            return Optional.ofNullable(appealStore.get(appealId.value()))
                    .filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public Optional<AppealRow> findByOrder(long tenantId, PublicId orderId) {
            return appealStore.values().stream().filter(row -> row.tenantId() == tenantId
                    && row.orderId().equals(orderId)).findFirst();
        }

        @Override
        public List<AppealSummary> summaries(long tenantId, AppealStatus status) {
            return list(tenantId, status).stream().map(row -> new AppealSummary(row.id(), row.orderId(),
                    row.appealedBy(), row.status(), row.resolvedBy(), row.resolvedAt(),
                    row.createdAt(), row.updatedAt(), row.rowVersion())).toList();
        }

        @Override
        public List<AppealRow> list(long tenantId, AppealStatus status) {
            return appealStore.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> status == null || row.status() == status)
                    .sorted(Comparator.comparing(AppealRow::createdAt))
                    .toList();
        }
    };

    private final ErrandSlaTaskService service =
            new ErrandSlaTaskService(tasks, appeals, TimeProvider.mutable(T0), UnitOfWork.passthrough());

    // ------------------------------------------------------------------ SLA 任务

    @Test
    void duplicateAlertReturnsExistingTaskIdempotently() {
        var first = service.openTask(TENANT, ORDER, ErrandSlaTaskKind.ACCEPT_OVERDUE, ErrandSlaLayer.WARN,
                T0.plusSeconds(3_600), null, ADMIN);
        assertThat(first.deduped()).isFalse();
        assertThat(first.task().status()).isEqualTo(SlaTaskStatus.OPEN);

        // 同单同类型重复告警：同一 id + deduped=true，且不覆盖既有层级/截止/处理人
        var second = service.openTask(TENANT, ORDER, ErrandSlaTaskKind.ACCEPT_OVERDUE, ErrandSlaLayer.CRITICAL,
                T0.plusSeconds(60), ADMIN, ADMIN);
        assertThat(second.deduped()).isTrue();
        assertThat(second.task().id()).isEqualTo(first.task().id());
        assertThat(second.task().layer()).isEqualTo(ErrandSlaLayer.WARN);
        assertThat(second.task().dueAt()).isEqualTo(T0.plusSeconds(3_600));
        assertThat(second.task().owner()).isNull();
        assertThat(taskStore).hasSize(1);

        // 同类型不同单/同单不同类型：互不去重
        assertThat(service.openTask(TENANT, OTHER_ORDER, ErrandSlaTaskKind.ACCEPT_OVERDUE,
                ErrandSlaLayer.WARN, null, null, ADMIN).deduped()).isFalse();
        assertThat(service.openTask(TENANT, ORDER, ErrandSlaTaskKind.LOCATION_STALE, ErrandSlaLayer.WARN,
                null, null, ADMIN).deduped()).isFalse();
        assertThat(taskStore).hasSize(3);
        // 租户隔离：他校同单同类型照样新建
        assertThat(service.openTask(OTHER_TENANT, ORDER, ErrandSlaTaskKind.ACCEPT_OVERDUE,
                ErrandSlaLayer.WARN, null, null, ADMIN).deduped()).isFalse();
    }

    @Test
    void escalationOnlyMovesUpWithinTheLadder() {
        service.openTask(TENANT, ORDER, ErrandSlaTaskKind.DISPUTE_IDLE, ErrandSlaLayer.WARN, null, null, ADMIN);

        var breach = service.escalate(TENANT, ORDER, ErrandSlaTaskKind.DISPUTE_IDLE, ErrandSlaLayer.BREACH,
                T0.plusSeconds(1_800));
        assertThat(breach.layer()).isEqualTo(ErrandSlaLayer.BREACH);
        assertThat(breach.rowVersion()).isEqualTo(2L);
        assertThat(breach.dueAt()).isEqualTo(T0.plusSeconds(1_800));

        // 同层重复升级与降级都被拒（只能升不能降）
        assertThatThrownBy(() -> service.escalate(TENANT, ORDER, ErrandSlaTaskKind.DISPUTE_IDLE,
                ErrandSlaLayer.BREACH, null))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThatThrownBy(() -> service.escalate(TENANT, ORDER, ErrandSlaTaskKind.DISPUTE_IDLE,
                ErrandSlaLayer.WARN, null))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));

        var critical = service.escalate(TENANT, ORDER, ErrandSlaTaskKind.DISPUTE_IDLE,
                ErrandSlaLayer.CRITICAL, null);
        assertThat(critical.layer()).isEqualTo(ErrandSlaLayer.CRITICAL);
        // 未传 dueAt：顺延语义不成立，保留上一次的截止
        assertThat(critical.dueAt()).isEqualTo(T0.plusSeconds(1_800));

        // 任务不存在 → 404
        assertThatThrownBy(() -> service.escalate(TENANT, OTHER_ORDER, ErrandSlaTaskKind.DISPUTE_IDLE,
                ErrandSlaLayer.WARN, null))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("RESOURCE_NOT_FOUND"));
    }

    @Test
    void closeIsTerminalAndConflictsOnReplay() {
        var opened = service.openTask(TENANT, ORDER, ErrandSlaTaskKind.RECEIPT_LOCKED, ErrandSlaLayer.WARN,
                null, null, ADMIN);

        // 结论过短在动手前 400
        assertThatThrownBy(() -> service.close(TENANT, opened.task().id(), "x", ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        assertThat(taskStore.get(opened.task().id().value()).status()).isEqualTo(SlaTaskStatus.OPEN);

        var closed = service.close(TENANT, opened.task().id(), "已联系骑手重新发送收货码", ADMIN);
        assertThat(closed.status()).isEqualTo(SlaTaskStatus.DONE);
        assertThat(closed.result()).isEqualTo("已联系骑手重新发送收货码");
        assertThat(closed.rowVersion()).isEqualTo(2L);

        // 已 DONE 再关 = CONFLICT；取消与升级同样被终态闸住
        assertThatThrownBy(() -> service.close(TENANT, opened.task().id(), "再次关闭", ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThatThrownBy(() -> service.cancel(TENANT, opened.task().id(), "取消", ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThatThrownBy(() -> service.escalate(TENANT, ORDER, ErrandSlaTaskKind.RECEIPT_LOCKED,
                ErrandSlaLayer.BREACH, null))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));

        // CANCELLED 分支 + 不存在的任务 404
        var opened2 = service.openTask(TENANT, OTHER_ORDER, ErrandSlaTaskKind.CUSTOM, ErrandSlaLayer.WARN,
                null, null, ADMIN);
        assertThat(service.cancel(TENANT, opened2.task().id(), "告警误报", ADMIN).status())
                .isEqualTo(SlaTaskStatus.CANCELLED);
        assertThatThrownBy(() -> service.close(TENANT, PublicId.random(), "关一个不存在的任务", ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("RESOURCE_NOT_FOUND"));
    }

    @Test
    void newRoundPreservesClosedTaskAndReusesOnlyTheOpenRound() {
        var kind = ErrandSlaTaskKind.RECEIPT_LOCKED;
        var previous = service.openTask(TENANT, ORDER, kind, ErrandSlaLayer.WARN, T0, ADMIN, ADMIN).task();
        var closed = service.close(TENANT, previous.id(), "contacted rider", ADMIN);
        var next = service.openTask(TENANT, ORDER, kind, ErrandSlaLayer.WARN, T0, null, ADMIN);
        assertThat(next.deduped()).isFalse();
        assertThat(next.task().id()).isNotEqualTo(previous.id());
        assertThat(tasks.find(TENANT, previous.id())).contains(closed);
        assertThat(service.openTask(TENANT, ORDER, kind, ErrandSlaLayer.WARN, T0, null, ADMIN).task())
                .isEqualTo(next.task());
    }

    @Test
    void openQueueOrdersByDueAtAscendingNullsLast() {
        service.openTask(TENANT, ORDER, ErrandSlaTaskKind.ACCEPT_OVERDUE, ErrandSlaLayer.WARN,
                T0.plusSeconds(7_200), null, ADMIN);
        service.openTask(TENANT, OTHER_ORDER, ErrandSlaTaskKind.LOCATION_STALE, ErrandSlaLayer.BREACH,
                T0.plusSeconds(60), null, ADMIN);
        service.openTask(TENANT, PublicId.parse("018f0000-0000-7000-8000-000000000004"),
                ErrandSlaTaskKind.CUSTOM, ErrandSlaLayer.WARN, null, null, ADMIN);
        // 关掉的不进 OPEN 队列
        var done = service.openTask(TENANT, PublicId.parse("018f0000-0000-7000-8000-000000000005"),
                ErrandSlaTaskKind.DISPUTE_IDLE, ErrandSlaLayer.WARN, T0.plusSeconds(1), null, ADMIN);
        service.close(TENANT, done.task().id(), "已处置", ADMIN);

        assertThat(service.listOpen(TENANT, null, null))
                .extracting(SlaTaskRow::kind)
                .containsExactly(ErrandSlaTaskKind.LOCATION_STALE, ErrandSlaTaskKind.ACCEPT_OVERDUE,
                        ErrandSlaTaskKind.CUSTOM);
        assertThat(service.listOpen(TENANT, ErrandSlaLayer.BREACH, null))
                .extracting(SlaTaskRow::kind).containsExactly(ErrandSlaTaskKind.LOCATION_STALE);
        assertThat(service.list(OTHER_TENANT, null, null, null, null, 20).items()).isEmpty();
    }

    // ------------------------------------------------------------------ 风险申诉

    @Test
    void appealIsOnePerOrderEvenAfterOverturn() {
        var filed = service.fileAppeal(TENANT, ORDER, ADMIN, "定位异常是基站漂移，非骑手作弊");
        assertThat(filed.status()).isEqualTo(AppealStatus.PENDING);
        assertThat(service.appealFor(TENANT, ORDER).map(AppealRow::id)).contains(filed.id());

        // 同单第二笔 → CONFLICT（含理由过短的 400 在动手前）
        assertThatThrownBy(() -> service.fileAppeal(TENANT, ORDER, ADMIN, "补充材料再诉一次"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThatThrownBy(() -> service.fileAppeal(TENANT, ORDER, ADMIN, "短"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));

        var overturned = service.resolveAppeal(TENANT, filed.id(), false, "基站漂移成立，风险降级", ADMIN);
        assertThat(overturned.status()).isEqualTo(AppealStatus.OVERTURNED);
        assertThat(overturned.resolvedBy()).isEqualTo(ADMIN);
        assertThat(overturned.resolvedAt()).isNotNull();

        // 翻案之后同单仍不得重复申诉（一单一申诉是硬约束，不是"PENDING 才挡"）
        assertThatThrownBy(() -> service.fileAppeal(TENANT, ORDER, ADMIN, "翻案后再诉"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        // 已裁决的单再裁决 → 单胜语义
        assertThatThrownBy(() -> service.resolveAppeal(TENANT, filed.id(), true, "改判维持", ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));

        assertThat(service.openAppeals(TENANT)).isEmpty();
        assertThat(service.appealFor(OTHER_TENANT, ORDER)).isEmpty();
        assertThat(service.listAppeals(TENANT, AppealStatus.OVERTURNED)).hasSize(1);
        // 不存在的申诉 404
        assertThatThrownBy(() -> service.resolveAppeal(TENANT, PublicId.random(), true, "无此行", ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("RESOURCE_NOT_FOUND"));
    }

    @Test
    void concurrentResolutionHasSingleWinner() {
        var filed = service.fileAppeal(TENANT, ORDER, ADMIN, "高风险判定申诉");
        service.openTask(TENANT, OTHER_ORDER, ErrandSlaTaskKind.ACCEPT_OVERDUE, ErrandSlaLayer.WARN, null,
                null, ADMIN);
        // 模拟并发：第二个裁决者读到的还是 PENDING 快照（row_version 落后），CAS 落败即单胜。
        AppealRow stale = appealStore.get(filed.id().value());
        service.resolveAppeal(TENANT, filed.id(), true, "证据链完整，维持高风险", ADMIN);
        assertThatThrownBy(() -> service.resolveAppeal(TENANT, filed.id(), false, "慢一步的翻案", ADMIN))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThat(appealStore.get(filed.id().value()).status()).isEqualTo(AppealStatus.UPHELD);
        assertThat(appealStore.get(filed.id().value()).resolution()).isEqualTo("证据链完整，维持高风险");
        assertThat(stale.rowVersion()).isEqualTo(1L);
    }
}
