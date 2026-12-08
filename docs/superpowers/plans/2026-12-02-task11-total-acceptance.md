# Task 11 总验收执行清单

> **For agentic workers:** 按既有 Task 11 主 brief 和 `executing-plans` 流程逐项核验；不能把 consumer 静态引用、模拟 provider 或单一切片测试当作整体验收。

**目标：** 完成学校动作准入、个人处分、论坛/交易在途状态、缓存与异步闭环的本地可验证总验收，并明确记录所有需要真实外部环境的边界。

**约束：** 仅使用 V2 后端与 `/api/v2/**`；保留共享工作树现有改动；Maven 仅在 `C:\Users\Admin\AppData\Local\Temp\task-11as-work-20261202\server-v2` 隔离副本执行；本地 Testcontainers 证据不等同 staging/production；JaCoCo 跳过必须明示。

## 验收项

- [x] 复核 93 项 BusinessAction 目录及 79 项 CONFIGURABLE 行为矩阵：完成目录、生产 consumer、入口与已有行为证据的总盘点；静态未命中和未逐入口覆盖分支已在总报告中明确列为后续证据任务，不冒称端到端全覆盖。
- [x] 处分期间跑腿真实支付闭环：对新单/新支付意图施加个人处分，验证新支付重试拒绝；篡改签名回调无资金及事件副作用；合法回调经 Outbox/Rabbit/Inbox 推进订单并幂等，付款通知只写一次。证据：Task 11bd。
- [x] 二手在途支付回调与异步履约：HTTP 回调、Outbox/Rabbit/Inbox、订单状态推进、同 eventId 重投幂等。证据：Task 11bb/11bc。
- [x] 跑腿处分期间既有付款后的取消/退款、既有接单履约、handoff、争议（待确认与售后）。证据：Task 11d/11aj/11ak/11am；真实渠道回调由 Task 11bd 补充。
- [x] 二手处分期间既有订单退款/发货/仲裁举证/确认/return-goods，以及拒绝新交易。证据：Task 11d/11al/11bb/11bc。
- [x] 核验处分/认证/学校策略变化的权限读取面：对已具备真实 Redis/Rabbit/Inbox/HTTP 证据的路径签收，其余搜索、推荐、WS、跨副本等边界已在总报告中保留未验证状态。
- [x] 刷新 Task 11 汇总报告、动作→入口→行为测试映射、证据包 manifest/checksum；复核报告声明与共享源码、Surefire XML、原始日志一致。
- [x] 执行最终相关后端集成与前端/契约/门禁验证；JaCoCo、真实身份源、支付/退款/通知 provider、对象存储、staging/production、跨副本及恢复演练未验证项已登记。
- [x] 完成本 Task 11 总复审并给出本地签收结论；外部环境缺口不宣称完成，详见 `audit-evidence/forum-execution-20261129/task-11-total-acceptance-20261202.md`（2026-12-03 更新版）。

## 2026-12-03 执行收尾

- 本地可执行项已全部完成：后端全量单元测试、仓库级 Docker-backed Integration Test、前端全量测试、类型检查、契约同步、迁移/Schema Catalog、指标、设置消费、时限、i18n、文档索引和 V2-only 门禁均有本轮证据。
- 证据包已刷新并校验：`task-11-total-acceptance-manifest.json` 的 13 个文件全部 SHA256 匹配；未把中断的并发构建日志计入通过证据。
- 流程偏差如实记录：最终 `mvn -B -ntp -Pintegration test` 的成功运行目录是主工作区 `server-v2`，而本计划约束要求 Maven 在隔离副本运行。该轮没有执行 `clean`，之后也未再启动主工作区 Maven；因此集成通过结果保留为本地证据，但隔离副本要求未完全遵守，不隐去这一点。
- 不可由当前工作区替代的项目继续保持未验证：staging/production 部署、真实支付/退款/通知 provider、真实身份源、对象存储/病毒扫描/AI/ES、跨副本与 HA、容量压测、恢复演练和真实两校账号端到端流程。
- 因共享工作树包含其他并行任务改动，本轮没有创建 Git commit；这不影响本地代码和验证结果，但发布前仍需按项目分支/审批流程提交并执行 `V2-RELEASE-CHECKLIST.md`。
