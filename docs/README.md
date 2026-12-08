# docs/ 目录索引

> **阅读原则**：V2-only 的当前事实以代码、`scripts/v2/`、`docker-v2/`、`k8s-v2/` 和本目录的 V2 运维文档为准。旧应用的发布、迁移、已知问题和管理端清单仅保留为历史快照，不是 V2 上线依据。其余审计报告 / 进度评分 / 产品对标也都是历史时间点快照，文中的编译错误数、测试数量、断链数、评分和 P0 清单不代表当前状态。历史文件不删除、不改正文，仅在此处标注。

---

## 1. 当前事实（持续维护）

| 文档 | 内容 | 维护约定 |
|---|---|---|
| [用户使用手册.md](./用户使用手册.md) | **C 端用户使用手册**：小程序/H5 全功能操作说明（账号/社区/发布/消息/二手/跑腿/钱包/成长权益/收藏举报/帮助 FAQ/状态与规则速查附录），界面用词与 app 内一致；含底栏、发布、订单等 mermaid 流程图 | 界面文案或功能调整时同步更新；变更记入文末变更记录 |
| [管理员使用手册.md](./管理员使用手册.md) | **管理后台使用手册**：菜单树与权限、内容/用户/交易/运营/系统各视图的操作说明、「改了哪里、C 端哪里生效」、fail-closed 行为 | 管理台视图或配置语义变化时同步更新 |
| [operations/V2-RELEASE-CHECKLIST.md](./operations/V2-RELEASE-CHECKLIST.md) | **V2 当前上线检查清单**：代码/契约/迁移门禁、能力开关、拓扑与凭据、停写观察窗口、恢复与告警证据；SKIP 不算 PASS | 每次切换前执行并归档命令、输出和时间戳 |
| [operations/V2-OPERATIONS.md](./operations/V2-OPERATIONS.md) | **V2 专用**运维手册（按症状查）：426/401 混淆、拒绝式缓存、`CAPABILITY_NOT_CONFIGURED`、事件 `memory` 缺省、孤儿 durable_job、共用 `~/.m2`、CRLF 脚本、限流按调用方归集、交付面已知缺口登记表 | 每轮踩到新坑就加一条"症状 → 一步确认"，不写"重启试试" |
| [operations/V2-RECOVERY-DRILL.md](./operations/V2-RECOVERY-DRILL.md) | **V2 专用**恢复演练：`node scripts/v2/recovery-drill.mjs` 的 MySQL 全量+PITR、Redis AOF、RabbitMQ 拓扑重建三段真演练，含变异检验与本轮实测输出 | 每次演练后把脚本输出归档到 `audit-evidence/w8/`；判据变化必须同时改脚本 |
| [校园跑腿优化计划与工程执行手册（2026-11-29）](./superpowers/plans/2026-11-29-campus-errand-optimization.md) | 本轮跑腿专项入口。产品规则、二手联动、PC 调度与配置、低代码装修、S0–S23 执行工序和放行验收在同一份文档内 | 按切片记录实际执行与证据，发布另依 V2 发布清单 |
| [校园跑腿交接通知设计（2026-12-01）](./superpowers/specs/2026-12-01-campus-errand-handoff-notifications-design.md) | S20 交接要约/确认/撤回通知、交接级去重、现有骑手待办入口与验收边界设计 | 实现前由用户审阅确认；外部推送/staging/生产送达另验 |
| [校园跑腿交接通知实施计划（2026-12-01）](./superpowers/plans/2026-12-01-campus-errand-handoff-notifications.md) | 交接通知与去重补片的 TDD 实施步骤、定向验证命令和证据要求 | 按任务记录实际 RED/GREEN 与隔离验证；不得把本地测试描述为外部推送送达 |
| [跑腿工程执行文档-2026-10-13.md](./跑腿工程执行文档-2026-10-13.md) | 前一轮跑腿责任矩阵与 §22 全模块审查台账。供追溯既有实现和历史用例 | 本轮跑腿工作按 11 月 29 日手册执行。原 §22 跨模块台账保留其自身用途 |
| [全模块PM深度审查与行业对标执行总册-2026-10-14.md](./全模块PM深度审查与行业对标执行总册-2026-10-14.md) | **全模块 PM 审查 · 行业对标 · 执行总册**：各板块成熟度、全局 P0/P1/P2 汇总、本轮已执行修复与验证记录 | 完成修复后回填第 10 章状态列并附 E3/E4 证据路径；未实测项保留在发布阻断清单 |
| [architecture-v2/LOWCODE-EDITOR.md](./architecture-v2/LOWCODE-EDITOR.md) | **低代码页面编辑器（V3）**：能力总览、协议件与同步测试、画布/预览通道开发调试、已知边界与缺口台账（素材库列表/修订历史等需后端立项项） | 编辑器能力或协议消费方式变化时同步更新；缺口关闭后移出台账 |
| [architecture-v2/REALTIME.md](./architecture-v2/REALTIME.md) | **V2 实时通道（WS）**：端点与子协议鉴权、帧协议与去重口径、客户端兜底策略、部署侧升级位配置；发送仍走 REST 幂等链路 | 帧协议/鉴权/部署路径变化时同步更新；staging 实测后回填验证记录 |
| [operations/V2-PAYMENT-GO-LIVE.md](./operations/V2-PAYMENT-GO-LIVE.md) | **支付托管真渠道接入 Runbook**（2026-10-06）：商户凭据清单、回调/退款/对账链路、staging 放量前置 | 真实渠道凭据接入与 staging 验证后回填结论；未验证项不得写成已可用 |
| [operations/V2-LAUNCH-GUIDE.md](./operations/V2-LAUNCH-GUIDE.md) | **真上线操作指引**（2026-10-28）：小程序提审与隐私申报清单、微信后台订阅模板×6 申请与管理后台填写、环境变量 fail-closed 行为、H5 域名/HTTPS/构建注入、协议占位替换、当日检查清单与已知缺口 | 配置项或 fail-closed 行为变化时同步；缺口关闭后从 §7 移出台账 |
| [operations/V2-PRELAUNCH-INSPECTION-PLAN.md](./operations/V2-PRELAUNCH-INSPECTION-PLAN.md) | **上线前全面检查方案**：逐模块功能验收 + 缺陷清查 + 产品对标，与发布清单互补 | 每个模块检查按模板留证据；结论回填本文件与发布签核 |
| [operations/V2-RELEASE-SMOKE-V77-V80.md](./operations/V2-RELEASE-SMOKE-V77-V80.md) | **V77–V80 迁移发布冒烟清单**（staging 一次性人工/脚本冒烟） | 每次 staging 迁移到新 head 后按步执行；不符即停并回填结果 |
| [operations/V2-LOWCODE-REBUILD-PLAN.md](./operations/V2-LOWCODE-REBUILD-PLAN.md) | **全页面低代码改造方案**：28 个硬编码页面的改造范围、里程碑与验收口径 | 规划类；随改造进度更新里程碑，不把计划状态当已交付 |
| [operations/V2-LOWCODE-PUBLISH-SYNC.md](./operations/V2-LOWCODE-PUBLISH-SYNC.md) | **低代码装修发布 → 运行时同步验收**：schema 直查库无缓存 vs 页面皮肤/导航 10s TTL 的两条生效语义、runtime 前后对照、端上 `didShow` 判据与失败分诊 | 每次改低代码发布链路或缓存 TTL 时同步；真机/H5 视觉验收另行归档 |
| [论坛工程执行文档-2026-10-13.md](./论坛工程执行文档-2026-10-13.md) | **论坛专项执行文档**：论坛分阶段计划与整改台账（与跑腿工程执行文档同系列） | 每完成一项整改回填状态并附证据路径 |
| [匿名功能PM审查与工程执行文档-2026-11-01.md](./匿名功能PM审查与工程执行文档-2026-11-01.md) | **匿名发帖/评论专项**：现状盘点（匿名骨架已落地）、PM 审查决策（D1–D15）、QQ 式随机昵称+预设头像 persona 方案、治理联动（揭示→禁言/拉黑真实账号）与 P0–P5 分阶段执行计划 | 每完成一阶段回填 §7 状态并附证据路径；词池/头像 key 变更须同步 §3.2/§3.3 与契约枚举 |
| [校园论坛产品与PC运营优化计划-2026-11-29.md](./校园论坛产品与PC运营优化计划-2026-11-29.md) | **校园论坛产品与 PC 运营优化计划**（2026-11-29 产品评审稿），涵盖普通浏览与发帖、回复和通知、作者自助、校园身份与申诉、单行热帖的采纳排期及学校运营 | 产品规划与源码走查，附学生端简约度、双校隔离与分阶段验收标准 |
| [校园论坛V2工程执行手册-2026-11-29.md](./校园论坛V2工程执行手册-2026-11-29.md) | **校园论坛 V2 工程执行手册**：按批次安排投稿与回复、校园热帖、板块与通知、认证治理、零钱调账及校级运营交付 | 依章节分配工程工单，并逐批登记跨端验收和证据 |
| [superpowers/plans/2026-12-02-task11-total-acceptance.md](./superpowers/plans/2026-12-02-task11-total-acceptance.md) | **Task 11 总验收执行清单**：学校动作准入、个人处分、论坛/交易在途状态、缓存与异步闭环的本地总验收 | 2026-12-03 本地可执行范围已签收；真实 provider、目标环境和恢复证据仍按发布清单补齐 |
| [operations/V2-EXTERNAL-BLOCKERS.md](./operations/V2-EXTERNAL-BLOCKERS.md) | **V2 外部阻断项人工执行手册**（R-01/R-02/R-03/R-04/R-05/R-09/R-13）：需真实外部凭据或人工介入才能关闭的阻断项与处置步骤 | 每关闭一项回填状态与证据路径；新增外部依赖阻断时登记 |
| [operations/ERRAND-V4-RELEASE-BASELINE.md](./operations/ERRAND-V4-RELEASE-BASELINE.md) | **跑腿履约 V4 发布基线**（Task 0.2，2026-09-29 冻结）：默认值与依赖约束、角色权限矩阵、手机号/定位/证据生命周期、验收用例与阻断清单 | 签字未完成前只能标"开发完成"，不得宣布生产就绪；配置或权限矩阵变化须回填并重新冻结 |
| [operations/ERRAND-V4-RESCUE-RUNBOOK.md](./operations/ERRAND-V4-RESCUE-RUNBOOK.md) | **跑腿 V4 救援 Runbook**：后台人工处置手册（入口：管理后台「跑腿工作台」`/v2/errand`） | 处置入口或状态机变化时同步 |
| [operations/ERRAND-V4-TRACEABILITY.md](./operations/ERRAND-V4-TRACEABILITY.md) | **跑腿 V4 需求覆盖矩阵**（E01–E12）：需求 → 实现/测试/证据映射 | 每关闭一条需求回填证据路径 |
| [operations/ERRAND-V4-CODEBASE-INVENTORY.md](./operations/ERRAND-V4-CODEBASE-INVENTORY.md) | **跑腿 V4 代码盘点与变更地图**（Task 0.1）：端点/存储/契约/前端消费点位盘点 + R1–R10 风险登记 | 冻结时点快照；大重构后复核点位漂移 |
| [operations/ERRAND-V4-FEE-SHARING-DESIGN.md](./operations/ERRAND-V4-FEE-SHARING-DESIGN.md) | 跑腿费收取规则。商品选择承担方、买家合票、卖家包邮首趟垫付、取货分界与终止补偿 | 按正文标记的已定规则及最后生效修订核对，尤其是 §4、§10–11、§12.25–12.27。运行状态需当轮验证 |
| [FEIGE-CAMPUS-V2-MASTER-EXECUTION-PLAN.md](./FEIGE-CAMPUS-V2-MASTER-EXECUTION-PLAN.md) | **V2 全量重写主执行文档**（V2-MASTER-2026-09-18）：自述"唯一有效的工程执行基线"，收编架构评审/全量整改/P0 安全/页面构建器/发布门禁计划 | 2026-09-18 整理时点文档；分域现状以对应 V2 手册与执行文档为准，冲突时分域现行文档与代码优先 |
| [operations/RELEASE-AND-ROLLBACK.md](./operations/RELEASE-AND-ROLLBACK.md) | **历史归档：旧应用发布手册**，不适用于 V2 | 不再维护；V2 只看上面三份 V2 手册 |
| [operations/DATABASE-MIGRATIONS.md](./operations/DATABASE-MIGRATIONS.md) | **历史归档：旧应用迁移手册**，不适用于 V2 | V2 迁移以 `server-v2/feige-bootstrap/src/main/resources/db/migration/` 和 `check-v2-migrations.mjs` 为准 |
| [operations/KNOWN-ISSUES-AND-OPS.md](./operations/KNOWN-ISSUES-AND-OPS.md) | **历史归档：旧应用运维事项**，不适用于 V2 | V2 缺口只记录在 V2 运维手册和发布清单 |
| [admin-api.md](./admin-api.md) | **历史归档：旧应用管理端接口清单** | V2 管理端契约以 `packages/api-contract/openapi.yaml` 为准 |

### 1.1 架构治理与现行设计文档（`architecture-v2/`）

| 文档 | 内容 | 维护约定 |
|---|---|---|
| [OBSERVABILITY.md](./architecture-v2/OBSERVABILITY.md) | **V2 可观测契约**：指标、告警、runbook、看板口径与 §7 现读数字（AGENTS.md 直接引用） | 指标/告警/runbook 变化时同步；`check-metric-emission`、`check-metrics-contract` 以其为对账对象 |
| [EXECUTION-STATUS.md](./architecture-v2/EXECUTION-STATUS.md) | **V2 执行状态与实证证据台账**（追加式，多会话共用；`check-ledger-intact` 门禁对账对象） | 只能追加，结构受门禁保护；内容为各自时点快照，读数须带命令与时点 |
| [CONFIGURATION.md](./architecture-v2/CONFIGURATION.md) | **V2 环境变量与 profile 说明** | 环境变量/配置面变化时同步 |
| [DEPENDENCY-RULES.md](./architecture-v2/DEPENDENCY-RULES.md) | **V2 模块依赖规则（强制）** | 规则变化必须与架构测试同步修改 |
| [MIGRATION-MATRIX.md](./architecture-v2/MIGRATION-MATRIX.md) | **V2 功能迁移矩阵**（V1 能力 → V2 承接状态） | 功能迁移状态变化时同步 |
| [RPO-RTO.md](./architecture-v2/RPO-RTO.md) | **V2 灾难恢复目标（RPO/RTO）与当前证据边界** | 演练证据更新时同步 |
| [PERFORMANCE-BASELINE.md](./architecture-v2/PERFORMANCE-BASELINE.md) | **V2 性能基线**（W8-2/W8-3）；`check-baseline-table` 门禁逐格对账对象 | 基线重测时更新 §2 表并同步 JSON，手抄即门禁红 |
| [RBAC-AND-RECOVERY.md](./architecture-v2/RBAC-AND-RECOVERY.md) | **RBAC 与账号自助找回契约**：细粒度权限与密保找回 | 权限/找回链路变化时同步 |
| [DESIGN-LANGUAGE.md](./architecture-v2/DESIGN-LANGUAGE.md) | **V2 小程序设计语言**（Threads 基准） | 设计 token/规范变化时同步 |
| [LOWCODE-EDITOR-REMAINING-WORK.md](./architecture-v2/LOWCODE-EDITOR-REMAINING-WORK.md) | **低代码编辑器 · 剩余工作执行文档** | 随编辑器整改进度回填；关闭项移出 |
| [LOWCODE-PUBLISH-REVIEW-2026-10-24.md](./architecture-v2/LOWCODE-PUBLISH-REVIEW-2026-10-24.md) | **低代码发布链路 PM 审查与极致打磨执行总账**：字号混排/双标题栏/自定义假能力/跑腿模板四大缺陷根因、文件级改动清单、四语言 i18n 同步、实测验证数据与既有红项登记 | 后续低代码发布能力变更时同步回填 |
| [MINI-ADMIN-REVIEW-2026-11-07.md](./architecture-v2/MINI-ADMIN-REVIEW-2026-11-07.md) | **小程序管理端深度审查与极致优化方案**（2026-11-07 审查稿 → 已按 D1/D2/D3/D4 拍板落地 P0/P1/P2）：权限改为 `/auth/permissions` 驱动、长按处置 + 撤销、批量、评论匿名追溯、订单详情抽屉、二手商品排序（含 `rank` 迁移）、信息流与评论区性能（定高封面/视图模型/分批渲染/顶部等高回收） | 状态随 §10 进展表回填；**性能项真机未验**，验收走 `MINI-ADMIN-PERF-VERIFY-CHECKLIST.md` |
| [MINI-ADMIN-PERF-VERIFY-CHECKLIST.md](./architecture-v2/MINI-ADMIN-PERF-VERIFY-CHECKLIST.md) | **小程序管理端真机验收清单**（2026-11-09）：只验自动化测不到的三件事——滑动手感、顶部回收位置稳定性、后台改权限后小程序是否立刻增删能力；含 A/B/C/D 四组用例、判定阈值、记录表与失败回退定位 | 每次真机验收后把读数填入 §6；未执行一律记"未执行" |
| [ERRAND-RIDER-INVITE-2026-11-11.md](./architecture-v2/ERRAND-RIDER-INVITE-2026-11-11.md) | **跑腿「定向邀约」设计与落地（V175）**：为什么是邀约而不是指派、`errand_rider_invite` 表与读时推导过期、4 条路由与 7 个 schema、权限与审计、小程序后台抽屉与骑手待办页、验证读数与未验证项 | 邀约规则/契约/页面变化时同步；推送触达与 PC 端入口落地后回填 |
| [MONITORING-VERSION-ALIGNMENT.md](./architecture-v2/MONITORING-VERSION-ALIGNMENT.md) | **监控校验镜像与运行镜像版本对齐**（R-18） | 镜像版本变化时同步 |
| [notification-extension-design.md](./architecture-v2/notification-extension-design.md) | **通知扩展技术设计**：投票/正文事件通知（下一轮开工蓝图） | 规划类；开工后随实现回填 |
| [ADR-001-modular-monolith.md](./architecture-v2/ADR-001-modular-monolith.md) | ADR-001：采用模块化单体，不拆微服务 | ADR 只追加不改写；推翻时新增 ADR 并标注 |
| [ADR-002-v2-database.md](./architecture-v2/ADR-002-v2-database.md) | ADR-002：V2 独立数据库与一次性 ETL 切换 | 同上 |
| [ADR-003-money-ledger.md](./architecture-v2/ADR-003-money-ledger.md) | ADR-003：不可变资金账本 + Outbox/Inbox 取代 afterCommit | 同上 |
| [ADR-004-tenant-and-student-policy.md](./architecture-v2/ADR-004-tenant-and-student-policy.md) | ADR-004：租户上下文与学生认证访问策略 | 同上 |

`architecture-v2/inventory/`（tables/events/apis/risks 四份 TSV）为 schema 台账数据文件，供脚本与盘点消费，非 `.md` 文档，不在此索引与索引门禁范围内。

## 2. 仍然有效的规范类文档

| 文档 | 内容 | 备注 |
|---|---|---|
| [开发规范手册.md](./开发规范手册.md) | 分层 / CAS / Redis 空值检查 / 事务等编码规范 | 止于 2026-08；两轮审计固化的新规则（DTO 收口、afterCommit 远程调用、仅人工补偿类型、枚举状态码单一权威、IGNORE_TABLES 白名单）见 `audit-findings/` 各修复节，尚未增补入手册 |
| [code-review-checklist.md](./code-review-checklist.md) | Code Review 清单 | 有效 |
| [bug-prevention-guide.md](./bug-prevention-guide.md) / [bug-prevention-guide-test-supplement.md](./bug-prevention-guide-test-supplement.md) | Bug 根因分析与防护手册（含测试工程篇） | 有效，案例引用的行号可能已漂移 |
| [bug-root-cause-analysis.md](./bug-root-cause-analysis.md) / [bug-rootcause-and-prevention.md](./bug-rootcause-and-prevention.md) | 早期根因分析与预防方案 | 内容与上两份部分重叠，保留存档 |
| [P3-长期架构演进方案.md](./P3-长期架构演进方案.md) | 长期架构演进方向 | 规划类，非现状描述 |
| [operations/V2-EVIDENCE-POLICY.md](./operations/V2-EVIDENCE-POLICY.md) | **V2 审计证据管理规范**：证据生成、引用与 7 天失效判据（AGENTS.md 引用） | 有效；新增证据形态时同步 |

## 3. 历史审计与进度快照（仅存档）

按时间倒序。"状态注记"列说明该文档结论与当前代码的关系（依据 `audit-findings/docs-audit.md` A 表核对）。

| 日期 | 文档 | 性质 | 状态注记 |
|---|---|---|---|
| 2026-10-13 | [论坛PM审查与产品优化报告-2026-10-13.md](./论坛PM审查与产品优化报告-2026-10-13.md) | 论坛 PM 审查与产品优化报告 | 产品视角快照；工程整改以论坛工程执行文档为准 |
| 2026-10-13 | [跑腿PM审查与产品优化报告-2026-10-13.md](./跑腿PM审查与产品优化报告-2026-10-13.md) | 跑腿 PM 审查与产品优化报告 | 产品视角快照；跑腿工程整改以跑腿工程执行文档与 `operations/ERRAND-V4-*` 为准 |
| 2026-10-09 | [低代码编辑器PM审查-对标行业顶尖-2026-10-09.md](./低代码编辑器PM审查-对标行业顶尖-2026-10-09.md) | 低代码编辑器 PM 审查（对标行业顶尖与优化设计） | 产品视角快照；其对 `ACCEPTANCE-GUIDE.md` 为 V1 时点文档等背景判断仍有效 |
| 2026-10-05 | [论坛执行完成报告-2026-10-05.md](./论坛执行完成报告-2026-10-05.md) | 论坛执行计划 · 完成报告 | 快照 |
| 2026-10-02 | [论坛全维度权威对标报告-2026-10-02.md](./论坛全维度权威对标报告-2026-10-02.md) | 论坛全维度权威对标（顶尖产品设计搬运 + 全域自查） | 产品视角快照 |
| 2026-10-02 | [论坛双标杆深挖-Threads与X取精弃粕-2026-10-02.md](./论坛双标杆深挖-Threads与X取精弃粕-2026-10-02.md) | 论坛双标杆深挖（Threads 与 X：取其精华弃其糟粕） | 产品视角快照 |
| 2026-10-02 | [论坛执行计划-2026-10-02.md](./论坛执行计划-2026-10-02.md) | 论坛执行计划 | 快照；完成情况见 10-05 完成报告 |
| 2026-10-02 | [dependency-stack-upgrade-plan-2026-10-02.md](./dependency-stack-upgrade-plan-2026-10-02.md) | 全栈依赖升级总体方案 | 规划类快照；实际依赖版本以 `pnpm-lock.yaml` 与 `server-v2/pom.xml` 为准 |
| 2026-10-02 | [论坛功能深度摸查与PM对标审查-2026-10-02.md](./论坛功能深度摸查与PM对标审查-2026-10-02.md) | 论坛功能深度摸查与 PM 对标审查 | 快照 |
| 2026-10-01 | [论坛功能深度摸查与PM对标审查-2026-10-01.md](./论坛功能深度摸查与PM对标审查-2026-10-01.md) | 论坛功能深度摸查与 PM 对标审查 | 快照（被 10-02 版接续） |
| 2026-09-30 | [论坛功能深度摸查与PM对标审查-2026-09-30.md](./论坛功能深度摸查与PM对标审查-2026-09-30.md) | 论坛功能深度摸查与 PM 对标审查 | 快照（被 10-01/10-02 版接续） |
| 2026-09-30 | [二手闲置对标闲鱼V2方案-丝滑交易与全域联动.md](./二手闲置对标闲鱼V2方案-丝滑交易与全域联动.md) | 二手闲置对标闲鱼 · V2 产品方案（丝滑交易 × 全域联动） | 规划类快照 |
| 2026-09-30 | [二手闲置V2执行实施文档-2026-09-30.md](./二手闲置V2执行实施文档-2026-09-30.md) | 校园二手闲置 V2 执行实施文档 | 快照；数据结构现状以 db/migration 与 `check-schema-catalog` 为准 |
| 2026-09-30 | [二手闲置V2数据字典-2026-09-30.md](./二手闲置V2数据字典-2026-09-30.md) | 二手闲置 V2 数据字典 | 快照；现状以 `server-v2/.../db/migration/` 为准 |
| 2026-09-30 | [二手闲置PM评审-对标闲鱼全旅程-2026-09-30.md](./二手闲置PM评审-对标闲鱼全旅程-2026-09-30.md) | 二手闲置 PM 评审（对标闲鱼全旅程） | 产品视角快照 |
| 2026-09-30 | [二手闲置PM评审-闲鱼对标与跑腿联动-2026-09-30.md](./二手闲置PM评审-闲鱼对标与跑腿联动-2026-09-30.md) | 二手闲置 PM 评审（闲鱼对标 × 跑腿联动专项） | 产品视角快照 |
| 2026-09-30 | [top-tier-roadmap-2026-09-30.md](./top-tier-roadmap-2026-09-30.md) | 顶尖路线图：小程序 + 前端编辑器（PM 审查版） | 规划类快照 |
| 2026-09-30 | [pm-decision-editor-and-taro-2026-09-30.md](./pm-decision-editor-and-taro-2026-09-30.md) | PM 决策文档：前端编辑器定位与 Taro 现存问题 | 决策记录快照 |
| 2026-09-29 | [mini-program-v2-remediation-execution-plan-2026-09-29.md](./mini-program-v2-remediation-execution-plan-2026-09-29.md) | V2 小程序（Taro weapp/H5）修复执行文档 | 快照 |
| 2026-09-22 | [architecture-v2/V2-DELIVERY-AUDIT-2026-09-22.md](./architecture-v2/V2-DELIVERY-AUDIT-2026-09-22.md) | V2 交付审查、六人并行整改与验收执行文档 | 快照 |
| 2026-09-22 | [operations/V2-SCHEMA-ORPHAN-CLEANUP-2026-09-22.md](./operations/V2-SCHEMA-ORPHAN-CLEANUP-2026-09-22.md) | 孤儿表清零 — DBA 决策记录与环境处置（Agent E） | 决策记录；现状以 `check-schema-catalog` 门禁为准 |
| 2026-09-21 | [architecture-v2/GAP-DISPATCH-2026-09-21.md](./architecture-v2/GAP-DISPATCH-2026-09-21.md) | V2 缺口派发清单（独立复核） | 派发快照；缺口现状以各 V2 手册台账为准 |
| 2026-09-21 | [evidence/L8-exceptions-2026-09-21.md](./evidence/L8-exceptions-2026-09-21.md) + [evidence/VC-170/](./evidence/VC-170/)、[VC-171/](./evidence/VC-171/)、[VC-172/](./evidence/VC-172/)、[VC-173/](./evidence/VC-173/)、[VC-174/](./evidence/VC-174/)、[VC-175/](./evidence/VC-175/)、[VC-176/](./evidence/VC-176/)、[VC-177/](./evidence/VC-177/)、[VC-178/](./evidence/VC-178/)、[VC-179/](./evidence/VC-179/)（各目录 execution.md、cutover-runbook.md、b3-real-process.md 等） | L8 末轮移交清单 + 号段 VC-170~179 执行证据档案 | cutover 期证据档案；其中门禁判据（C8/C9、X-11、B-2/B-3）已固化进 `scripts/v2/` 各门禁 |
| 2026-09-19 | [architecture-v2/HANDOFF-2026-09-19.md](./architecture-v2/HANDOFF-2026-09-19.md) | V2 交接清单（分支 `codex/v2-foundation`，04:2x） | 历史交接快照；行号/状态大量漂移，被后续执行文档接续 |
| 2026-09-19 | [architecture-v2/VERIFICATION-REPORT-2026-09-19.md](./architecture-v2/VERIFICATION-REPORT-2026-09-19.md) | V2 交接文档独立核查报告 | 快照 |
| V1 时点 | [ACCEPTANCE-GUIDE.md](./ACCEPTANCE-GUIDE.md) | 功能验收指南（上线前人工回归） | V1 时点文档；V2 验收以 `operations/V2-PRELAUNCH-INSPECTION-PLAN.md` 为准 |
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

### 3.1 低代码平台系列（2026-09-30 ~ 2026-10-03，规划与阶段交付档案）

> 低代码平台立项期的规划、PRD、阶段交付说明与验证报告；现状以 [architecture-v2/LOWCODE-EDITOR.md](./architecture-v2/LOWCODE-EDITOR.md) 与 `page-editor-v3` 代码为准。

| 日期 | 文档 | 性质 |
|---|---|---|
| 2026-09-30 | [lowcode-platform-plan-2026-09-30.md](./lowcode-platform-plan-2026-09-30.md) | 低代码平台总体方案总档 |
| 2026-09-30 | [lowcode-platform-prd-2026-09-30.md](./lowcode-platform-prd-2026-09-30.md) | 低代码平台 PRD |
| 2026-09-30 | [lowcode-platform-product-blueprint-2026-09-30.md](./lowcode-platform-product-blueprint-2026-09-30.md) | 全页面可视化低代码平台产品蓝图 |
| 2026-09-30 | [lowcode-platform-technical-architecture-2026-09-30.md](./lowcode-platform-technical-architecture-2026-09-30.md) | 低代码平台技术架构 |
| 2026-09-30 | [lowcode-platform-capability-matrix-2026-09-30.md](./lowcode-platform-capability-matrix-2026-09-30.md) | 能力差异矩阵（H5 / 小程序 / 编辑器预览 · 阶段 0 基线） |
| 2026-09-30 | [lowcode-platform-page-inventory-2026-09-30.md](./lowcode-platform-page-inventory-2026-09-30.md) | 全页面纳管清单（阶段 0 基线） |
| 2026-09-30 | [lowcode-platform-schema-v3.md](./lowcode-platform-schema-v3.md) | Page Schema v3 规范与字段解释（阶段一冻结件） |
| 2026-09-30 | [lowcode-platform-component-registry-2026-09-30.md](./lowcode-platform-component-registry-2026-09-30.md) | 低代码组件注册表 v1（阶段二交付说明） |
| 2026-09-30 | [lowcode-platform-editor-templates-2026-09-30.md](./lowcode-platform-editor-templates-2026-09-30.md) | 编辑器与模板体系（阶段三交付说明） |
| 2026-09-30 | [lowcode-platform-actions-datasources-2026-09-30.md](./lowcode-platform-actions-datasources-2026-09-30.md) | 数据绑定、动作与路由安全（阶段四交付说明） |
| 2026-09-30 | [lowcode-platform-release-pipeline-2026-09-30.md](./lowcode-platform-release-pipeline-2026-09-30.md) | 发布管道与运行时拉取（阶段五交付说明） |
| 2026-09-30 | [lowcode-platform-three-pages-validation-2026-09-30.md](./lowcode-platform-three-pages-validation-2026-09-30.md) | 三个真实页面技术验证报告 |
| 2026-09-30 | [lowcode-platform-v44-mysql-it-2026-09-30.md](./lowcode-platform-v44-mysql-it-2026-09-30.md) | V44 真实 MySQL 验证 IT（待放置代） |
| 2026-09-30 | [lowcode-platform-engineering-runbook-2026-09-30.md](./lowcode-platform-engineering-runbook-2026-09-30.md) | 全页面低代码平台工程师执行手册（V2） |
| 2026-09-30 | [lowcode-platform-pm-review-checklist-2026-09-30.md](./lowcode-platform-pm-review-checklist-2026-09-30.md) | 低代码平台专项 PM 审查清单 |
| 2026-10-02 | [lowcode-platform-batch-a-migration-2026-10-02.md](./lowcode-platform-batch-a-migration-2026-10-02.md) | §9 批次 A 迁移启动清单 |
| 2026-10-03 | [lowcode-platform-review-handoff-2026-10-03.md](./lowcode-platform-review-handoff-2026-10-03.md) | 首期交付 · 审查交接材料（runbook §12 索引） |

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

`plans/`（实施计划草稿，完成状态以对应执行文档与代码为准）：

- [2026-11-30-forum-reaction-adjustment-comment-pinning.md](./superpowers/plans/2026-11-30-forum-reaction-adjustment-comment-pinning.md)
- [2026-09-24-v2-completion-plan.md](./superpowers/plans/2026-09-24-v2-completion-plan.md)
- [2026-09-26-v2-production-closure.md](./superpowers/plans/2026-09-26-v2-production-closure.md)
- [2026-09-27-v2-pm-closure.md](./superpowers/plans/2026-09-27-v2-pm-closure.md)
- [2026-09-29-errand-fulfillment-v4-implementation.md](./superpowers/plans/2026-09-29-errand-fulfillment-v4-implementation.md)
- [2026-10-01-campus-secondhand-v2-completion.md](./superpowers/plans/2026-10-01-campus-secondhand-v2-completion.md)
- [2026-11-29-campus-secondhand-go-live.md](./superpowers/plans/2026-11-29-campus-secondhand-go-live.md)
- [校园二手交易 V2 工程执行与验收手册](./superpowers/plans/2026-11-30-campus-secondhand-engineering-runbook.md)
- [校园二手交易 V2 执行状态](./superpowers/plans/2026-11-30-campus-secondhand-execution-status.md)
- [2026-10-01-lowcode-acceptance-remediation.md](./superpowers/plans/2026-10-01-lowcode-acceptance-remediation.md)

`specs/`（设计规格草稿）：

- [2026-11-30-forum-reaction-adjustment-comment-pinning-design.md](./superpowers/specs/2026-11-30-forum-reaction-adjustment-comment-pinning-design.md)
- [校园二手 V2 需求追踪与缺口登记](./superpowers/specs/2026-11-30-campus-secondhand-traceability.md)
- [2026-09-03-production-readiness-design.md](./superpowers/specs/2026-09-03-production-readiness-design.md)
- [2026-09-24-v2-completion-design.md](./superpowers/specs/2026-09-24-v2-completion-design.md)
- [2026-09-29-errand-blueprint-v4-design.md](./superpowers/specs/2026-09-29-errand-blueprint-v4-design.md)

另见 [research/](./research/)（2026-10-06 Threads 对标调研工作档）：

- [threads-p0-implementation-plan-20261006.md](./research/threads-p0-implementation-plan-20261006.md)
- [threads-p1-backend-spec-20261006.md](./research/threads-p1-backend-spec-20261006.md)
- [threads-to-feige-alignment-20261006.md](./research/threads-to-feige-alignment-20261006.md)
- [threads-ui-ux-analysis-20261006.md](./research/threads-ui-ux-analysis-20261006.md)

---

## 变更记录

| 日期 | 内容 |
|---|---|
| 2026-09-09 | 首版索引；建立 `operations/` 与 `admin-api.md`；为历史报告加状态注记 |
| 2026-09-13 | 同步 V44 用户反馈闭环：`admin-api.md` 增加 `FeedbackController` 接口契约，当前事实索引补充反馈管理入口 |
| 2026-09-14 | 同步 V45/V46 二手议价幂等、用户语言偏好持久化、统一未读数、WebSocket 已读一致性、板块详情 NOT_FOUND、热词限流和身份证明图片上传竞态修复；迁移索引更新到 V46 |
| 2026-10-18 | 索引补两份执行文档（跑腿工程执行文档 2026-10-13、全模块 PM 深度审查与行业对标执行总册 2026-10-14）；同步 CI 触发分支/最小权限、`assert-surefire-ran` skip 上限收紧为 0、OBSERVABILITY §7 现读数字、EXECUTION-STATUS 历史快照标注 |
| 2026-10-20 | 历史报告治理：9 份原根目录审计报告迁入 `audit-findings/` 并加首行历史标注，§4 建立完整索引并指向当前权威 audit-report；§1 补 4 份现行 operations 文档；修正 §4 失效的 `scripts/jacoco-*.cjs` 引用；同步手册快照时效与行号引用纠偏 |
| 2026-10-24 | **索引收编**：92 份未登记文档全部入索引（§1 补跑腿 V4 四件套/论坛执行文档/外部阻断手册/主执行文档，新增 §1.1 架构治理 16 份，§2 补证据政策，§3 补 26 条历史快照与证据档案行，新增 §3.1 低代码平台系列 17 份，§6 列明 superpowers 与 research 明细）；新增 `scripts/v2/check-docs-index.mjs` 门禁（docs/ 下每份 `.md` 必须被本索引登记，防索引漂移）；`server-v2/AUDIT-REVIEW-2026-10-15.md` 按 2026-10-20 惯例迁入 `audit-findings/` 并加首行标注 |
| 2026-11-01 | 新增《匿名功能PM审查与工程执行文档-2026-11-01.md》登记入 §1：匿名 persona（随机昵称+预设卡通头像）方案、跨帖防关联、治理联动与分阶段执行计划 |
| 2026-11-01 | **匿名功能 V138/V139 落地**：kernel persona 三件套（随机昵称+16 头像）、`pseudonymForScope` 防跨帖关联、契约新增 anonymousName/anonymousAvatar/ownedByViewer、评论/通知/读侧全链 persona、admin 揭示面板一键禁言/拉黑、租户开关 `content.anonymousPostingEnabled`、指标 anonymous 标签；全量证据见该执行文档 §7 |
| 2026-11-27 | 新增《用户使用手册.md》《管理员使用手册.md》登记入 §1：C 端全功能图文手册与管端手册（框架/内容治理/用户/跑腿/二手/交易资金/积分/支付配置已成文，运营装修与补漏视图两路梳理到位后补全） |
| 2026-11-29 | 新增《校园跑腿优化计划与工程执行手册》登记入 §1：统一跑腿产品规则、二手联动、后台运营、低代码接入、S0–S23 切片和执行验收 |
| 2026-11-29 | 新增《校园二手交易 V2 深度优化与上线实施计划》登记入 §6：架构适配评审、功能与安全差距、跨端实施任务、容量验证、外部阻断和上线评分判据 |
| 2026-11-30 | 新增论坛展示表态数修正与评论置顶设计稿；帖子置顶复用现有能力，评论置顶按管理员优先且保留作者置顶回退 |
| 2026-12-01 | 跑腿 S19 追加订单页隐藏期间定位心跳生命周期竞态补片及本地回归证据；真机后台定位仍标未验证 |
| 2026-12-03 | Task 11 总验收本地闭环签收：仓库级 Integration Test 141 suites / 688 tests 全通过，V2 门禁与前端构建通过；更新证据归档和 SHA256 manifest，外部环境缺口继续单列 |
