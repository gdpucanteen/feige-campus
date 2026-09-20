# docs/ 目录索引

> **阅读原则**：本目录下除 `operations/` 与 `admin-api.md` 外，其余文件均为**历史时间点快照**（审计报告 / 进度评分 / 产品对标），其中的编译错误数、测试数量、断链数、评分、P0 清单等**不代表当前状态**。当前事实以代码与 [`operations/`](./operations/) 为准；两轮全库审计的原始报告在仓库根目录 [`audit-findings/`](../audit-findings/)。历史文件不删除、不改正文，仅在此处标注。

---

## 1. 当前事实（持续维护）

| 文档 | 内容 | 维护约定 |
|---|---|---|
| [operations/RELEASE-AND-ROLLBACK.md](./operations/RELEASE-AND-ROLLBACK.md) | 发布与回滚手册：Compose 蓝绿脚本参数、K8s 双轨道、健康检查、RabbitMQ 队列重建窗口、破坏性默认值披露、失败预案 | 改动 `scripts/blue-green-*.sh`、`k8s/`、`RabbitMQConfig` 时同步 |
| [operations/DATABASE-MIGRATIONS.md](./operations/DATABASE-MIGRATIONS.md) | 数据库迁移说明：V1~V54 清单、动态 DDL 幂等模式、`rollback/U*` 约定、`docker/mysql/init` 与 Flyway 边界、Sharding 迁移四步 | 新增 `V*.sql` 时补一行 |
| [operations/KNOWN-ISSUES-AND-OPS.md](./operations/KNOWN-ISSUES-AND-OPS.md) | 已知问题与运维事项：密钥轮换、`PAYMENT_DLX`/`TRANSFER_RECONCILE` 人工补偿 SOP、对账缺口、队列/ES/Sharding 运维、教务 HTTPS 强制默认、AI 资源点换算、未修问题登记簿 | 修复/新增已知问题时更新第 10 节 |
| [admin-api.md](./admin-api.md) | 管理端接口清单：23 个 `controller/admin` Controller 全量表格 + 3 个同前缀根包 Controller + 用户反馈管理接口 + 权限模型现状 | 新增/修改管理端接口时同步，或用 `scripts/export-openapi.sh` 导出比对 |
| [operations/V2-RELEASE-CHECKLIST.md](./operations/V2-RELEASE-CHECKLIST.md) | **V2 专用**上线检查清单：代码/契约/迁移三类门禁、能力开关逐条决策、拓扑与凭据、观察窗口 6 条停写判据、签核表；含三条一票否决（SKIP 不算 PASS） | 每次切换前执行并填"本轮实测"列；门禁命令变了同步改 |
| [operations/V2-OPERATIONS.md](./operations/V2-OPERATIONS.md) | **V2 专用**运维手册（按症状查）：426/401 混淆、拒绝式缓存、`CAPABILITY_NOT_CONFIGURED`、事件 `memory` 缺省、孤儿 durable_job、共用 `~/.m2`、CRLF 脚本、限流按调用方归集、交付面已知缺口登记表 | 每轮踩到新坑就加一条"症状 → 一步确认"，不写"重启试试" |
| [operations/V2-RECOVERY-DRILL.md](./operations/V2-RECOVERY-DRILL.md) | **V2 专用**恢复演练：`node scripts/v2/recovery-drill.mjs` 的 MySQL 全量+PITR、Redis AOF、RabbitMQ 拓扑重建三段真演练，含变异检验与本轮实测输出 | 每次演练后把脚本输出归档到 `audit-evidence/w8/`；判据变化必须同时改脚本 |

## 2. 仍然有效的规范类文档

| 文档 | 内容 | 备注 |
|---|---|---|
| [开发规范手册.md](./开发规范手册.md) | 分层 / CAS / Redis 空值检查 / 事务等编码规范 | 止于 2026-08；两轮审计固化的新规则（DTO 收口、afterCommit 远程调用、仅人工补偿类型、枚举状态码单一权威、IGNORE_TABLES 白名单）见 `audit-findings/` 各修复节，尚未增补入手册 |
| [code-review-checklist.md](./code-review-checklist.md) | Code Review 清单 | 有效 |
| [bug-prevention-guide.md](./bug-prevention-guide.md) / [bug-prevention-guide-test-supplement.md](./bug-prevention-guide-test-supplement.md) | Bug 根因分析与防护手册（含测试工程篇） | 有效，案例引用的行号可能已漂移 |
| [bug-root-cause-analysis.md](./bug-root-cause-analysis.md) / [bug-rootcause-and-prevention.md](./bug-rootcause-and-prevention.md) | 早期根因分析与预防方案 | 内容与上两份部分重叠，保留存档 |
| [P3-长期架构演进方案.md](./P3-长期架构演进方案.md) | 长期架构演进方向 | 规划类，非现状描述 |

## 3. 历史审计与进度快照（仅存档）

按时间倒序。"状态注记"列说明该文档结论与当前代码的关系（依据 `audit-findings/docs-audit.md` A 表核对）。

| 日期 | 文档 | 性质 | 状态注记 |
|---|---|---|---|
| 2026-09-06 | [论坛功能PM审查报告-2026-09-06.md](./论坛功能PM审查报告-2026-09-06.md) | 论坛功能 PM 审查（P0 十项断链 + P1/P2） | **P0 十项已于 09-07~09-09 批次全部修复**（投票面板、审核状态码、板块详情页、私密可见范围、图片机审回调、人审队列消费、推荐流、版主 UI、热帖库、话题计数回写）；P1/P2 与第七、八节建议仍可作为排期输入 |
| 2026-09-04 | [score-update-2026-09-04.md](./score-update-2026-09-04.md) | 92/100 评分与"最后 8 分"阻塞项 | 之后又发生五轮修复 + 两轮全库审计与修复，评分未再更新；阻塞项余量以 `KNOWN-ISSUES-AND-OPS.md` 第 10 节为准 |
| 2026-09-04 | [remediation-progress-2026-09-04.md](./remediation-progress-2026-09-04.md) | 66/100 整改进度 | 已被 score-update 取代 |
| 2026-09-04 | [pm-industry-benchmark-review-2026-09-04.md](./pm-industry-benchmark-review-2026-09-04.md) | PM 行业对标 | 产品视角，非现状缺陷清单 |
| 2026-09-03 | [p0-remediation-progress-2026-09-03.md](./p0-remediation-progress-2026-09-03.md) | 49/100 P0 进度与发布门禁 | 已被 remediation-progress / score-update 取代 |
| 2026-09-03 | [authoritative-audit-report-2026-09-03.md](./authoritative-audit-report-2026-09-03.md) | "权威审查报告" | **机器证据已失效**："feige-web 编译失败 11 处 / vue-tsc 3148 行错误 / 后端 0 测试文件"等结论均已被推翻（当前 `mvn test` 全量通过、admin/mini Vitest 千级用例、编译与 vue-tsc 清零）；P1-08 等条目不再成立 |
| 2026-09-03 | [complete-bug-inventory-2026-09-03.md](./complete-bug-inventory-2026-09-03.md) | 全量缺陷清单（源码证据版） | 同上，作为历史清单保留；已修/未修请以 `audit-findings/` 二轮复审与 `KNOWN-ISSUES-AND-OPS.md` 为准 |
| 2026-09-03 | [authoritative-remediation-plan-2026-09-03.md](./authoritative-remediation-plan-2026-09-03.md) | 重构与修复计划 | 计划已大部分执行 |
| 2026-09-03 | [migration-localization-and-score-2026-09-03.md](./migration-localization-and-score-2026-09-03.md) | 迁移/本地化专项审查 | 其第三节"迁移残留 10 条"部分仍有参考价值（`ADD COLUMN IF NOT EXISTS` 兼容边界、V25 锁表），已收编到 `DATABASE-MIGRATIONS.md` |
| 2026-09-03 | [pm-product-audit-2026-09-03.md](./pm-product-audit-2026-09-03.md) | 产品经理与行业基线审查 | 产品视角 |
| 2026-09-03 | [industry-leading-product-roadmap-2026-09-03.md](./industry-leading-product-roadmap-2026-09-03.md) | 行业领先改造路线图 | 规划类 |
| 2026-08 | [论坛功能对标与下一步建议.md](./论坛功能对标与下一步建议.md) | 论坛对标 | 产品视角 |
| 2026-08 | [二手交易对标闲鱼-全面差距分析与改进建议.md](./二手交易对标闲鱼-全面差距分析与改进建议.md) | 二手对标闲鱼 | 产品视角；二手 P0 差距的最新版在 `audit-findings/pm-secondhand.md`，V34 已落地其 P0-6/P0-8/P0-9 |
| 2026-08-16 | [code-review-report.md](./code-review-report.md) | 全维度代码审查报告（283KB） | **早期快照**，其中假 CRUD、PII 暴露等大量结论已被五轮修复 + 两轮审计推翻 |

## 4. 仓库根目录的历史报告

| 文档 | 日期 | 状态注记 |
|---|---|---|
| [../AUDIT-REPORT.md](../AUDIT-REPORT.md) | 2026-08-15 | 早期全维度审计快照，结论大量过期 |
| [../AUDIT-REPORT-JAVA.md](../AUDIT-REPORT-JAVA.md) | 2026-08-16 | 早期 Java 侧审计快照，结论大量过期 |
| [../覆盖率提升报告.md](../覆盖率提升报告.md) | 2026-09-07（未纳入 git 跟踪） | 覆盖率提升过程记录；覆盖率工具脚本在 `scripts/jacoco-*.cjs` |

## 5. 两轮全库审计原始报告（`audit-findings/`）

| 文件 | 内容 |
|---|---|
| [docs-audit.md](../audit-findings/docs-audit.md) | 文档审计：A 表（过时）/ B 表（缺失）/ C 表（建议）+ 上线检查清单草案 + 文档更新方案。本目录 `operations/` 三份文档与 `admin-api.md` 即按其 B-02/B-03/B-04/B-05 建立 |
| `r01-common.md` ~ `r19-infra.md` | 一轮按模块只读审查（common / content / social / user / payment-mq / errand-trade / op-course-rating / ai-config / web-controllers / web-infra / admin-views / admin-core / mini-* / packages / infra） |
| `v2-d1-common-web.md` ~ `v2-d5-mini.md` | 二轮：对一轮修复 diff 的交叉复审（只报新引入问题与未修对的项） |
| `pm-secondhand.md` / `pm-editor.md` / `pm-social-errand.md` / `pm-ai-schedule-misc.md` | 产品视角 P0/P1/P2 差距清单 |
| `dead-code.md` | 死代码扫描 |

## 6. superpowers/

`superpowers/plans/`、`superpowers/specs/` 为开发过程中的计划与规格草稿，属工作档，不作为现状依据。

---

## 变更记录

| 日期 | 内容 |
|---|---|
| 2026-09-09 | 首版索引；建立 `operations/` 与 `admin-api.md`；为历史报告加状态注记 |
| 2026-09-13 | 同步 V44 用户反馈闭环：`admin-api.md` 增加 `FeedbackController` 接口契约，当前事实索引补充反馈管理入口 |
| 2026-09-14 | 同步 V45/V46 二手议价幂等、用户语言偏好持久化、统一未读数、WebSocket 已读一致性、板块详情 NOT_FOUND、热词限流和身份证明图片上传竞态修复；迁移索引更新到 V46 |
