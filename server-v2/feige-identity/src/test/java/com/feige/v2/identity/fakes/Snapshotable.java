package com.feige.v2.identity.fakes;

/**
 * 内存替身的可快照状态。
 *
 * <p>供 {@link SnapshotUnitOfWork} 在 {@code inTransaction} 失败时把状态恢复成进入边界前的样子，
 * 从而在不起 Docker/真库的前提下验证"多步写失败 → 第一步被回滚"。真库的物理回滚语义由
 * {@code JooqUnitOfWork}/{@code JooqUnitOfWorkTest} 负责，本接口只让应用层边界可观测。
 *
 * <p>快照对象必须是不共享的深拷贝（行映射按值复制新 map），否则恢复时会拿到已被后续写污染的引用。
 */
public interface Snapshotable {

    /** 取当前状态的独立快照；对象进边界前调用一次。 */
    Object snapshotState();

    /** 用 {@link #snapshotState()} 取回的快照覆盖当前状态；只在回滚路径调用。 */
    void restoreState(Object state);
}
