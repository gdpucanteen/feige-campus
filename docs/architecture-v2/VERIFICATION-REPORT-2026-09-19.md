# V2 交接文档独立核查报告（2026-09-19）

- **核查对象**：[HANDOFF-2026-09-19.md](./HANDOFF-2026-09-19.md)
- **核查方式**：6 个独立核查组。其中 2 组实跑命令（Maven 测试、node 门禁、前端 vitest、compose config），4 组只读核查（数量清点、缺陷逐条读码、接线卫生、证据链）。
- **结论速览**：交接文档总体判定"约 30%（加权 28-33%）"**可信**。已完成部分全部有可复现证据，未完成部分全部属实且无夸大。文档自身偏差共 4 处（见第七节），均为保守或笔误性质，不改变总体结论。

---

## 一、§0 基线声称逐条核验（全部复跑）

| # | 交接文档声称 | 实测结果 | 判定 | 证据指针 |
|---|---|---|---|---|
| 1 | `mvn test`（默认）全绿 | BUILD SUCCESS，逐模块 kernel 21 / contracts 6 / identity 40 / content 88 / social 10 / commerce 21 / money 29 / platform 136 / infrastructure 106 / web 8 / bootstrap 18 = **483**，0 失败，与声称完全一致 | 属实 | `mvn test` 输出逐模块 Tests run 汇总（21+6+40+88+10+21+29+136+106+8+18=483） |
| 2 | `-Pintegration` 集成测试 12 例 | V2SchemaInstallIT 5 例 + IdentityVerticalSliceIT 7 例 = **12**，属实；Testcontainers 拉起两个 mysql:8.4 真容器（JDBC URL 留痕）；其余模块单测被正确排除 | 属实 | `mvn -Pintegration test` 输出；容器 JDBC URL 日志 |
| 3 | check-schema-catalog 通过 | 11 迁移 / 96 表 / 95 登记 / 0 problems，退出码 0 | 属实 | `node scripts/v2/check-schema-catalog.mjs` 输出与退出码 |
| 4 | check-contract-sync 通过 | 通过；契约 116 操作 / 88 路径；前端绑定 110 条、后端缺口 102 条；棘轮 BACKEND_COVERAGE_MINIMUM=8（脚本第 46 行硬编码），数字自洽 | 属实 | `node scripts/v2/check-contract-sync.mjs` 输出；`scripts/v2/check-contract-sync.mjs:46` |
| 5 | assert-v2-only 通过（hits=0 / exempted=7 / 518 文件） | hits=0 / exempted=7 属实；**文件数实报 545，非文档写的 518**（v2 树在文档写成后继续增长，门禁仍绿） | 部分属实（文件数为时滞笔误） | `node scripts/v2/assert-v2-only.mjs` 输出 |
| 6 | packages/api-contract test + type-check 通过 | 34/34 通过。插曲：首跑出现 1 例"错误码目录双向一致"失败（66 vs 67），三轮复跑 + 独立解析复算均为 67=67、双向差集为空，判定为瞬时读取异常，非内容回归 | 属实 | `pnpm --filter @feige/api-contract test / type-check` 输出；复跑与独立复算记录 |
| 7 | 前端 v2 客户端测试通过 | admin 25 + mini 22 = **47** 全过 | 属实 | admin / mini vitest 输出 |
| 8 | docker compose 配置可渲染 | `docker compose --env-file docker-v2/.env.example -f docker-v2/docker-compose.yml config` 通过（646 行渲染） | 属实 | compose config 命令输出（646 行） |
| 9 | git 基线 7562ce31，577 files / 87527 insertions，未 push | 7562ce31 真实存在；577 files / 87527 insertions 属实；未 push 属实（分支无 upstream、远端无此分支）。**但 HEAD 已前移**（核查期间观察到 a169aef4→1d7908ed 演进，其后 5 个提交 0 个触及 server-v2，被测代码与 7562ce31 一致）；工作树存在并行会话未提交改动（OutboxRepositoryJooq / JooqIdempotentRequestLog / JooqMfaTicketStore / IdentityValues / DuplicateKeys.java / V2GatewayProperties / V2AuthenticationFilter / GatewayGateAndTraceFilterTest / IdentityVerticalSliceIT / openapi.yaml + schema.d.ts） | 属实（存在时滞，见第七节偏差 ④） | `git show --stat 7562ce31`；`git log` HEAD 演进；`git status` 工作树清单 |

---

## 二、§1 端口数量核查

| 声称项 | 实测结果 | 判定 | 证据指针 |
|---|---|---|---|
| 端口总数 102（17/12/16/11/13/33） | 102 个端口（identity 17 / content 12 / social 16 / commerce 11 / money 13 / platform 33）经 port/ 目录逐一清点属实；3 个非端口文件属实 | 属实 | 各模块 port/ 目录逐一清点 |
| 已实现 26（约 25%） | **不属实，实为 24**：commerce 的 AuditTrailPort 与 money 的 AuditTrailPort 无生产适配器（JooqAuditTrail 只 implements identity 的 AuditTrailPort；commerce/money 的同名端口只有测试 fake 实现）。真实实现比 24/102 ≈ **24%** | 不属实（文档偏乐观） | 读码：JooqAuditTrail implements 子句；commerce/money AuditTrailPort 仅测试 fake |
| identity 17/17 | 属实 | 属实 | identity port/ 目录 + 适配器清点 |
| content 1/12 | 属实 | 属实 | 同上 |
| social 1/16 | 属实 | 属实 | 同上 |
| platform 3/33 | 属实 | 属实 | 同上 |
| infrastructure 30 类 | 属实 | 属实 | infrastructure 实现类清点 |

---

## 三、§2 七项已知缺陷逐条读码复核

| # | 缺陷 | 复核结论 | 关键证据 | 定级 |
|---|---|---|---|---|
| 1 | 登录锁定不可实现 | 属实 | principal_login_state 全仓无写入者；JooqCredentialRepository 读侧 LEFT JOIN 恒 null → 恒 0；Credential.registerFailure 每 stub credential.version → 并发下假 OPTIMISTIC_LOCK_CONFLICT；LoginLockPolicy 仅内存。**措辞修正**：failedAttempts/lockedUntil 并非"update 丢弃"，是 credential 表本无该列（V9 把状态分给 login_state 表），效果相同 | 安全级 |
| 2 | 注册非原子 | 属实 | register 三步插入无事务（全 server-v2 无 @Transactional）。**后果修正**：崩溃残留的 ghost 账号登录时报 AUTH_INVALID_CREDENTIALS（非 INTERNAL_ERROR），且 identifier 被 identifierTaken 永久占住成死号 | 安全级 |
| 3 | uk_membership 与 find(accountId, schoolId) 语义不一致 | 属实 | V1 基线唯一键含 role；JooqTenantMembershipRepository 注释自认偏差、tie-break 最早 id；当前唯一写入方只授 STUDENT，风险未实际触发 | 卫生级 |
| 4 | onConflictDoNothing 残留 | 属实，全仓 4 文件 | identity 7 仓储已清干净；JooqIdempotentRequestLog.tryReserve（返回 inserted>0，预留语义，无害）；JooqMfaTicketStore（检查 inserted==0 显式抛 CONFLICT，无害）；**OutboxRepositoryJooq.append（危险：void + 吞冲突 = 可静默丢事件事实）**。注：并行会话正在改这批文件 | Outbox 一处为资金/安全级，其余无害 |
| 5 | 动态字段时间列 | 部分属实 | OutboxRepositoryJooq 已修（Field<Object>）；另有 11 类仍用 Field<LocalDateTime> + 动态 table()，但其显式类型化投影可规避 CCE 且经真库 IT 验证——定性为**风格不统一的隐患**而非已证实缺陷 | 卫生级 |
| 6 | V2Secrets 运行时绑定未验证 | 属实 | 仅 3 个构造期单测，无 YAML / relaxed binding 测试 | 卫生级 |
| 7 | JooqStudentVerificationRepository "应已覆盖，请复核" | **复核结果 = 未覆盖** | infrastructure 测试 106 例里 0 例涉它，仅被 IdentityVerticalSliceIT 构造接线 | 卫生级 |

**安全定级汇总**：#1、#2、#4（outbox 一处）为资金/安全级；#3、#5、#6、#7 为卫生级。

---

## 四、§3/§4 交付面与前端核查

| 声称项 | 实测结果 | 判定 | 证据指针 |
|---|---|---|---|
| 后端覆盖 8/110 | 属实：后端仅 AuthController 9 路由，8 计入覆盖，/auth/password 登记为 CONTRACT_ONLY_WITH_REASON | 属实 | AuthController 路由清点；契约登记项 |
| GET /api/v2/auth/sessions/{id} 契约-实现偏差 | 契约有 get + delete，后端只有 delete | 属实 | openapi.yaml 该路径定义 vs AuthController |
| admin 端 v2 页面为 0 | admin src/v2 仅 7 个 ts、mini 仅 6 个 ts、0 个 .vue 引用 v2 | 属实 | admin/mini src/v2 目录清点 + .vue 引用检索 |

---

## 五、§5/§8 接线与卫生核查

| 声称项 | 实测结果 | 判定 | 证据指针 |
|---|---|---|---|
| TraceContext / RateLimitPolicy 死代码 | 纯类 0 引用属实；rate_limit_bucket 0 读写（全仓 5 处全是 DDL / 登记 / 注释） | 属实 | 全仓引用检索 |
| RabbitEventPublisher 已写未装配 | 属实且比"只在测试里用"更彻底：implements EventTransport 全仓仅它与测试替身两处；V2InfrastructureConfiguration 无 EventTransport Bean；生产代码 0 处 @Scheduled / @EnableScheduling / @Component | 属实 | 读码 + 全仓注解/Bean 检索 |
| V2ArchitectureCoverageTest 未写 | 未写属实；且 archunit.properties 一行 failOnEmptyShould=false 兜底属实。**EXECUTION-STATUS.md 曾声称"已加补偿性 V2ArchitectureCoverageTest"为虚报（该文件从未存在）** | 属实（并发现 EXECUTION-STATUS 虚报） | 全仓文件检索；archunit.properties |
| audit-evidence *.log 未入库 | *.log 被 .gitignore:57 命中（check-ignore 抽验 3 例）而 .txt/.md 已入库 | 属实 | `git check-ignore` 抽验；.gitignore:57 |
| EXECUTION-STATUS.md 过时 | 停在 §6，至少 5 处数字过时：90 表/7 迁移、"RabbitEventPublisher 尚未实现"、Task4 "进行中"、403 例、514 文件 | 属实 | EXECUTION-STATUS.md 通读比对 |
| Task 14~17 零交付 | 零文件（无 ETL 脚本、无三个 RUNBOOK） | 属实 | 全仓文件检索 |

---

## 六、§9 判定表抽查与测试口径

**8 项抽查全部吻合：**

| 抽查项 | 结论 | 证据指针 |
|---|---|---|
| V2SchemaInstallIT 5 例真 Testcontainers | 吻合 | 集成测试运行日志 |
| IdentityVerticalSliceIT 7 例真库 | 吻合 | 同上 |
| Inbox / 死信 / 重放为内存替身 | 吻合（TestDoubles 三个测试类） | TestDoubles 测试类读码 |
| openapi 116 操作 | 精确吻合 | openapi.yaml 操作计数 |
| WechatPayV3Crypto 生产零调用 | 吻合 | 全仓调用点检索 |
| 管理端 /api/v2/admin 0 命中 | 吻合 | 路由检索 |
| ES / OSS 无任何生产依赖与实现 | 吻合 | 依赖与实现检索 |
| 7562ce31 内容纯 V2 无夹带 | 吻合 | `git show --stat 7562ce31` |

**测试口径**：@Test 注解静态计数 437 + 参数化展开 ≈66 → 静态估算 487，与执行数 483 差 <1%，口径可解释。

---

## 七、文档偏差登记（4 处）

| # | 位置 | 文档表述 | 实测 | 性质 |
|---|---|---|---|---|
| ① | §1 端口实现数 | 已实现 26（约 25%） | 实为 24（约 24%），commerce/money 的 AuditTrailPort 无生产适配器 | 偏乐观，需订正 |
| ② | §0 assert-v2-only | 518 文件 | 现报 545（v2 树在文档写成后增长，门禁仍绿） | 时滞笔误 |
| ③ | §2.7 | JooqStudentVerificationRepository "应已覆盖，请复核" | 实未覆盖（106 例 0 涉及，仅构造接线） | 文档保守存疑，复核证伪 |
| ④ | §0 git 基线 | 7562ce31 / 577 文件未 push | 该时点属实，但 HEAD 已前移（a169aef4→1d7908ed，其后 5 提交 0 触及 server-v2，被测代码与基线一致），且工作树有并行会话未提交改动 | 文档时滞，非失实 |

---

## 八、总判定

1. 交接文档"**约 30%（加权 28-33%）**"的完成度判定**可信**：
   - 已完成部分（模块边界 / Kernel / Schema / 身份竖切片）全部有可复现证据；
   - 未完成部分（76 个适配器缺口、102 条路由、0 页面、发布链路未执行、Task 14-17 未动）全部属实且无夸大。
2. 文档自身偏差共 4 处（见第七节），均为保守或笔误性质，无一处夸大完成度（偏差 ① 为唯一偏乐观项，量级 2 个端口）。
3. 核查期间观察到并行会话持续提交，并已开始处理 §2.4 / §5 部分待办（工作树未提交改动为证）；后续轮次引用本报告数字时应注明核查时点。

---

核查执行者 = ZCode 六核查组（2 实跑 + 4 只读），核查时间 2026-09-19。
