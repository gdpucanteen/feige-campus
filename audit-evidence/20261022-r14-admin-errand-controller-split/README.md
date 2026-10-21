# R-14 第三刀：`V2AdminErrandController` 按子域拆分（端点/鉴权/契约不变）证据

- 任务：Team `task-37`（R-14 上帝类拆分 · 第三刀 · Controller 层）
- 时间：2026-10-22 04:05–04:20（Asia/Shanghai）
- 仓库：`C:\Users\Admin\Desktop\feige-campus`，HEAD `32de7845`（工作树含其他任务的在途改动；**本任务未 git commit**）
- 对象：`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminErrandController.java`
  （HEAD 1276 行 / 27 个 `@*Mapping` 处理器 / 13 个构造器依赖）
- 结论：**PASS**——端点集合与契约面逐字段零变更；原类删除后 4 个新控制器承载同一端点集；
  feige-web 912 tests 全绿；`-Pci verify -DskipTests`、ArchUnit 定向、3 道 V2 门禁全部 EXIT=0。

## 1. 边界（先写清楚，避免把本证据读成发布证据）

- **本证据只覆盖**：feige-web 模块单测（`-pl feige-web -am test`）、全链路编译、CI 静态 verify、
  ArchUnit 2 个类、3 道 V2 node 门禁、端点契约面静态 diff。
- **未验证**：`-Pintegration` 真库集成泳道未跑（本刀无写路径/DB/契约改动）；
  `feige-bootstrap` 全量单测未跑（ArchUnit 定向命令已从源码编译全部 12 个 reactor 模块的
  main+test 源码，但只执行了 2 个 ArchUnit 类）；真实容器启动/HTTP 端到端未跑；
  staging/生产行为无证据。**单测与静态门禁全绿 ≠ staging 可用**。
- **未改动**：OpenAPI（`packages/api-contract/**` 无改动）、数据库/Flyway、前端、其他模块业务代码。
- **可回滚**：原类在 HEAD 受版本控制，`git show HEAD:server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminErrandController.java`
  可取回完整原文；本刀全部改动都在 `server-v2/feige-web/src/main/java/.../rest/admin/**` 与
  `server-v2/feige-web/src/test/**` 内。
- **并行边界**：同期其他会话在 `feige-commerce`（R-14 第二/第四刀）与 `apps/mini-program` 有在途改动；
  本刀未触碰这些文件。所有 Maven 命令经 `scripts/v2/mvn-lock.ps1` 串行（R-22）。

## 2. 结论摘要

| 维度 | 迁移前 | 迁移后 | 判定 |
|---|---|---|---|
| 端点数量（`@*Mapping` 处理器） | 27 | 27（4 个控制器：5+8+4+10） | 集合相同 |
| 端点契约面（method/path/handler/注解/签名/请求体/响应类型/幂等/审计/出参闸/响应头） | — | — | **逐字段 diff = 空** |
| 承载控制器 | 1 个类 1276 行 | 4 个类 385/486/200/443 行（合计 1514 行，含拆分类头/共享辅助重复） | 原类删除 |
| 构造器依赖 | 13 | 7 / 7 / 2 / 3（按子域裁剪） | 下降 |
| `@Transactional`（控制器内） | 0 | 0 | 事务仍在应用服务用例内，未改 |
| 方法级鉴权注解（`@PreAuthorize/@Secured/@RolesAllowed`） | 0 | 0 | 权限本就由路径规则承担，见 §5.7 |
| record 声明 | 40 | 41（唯一重复：`AdminActionReceipt` 在 Rider/Risk 各 1 份） | 契约形状逐字一致 |
| feige-web 单测 | 912 / 0 / 0 / 0 | 912 / 0 / 0 / 0 | 全绿 |
| 编译 / CI verify / ArchUnit / V2 门禁 | — | 全部 EXIT=0 | 全绿 |

## 3. 迁移前端点清单与迁移后归属

逐字段完整清单（请求体/响应类型/状态注解/幂等/审计动作/出参闸/id/wire）见
[`endpoint-inventory.md`](endpoint-inventory.md)；机器可读快照见
`endpoint-inventory-before.json` / `endpoint-inventory-after.json`。

> 口径说明：任务描述里的"28 public"= **27 个端点处理器 + 1 个 public 构造器**；
> 本刀迁移的是 27 个 `@*Mapping` 端点（全部），构造器按子域重写。

分组与端点（HTTP 方法 + 完整路径在拆分前后**完全一致**）：

| 迁移后控制器 | 端点数 | 端点（handler ← 原类同名方法） |
|---|---|---|
| `V2AdminErrandOrderController` | 5 | `GET /orders`(listAdminErrandOrders)、`GET /rescue-queue`(listErrandRescueQueue)、`GET /orders/{id}`(getAdminErrandOrder)、`POST /orders/{id}/contact`(viewAdminErrandContact)、`POST /orders/{id}/receipt-code/reset`(resetErrandReceiptCode) |
| `V2AdminErrandRiderController` | 8 | `GET /riders`(listAdminRiders)、`POST /riders/{id}/approve`(approveErrandRider)、`POST /riders/{id}/qualification`(setErrandRiderQualification)、`POST /riders/{id}/service-window`(setErrandRiderServiceWindow)、`POST /riders/{id}/service-zone`(setErrandRiderServiceZone)、`POST /riders/{id}/suspend`(suspendErrandRider)、`POST /riders/{id}/deny`(denyErrandRider)、`GET /riders/{id}/documents`(riderDocuments) |
| `V2AdminErrandConfigController` | 4 | `GET /config`(getErrandConfig)、`POST /config/drafts`(createErrandConfigDraft)、`POST /config/drafts/{id}/publish`(publishErrandConfig)、`POST /config/rollback`(rollbackErrandConfig) |
| `V2AdminErrandRiskController` | 10 | `POST /orders/{id}/sla-tasks`(createErrandSlaTask)、`GET /sla-tasks`(listErrandSlaTasks)、`POST /sla-tasks/{id}/close`(closeErrandSlaTask)、`POST /orders/{id}/risk-appeals`(fileErrandRiskAppeal)、`GET /risk-appeals`(listErrandRiskAppeals)、`POST /risk-appeals/{id}/resolve`(resolveErrandRiskAppeal)、`POST /orders/{id}/dispute/resolve`(resolveErrandDispute)、`POST /orders/{id}/post-completion-dispute/resolve`(resolveErrandPostCompletionDispute)、`POST /orders/{id}/risk`(markErrandRisk)、`POST /orders/{id}/rider-default`(declareErrandRiderDefault) |

四个新控制器的类级前缀均为 `@RequestMapping("/api/v2/admin/errand")`，方法级映射注解
逐字沿用原类，因此**最终 URL 与 HTTP method 零变化**（Spring 允许同一路径前缀由多个控制器承载）。
未抢占既有类名：同包已有 `V2AdminErrandProfileController`（`/api/v2/admin/users/{id}/errand-profile`）
与 `V2AdminErrandZoneController`（`/api/v2/admin/errand/zones/**`），本刀未改这两个文件。

## 4. 迁移前后端点清单 diff（必须为空）

**方法**：解析迁移前 HEAD 原文与迁移后 4 个新文件；按 `(HTTP method, 完整 path)` 对齐；
逐字段比较：

- `handler`（Java 方法名）
- 方法级注解全文：`@GetMapping/@PostMapping/...`（含 URL）、`@ResponseStatus`
- 完整方法签名：含 `@RequestParam` 名/默认值、`@PathVariable`、`@RequestBody @Valid`、参数顺序
- 请求体类型、响应类型
- 幂等校验：`requireIdempotencyKey`（收货码重置）vs `requireIdempotency`（其余写端点），逐端点一致
- `AdminAuditService.SensitiveAction` 审计动作码集合（17 个写/敏感端点、16 个唯一动作码）
- `AdminStateVocabulary` 出参词表闸键（含 `emitOrOmit`/`requireEmitted` 键与所在构造实参）
- `HttpServletResponse#setHeader`（`X-Errand-Task-Deduped`）
- `V2Wire` 折算调用

**结果（`logs/endpoint-diff-repo.log`，退出码 0）**：

```text
before=27 after=27 endpoints-diff=0
per-file: Config=4, Order=5, Rider=8, Risk=10
OK: 仓库落盘后的端点集合/注解/请求响应/幂等/审计/出参闸与迁移前逐字段一致（diff 为空）
```

同时做了两层机械对账（生成器 `repro/r14_split.py`，见 `split-report.json`）：

1. **行归属**：原文件 1276 行中，除 header/imports/类声明/字段/构造器/rebuilt 段外，
   所有非空行都被新文件的某个行区间**逐字覆盖**；重复覆盖只允许出现在登记的共享辅助/共享 record
   （5 组私有 helper + `AdminActionReceipt`）。
2. **成员逐字对账**：迁移前 88 个成员文本（方法 + record，构造器除外）与迁移后 88 个归一化
   成员文本一一对应；仅出现预期的计数增加：
   `requireId 1→4`、`requireApprovalRef 1→3`、`requirePageSize 1→3`、`requireIdempotency 1→3`、
   `requireCursor 1→2`、`AdminActionReceipt 1→2`（放置理由见 §5.4/§5.5），**成员文本零改写**
   （唯一的类名限定替换是 8 处 `V2AdminErrandController::helper` → 各自新类 `::helper`，语义相同）。

## 5. 拆分后文件、依赖与共享代码放置

### 5.1 新文件（同包 `com.feige.v2.web.rest.admin`）

| 文件 | 行数 | 端点 | 构造器依赖 |
|---|---|---|---|
| `V2AdminErrandOrderController.java` | 385 | 5 | `ErrandApplicationService`、`ErrandEvidenceService`、`ErrandLocationService`、`ErrandContactService`、`ErrandReceiptCodeService`、`AdminAuditService`、`TimeProvider` |
| `V2AdminErrandRiderController.java` | 486 | 8 | `ErrandApplicationService`、`AdminAuditService`、`TimeProvider`、`WalletApplicationService`、`AuthorQueryPort`、`RiderApplicationService`、`MediaApplicationService` |
| `V2AdminErrandConfigController.java` | 200 | 4 | `ErrandFulfillmentConfigService`、`AdminAuditService` |
| `V2AdminErrandRiskController.java` | 443 | 10 | `ErrandApplicationService`、`ErrandSlaTaskService`、`AdminAuditService` |

删除：`V2AdminErrandController.java`（1276 行，27 个端点全部迁完，未保留空壳门面）。

### 5.2 分组依据（按端点语义而非顺手切）

- **Order（订单工作台）**：列表/救援队列/详情 + 两个订单敏感动作（联系方式查看、收货码重置）。
  共用 `AdminErrandOrderRow/Detail` 行投影与筛选词表闸。
- **Rider（供给侧）**：骑手列表、审批/驳回/停用/资质/可服务时段与区域、证件照片查看。
  共用 `AdminRiderRow` 投影、`Riders` 应用入口与证件签名 URL 出参；`ERRAND_RIDER_*` 审计动作同簇。
- **Config（履约配置 E08）**：看板/草稿/发布/回滚，配置 payload 校验与 `CONFIG_PUBLISH/ROLLBACK` 审计同簇。
- **Risk（风控/救援）**：SLA 救援任务、风险误判申诉、待确认期/售后期争议裁决、风险等级、骑手违约回退。
  这组端点的共同点是"资金/风险处置"，共用 `errands.resolveDispute/markRisk/declareRiderDefault`
  与 `slaTasks.*`，事务边界都在应用服务用例内。

### 5.3 依赖字段裁剪

各控制器只持有本子域实际调用的依赖（表见 §5.1），未保留原类的其余字段；
构造器参数顺序沿用原构造器的**相对顺序**，`Objects.requireNonNull(..., "字段名")` 逐字保留。
13 → 7/7/2/3，避免把无关依赖带进新类。

### 5.4 共享私有辅助的放置（逐字复制，理由）

| 辅助 | 副本数 | 放置 | 理由 |
|---|---|---|---|
| `requireId` | 4 | 四个控制器各一份 | 三个以上子域共用；本包既有先例（`V2AdminErrandZoneController`/`V2AdminOrderController` 等各自持有 `requireId`/`MAX_PAGE_SIZE`） |
| `requireApprovalRef` | 3 | Order/Rider/Risk | 同上；异常码 `ADMIN_ACTION_REQUIRES_APPROVAL` 与文案逐字保留 |
| `requirePageSize` + `MAX_PAGE_SIZE` | 3 | Order/Rider/Risk | 只有这三个子域有游标分页 |
| `requireCursor` | 2 | Order/Rider | 同上 |
| `requireIdempotency` | 3 | Rider/Config/Risk | 原类只有这一枚"配置写操作必须携带 Idempotency-Key 头"的校验；**文案原样保留**（改文案=可观测行为变化） |
| `requireIdempotencyKey` | 1 | Order | 仅收货码重置使用，原类另一枚文案不同的校验 |
| `requireEnum` | 1 | Order | 仅订单列表/救援队列筛选 |
| `requireEnumValue`/`optionalEnum`/`requireSlaCursor` | 1 | Risk | 仅 SLA/申诉簇 |

不抽公共 `AdminParamGuards` 工具类的理由：会新增一个跨控制器共享面（本次目标是"行为不变的最小搬运"），
且本包既有代码的惯例就是每个控制器自持小型参数校验；逐字复制可保证异常码/文案/响应契约零变化，
门禁脚本的"按文件/形状对账"叙事也不被移动打散。**这是可知的技术债**：后续若再拆 Controller，
可单独开一刀抽 `package-private` 参数校验工具并同步单测/门禁。

### 5.5 共享契约 record 的放置

- 各子域独占的 record 随方法迁入所属控制器（请求体 + 响应体 + 分页信封）。
- `AdminActionReceipt`（管理端强操作回执）同时被 Rider（6 个写端点）与 Risk（5 个写端点）使用，
  在两文件**各声明一份同形 record**，而不是跨控制器 import 一个共享声明。理由：
  `scripts/v2/check-contract-sync.mjs` 的 H 段（出参值域闸）按 `(文件, 记录名)` 识别发射形状，
  并对该文件内每一处 `new R(...)` 逐构造点核对闸调用；若 record 只在 A 文件声明、B 文件构造，
  B 文件构造点会失去"同文件形状归属"（`EMIT_GATE_NOT_ON_SHAPE` 风险）。本包既有先例
  （`ActionReceipt`/`AnnouncementView`/`RatingView` 等同形 record 在两个控制器重复声明，见该脚本注释）。
  实测 H 段 69/69 过闸、裸发 0 项，证明该放置方式被门禁接受。

### 5.6 原类删除后的引用修正（全仓仅 3 个文件）

1. `V2AdminErrandProfileController.java`：`import ...V2AdminErrandController.AdminErrandOrderRow` →
   `...V2AdminErrandOrderController.AdminErrandOrderRow`；javadoc `{@link V2AdminErrandController}`
   与 `{@link V2AdminErrandController#rowOf}` 同步；`V2AdminErrandController::rowOf` →
   `V2AdminErrandOrderController::rowOf`（该文件是唯一跨类引用点，行投影复用同一套出参闸）。
2. `V2AdminEndpointHarness.java`（测试台架）：新增 `mvcAll(tenants, Object... controllers)`，
   原 `mvc(controller, tenants)` 委托给它 → 其余 20+ 测试类**零改**。
3. `V2AdminErrandControllerTest.java`：`setUp` 改为把 4 个控制器注册进同一个 standalone MockMvc；
   原有 20+ 用例的请求路径/断言**零改**（证明端点集合不变）。类名保留（原类测试覆盖同一 HTTP 端点集）。
4. Spring 装配：控制器是组件扫描的 `@RestController`，仓库里没有手写 `@Bean` 注册该控制器的配置；
   依赖服务均已是 Spring bean，拆分后无需改装配文件。
5. 新文件内部 8 处 `V2AdminErrandController::rowOf/evidenceItemOf/configViewOf/slaRowOf/appealRowOf`
   改为各自新类的静态方法引用（同一方法、同一语义）。

### 5.7 事务 / 权限 / 审计的迁移说明

- **事务**：原控制器内 `@Transactional` 数量 = 0（grep 全文件），拆分后仍为 0；
  事务边界本来就在 `ErrandApplicationService`/`ErrandSlaTaskService`/`ErrandFulfillmentConfigService`
  等应用服务用例内，本刀未动。
- **权限注解**：原控制器内 `@PreAuthorize/@PostAuthorize/@Secured/@RolesAllowed` 数量 = 0，
  拆分后仍为 0。管理端授权由 `AdminPermissionInterceptor` 的**路径规则**承担，规则未改且与 URL 绑定：
  `/api/v2/admin/errand/riders** → errand.riders`、`/api/v2/admin/errand/config/** → errand.settings`、
  `/api/v2/admin/errand/** → errand.orders`（`/api/v2/admin/users/*/errand-profile → users.read` 属档案控制器）。
  URL 零变化 ⇒ 权限判定零变化。
- **审计**：16 个唯一 `SensitiveAction` 动作码、17 个落审计端点全部随方法原样迁移；审计摘要串
  （如 `"contactView targetUser="`、`"receiptCode=RESET"`、`"checksum=" + view.checksum()`）逐字未改。
- **幂等**：收货码重置仍用 `requireIdempotencyKey`（"管理端跑腿写操作…"文案）；其余写端点仍用原
  `requireIdempotency`（"配置写操作…"文案原样保留——该文案在拆分前就用于这些端点，属既有可观测面）。
- **错误码/文案**：`VALIDATION_FAILED` / `ADMIN_ACTION_REQUIRES_APPROVAL` / `RESOURCE_NOT_FOUND`
  等构造点全部随方法逐字搬运；未新增/删除校验分支。

## 6. 验证命令与退出码

所有 Maven 命令均经 `scripts/v2/mvn-lock.ps1`（R-22 互斥），在 `server-v2/` 目录执行；
命令形式：`powershell -NoProfile -ExecutionPolicy Bypass -File ..\scripts\v2\mvn-lock.ps1 <mvn args>`。
日志在 `logs/`。

| # | 命令 | 日志 | EXIT | 读数 |
|---|---|---|---|---|
| 1 | 基线（有效读）：`mvn -B -ntp -pl feige-web -am test` | `baseline-test.log` | **0** | BUILD SUCCESS；feige-web **912/0/0/0**；上游 kernel 21、contracts 7、identity 152、content 153、social 116、commerce 329、money 106、platform 314；总耗时 50.1s（04:14:08 完成） |
| 2 | 拆分后编译：`mvn -B -ntp -pl feige-web -am test-compile` | `post-split-test-compile.log` | **0**（首次为 1，见 §6.1） | BUILD SUCCESS，main+test 源码全编译 |
| 3 | 拆分后全量：`mvn -B -ntp -pl feige-web -am test` | `post-split-test.log` | **0** | BUILD SUCCESS；与基线**逐模块计数完全一致**（feige-web 912/0/0/0；commerce 329/0/0/0；其余 8 个上游模块计数不变）；51.7s（04:16:10 完成） |
| 4 | CI 泳道：`mvn -B -ntp -Pci -pl feige-web -am verify -DskipTests` | `post-split-ci-verify.log` | **0** | BUILD SUCCESS，55.8s（SpotBugs/checkstyle 等 CI 插件全过） |
| 5 | ArchUnit 定向：`mvn -B -ntp -pl feige-bootstrap -am test -Dtest=V2ArchitectureCoverageTest,V2ModuleArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`（两个 `-D` 参数加引号，见 §6.2） | `post-split-archunit.log` | **0** | `V2ArchitectureCoverageTest` 7/7 + `V2ModuleArchitectureTest` 9/9 = 16/0/0/0；从源码编译 12 个 reactor 模块 |
| 6 | `node scripts/v2/assert-v2-only.mjs` | `gate-assert-v2-only.log` | **0** | mode=v2-tree files_scanned=2210 hits=0 exempted=23 |
| 7 | `node scripts/v2/check-contract-sync.mjs` | `gate-check-contract-sync.log` | **0** | B 后端 OK：69 个 Controller 文件 / 313 个 `@*Mapping` 全部与契约对账；B2 无处理器 0 条；H 段 71 枚举格 → 登记 69 / 过闸 69 / 裸发 0 / 无形状归属 0 |
| 8 | `node scripts/v2/check-gate-runtime.mjs --json` | `gate-check-gate-runtime.log` | **0** | `problems: []`，7 个 workflow job 依赖关系对账通过 |
| 9 | 端点 diff 复核（迁移前快照 vs 仓库落盘后文件） | `endpoint-diff-repo.log` | **0** | `before=27 after=27 endpoints-diff=0` |

### 6.1 被作废的两次基线（R-22 并发事故，如实登记）

- 第 1 次（04:10 前后）：`-File scripts\v2\mvn-lock.ps1` 相对路径在 `server-v2/` 下不存在（应 `..\scripts\v2\...`），未运行 Maven。
- 第 2 次（04:12 前后）：Maven 已启动，但同工作树另一会话的 `-Pci verify`/ArchUnit 也在跑，共享 `target/`
  被并发改写，`feige-web` testCompile 报 `com.feige.v2.commerce.* 程序包不存在`（commerce 自身 329 tests 全绿）；
  该读数**作废**。随后同树 Maven 空闲时重跑基线得到第 1 行有效读数。
- 归因依据：`mvn-lock` 的空闲检测/锁目录日志 + commerce 产物时间戳与其他会话命令时间窗重合；R-22 已实证并发 mvn 会互删 `target/` 并产生假红。**并发窗口内任何读数都不作数**。

### 6.2 环境坑（PowerShell 5.1 参数解析，记录避免复现）

本机 `powershell` 为 Windows PowerShell 5.1。向 `-File` 脚本透传 Maven 属性时，**带点号的 `-D` 属性必须加引号**，
否则 PowerShell 会在点号处拆分参数：

```text
powershell ... -File ..\scripts\v2\mvn-lock.ps1 ... -Dsurefire.failIfNoSpecifiedTests=false
# 实测 Maven 收到两块：-Dsurefire 与 .failIfNoSpecifiedTests=false → Unknown lifecycle phase
# 正确写法：
powershell ... -File ..\scripts\v2\mvn-lock.ps1 ... '-Dsurefire.failIfNoSpecifiedTests=false'
```

同理 `-Dtest=A,B` 的逗号参数也应整体加引号。第 5 行 ArchUnit 第一次 EXIT=1 就是这个原因（**与代码无关**），
加引号后 EXIT=0。另外：本机 pwsh 控制台输出中文会因代码页出现乱码，但仓库文件均为 UTF-8 无 BOM，
本刀所有新 Java 文件均用编辑工具写入（无 BOM）；证据日志按原始字节保存（UTF-8）。

## 7. 剩余风险与下一刀

- **R-14 未完成部分**（见 `audit-evidence/20261020-remediation-ledger/P2-STRUCTURAL-DECISIONS.md`）：
  `IdentityApplicationService`（1175 行/42 public）尚未拆；其他 web 层大控制器可按同一子域法继续拆
  （本刀只处理 `V2AdminErrandController`）。「ErrandApplicationService 五簇」已由并行会话完成（决策文档第四刀）。
- **集成证据缺口**：本刀未跑 `-Pintegration`；发布前按验收门 2 需补一次与拆分后代码同快照的真库 IT 证据。
- **共享辅助重复**：5 组参数校验在 2–4 个控制器各一份（理由见 §5.4），是登记的技债；后续可抽
  `package-private` 工具类，但需单独一刀并同步单测/门禁。
- **四控制器同前缀**：Spring 允许且 `check-contract-sync` B 段实测 69 Controller/313 mappings 对账通过；
  若后续改成按子路径前缀分散类级 `@RequestMapping`，必须保证拼出的最终 URL 不变（本刀刻意保留同一前缀）。
- **未提交**：本刀未 `git commit`；合并顺序建议先并入 commerce 两刀、再并入本刀，避免共享 `target/`
  的并发窗口；合并后需在干净窗口重跑一次基线命令确认。

## 8. 附件清单

- `endpoint-inventory.md`：27 条端点逐字段清单（迁移前后类、请求/响应、幂等、审计、出参闸、diff 空）
- `endpoint-inventory-before.json` / `endpoint-inventory-after.json`：机器可读快照（27 条）
- `split-report.json`：生成器自检报告（端点对账、成员逐字对账、行归属）
- `logs/baseline-test.log`（2.4MB）、`logs/post-split-test.log`（2.4MB）、`logs/post-split-test-compile.log`、
  `logs/post-split-ci-verify.log`、`logs/post-split-archunit.log`、`logs/gate-*.log`、
  `logs/endpoint-diff-repo.log`、`logs/gen-inventory.log`
- `repro/r14_split.py`（生成器：按行区间切分 + 三类自检）、`repro/compare_repo.py`（落盘后端点复核）、
  `repro/gen_inventory_md.py`（清单 Markdown 生成）
  - 复现说明：生成器期望拆前源文件仍在 `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminErrandController.java`
    （本刀完成后该文件已删除；可用 `git show HEAD:<path> > <temp path>` 临时取回后，把生成器里的 `SRC`
    指向该路径再跑；落盘后端复核 `compare_repo.py` 可直接对当前工作树运行）。
