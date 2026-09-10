# V6-R3 交叉复审报告 — 前端 v6 修复波 + 文档/构建

- 审计日期：2026-09-10
- 审计人：第六轮交叉复审（前端/文档向，只读复核）
- 审计对象：
  - A. `git diff 463e832..HEAD -- apps/admin apps/mini-program packages`（CompatPage 移除后消费、pageSize 别名、mine 修复、config 双页注册、i18n）
  - B. `git diff a6a8da1~2..HEAD -- docs README.md AGENTS.md package.json pnpm-lock.yaml`（V37/V38 文档同步、overrides 供应链、admin-api/KNOWN-ISSUES）
- 审计方法：diff 逐行精读 + 后端 Controller/Service 契约反查 + Node 脚本推演（页面注册一致性、i18n key 集合）+ lockfile/`node_modules/.pnpm` 实际解析版本核对 + `pnpm audit` 复跑 + 抽样单测实跑（admin 48/48、mini mine-menu 7/7 通过）
- 性质：只读审计，未修改任何业务代码

---

## 0. 结论速览

后端 CompatPage 移除（commit `9a4a04d`）的"前端评估：mini 仅读 res.list；admin 读 `data?.list || data?.records`——两端均无需改动"**经逐端点反查属实**；pageSize 别名的兼容回退路径被两个控制器测试真实覆盖；config 双页注册 7 分包 88 页面两份清单**逐页全等**；`pnpm audit` 复跑 **No known vulnerabilities found**（"0 漏洞"声明复验通过）。

但**文档同步只做了一半**：DATABASE-MIGRATIONS.md 已同步到 V38，而 README / AGENTS / docs/README 仍停留在 V1~V37；`9a4a04d` 批次新增的 `POST /v1/auth/logout`（admin 与 mini 双端已接线）未补录进 admin-api.md，KNOWN-ISSUES 变更记录也缺该批次行。无 P0/P1 发现。

---

## 1. 专项核查结果

### 1.1 CompatPage 移除后的消费残留 — 核对通过（1 项 P3 备注）

CompatPage 是后端 `ActivityController` 内的双写分页包装（`records+list`、`current+page`、`size+pageSize`、`hasMore+pages` 同时序列化），已在 `9a4a04d` 移除，活动域 5 个分页端点（`/owner/list`、`/list`、`/admin/list`、`/{id}/participants`、`/my`）统一返回 `PageResult`（字段仅 `list/total/page/pageSize/hasMore`，见 `feige-common/result/PageResult.java:14-18`）。

- **mini**：`activity-list` 仅读 `r?.list`（`package_misc/pages/activity-list/index.vue:114`）；`sign-up` 读 `my-signup` 的 `verifyCode/state`；`activity-verify` 读 `checkedInCount ?? 0`；`notification` 读 `res.list`（`pages/notification/index.vue:144-146`）。全 mini `grep '\.pages\b'`、`'current'` 键消费 **0 命中**，无需改动——核对通过。
- **admin**：`activity.vue:69/97`、`signup.vue:309/363` 的 `data?.list || data?.records` 双读中，`records` 分支对活动域 5 端点已是**死代码**（后端只回 `list`）。无害防御代码，不影响运行。
- **合法的 `records` 消费仅剩两处裸 Page 端点**：admin `modules.ts:493`（`/v1/user/following|followers` 返回裸 MyBatis-Plus `Page`）与 mini `package_ai/pages/ai-chat/index.vue:171/223`（`/v1/ai/chat/sessions` 经 `AIChatSessionServiceImpl.pageSessions:95` 返回裸 `Page<AIChatSession>` → JSON 为 `records/total/current/size/pages`，mini 读 `records` **正确**）。
- 全仓 grep `CompatPage` 在 apps/packages **0 残留**。

> **V6-R3-04 [P3|契约]** `/v1/ai/chat/sessions` 是新增的"裸 Page 返回"端点，属 dim-api-contract.md A2 表同类的返回结构偏离（第 4 节 admin-api.md 只写了参数没写响应形态，`CommonResult<?>` 泛型也使 OpenAPI 无法生成字段文档）。建议：dim-api-contract A2 表补一行；或将其收敛为 `PageResult`。

### 1.2 pageSize 别名（DIM-A1）— 核对通过

- 后端：`SecondhandController` 12 个分页端点 + `AdminSecondhandController` 2 个端点全部挂 `resolvePageSize(pageSize, size)`（`SecondhandController.java:45-46`：`pageSize != null ? pageSize : size`，注释明确"同时传入时 pageSize 优先"）。`int size` 带 `defaultValue`、`Integer pageSize` 为 `required=false`，缺省绑定 null → 回退 size，行为正确。
- **前端无双传**：mini `services/api/secondhand.ts` 全部传 `size`（文件头 P0-6 注释"pageSize→size 对齐后端"）；admin `views/business/secondhand.vue:220,294` 传 `size: pageSize.value`。grep 两端 secondhand 调用**无任何 `pageSize` 实参** → 双传场景（pageSize 优先）在前端不存在，属纯后端宽容设计。
- **兼容回退路径有真实测试覆盖**：`SecondhandControllerTest` "DIM-A1 - pageSize 参数优先于 size 兼容别名"（:209-225）两次调用分别断言 precedence（20 优先于 10）与 fallback（仅传 size=15 → 服务层收到 15）；`AdminSecondhandControllerCoverage2Test.list_pageSizeAlias_precedence`（:80-92）同样覆盖 precedence（25）+ fallback（15）。**优先与回退双路径均被真实断言**——核对通过。

### 1.3 package.json overrides（webpack/joi）— 核对通过（1 项 P3 备注）

- **影响面**：lockfile importers 剖析——webpack 仅存在于 `apps/mini-program` importer 链（Taro）；`apps/admin`（vite 构建）与 packages/* 五个包 **0 webpack 引用**。覆盖从定点 `"webpack@5.91.0": "5.94.0"` 改为全量 `"webpack": "~5.104.1"` 对 admin/packages 当前无实际作用，但使 Taro 全链（plugin-framework-vue3/taro-loader/taro/webpack5-prebundle/webpack5-runner）收敛到**单一 webpack 版本**。
- **lock 解析核对**：`pnpm-lock.yaml` 全文仅 `webpack@5.104.1`（:6727/:13925）与 `joi@18.2.8`（:4429/:11580）各一个版本条目；overrides 其余目标逐一核对均按声明解析（brace-expansion 1.1.18/2.1.4/5.0.9、browserslist 4.28.8、nanoid 3.3.18、dompurify 3.4.14、esbuild 0.25.12、postcss 8.5.28、qs 6.16.0、uuid 11.1.1、webpack-dev-server 5.2.6）。
- **"0 漏洞"复验**：`pnpm audit` 实跑返回 **"No known vulnerabilities found"**（2026-09-10 漏洞库口径）——声明成立。
- **joi >=17.13.6 对 taro 的兼容**：joi 唯一消费者是 `@tarojs/service@4.2.1`，实际用法仅 `Kernel.checkPluginOpts` 的 `joi.isSchema(schema)` + `schema.validate(opts)`（dist/Kernel.js:160-169），且 `optsSchema(joi)` 注入的是同一实例（插件侧无版本错配）；joi 18 两 API 均在。engines：joi 18.2.8 要求 node>=20，根 package.json `node>=22`、CI 全部 node 22——兼容。注意点：joi 17→18 是跨大版本覆盖，超出 Taro 上游支持面（上游声明 joi ^17），记录为 watch item。
- **实际安装目录复核**：`node_modules/.pnpm` 下存在 webpack@5.91.0/5.94.0/5.104.1/5.110.3 与 joi@17.13.4 多代目录。lockfile 已不含这些版本（仅 5.104.1/18.2.8），且逐一验证当前无任何包链接到旧版本（live 链接均为 5.104.1/18.2.8）——属**历史安装残留的不可达垃圾目录**。

> **V6-R3-05 [P3|构建]** ① `.pnpm` 残留多代虚拟 store 会让"按 node_modules 口径"的漏洞扫描误报多版本，建议择机删 node_modules 重装或 `pnpm prune`；② 全量键 `"webpack": "~5.104.1"` 会把未来任何新增的 webpack 传递依赖强制到 5.104.x（当前树无 webpack@4 消费者，已验证无冲突），后续若引入需要其他大版本 webpack 的工具链需回收为定点 override。

### 1.4 mine 注释炸弹 — 核对通过

`9a4a04d`/`ebfd276` 波次在 mine 页 style 块新增的 theme token 说明注释为多行安全形态（`/*` 与 `*/` 各自独占行，正文中的 `--bg-card / --text 系` 等无早终止 `*/`）。全仓扫描（apps/mini-program + apps/admin + packages 全部 .vue/.scss/.css）：

- `--[a-zA-Z0-9]+-\*/` 模式：**0 命中**；
- 同行双 `*/` / 注释内嵌块注释模式：**0 命中**。

无其他注释炸弹——核对通过。

### 1.5 config/index.ts 双页注册一致性 — 核对通过（1 项 P3 备注）

脚本推演（非人眼比对）：`config/index.ts` 的 `mini.subPackages` 与 `src/app.config.ts` 的 `subPackages` 按 root 逐页集合比较——**7 个分包（errand/trade/ai/schedule/rating/cross/misc）全部 0 diff**，含任务点名的 activity-verify/errand-rate/seller/rider-apply 四页；主包 19 页 + 分包 69 页 = 88 个注册页面在磁盘均有对应入口文件（`<path>.vue` 或 `<path>/index.vue`），`missing files: 0`。

> **V6-R3-06 [P3|mini·历史遗留]** 磁盘存在 `src/pages/error/index.vue`，未注册于 app.config.ts、全仓无任何跳转引用（早于本批的历史遗留，非 v6 引入）。Taro 不编译未注册页面故无包体影响，属死代码；建议删除或注册。另：package_misc 10 页无 `index.config.ts`（activity-list/sign-up/activity-verify 等），Taro 合法（继承 app 级 window 配置），仅作信息记录。
>
> **双注册漂移风险（机制备注，非本次发现）**：Taro 4 以 `app.config.ts` 为权威，`config/index.ts` 的 `mini.subPackages` 并非 Taro 4 schema 字段（历史遗留的冗余清单）。本次两份清单恰好全等，但每次增页都要人工双改，建议后续删除 `mini.subPackages` 或在两处各加"与 app.config.ts 同步"互指注释。

### 1.6 文档 V38 缺口 — **确认存在**（V6-R3-01 [P2|文档]）

V38（`V38__performance_indexes.sql` + `rollback/U38__rollback_performance_indexes.sql`）已入库。`DATABASE-MIGRATIONS.md` **已完整同步**（适用版本头、§2 清单第 68 行 V38 行、§3 动态模式"V32~V38"、§4 init 路径 V1~V38、§5 dry-run V1→V38、§7 变更记录 2026-09-10 两行），V38 清单行内容与迁移文件本体逐项核对一致（`bbs_remind`/`bbs_score_record` 基线快照建表 + B 表 12 条索引 + 删除 V10 重复旧索引 + `reconcileErrandFulfillment` 配套改造；U38 随附）。

**未同步的待改点（5 处，全部仍写 V1~V37）**：

| # | 文件:行 | 现文 | 应改为 |
|---|---|---|---|
| 1 | `README.md:94` | `Flyway (V1~V37)` | `Flyway (V1~V38)` |
| 2 | `README.md:110` | `数据库迁移说明：V1~V37 清单` | `…V1~V38 清单` |
| 3 | `AGENTS.md:8` | `Flyway (V1~V37)` | `Flyway (V1~V38)` |
| 4 | `AGENTS.md:275` | `数据库迁移说明（V1~V37 / …）` | `（V1~V38 / …）` |
| 5 | `docs/README.md:12` | `数据库迁移说明：V1~V37 清单` | `…V1~V38 清单` |

（`docs/operations/RELEASE-AND-ROLLBACK.md`、`scripts/check-migration-consistency.mjs` 均无硬编码版本区间，无需改。）

### 1.7 admin-api.md 补录与 KNOWN-ISSUES 登记簿 — 部分缺口（V6-R3-02 [P2|文档]、V6-R3-03 [P2|文档/运维]）

**已补录（核对通过）**：admin-api.md 新增第 4 节完整收录 P1 批次（`08313ff`/`463e832`）用户端接口——二手**降价改价** `PUT /{id}/price`、发货 `PUT /{id}/delivery`、退款凭证/仲裁、组局 `GET /{id}/joined`、活动**核销**三端点（check-in 带 verifyCode / my-signup / verify 权限+限流）、跑腿双向**评价** `POST /{id}/rate` + `GET /{id}/ratings` + list 的 sort 白名单、AI 会话 CRUD 四端点；原 4~6 节顺延为 5~7 节，§7 有变更记录行。权限模型两处（ROLE_ADMIN 来源 / SUPER_ADMIN 现状）与代码一致。

**缺口 1（V6-R3-02）**：`9a4a04d` 新增 `POST /v1/auth/logout`（AuthController:146-177，吊销 access 入黑名单 + 删 refresh，限流 10/60s）——**admin 前端**（`apps/admin/src/api/modules.ts:22` + `stores/auth.ts` E1 修复，主动登出 revoke=true / 被动 401 传 false 防循环）与 **mini**（`services/api/auth.ts:13`，mine 页 handleLogout 接线）双端已消费，但 admin-api.md **未收录**（该端点直接关系管理端会话生命周期），文档头"HEAD `463e832`"已过期（实际 HEAD `9a4a04d`），§7 变更记录缺行。

**缺口 2（V6-R3-03）**：KNOWN-ISSUES 第 10 节登记簿本身**无 traceId 双轨/私钥日志条目**（这两项只存在于存档审计 `dim-observability.md` A1/B1），故无"已修项仍标未修"的翻转需求；`9a4a04d` 已实际修复 A1（PayConfigServiceImpl:79-81 私钥仅输出长度+前 4 位掩码）、A2（code2session 仅打 keys/masked openid）、B1（GlobalExceptionHandler:51-53,334-335 改读 MDC traceId，删除自造 8 位 UUID）、B2-1（AsyncConfig 补 TaskDecorator）、E1（登出接线）。但**第 11 节变更记录止于 P1 批次行，缺 9a4a04d 批次行**（A1/A2/B1/B2-1/E1/DIM-A1/DIM-A2/V38/overrides），按本文"修复/新增已知问题时更新第 11 节"的维护约定应补记；dim-observability.md 结论速览仍表述为"2 处高危红线 + 1 处双轨冲突"（存档原文可保留，建议加一行"修复状态见 KNOWN-ISSUES 变更记录"指针）。第 10 节既有 V3-R1-6 / V4-R1-4 / V4-R3-6 / V4-R3-7 / PM-SOCIAL-P07 各行状态复核：前四项未涉及本批改动维持"未修/接受风险"正确；PM-SOCIAL-P07 翻转为"已修（V5-R1-2）"与 `SignUpServiceImpl.checkIn` 现行为一致。

---

## 2. 发现清单汇总

| 编号 | 级别 | 域 | 摘要 | 建议 |
|---|---|---|---|---|
| V6-R3-01 | P2 | 文档 | README.md:94/110、AGENTS.md:8/275、docs/README.md:12 共 5 处仍写 V1~V37，V38 已入库未同步（DATABASE-MIGRATIONS.md 本体已同步正确） | 5 处 `V37`→`V38` |
| V6-R3-02 | P2 | 文档 | `POST /v1/auth/logout`（9a4a04d）双端接线但 admin-api.md 未补录；文档头 HEAD 号过期；§7 缺变更行 | §4 或权限模型节补登出端点 + 更新 HEAD + §7 补行 |
| V6-R3-03 | P2 | 文档/运维 | KNOWN-ISSUES §11 缺 9a4a04d 批次行（A1/A2/B1/B2-1/E1/DIM-A1/A2/V38/overrides）；dim-observability 结论速览无修复指针 | 补变更记录行 + 存档报告加状态指针 |
| V6-R3-04 | P3 | 前端契约 | admin 活动/报名页 `list‖records` 双读成死代码（无害）；`/v1/ai/chat/sessions` 为未登记的裸 Page 返回偏离（mini 读 records 正确） | 清理或注释；dim-api-contract A2 补行 |
| V6-R3-05 | P3 | 构建 | .pnpm 残留不可达的 webpack 5.91/5.94/5.110 与 joi 17.13.4 旧目录（扫描口径会误报）；全量 webpack override 对未来新增消费者强制 5.104.x；joi 18 超出 taro 上游支持面（当前兼容已验证） | 择机重装/prune；引入新工具链时回收定点 override |
| V6-R3-06 | P3 | mini | `src/pages/error/` 孤儿页面（未注册、零引用，历史遗留）；config/index.ts mini.subPackages 为冗余双清单（本次全等，有漂移风险） | 删除或注册；删冗余清单或加互指注释 |

**核对通过项（无需改动）**：CompatPage 移除的 mini/admin 消费评估；pageSize 别名前后端契约与双路径测试覆盖；`pnpm audit` 0 漏洞复验 + lock 单版本收敛（webpack 5.104.1 / joi 18.2.8）；mine 注释炸弹全仓 0 残留；config 双页注册 7 分包 88 页全等且磁盘无缺文件；PM-SOCIAL-P07 登记簿翻转正确；i18n 四 locale key 集合一致（ja-JP `@review` 为预存标记键非本批引入）。

---

统计：专项核查 7 项全执行｜核对通过 6 项 / 有缺口 3 项｜发现 6 条（P0 0 / P1 0 / P2 3 / P3 3）｜文档待改点 5+2 处｜实跑验证：pnpm audit 通过、admin vitest 48/48、mini vitest 7/7。
