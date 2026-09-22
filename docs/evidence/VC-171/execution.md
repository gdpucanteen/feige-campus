# VC-171 · Task 13 观测/限流/配置/发布 —— 切换判据与停写闸门的跨产物一致性

- 泳道：L8（campus V2 基础设施与切换准备）
- 卡：`VC-171`（号段 VC-170~179）
- 运行时与树身份：`Node v22.18.0` / `Temurin 21.0.11` / `Maven 3.9.16` / `Docker 29.8.0`；
  隔离工作树 `C:/Users/Admin/AppData/Local/Temp/fg-L8`，分支 `qoder/L8-0921`，
  基线 `234e3f5b`（`codex/v2-foundation`）+ 本会话改动。**本文所有数字都是这棵树上跑出来的。**
- 如何复跑：见 `docs/evidence/VC-173/cutover-runbook.md` §9。

## 一 缺陷实况（含"为什么一直没被抓住"）

切换窗口靠三件事支撑：**停得下写、判得出停没停、验得了健康**。本轮实测三件都有洞，
而且每一件都"看起来是好的"：

**缺陷 A：k8s 形态的停写闸门在应用侧没有任何落点。**
三段链的每一段都单独看是对的：

| 段 | 事实 | 位置 |
|---|---|---|
| ConfigMap 有闸门内容 | `feige-v2-write-gate.data.enabled: "true"` | `k8s-v2/base/backend-configmap.yaml:53-61` |
| 卷把它热挂载进 Pod | `mountPath: /etc/feige/v2/gate`，item `path: enabled` | `k8s-v2/base/backend-deployment.yaml:117-131` |
| 环境变量告诉应用去哪读 | `FEIGE_V2_WRITE_GATE_FILE: "/etc/feige/v2/gate/enabled"` | `k8s-v2/base/backend-configmap.yaml:50` |
| **应用读不读** | **不读。** 全 `server-v2` 对这个变量名的引用数 = 0 | 实测 grep，见 `verify-deploy-after.txt` 修复前的 FAIL 行 |

`V2GatewayGateFilter` 的 `writeFrozen` 是 `private final boolean`，来自
`feige.v2.release.write-frozen` ← `${V2_WRITE_FROZEN:false}`（**另一个变量名**）。
所以 `kubectl patch configmap feige-v2-write-gate` 之后：文件真的变了、ConfigMap 真的变了、
命令退出码 0，**而 V2 继续接受写入**。
操作员按 `k8s-v2/README.md` 第 6 节的台本做，会以为已经停写，ETL 于是与在线写入同时提交 —— 这是资金/事实完整性事故，不是可用性问题。

> 为什么一直没被抓住：`scripts/v2/verify-deploy.ps1` 原来有 52 项全 PASS，
> 但它对闸门只问"k8s 清单里有没有引用这个路径"（第 2 节 `k8s 探针/端点` 一项），
> 从不问"谁在服务它"。链条的三段各自有 owner，没有任何一个产物跨越这三段。

**缺陷 B：`/api/v2/health/ready` 一直是切换判据，但 Java 侧 0 实现。**
`blue-green-deploy.ps1` 第 5 步轮询它、`verify-deploy.ps1:230` 断言它被清单引用、
ConfigMap 把它写成 `FEIGE_V2_CUTOVER_PROBE_PATH`、`k8s-v2/README.md` §9 明确列它为"需要 Java 侧补齐的项"。
`grep '"/api/v2/health'` 在 `src/main` 下只命中 `V2GatewayProperties` 的两处豁免列表 —— 没有任何 `@GetMapping`。
结果：该路径无论停写与否都是 404，脚本第 5 步把"判据不存在"读成"V2 还没起来"。
> §9 那行表格其实早就写着"缺失时表现：切换脚本判定为 FAIL，不开写"。**登记过 ≠ 被门禁管住**；
> 一条只存在于表格里的欠账，和没有登记是同一件事。

**缺陷 C：写探测永远看不到 503，因为版本闸门排在停写闸门之前。**
`check()` 先算 `checkVersion()`，缺 `X-Client-Version` 直接返回 426；
而 `Invoke-WriteProbe` 发的 POST 不带这个头 → 无论冻结与否都是 426 → `Frozen = ($code -eq 503)` 恒为 false。
即：**即使缺陷 A 被修好，停写确认这一步仍然会把"已冻结"读成"未冻结"**，脚本随后开写。

**缺陷 D：`readiness` 分组不检查任何依赖。**
`application.yml` 只开了 `management.endpoint.health.probes.enabled: true`，
没有 `group.readiness.include` —— 该分组此时只含 `readinessState`。
于是 k8s 的 readinessProbe（`/actuator/health/readiness`）与缺陷 B 新补的端点，
在 MySQL/Redis/Rabbit 全挂时照样报 UP。`backend-deployment.yaml:97` 的注释
"readiness：DB/Redis/MQ 连通 + 迁移已到 head，决定该副本是否接流量"描述的是一条并不存在的判据。

## 二 先红与判定力

**先红（跨产物门禁，对 HEAD 生产代码）**：`verify-deploy.ps1` 第 6 节先落地，跑 HEAD 的 Java ——
见 `verify-deploy-red.txt`：

```
[PASS] V2 路由清点 :: 31 个 @RestController / 96 条方法级映射（分母）
[PASS] 切换判据端点 /api/v2/auth/login :: Java 侧有映射
[FAIL] 切换判据端点 /api/v2/health/ready :: ... 但 Java 侧无映射 => 判据恒 404
[FAIL] 停写闸门链条完整性 :: 应用侧无任何位置读取该变量（patch ConfigMap 不会停写）
[FAIL] 写探测携带客户端版本头 :: 探测不发版本头 => 版本闸门先返回 426，停写被判成"未停写"
  PASS 55 / FAIL 3 → 退出码 1
```

三条新判据一落地就各自抓到自己那条缺陷，且**同一次运行里 `/api/v2/auth/login` 必须为绿** ——
它是分母对照：清点器若整体失效（扫不到任何路由），login 也会红，三条 FAIL 就成了空喊。
另一条负对照是 6.3「写探测路径必须**没有**映射」：如果路由解析器过度匹配，它会红。

**先红（真进程行为级）**：`WriteGateTest#fileIsReReadOnEveryRequest` 与
`V2ReadinessControllerTest` 是新类，无法对 HEAD 直接跑，所以判定力用变异补 ——
见 `mutate-VC-171.mjs`，9 条变异全部被检出、还原写回经 sha256 校验：

| 变异 | 性质 | 结果 |
|---|---|---|
| M1 闸门读不到时改为放行 | fail-open | `WriteGateTest` 1 条转红 |
| M2 任何文件内容都算允许写入 | 停写失效 | 3 条转红 |
| M3 启动下限可被文件压回 | ETL 未完被开写 | 2 条转红 |
| M4 过滤器不再每请求读闸门 | 热停写失效 | 1 条转红 |
| M5 readiness DOWN 也回 200 | 恒绿判据 | 1 条转红 |
| M6 分组缺失当 UP | fail-open 分支 | 2 失败 + 1 错误 |
| M7 健康端点漏出依赖明细 | 免鉴权信息泄露 | 2 条转红 |
| M8 删掉 `application.yml` 的 `write-gate-file` 一行 | **缺陷 A 的正身** | 绑定测试转红 |
| M9 把该行改成错变量名 | typo 型静默失效 | 绑定测试转红 |

M8/M9 落在**描述符**上而不是 Java 代码上：`V2ReleasePropertiesBindingTest` 读的是
`feige-bootstrap` 那份真实 `application.yml`（不是测试里抄的一份），
所以"谁把那行删了/写错了"会变成单测红灯，而不是又一次静默。

变异脚本另有两条自检护栏：条数 ≠ 期望即判"探针失效"，锚点不唯一或找不到也算失效（不当成"检出"）。

## 三 实现

| 文件 | 改了什么 | 为什么这样 |
|---|---|---|
| `feige-web/.../security/WriteGate.java`（新） | 停写判据 = 启动配置 **OR** 闸门文件；文件侧 fail-closed | 误停写是可用性事故（改文件即恢复），误放行是数据事故（只能回滚）—— 两者代价不对称 |
| `feige-web/.../security/V2GatewayGateFilter.java` | `boolean writeFrozen` → `WriteGate`，每请求求值 | 只有每请求读，patch ConfigMap 才能在不重启 Pod 的情况下生效 |
| `feige-web/.../config/V2GatewayProperties.java` | 新增 `writeGateFile` 分量；重写类注释 | 原注释写"两个开关都必须启动生效、不能做成运行期可改的后台按钮" —— 对版本下限成立，对停写**是缺陷 A 的辩护词**。闸门文件不是后台按钮：改它需要集群 RBAC，且只能由发布流水线做 |
| 同上 | **刻意只留一个构造器**并写明原因 | `@ConfigurationProperties` 的 record 有两个候选构造器时 Boot 拒绝绑定整个 `feige.v2.release` 前缀。曾加的"四参便捷构造器"就是缺陷 A 的翻版 |
| `feige-web/.../config/V2WebConfiguration.java` | `WriteGate` 导出为 Bean，过滤器与健康端点共用一个实例 | 两处读同一个源，才不会出现"健康检查说没停写、请求被 503" |
| `feige-web/.../rest/V2ReadinessController.java`（新） | 转发 Boot 的 `readiness` 分组；UP→200 否则 503；只下发 `status` + `writeFrozen` | 不自己判依赖（避免两套互相矛盾的结论）；分组名写死不参数化（`show-details: never` 管不到自建路由）；分组缺失按不可信处理 |
| `feige-web/pom.xml` | + `spring-boot-starter-actuator` | 边缘 nginx 对 `/actuator/` 是 allow 内网 deny 全部，发布机侧只有 `/api/v2/health/ready` 一条路 |
| `feige-bootstrap/.../application.yml` | + `release.write-gate-file` 绑定；+ `group.readiness.include: readinessState,db,redis,rabbit` | 前者补 A、D 的落点。**这两行落在 L6 名下文件里**，见 §六的越界说明 |
| `scripts/v2/blue-green-deploy.ps1` | 写探测带 `X-Client-Version`，新增 `-MinimumClientVersion` | 修 C：不带版本头就永远判不到 503 |
| `scripts/v2/verify-deploy.ps1` | 新增第 6 节（6.1~6.6）跨产物一致性 | 让 A/B/C/D 四类从此**必须变红**，而不是靠表格提醒 |
| `k8s-v2/README.md` | §6 边界重写（两条判据读法、并集语义、fail-closed）；§9 表格标出已交付/仍欠 | 原文说脚本"用 health/ready 的 writeFrozen 字段判定"，与脚本实现（写探测）不一致 |

`verify-deploy.ps1` 第 6 节的判据构成（每条都能失败，不是清单复读）：

* 6.1 路由清点：**打印分母**（31 控制器 / 96 映射），清点器自己失效即判红；
* 6.2 切换判据端点：路径来源=发布脚本硬编码 + ConfigMap `*_PROBE_PATH` 自动收集；
  要求**既有 Java 映射又在免鉴权公开集里**（后者是 401 类缺陷，见 §六 B-1）；同路径去重，避免一个缺陷数成五个；
* 6.3 写探测路径必须**保持无映射**（它的语义就是"放行时落到路由层拿 404"）；
* 6.4 停写三段链：ConfigMap 声明 → 卷挂到该目录/文件名 → `server-v2/src/main/**` 里真有消费点；
* 6.5 写探测必须发版本头（在 `Invoke-WriteProbe` 函数体内找，找不到函数体本身判红）；
* 6.6 readiness 分组必须显式含 `db,redis,rabbit`。

## 四 真实依赖复验

| 依赖 | 本轮是否真的用了 | 证据 |
|---|---|---|
| Docker + 真 MySQL 容器 | **是**（Task 3 复跑，见 VC-170） | `task3-*.txt` |
| JVM 全量单测 | 是 | `full-reactor-test.txt`：BUILD SUCCESS，11 模块 1550 例 |
| 真进程启动 V2 | **否** | V2 目前仍起不来（`EXECUTION-STATUS.md` §7「V2 仍不可启动」+ 台账 B-3） |
| kubectl apply / 集群 | 否 | 本机只有 kubectl 客户端，无集群；`kubectl kustomize` 渲染由 verify-deploy 第 2 节真实执行（本轮走的是渲染分支） |

**因此本卡的证据等级要如实说**：缺陷 A/B/C/D 的修复有 (1) 静态跨产物门禁、(2) JVM 单测、(3) 变异判定力三层支撑，
**没有**真进程/真集群那层。`/api/v2/health/ready` 的 Spring 装配、`WriteGate` 与真实 kubelet 同步节奏
（"~1 分钟"这个数是文档里的既有说法，本轮未实测）都要等 Task 15 staging 演练补证。
把这一格签成"已验证"就是本轮要根除的那类假绿，所以它留在 §六 B-3。

## 五 门禁

```
mvn -B -ntp test                     → BUILD SUCCESS（1550 例，11 模块）
powershell -File scripts/v2/verify-deploy.ps1 -Environment staging
                                    → PASS 59 / FAIL 1，退出码 1   ← 有意的红，见 §六 B-1
powershell -File scripts/v2/verify-deploy.ps1 -Environment production
                                    → PASS 58 / SKIP 1 / FAIL 1，退出码 1
node docs/evidence/VC-171/mutate-VC-171.mjs
                                    → 变异 9/9 被检出，探针失效/未还原 0 项
```

`verify-deploy` 从 HEAD 的 **52 PASS / 0 FAIL** 变成 **59 PASS / 1 FAIL**。
多的 7 项 PASS 是新增判据被逐个补上的过程；那 1 项 FAIL 是它照出来的真阻塞。
**这不是把门禁改坏了**：0 FAIL 的旧状态对应的是一次根本做不完、但没人知道的切换。

## 六 同族清扫（含越界说明）

**本卡主动越界一次**：`feige-bootstrap/src/main/resources/application.yml` 属 L6 名下
（执行文档 §3.7），我加了 2 行且都是新增、可单独回滚。理由：缺陷 A 的修复点就在那两行，
绕开它只能改用非常规环境变量名，会把 `CONFIGURATION.md` 与 ConfigMap 已有的口径撕开。
**请 L1 代执入账时把这两行点名给 L6 复核。**

同族探针（"产物之间互相引用却没人核对"这一类），命中清单：

| # | 命中 | 状态 |
|---|---|---|
| B-1 | `/api/v2/admin/migrations/status` 无实现，**且路径本身要鉴权**，发布脚本发匿名 GET ⇒ 即使补上也是 401。应挪到 `/api/v2/health/` 下并同步 `FEIGE_V2_MIGRATION_PROBE_PATH` | 立卡给 L8+L6，本卡不顺手修（`verify-deploy` 现在因此判红） |
| B-2 | `OBSERVABILITY.md` §3 的 `feige_v2_*` 指标：告警规则引用 **14** 个名字，`server-v2/**/*.java` 注册 **0/14**（逐名 grep） | 立卡，未修。后果：观察窗口 6 条 PromQL 无数据，`absent()` 告警把"没人埋点"报成"链路停摆" |
| B-5 | `check-contract-sync.mjs` 在 HEAD 上即红：`STALE_ALLOWLIST: 响应体漂移已降到 0，请把 RESPONSE_DRIFT_MAXIMUM 同步改小` | 属 **L7** 名下文件，L8 不改，登记待其同步棘轮 |
| — | 探针分母：`k8s-v2/**` + `docker-v2/**` 共 14 + 24 个清单文件；`scripts/v2/*.ps1` 3 个；`server-v2` 生产码 `@RestController` 31 个 / 映射 96 条 | 命中 3 条（A/B/C）+ 1 条衍生（D），全部本卡已修；另 2 条（B-1/B-2）登记 |

## 七 兼容矩阵

| 面 | compose（staging 形态） | k8s | 是否一致 |
|---|---|---|---|
| 停写执行者 | nginx `if (!-f .../write-enabled) → 503`（边缘） | `V2GatewayGateFilter` + 闸门文件（应用内） | **不一致，且不可能一致**：ingress-nginx 不支持按 HTTP 方法路由（`k8s-v2/README.md` §6.2）。差异已在 README 写明，两条路径各自的生效判据由写探测统一 |
| 缺文件的语义 | 缺 `write-enabled` = 冻结 | 配了路径却读不到 = 冻结 | 一致（同一条 fail-closed 规则） |
| 停写下限 | `V2_WRITE_FROZEN` | `V2_WRITE_FROZEN` **OR** 闸门文件 | 一致取并集；文件压不回启动下限（M3 已钉） |
| readiness 判据 | `/actuator/health/readiness`（内网） | 同一分组 + `/api/v2/health/ready`（边缘可达） | 一致：同一分组同一批探针，`group.readiness.include` 是唯一落点 |
| V1 兼容 | 不含 V1 服务 | 不含 V1 服务 | 一致；`assert-v2-only hits=0` 与本卡无冲突（新端点走 `/api/v2/health/`） |

## 八 回滚

回滚本卡 = `git revert <本笔>`，会连带以下 8 个文件回到改前：
`WriteGate.java`(删) `V2ReadinessController.java`(删) `V2GatewayGateFilter.java`
`V2GatewayProperties.java` `V2WebConfiguration.java` `feige-web/pom.xml`
`feige-bootstrap/.../application.yml`(2 行) `scripts/v2/verify-deploy.ps1` `scripts/v2/blue-green-deploy.ps1`
`k8s-v2/README.md` + 3 个测试类。

回滚后会连带的不利事实，逐条列清：

1. **回到"52 项全 PASS 但切换做不完"的状态** —— 回滚不会让切换变可行，只会让阻塞重新隐形。
2. `verify-deploy.ps1` 第 6 节一并消失 → B-1/B-2 从此不再被任何机器判据管住（它们本来就是靠这一节才被量出来的）。
3. `feige-web/pom.xml` 的 actuator 依赖若被回滚而 `V2ReadinessController` 未同时回滚，编译直接断 ——
   revert 单文件不可，必须整笔回滚。
4. `blue-green-deploy.ps1` 回到不带版本头 → 停写确认重新变成恒"未冻结"（缺陷 C 复活）。
5. 那 2 行 `application.yml` 回到 L6 名下未改状态：这是**期望结果**，但回滚者要同时把
   `k8s-v2/README.md` §6/§9 改回旧口径，否则文档会描述一条已不存在的链路。

数据层无变更、无迁移、无 `V*.sql`，因此不存在"回滚需要补账"的口子。
