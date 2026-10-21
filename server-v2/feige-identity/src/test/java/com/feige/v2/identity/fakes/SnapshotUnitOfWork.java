package com.feige.v2.identity.fakes;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 回滚感知的工作单元替身：进入边界时给全部 {@link Snapshotable} 内存替身拍快照，
 * 动作抛异常时按逆序恢复快照并原样上抛；正常返回即"提交"（什么都不做，写早已落在内存里）。
 *
 * <p><b>这不是真事务</b>：它只覆盖单线程内的边界存在性与回滚范围，不能证明并发隔离；
 * 真库的 rollback/afterCommit 语义由 {@code JooqUnitOfWork} 及其测试承担。之所以需要它，
 * 是因为 identity 单测的 {@code UnitOfWork.passthrough()} 没有回滚能力，BUG-02 这类
 * "第二步失败后第一步还在"的缺陷在旧测试里无法显形。
 *
 * <p><b>嵌套语义与生产 {@code JooqUnitOfWork} 对齐</b>：已在事务里时
 * 内层直接加入外层（PROPAGATION_REQUIRED），不再拍第二份快照；{@link #nestedCalls()} 与
 * {@link #maxDepth()} 用于断言"每个用例仍只开一层边界"（BUG-02 修复不依赖嵌套传播）。
 */
public final class SnapshotUnitOfWork implements UnitOfWork {

    private final List<Snapshotable> participants = new ArrayList<>();

    private int depth;
    private List<Object> boundarySnapshot = List.of();

    private int begun;
    private int committed;
    private int failed;
    private int nested;
    private int maxDepth;

    /** 登记一个需要参与回滚的内存替身；返回本实例以便链式装配。 */
    public SnapshotUnitOfWork participate(Snapshotable participant) {
        participants.add(Objects.requireNonNull(participant, "participant"));
        return this;
    }

    /** 只清计数、不影响登记与状态：每个用例在 Arrange 完成后调用，断言只针对被测动作。 */
    public void resetCounters() {
        begun = 0;
        committed = 0;
        failed = 0;
        nested = 0;
        maxDepth = 0;
    }

    @Override
    public <T> T inTransaction(Supplier<T> action) {
        Objects.requireNonNull(action, "action");
        begun++;
        depth++;
        maxDepth = Math.max(maxDepth, depth);
        if (depth > 1) {
            nested++;
            try {
                return action.get();
            } finally {
                depth--;
            }
        }
        boundarySnapshot = takeSnapshots();
        try {
            T result = action.get();
            committed++;
            return result;
        } catch (RuntimeException failure) {
            failed++;
            restoreSnapshots(boundarySnapshot);
            throw failure;
        } finally {
            boundarySnapshot = List.of();
            depth--;
        }
    }

    private List<Object> takeSnapshots() {
        List<Object> snapshots = new ArrayList<>(participants.size());
        for (Snapshotable participant : participants) {
            snapshots.add(participant.snapshotState());
        }
        return snapshots;
    }

    private void restoreSnapshots(List<Object> snapshots) {
        // 逆序恢复与事务日志的 undo 顺序一致；参与方之间互不依赖，顺序只是防御性细节。
        for (int index = participants.size() - 1; index >= 0; index--) {
            participants.get(index).restoreState(snapshots.get(index));
        }
    }

    public int begun() {
        return begun;
    }

    public int committed() {
        return committed;
    }

    public int failed() {
        return failed;
    }

    public int nestedCalls() {
        return nested;
    }

    public int maxDepth() {
        return maxDepth;
    }

    public boolean active() {
        return depth > 0;
    }
}
