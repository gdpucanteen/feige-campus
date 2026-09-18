package com.feige.v2.commerce.port;

import com.feige.v2.commerce.domain.support.StateMove;

/**
 * 状态迁移审计端口。
 *
 * <p>每一次迁移（含当事人自愿动作、系统自动执行、管理员强制操作）都必须留下一条 {@link StateMove}，
 * 管理员动作还必须有审批引用；应用层不存在"可选写审计"的分支，因为审计行与 CAS 更新在同一事务内由
 * 同一个方法产出。
 */
public interface AuditTrailPort {

    void record(StateMove move);
}
