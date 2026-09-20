# VC-175 · 台账 B-1 收尾 —— 迁移判据从"清单引用"变成"敲得动的开写门禁"

- 卡号：VC-175（号段 VC-170~179，接续 VC-170~174）
- 泳道：L8（交付面 / 配置与发布 / 观测），仓 `feige-campus`，分支 `qoder/L8-0921`，提交基线 `db93eb45`
- 运行时：Temurin OpenJDK 21.0.11+10-LTS / Maven 3.9.16（离线 `-o`）/ Spring Boot 3.5.16 / Flyway 11.7.2 / H2 2.3.232 / node v26.4.0
- 树上实测：`Tests run 1570 / Failures 0`（reactor `verify`，11 模块），`-Pci` 下 `BugInstance size is 0` × 11 模块
- 门禁：`verify-deploy.ps1 -Environment staging` → **PASS 60 / FAIL 0**
- 未做的事：没有起过任何进程，没连过真 MySQL，没有 staging。下面所有"可用"都只到"单测 + 清单一致"这一层。

## 一 缺陷实况（含"为什么一直没被抓住"）

上一卡（VC-170~174）把 B-1 登记为阻塞项，原文是"`/api/v2/admin/migrations/status` 无实现"。
这一句其实还是轻的。真实链条是四段，前三段各自都成立：

| 段 | 事实 | 单独看 |
|---|---|---|
| 清单 | `k8s-v2/base/backend-configmap.yaml` 声明 `FEIGE_V2_MIGRATION_PROBE_PATH` | ✅ 引用了 |
| 边缘 | ingress/nginx 对 `/api/v2/**` 放行，不额外拦这个路径 | ✅ 打得通 |
| 脚本 | `blue-green-deploy.ps1` 第 4 步按 `currentVersion / current / version / migrationsApplied` 顺序解析并比对 head | ✅ 解析器是对的 |
| 服务端 | 没有任何类服务这条路径；且该前缀在鉴权后面 | ❌ **恒 401/404** |

前三段的"对"恰好把第四段的缺失掩盖掉了：门禁原先只判"清单有没有引用这个判据"
（`verify-deploy.ps1` 第 5 节那句 `清单已引用（只证明引用）`），引用成立就绿。
一个永远拿不到 200 的判据在清单层看起来和一个好判据完全一样。

第二个坑是路径本身。`/api/v2/admin/**` 是鉴权前缀，而发布机发的是匿名 GET
（`Invoke-HttpGet` 不带 `Authorization`）。就算有人照着清单里的字符串去实现，
交付出来也是 401 —— 表现和没实现一模一样，而且更难查，因为"实现了"会让人觉得已经修好了。

## 二 先红与判定力

红灯按顺序留了三份，其中两份是我的夹具/驱动自己错了，原样保留：

1. `mvn-adapter-run1.txt` —— 9 条用例先红 2 条。原因是夹具自己错了：`pending` 那条只
   `configure(...).load()` 没调 `migrate()`；`missingFlywayBean` 那条把未 `refresh()` 的
   上下文喂给 actuator，查 bean 直接抛异常，于是走到了 `MIGRATION_INFO_FAILED` 而不是想测的分支。
   这一版顺带把一个事实钉了出来：**未初始化的上下文会让 `flywayBeans()` 抛异常**，
   所以那条分支的注释里写明了要 refresh。
2. `mvn-run3.txt` —— `-Dtest=A+B+C` 用 `+` 分隔，surefire 一条都没匹配上，仍然 `BUILD SUCCESS`。
   这就是"跑过 ≠ 现在绿"的又一次真实发生，也直接导致变异脚本增加 `ran === 0 → 探针失效` 这条判据。
3. `mvn-run4.txt` —— 对照组 `GET /api/v2/orders/…`（不带版本头）期望 401、实际 426：
   版本闸门排在认证过滤器之前。夹具的期望错了，不是实现错了；改法是那条对照组补上合法版本头，
   于是它测的确实是认证层。

绿灯：`mvn-run5-green.txt` 39/39（适配器 9 + 装配 3 + 可达性 4 + 判据控制器 8 + 闸门过滤器 9 + WriteGate 6）。

变异检验 `mutate-VC-175.mjs` → **13/13 检出**，见 `mutation-run2-all-green.txt`。要点：

- `A3` 把 head 改回"版本字符串字典序"后，只有 1 条用例转红 —— 就是我为了这条变异而铺的
  V1..V10 夹具（字典序最大是 "9"，真实 head 是 "10"）。这条变异证明代码注释里点名的历史坑
  现在是有机器的。
- `A1` 是本次实现期才发现的真缺陷：Flyway 的 `FAILED` 行 `isApplied()` 也是 `true`
  （`MigrationState(FAILED, resolved=1, applied=1, failed=1)`，从 flyway-core 11.7.2 字节码读出）。
  我最初写的是"标 failed 但继续计数"，于是失败迁移既抬条数又占 head。
  改成 `continue` 之后才有资格谈这条变异。
- `A12` / `A13` 落在 `V2GatewayProperties` 的两份名单上（公开集 / 闸门豁免集）。
  这两条是"实现好了但敲不动"的两个具体开关：删公开集 → 401；删豁免集 → 426。
- 所有变异都被要求**在行为上**检出：只导致编译失败的变异记为探针失效（`A13` 第一版就是这样，
  `//MUT` 把行尾的 `: List.copyOf(...)` 吃掉了），改到能落到断言上才算过。

## 三 实现

| 文件 | 作用 |
|---|---|
| `feige-web/.../rest/MigrationStatusSource.java` | 端口 + `MigrationStatus` record。存在的理由是"控制器要能在没起进程时被证明 fail-closed" |
| `feige-web/.../config/FlywayEndpointMigrationStatusSource.java` | 唯一实现：读 actuator 的 `FlywayEndpoint` 描述符，按 `installed_rank` 取 head |
| `V2ReadinessController` | 新增 `GET /api/v2/health/migrations`；不可用/有失败记录 → 503 |
| `V2WebConfiguration` | `migrationStatusSource(ObjectProvider<FlywayEndpoint>)` |
| `feige-web/pom.xml` | `+ flyway-core`（`MigrationState` 是类型引用，避不开）、`+ h2`(test) |
| `k8s-v2/base/backend-configmap.yaml` | `FEIGE_V2_MIGRATION_PROBE_PATH` → `/api/v2/health/migrations` |
| `scripts/v2/blue-green-deploy.ps1` | `$readyProbe` / `$migrationProbe` 单点定义，第 4 步消息不再写"需 Java 侧补" |

三个不是"顺手"的设计决定：

1. **不实现 `/api/v2/admin/migrations/status`。** 清单里那个字符串是错的，照它实现会得到一个
   永远 401 的判据。改的是清单，并在控制器 javadoc 里写清为什么不回到原路径 —— 否则下一个人会
   把"路径不一致"当 bug 修回去。
2. **不注入 `Flyway` 自己去查库。** `V2ModuleArchitectureTest#webLayerIsAdapterOnly` 的口径是交付层
   不碰数据访问；今天用 Flyway 查历史表，明天就有人用它查业务表。走 actuator 与
   `/ready` 走 `HealthEndpoint` 是同一条路。
3. **`ObjectProvider` 而不是直接注入。** `FlywayEndpointAutoConfiguration` 带
   `@ConditionalOnAvailableEndpoint`：把 flyway 端点从 exposure 里去掉是一行配置的合法操作，
   直接注入等于"关掉一个 actuator 端点，整个后端起不来"。现在缺席是原因码
   `NO_FLYWAY_ENDPOINT` + 503，仍然不开写。

fail-closed 的原因码共 5 个，两两可区分（`NO_FLYWAY_ENDPOINT` / `MIGRATION_INFO_FAILED` /
`NO_FLYWAY_BEAN` / `AMBIGUOUS_FLYWAY_BEANS=n` / `NO_APPLIED_MIGRATION` 与 `ONLY_FAILED_MIGRATION`）。
读不到事实一律 503 且**不带异常原文**：这是免鉴权路径，Flyway 的消息里有 JDBC 地址。

## 四 真实依赖复验（以及它不能证明什么）

| 依赖 | 是否真实 | 实测位置 |
|---|---|---|
| Flyway | ✅ 11.7.2，真跑 `migrate()`，真写 `flyway_schema_history` | 适配器测试 5 条 |
| 数据库 | ✅ H2 2.3.232 内存库，每用例独立库名 | 同上 |
| actuator `FlywayEndpoint` | ✅ 真上下文 + 真 bean 工厂（多 bean 用例造 `AMBIGUOUS_FLYWAY_BEANS=2`） | 适配器/装配测试 |
| 过滤器链 | ✅ 真 `V2GatewayGateFilter` + `V2AuthenticationFilter`，名单取生产默认值 | 可达性测试 4 条 |
| `HealthEndpoint` | ❌ 这里 mock（可达性只测链与映射）；真端点版在 `V2ReadinessControllerTest` | 两处互补 |
| MySQL / 进程 / k8s | ❌ 完全没碰 | 见下"待环境" |

**这套测试不能证明的事**：V2 后端今天在本机根本起不来（B-3：无进程级证据），所以
"`/api/v2/health/migrations` 在真进程里返回 200"没有任何证据；父子上下文（测试切片、
actuator 的多上下文渲染）下的摊平行为只覆盖了单上下文 + 同上下文两 bean；
H2 的历史表与 MySQL 的 `installed_rank` 语义是否完全一致，没验过。

待环境清单（可直接执行，不靠 mock 顶替）：

```bash
# 1. 起真库 + 真进程后，匿名读判据；期望 200 且 currentVersion == 迁移目录里的最大 V<n>
curl -s http://127.0.0.1:8080/api/v2/health/migrations
# 2. 停写窗口里再读一次：期望仍是 200（判据必须活过自己参与的闸门）
V2_WRITE_FROZEN=true curl -s http://127.0.0.1:8080/api/v2/health/ready
# 3. 故意漏跑最后一支迁移后重启：期望 currentVersion 落后一位，脚本第 4 步 exit 14
# 4. 把 management.endpoint.flyway.enabled=false 后重启：期望 503 + reason=NO_FLYWAY_ENDPOINT，且进程正常起来
```

## 五 门禁

`verify-deploy.ps1 -Environment staging` → `PASS 60 / FAIL 0`（`verify-deploy-after-b1.txt`）。
第 6 节新增的可判定性现在覆盖：

- 路由清点分母：`32 个 @RestController / 98 条方法级映射`
- 三条切换判据端点（`/api/v2/auth/login`、`/api/v2/health/ready`、`/api/v2/health/migrations`）
  逐个判"有 Java 映射 **且** 在免鉴权公开集里"
- 写探测路径必须**没有**映射（404 才能证明"写入口已开放"）
- 停写三段链 + 应用侧真的读它
- readiness 分组含 `db/redis/rabbit`（4 项）

门禁的判据是跨产物的：改 ConfigMap 里的路径、改 `DEFAULT_PUBLIC_PATHS`、删控制器上的
`@RequestMapping` 三种改法都会让它变红，而这三种改动各自看都"只是改个字符串"。

## 六 同族清扫（含越界说明）

同族 = "一个产物引用了另一个产物的东西，但没人核对对方是否真的提供"。这一族在本卡扫到两处：

1. `blue-green-deploy.ps1` 里 `$localHead` 用 `[int]` 求最大再转字符串 —— 与适配器同一坑的另一处，
   **它本来就是对的**，实测确认（不是猜的：`$v = [int] $matches[1]`）。两处现在同型。
2. 期望版本比对是字符串相等。若哪天有人写 `V03__x.sql`，Flyway 的 version 是 `"03"` 而脚本的
   head 是 `"3"` → 恒不一致（fail-closed 方向，但会莫名卡住切换）。没有新加检查：
   `FlywayBaselineTest#migrationVersionsAreContiguous` 断言文件名必须是 `V<n>__`（n 从 1 连续，
   零填充过不了），这条不变量已经由既有门禁把住。在这里记一句是为了让下一个改命名规则的人知道。

**没做也不该在这里做的**：

- `feige_v2_*` 指标 0/14 —— B-2，另开 VC-176。它和判据同族（"规则引用了没人注册"），
  但一次提交里既改判据又铺开指标会让回滚半径变成两件事。
- `check-contract-sync.mjs` 在 HEAD 上就红（`RESPONSE_DRIFT_MAXIMUM` 应为 0）—— B-5，归 L7，不碰。
- `EXECUTION-STATUS.md` 第 0 节"Docker 未运行"已被上卡实测否证 —— B-6，归 L6 重写。
- `application.yml` 这次**一行都没动**（上卡为那 2 行改动登记过给 L6，本卡不需要新触碰）。

## 七 兼容矩阵

| 对端 | 依赖的形状 | 本卡如何对齐 | 版本相关事实（升级须复核） |
|---|---|---|---|
| `blue-green-deploy.ps1` 第 4 步 | `currentVersion`/`current`/`version`/`migrationsApplied` 四选 one，再判 `failed` | 响应字段名与顺序按此钉住；不新造字段 | Boot 3.5 `FlywayEndpoint.FlywayBeansDescriptor.getContexts()` |
| 脚本对 `data` 包裹的容忍 | `if ($mj.data) { $data = $mj.data }` | 本卡响应是裸对象，脚本两条路都能走 | — |
| 清单 `FEIGE_V2_MIGRATION_PROBE_PATH` | 字符串必须等于控制器映射 | 同一提交内一起改，且 verify-deploy 会比对 | — |
| Flyway 语义 | `FAILED` 行 `isApplied()=true` 且占 `installed_rank` | 显式 `continue`，并有用例 + 变异 | **flyway-core 11.7.2 字节码实测**（`MigrationState` 三布尔 = resolved/applied/failed）；升级到 12.x 需重跑 `A1` |
| actuator exposure | `@ConditionalOnAvailableEndpoint` 可让端点 bean 消失 | `ObjectProvider` + `NO_FLYWAY_ENDPOINT` | Boot 3.5.16 `FlywayEndpointAutoConfiguration` |

## 八 回滚

单提交回滚（`git revert <sha>`），影响面：

- 代码：3 个新文件 + 2 个改动文件回到上卡状态；`feige-web` 的 `flyway-core`/`h2` 依赖回到未引入。
- 清单：`FEIGE_V2_MIGRATION_PROBE_PATH` 与控制器映射在**同一提交**里，回滚不会留下"清单指向实现"
  或"实现无清单"的半状态。
- 回滚后的表现：`verify-deploy.ps1` 回到 1 条 FAIL（该端点无映射），`blue-green-deploy.ps1`
  第 4 步 `Stop-AndHold … 14` → **不开写**。也就是说回滚方向是 fail-closed 的，
  这是本卡唯一不需要额外兜底的性质。
- 不动 V1：本卡全部落在 `server-v2/`、`scripts/v2/`、`k8s-v2/`，`server/`、`src/`、`taro-app/` 零改动
  （Task 17 的口径是"预演期禁止删 V1"）。
