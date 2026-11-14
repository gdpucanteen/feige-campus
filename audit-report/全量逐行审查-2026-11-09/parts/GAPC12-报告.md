# GAPC12 平台 operation/port 尾巴补缺 逐行审查报告（L1）

> 审查范围：`server-v2/feige-platform/src/main/java/com/feige/v2/platform/{operation,port}/`，45 文件 / 636 行（尾巴补缺）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读（尾巴段）45，部分读 0，未读 0；无 no-gap（start 后均有内容）
- 发现：P0 0 / P1 0 / P2 0 / P3 1；A 1 / B 0 / C 0
- 一句话判断：本切片为 operation/port 两层的文件尾巴段（校验辅助方法、record 访问器、接口契约声明），未引入新风险；1 条 P3 注释与实现口径不一致待复核。

## 2. 最致命的 3 条
无 P0/P1/P2。

## 3. 逻辑正确性判读
- **状态机**：尾巴段涉及 `AdminExportJobRepository.ExportJob.expired()`（DONE→EXPIRED 唯一允许离开终态的迁移，line 168-174）和 `PageModel.Release` 工厂方法（published/failed/rolledBack，line 143-155），状态迁移闭合、有前置状态校验，无跳态。
- **并发/幂等/事务**：`PlatformContactConfigService.update`（line 144-153）走 `expectedVersion` 乐观锁 + cache 失效；`ApprovalRepository.markExecuted`（line 52）以 `state='APPROVED'` 作 WHERE 谓词 CAS；`AdminPushTaskRepository.requeue`（line 49）以 leaseToken 比对防并发回收。均正确。
- **金额账务**：尾巴段无金额计算。
- **租户越权**：`AdminReadGateway.TenantScoped.self()`（line 204-206）强制本校、忽略外部传入 schoolId；`OperationApplicationService.requireAdmin`（line 341-345）校验管理员角色。
- **失败态降级**：`AiRecordStore.staleUsages()`（line 79-81）默认返回空列表，注释要求持久化实现必须 override——fail-closed 设计正确。
- **契约**：`PageReleaseRequested` compact 构造（line 440-448）对非 offline 发布强制 schemaChecksum 非空，正确。
- **可观测性**：`EventBacklogProbe`（line 44-50）暴露 stalled jobs / compensation cases / unresolved callbacks 三类积压指标，可观测性到位。

## 4. 功能完备性缺口
无新增缺口（本切片仅补缺尾巴行，主体功能在前序批次已审）。

## 5. findings 明细
### GAPC12-P3-001
- 位置：`server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/OperationApplicationService.java:348-350`
- 问题：Javadoc 写「本校或显式授权的跨校视图」，实现仅 `viewer.activeTenantId() == schoolId`，未见跨校授权分支。
- 影响：若调用方依赖此方法做跨校读取裁决，则跨校授权缺失；但跨校读取可能走 `AdminReadGateway.TenantScoped.contains()` 另一条路径。
- 证据：`return viewer.activeTenantId() == schoolId;`
- 建议：确认跨校读取是否统一走 `TenantScoped`；若是，修正 Javadoc 使其与实现一致；若否，补跨校授权判断。
- 处置：A（改注释或补逻辑，无需产品决策）
- 注：未能确认——本切片仅读 line 341-379 尾巴，未读全文调用点，需 wave2 跨文件数据流复核。

## 6. 覆盖账本摘要
45 文件全部读到末行，无异常。详见 `GAPC12-ledger.csv`。

## 7. 旧结论复核
本切片为补缺尾巴段，不涉及旧结论复核。

## 8. 死代码与半成品清单
无新发现。

## 9. 本次审不出结论的问题
- `canReadSchool` 跨校授权是否缺失：需读 `OperationApplicationService` 全文及调用链确认（归 wave2 跨文件追踪）。

## 10. 自检
- 抽 GAPC12-P3-001 回读 line 348-350：成立（javadoc 与实现确实不一致）。
- ledger 45 行 vs 清单 45 行：一致。
- 无"读目录当读文件"：每个文件均实际打开 Read。
