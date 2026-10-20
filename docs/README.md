# docs/ 目录索引

> **阅读原则**：V2-only 的当前事实以代码、`scripts/v2/`、`docker-v2/`、`k8s-v2/` 和本目录的 V2 运维文档为准。旧应用的发布、迁移、已知问题和管理端清单仅保留为历史快照，不是 V2 上线依据。其余审计报告 / 进度评分 / 产品对标也都是历史时间点快照，文中的编译错误数、测试数量、断链数、评分和 P0 清单不代表当前状态。历史文件不删除、不改正文，仅在此处标注。

---

## 1. 当前事实（持续维护）

| 文档 | 内容 | 维护约定 |
|---|---|---|
| [operations/V2-RELEASE-CHECKLIST.md](./operations/V2-RELEASE-CHECKLIST.md) | **V2 当前上线检查清单**：代码/契约/迁移门禁、能力开关、拓扑与凭据、停写观察窗口、恢复与告警证据；SKIP 不算 PASS | 每次切换前执行并归档命令、输出和时间戳 |
| [operations/V2-OPERATIONS.md](./operations/V2-OPERATIONS.md) | **V2 专用**运维手册（按症状查）：426/401 混淆、拒绝式缓存、`CAPABILITY_NOT_CONFIGURED`、事件 `memory` 缺省、孤儿 durable_job、共用 `~/.m2`、CRLF 脚本、限流按调用方归集、交付面已知缺口登记表 | 每轮踩到新坑就加一条"症状 → 一步确认"，不写"重启试试" |
| [operations/V2-RECOVERY-DRILL.md](./operations/V2-RECOVERY-DRILL.md) | **V2 专用**恢复演练：`node scripts/v2/recovery-drill.mjs` 的 MySQL 全量+PITR、Redis AOF、RabbitMQ 拓扑重建三段真演练，含变异检验与本轮实测输出 | 每次演练后把脚本输出归档到 `audit-evidence/w8/`；判据变化必须同时改脚本 |
| [跑腿工程执行文档-2026-10-13.md](./跑腿工程执行文档-2026-10-13.md) | **跑腿专项执行文档 + §22 全模块审查/修复整合台账**：跑腿分阶段计划、状态机/责任矩阵，以及当前整改轮次的 P0/P1 看板与分模块验证读数 | 每完成一项 P0/P1 回填 §22.3 状态并附证据路径；读数须带命令与时点，非 staging 证据须注明 |
| [全模块PM深度审查与行业对标执行总册-2026-10-14.md](./全模块PM深度审查与行业对标执行总册-2026-10-14.md) | **全模块 PM 审查 · 行业对标 · 执行总册**：各板块成熟度、全局 P0/P1/P2 汇总、本轮已执行修复与验证记录 | 完成修复后回填第 10 章状态列并附 E3/E4 证据路径；未实测项保留在发布阻断清单 |
| [architecture-v2/LOWCODE-EDITOR.md](./architecture-v2/LOWCODE-EDITOR.md) | **低代码页面编辑器（V3）**：能力总览、协议件与同步测试、画布/预览通道开发调试、已知边界与缺口台账（素材库列表/修订历史等需后端立项项） | 编辑器能力或协议消费方式变化时同步更新；缺口关闭后移出台账 |
| [architecture-v2/REALTIME.md](./architecture-v2/REALTIME.md) | **V2 实时通道（WS）**：端点与子协议鉴权、帧协议与去重口径、客户端兜底策略、部署侧升级位配置；发送仍走 REST 幂等链路 | 帧协议/鉴权/部署路径变化时同步更新；staging 实测后回填验证记录 |
| [operations/V2-PAYMENT-GO-LIVE.md](./operations/V2-PAYMENT-GO-LIVE.md) | **支付托管真渠道接入 Runbook**（2026-10-06）：商户凭据清单、回调/退款/对账链路、staging 放量前置 | 真实渠道凭据接入与 staging 验证后回填结论；未验证项不得写成已可用 |
| [operations/V2-PRELAUNCH-INSPECTION-PLAN.md](./operations/V2-PRELAUNCH-INSPECTION-PLAN.md) | **上线前全面检查方案**：逐模块功能验收 + 缺陷清查 + 产品对标，与发布清单互补 | 每个模块检查按模板留证据；结论回填本文件与发布签核 |
| [operations/V2-RELEASE-SMOKE-V77-V80.md](./operations/V2-RELEASE-SMOKE-V77-V80.md) | **V77–V80 迁移发布冒烟清单**（staging 一次性人工/脚本冒烟） | 每次 staging 迁移到新 head 后按步执行；不符即停并回填结果 |
| [operations/V2-LOWCODE-REBUILD-PLAN.md](./operations/V2-LOWCODE-REBUILD-PLAN.md) | **全页面低代码改造方案**：28 个硬编码页面的改造范围、里程碑与验收口径 | 规划类；随改造进度更新里程碑，不把计划状态当已交付 |
| [operations/RELEASE-AND-ROLLBACK.md](./operations/RELEASE-AND-ROLLBACK.md) | **历史归档：旧应用发布手册**，不适用于 V2 | 不再维护；V2 只看上面三份 V2 手册 |
| [operations/DATABASE-MIGRATIONS.md](./operations/DATABASE-MIGRATIONS.md) | **历史归档：旧应用迁移手册**，不适用于 V2 | V2 迁移以 `server-v2/feige-bootstrap/src/main/resources/db/migration/` 和 `check-v2-migrations.mjs` 为准 |
| [operations/KNOWN-ISSUES-AND-OPS.md](./operations/KNOWN-ISSUES-AND-OPS.md) | **历史归档：旧应用运维事项**，不适用于 V2 | V2 缺口只记录在 V2 运维手册和发布清单 |
| [admin-api.md](./admin-api.md) | **历史归档：旧应用管理端接口清单** | V2 管理端契约以 `packages/api-contract/openapi.yaml` 为准 |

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

## 4. 根目录历史报告归档（2026-10-20 已迁入 `audit-findings/`）

以下报告原散落在仓库根目录，易被误当当前证据；2026-10-20 治理后统一迁入 `audit-findings/` 并加首行历史标注。引用其结论前先对照其审查时点与当前 HEAD 的差距。

> **当前权威审计报告**：[`audit-report/feige-campus-全维度审查报告-2026-10-20.html`](../audit-report/feige-campus-全维度审查报告-2026-10-20.html)；
> 风险登记与处置口径见 [`audit-report/report-source.md`](../audit-report/report-source.md)。下方报告均为历史快照，不得作为发布/整改依据。

| 文档 | 审查时点 | 状态注记 |
|---|---|---|
| [../audit-findings/AUDIT-REPORT.md](../audit-findings/AUDIT-REPORT.md) | 2026-08-15 | 早期全维度审计快照，结论大量过期 |
| [../audit-findings/AUDIT-REPORT-JAVA.md](../audit-findings/AUDIT-REPORT-JAVA.md) | 2026-08-16 | 早期 Java 侧审计快照，结论大量过期 |
| [../audit-findings/覆盖率提升报告.md](../audit-findings/覆盖率提升报告.md) | 2026-09-07 | 覆盖率提升过程记录（已纳入 git 跟踪；2026-10-20 由根目录迁入本目录）。原索引所指 `scripts/jacoco-*.cjs` **已不存在**；当前覆盖率口径：前端 `pnpm test`（`apps/*/vitest.config.ts` 的 coverage thresholds），后端 JaCoCo 见 `server-v2/pom.xml` 插件配置（阈值闸未接入 CI，见 `audit-report/units/06-测试质量与门禁真实性.md`） |
| [../audit-findings/上线完美度评估与执行报告-2026-09-12.md](../audit-findings/上线完美度评估与执行报告-2026-09-12.md) | 2026-09-12 | 渗透修复批次前的上线完美度快照 |
| [../audit-findings/H5功能深度检查报告-2026-10-12.md](../audit-findings/H5功能深度检查报告-2026-10-12.md) | 2026-10-12 | H5 专项深检快照 |
| [../audit-findings/二手闲置功能深度检查报告-2026-10-12.md](../audit-findings/二手闲置功能深度检查报告-2026-10-12.md) | 2026-10-12 | 二手闲置专项深检快照 |
| [../audit-findings/兼容性与测试深度审计-2026-10-13.md](../audit-findings/兼容性与测试深度审计-2026-10-13.md) | 2026-10-13 | 兼容性与测试专项快照 |
| [../audit-findings/论坛板块与私信IM深度检查报告-2026-10-13.md](../audit-findings/论坛板块与私信IM深度检查报告-2026-10-13.md) | 2026-10-13 | 论坛板块/私信 IM 专项快照 |
| [../audit-findings/论坛功能质量审计报告-2026-10-14.md](../audit-findings/论坛功能质量审计报告-2026-10-14.md) | 2026-10-14 | 论坛功能质量快照；最新口径以跑腿/总册执行文档与 audit-evidence/ 为准 |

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
| 2026-10-18 | 索引补两份执行文档（跑腿工程执行文档 2026-10-13、全模块 PM 深度审查与行业对标执行总册 2026-10-14）；同步 CI 触发分支/最小权限、`assert-surefire-ran` skip 上限收紧为 0、OBSERVABILITY §7 现读数字、EXECUTION-STATUS 历史快照标注 |
| 2026-10-20 | 历史报告治理：9 份原根目录审计报告迁入 `audit-findings/` 并加首行历史标注，§4 建立完整索引并指向当前权威 audit-report；§1 补 4 份现行 operations 文档；修正 §4 失效的 `scripts/jacoco-*.cjs` 引用；同步手册快照时效与行号引用纠偏 |
