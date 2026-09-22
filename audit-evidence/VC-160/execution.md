# VC-160 · 契约门禁把"空输入"当成"零结果"判绿 —— 交付记录

- 泳道/会话：**L7/qoder-l7**（归属按本文档 §3.4：`<泳道ID>/<会话代号>`）
- 卡：**VC-160**（L7 号段 VC-160~169 的第一张），对应本文档 §5 · L7 · **Task 12** 括号内的硬判据
- 唯一可写文件：`scripts/v2/check-contract-sync.mjs`（§3.7 矩阵把 `scripts/v2/` 整体划给 L8，只把这一个文件点名给 L7 ⇒ 本卡未碰其它 v2 脚本）
- 如何复跑（§6.5 口径：运行时 + 树身份 + HEAD 记在证据里，不进表格）：
  ```bash
  export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"   # Node v22.18.0
  # 树 = C:/Users/Admin/AppData/Local/fg-L7-campus（隔离工作树，分支 qoder/L7-0921，基线 HEAD 234e3f5b）
  # 本卡证据在 f424034c（已并入 campus 主树 71d741e5）之后重新生成过一次，见 §八"并入主树"
  node scripts/v2/check-contract-sync.mjs --selftest          # 9 条实跑坏样本 + 1 条带理由不适用
  node audit-evidence/VC-160/probe-empty-input-false-green.mjs  # 5 个形状，红证据/绿证据各一份
  node audit-evidence/VC-160/mutate-VC-160.mjs                 # 1 加载证明 + 5 变异
  node audit-evidence/VC-160/sweep-empty-input-gates.mjs       # 同族清扫
  ```

---

## 一 · 缺陷实况（含"为什么一直没被抓住"）

**一句话**：三段后端形状对账（C 线格式 / D 请求体 / E 响应体）只回报"发现了多少差异"，从不回报"这一轮到底比了多少"；而它们的入口判据写在 `if (backend.status === 'OK')` 里 ⇒ **把输入清空，整段判据一起消失，退出码 0，结论行写着"通过"**。

现网形状下的四条实测（`red-before-fix.txt`，全部为真实子树拷贝后施加变异，非手搓入参）：

| 形状 | 未修前的结论 | 危害 |
|---|---|---|
| C1 后端 43 个 Java 文件里的 `@*Mapping` 全部摘掉 | `失败：1 项未登记差异`，但唯一那条是 **`STALE_ALLOWLIST: 响应体漂移已降到 0，请把 RESPONSE_DRIFT_MAXIMUM 同步改小`** | 门禁**恰好**因为一条无关的副产品而红，并把操作者指向"把棘轮改成 0" |
| C2 = C1 + 照它说的把棘轮改成 0 | **`通过：A 侧无断链，未登记差异 0；backend=SKIP`，exit 0** | 🔴 零 Controller 的后端读作"通过"。CI（`.github/workflows/ci-v2.yml:56`，**不带** `--require-backend`）会直接放行 |
| C3 交付层包 `com.feige.v2.web` → `.rest`（Controller 一条没动） | `异常：Cannot read properties of undefined (reading 'match')`，exit 1 | 连结论都没有：没有规则名、没有分母、只有一条 JS 栈（崩点是 `scanResponseFields` 里 `handlers.get(key)` 未兜底那行） |
| C4 交付层目录整体删除 | 同 C1 的 `STALE_ALLOWLIST` 误导 | 与"后端尚未起步"共用同一个 SKIP 出口 |

**为什么一直没被抓住**（三条都是结构性的，不是运气）：

1. **棘轮写在了状态分支里**。`BACKEND_COVERAGE_MINIMUM = 110` 是真实交付面（前端在调的 110 条全部有后端实现），但覆盖判据只在 `backend.status === 'OK'` 时执行 ⇒ "输入消失"是这条棘轮的天然绕过路径。历史上"一次性判红 101 条 ⇒ 门禁被绕"的先例（脚本自己注释里就写着）让设计者把宽容 SKIP 当默认，却没有给 SKIP 配一个"下限 >0 时不许 SKIP"的反向断言。
2. **`--json` 输出里根本没有后端形状三段的分母**（旧 `summary` 只有 contract/client/backend/registered/problems 六个键，`bodies.checked`、`responses.compared` 只进人读文本、不进 JSON）⇒ 机器判读方看到的 `problems: []` 与"全量一致"完全同形。而且 `--json` 模式下 `B 缺口…` 和结尾的 `通过…` 两行会混进 stdout，`| jq` 当场解析失败 ⇒ 事实上没有消费方，也就没人撞见过。
3. **CI 那个 job 没有 install 步骤**（`ci-v2.yml` 的 `v2-purity` 只有 checkout + setup-node，而本门禁要 `yaml`，只有它要）⇒ 在 CI 上它从未真正判过绿，也就从未有人看过它的失败面。这条已另立卡（见"七"），不在本卡顺手修。

## 二 · 先红与判定力

- 先红：`red-before-fix.txt`（对**未修改**的门禁跑 5 个形状；C0 原样拷贝 exit 0，用来证明夹具保真 —— 其读数与主树完全一致：116 操作 / 197 调用 / 112 mapping / 52 请求体 / 101 响应）。
- 判定力：`mutate-VC-160.mjs` 把新加的每条判据逐个改坏，断言 `--selftest` 当场失效、**且失效的必须是预期中那几条样本**。分母 **6 项（1 加载证明 + 5 条变异），未达期望 0**（`mutation-check.txt`）：
  - `L0` 先从磁盘读 `RESPONSE_DRIFT_MAXIMUM` 的**现值声明行**、从真树输出读**现网漂移**，再把常量换成一个必然不同的值（现网 0 ⇒ 注入 77），要求输出出现 `漂移 <现网值>/77` ⇒ 自证"改的就是运行时读的那份"（否则改 A 测 B 就是假判定）。锚点不写死数值：写死 `= 3` 的第一版在别的泳道把棘轮合法改成 0 之后命中 0 处直接崩（它拒绝空操作是正确行为，但腐烂本身是我这条探针的缺陷）。
  - `M1` `'LOST'`→`'SKIP'` ⇒ S2/S3/S5 三条同时失效；`M2` 关掉 `SHAPE_SCAN_LOST` ⇒ S4 失效；`M3` 去掉 `&& responses.compared > 0` ⇒ S10 复现"零对账也建议改小棘轮"；`M4` 让 E 在零对账时自称 `OK` ⇒ S10 失效；`M5` 去掉"扫描根之外还有多少个 @*Mapping"诊断 ⇒ S4 的"包路径漂移"归因消失。
  **M3 是本轮实测抓出来的"变异检验自己失效"**：主树把棘轮降到 0 之后，S10 夹具里 `problems(0) < MAXIMUM(0)` 恒假 ⇒ 去掉那条守卫后 selftest 照样全绿（`实报（无）`）。给 S10 也加上 `drift+1` 的余量之后，M3 重新被判住。
  - 每条变异锚点强制"恰好命中 1 处"，命中 0 处直接抛错（空变异会被当成"判据有效"）；全部还原后 sha256 校验一致，并复跑 `--selftest` 确认回绿。
- **未被样本覆盖的一项（诚实口径）**：`scanResponseFields` 里 `handlers.get(key) ?? ''` 是防崩兜底（旧版正是这里抛 TypeError），本卡没有构造出"路由已声明但返回类型签名解析失败"的现网形状样本，所以它只是防御性修复，不计入判定力分母。
- **复核轮又抓到自证自己的两个缺陷**（已在第三笔提交里修，均带实测）：
  1. **样本把现网数字钉死**。第一版把"漂移 3 / 已实现 110"写进 S7~S9 的常量里，而复核时发现另一会话正把 `RESPONSE_DRIFT_MAXIMUM` **合法降到 0**（最后三条漂移被真修掉）—— 那一刻 S8 会从"证明判据有效"变成"证明判据坏了"。现在 S7/S8/S9 的常量由 `baselineReadout()`（跑一次 `--json` 量出来的 `implemented` / `drift` / `compared`）推导，漂移归零时 S8 显式打印"不适用，不计入分母"，而不是静默少一条或假红。
  2. **同值 retune 是装饰样本，不是"自崩"**（这条判据本轮反转了一次）。第一版复核时我把 `next === src` 的断言删掉，理由是"别在别人修好东西的那天自己崩"；并进来之后实测发现真正的后果更糟：`MAX` 已是 0 时 S3 的"把它改成 0"变成 **C1/S2 的复制品**，样本数照报 10、判定力却少一条，且 M3 那种回归就此检不出来。正解不是"允许同值"，而是**样本的值必须相对现网推导**（S3/S10 用 `drift+1`/`drift+2`）+ 同值就抛（`retuneConstant` 与夹具侧 `setConstant` 都加了这条）。
  3. 顺带把样本循环改成逐条 try/catch + `finally` 清目录：单条样本自己崩了记成"探针失效"并继续跑完，否则一条异常会吞掉整个分母并留下临时目录。

## 三 · 实现

改动集中在四件事，都在 `scripts/v2/check-contract-sync.mjs` 一个文件内（+354 −70）：

1. **交付层扫描根只推导一次**：新增 `SHAPE_ROOT` 常量 + `inspectShapeRoot()`，C/D/E 三段改为共用它（旧版三处各自 `join(BACKEND_ROOT,'com','feige','v2','web')`，一处漂移即三段静默失明）。
2. **B 侧三态**：`SKIP`（覆盖下限登记为 0 ⇒ 交付面尚未起步，本轮不判分）/ `LOST`（下限 >0 却扫不到任何 `@*Mapping` ⇒ 判 `BACKEND_COVERAGE_LOST`）/ `OK`。新增规则 `SHAPE_SCAN_LOST`：B=OK 而交付层零对账时判失败，并把可归因信息带上（扫描根之外还有 29 个带 `@*Mapping` 的文件 ⇒ 就是包路径搬家）。
3. **每段自带分母**：C 报 `Java 文件数 / 记录声明数 / 命中数`，D 报 `checked/total/handlers/records`，E 报 `candidates/compared/unresolved/drift/ratchetMaximum`；打印行的状态按"到底比了多少"给，零对账时不再自称 OK。
4. **结论可机器判读**：`verdict ∈ PASS | PASS_WITH_SKIP | FAIL` + `skippedSegments[]` 逐段点名，全部进 `--json`；`--json` 模式下 stdout 只剩 JSON（原先混入的两行文本已移入报告段），`--list-missing` 语义保留。
5. **`--selftest`**：10 条样本（现网漂移归零后 S8 显式打印"不适用、不计入分母"，实跑 9 条；样本数与实跑数不等会被自己判失败），夹具是**真实子树拷贝**（956KB / 92 文件，逐个拷进 `tmp`）再施加变异，并把**磁盘上的本文件**拷进每个夹具作为子进程入口 ⇒ 变异检验天然自证。

## 四 · 真实依赖复验

本卡不涉库（纯静态源码/契约扫描），真库判据不适用；"真实依赖"在这里的含义是**判据必须打在现网真实形状上，而不是造的入参上**：

- 真树复跑（`gate-json.json`，并入主树之后）：`verdict=PASS`，`skippedSegments=[]`，`client={files:30,calls:197,bound:110,unresolvedExpressions:8}`，`backend.coverage={minimum:110,consumed:110,implemented:110,missing:0}`，`bodies={checked:52,total:57,handlers:77,records:147}`，`responses={compared:101,candidates:107,unresolved:6,drift:0,ratchetMaximum:0}`，`wire={records:154,hits:0}`。
- 棘轮：`BACKEND_COVERAGE_MINIMUM=110` 未动；`RESPONSE_DRIFT_MAXIMUM` **取自主树一侧的 0**（别的泳道把最后 3 条漂移真修掉之后合法收紧，见 §八）。本卡没有为了让任何一轮变绿而动过任何一个基线数字 —— 唯一的取值变化是"接受别人把它改严"。
- 连跑 3 次不抖：见"五"。

## 五 · 门禁

| 命令 | 结果 |
|---|---|
| `npx eslint scripts/v2/check-contract-sync.mjs` | 0 error 0 warning |
| `npm run check:contract-sync` | exit 0，`verdict=PASS` |
| `node scripts/v2/check-contract-sync.mjs --selftest` | **分母：9 条样本｜实跑 9｜未达期望 0**（另 1 条 S8 打印"现网漂移已归零 ⇒ 不适用，不计入分母"；约 4.6s） |
| `node audit-evidence/VC-160/mutate-VC-160.mjs` | **分母：6 项｜未达期望 0**，还原后 sha256 一致、selftest 复绿 |
| `node audit-evidence/VC-160/probe-empty-input-false-green.mjs`（修复后重跑） | C0 exit 0；C1/C2/C4 → `BACKEND_COVERAGE_LOST`；C3 → `SHAPE_SCAN_LOST` 带归因；**四条假绿全部消失** |
| `--selftest` 连跑 3 次 | 3/3 同一读数（`gate-3x.txt` 现在是 A 段"门禁本体 ×3" + B 段"--selftest ×3"，两段各自三次读数唯一） |
| `.github/workflows/ci-v2.yml` | **未改**（`.github/**` 非 L7 写域；见"七"的 VC-162） |

**并入 campus 主树之后的全套复跑**（`f424034c` 把 `71d741e5` 并进来：他们的"同名记录按声明文件解析"+ E 棘轮 3→0）：
门禁 exit 0、`--selftest` 9/9 实跑 + 1 条带理由不适用、`mutate-VC-160.mjs` 6/6、探针 5 形状（C0 绿 / C1~C4 全判住）、
`pnpm -C packages/api-contract test` 37/37、`tsc --noEmit` 0、`eslint --max-warnings=0 scripts/v2/check-contract-sync.mjs` 0。
（注意 `eslint` 只对**门禁本体**是 0：`audit-evidence/**/*.mjs` 不在 `eslint.config.js` 的 Node globals 组里，一旦有人对全仓跑 eslint，
我这些证据脚本会报 **23 个 error / 36 个 warning**（`no-undef process|Buffer` 22 个 —— 该目录不在那个 Node globals 组里；`no-console` 36 个 warning —— 同样只有 `scripts/**` 被豁免；另有 1 个 `no-control-regex`，是 `prove-generated-blind.mjs` 里**故意**剥 vitest 输出的 ANSI 转义，属误报）—— 已登记 **VC-168**，正解是把 `audit-evidence/**/*.mjs` 加进根配置那两个组、归 L1。）
**并树之后才发现的三处自身腐烂**（都是"把某一天的现网读数当判据"，全部由我自己的探针当场喊出来的，不是我想出来的）：
① `mutate-VC-160.mjs` 的 L0 锚点写死 `= 3` ⇒ 棘轮变 0 后命中 0 处，探针拒绝空操作并崩在半路（分母如实报"未达期望 1 项"，没有假装全绿）；
② S3 的"把 E 棘轮改成 0"退化成 S2 的复制品；③ **M3 失去判定力** —— 棘轮为 0 时 `problems(0) < MAXIMUM(0)` 恒假，
去掉"零对账不许建议改小棘轮"那条守卫后 selftest 照样全绿。②③ 都改成**相对现网值推导**（`drift+1`/`drift+2`），
并给 `retuneConstant`/`setConstant` 加了"同值即抛"，让装饰样本活不过第一秒。

**证据本身也跨树复现过一次**（`edc8b213` 的全新检出里把 5 套东西各重跑一遍，与仓库里提交的证据逐行比，只允许"树身份类"差异：路径 / PID / 随机临时目录名 / 随 eol 形态变化的 sha）：
`selftest.txt`、`mutation-check.txt`、`gate-3x.txt`、`gate-json.json`、`after-fix-probe.txt`、`sweep-empty-input-gates.txt`、VC-166 的三个探针输出 —— **9 个文件、0 处不可解释差异**；
并且新树跑完 `git status --porcelain -uall` 为 **0**（所有就地改文件的探针都还原到位）。
这一步查的不是代码，是"我交上去的证据是不是只有在我这棵树上成立"。

## 六 · 同族清扫（§8.1 P-3 · campus 侧 node 门禁）

`node audit-evidence/VC-160/sweep-empty-input-gates.mjs` → `sweep-empty-input-gates.txt`

分母：**campus 的 4 个 node 门禁**（`scripts/v2/assert-v2-only.mjs`、`scripts/v2/check-schema-catalog.mjs`、`scripts/check-migration-consistency.mjs`、`scripts/v2/check-contract-sync.mjs`）。方法：同一脚本拷进空目录运行 ⇒ 它的扫描根天然缺失，看退出码。

| 门禁 | 真树分母 | 空输入 | 结论 |
|---|---|---|---|
| `assert-v2-only` | `files_scanned=936 hits=0` → 通过 | `files_scanned=1 hits=0` → **通过 exit 0** | 🔴 **命中 → 立卡 VC-161（L8 名下车）** |
| `check-schema-catalog` | 通过（全部表已分类） | exit 1（`迁移目录不存在` 抛错） | ✔ 不会假绿 |
| `check-migration-consistency` | `61 migrations, latest V61`（读的是 **V1 `server/`** 链） | exit 1（明确报缺目录） | ✔ 不会假绿 |
| `check-contract-sync`（本卡） | `verdict=PASS` | exit 1 | ✔ —— 但**要说清**：这条在这个夹具里是靠"依赖 `yaml` 缺失而抛错"红的，真正的"空输入不判绿"证据是 S1~S10，不是这一格 |

`VC-161` 的形状与本卡同源且更外显：`assert-v2-only.mjs:126` 用 `.filter(existsSync)` 把缺失的扫描根**静默丢掉**，而它的发布判据在 8 人文档 §5·L6/L8 出口判据里写作 **`assert-v2-only hits=0`** ⇒ 交付面目录一旦搬家/检出残缺，就会打印 `hits=0 通过`。修法是同款：报分母 + 空输入判失败。不在本卡顺手修（§8.3）。

## 七 · 兼容矩阵

| 轨 | 本卡影响 | 实测依据 |
|---|---|---|
| V1（`server/`，仍可运行） | **无影响**：本门禁只读 `server-v2/`、`apps/*/src/v2`、`packages/api-contract`，一行 V1 代码都不进判据 | `check-migration-consistency` 才读 `server/feige-web/.../db/migration`（空输入夹具里报出的绝对路径为证） |
| V2（`server-v2/`，Task 17 前与 V1 并存） | 结论由二态（红/绿）改三态（`PASS`/`PASS_WITH_SKIP`/`FAIL`）。**默认退出码语义未改**：B 侧 SKIP 仍 exit 0（除非 `--require-backend`），因此现网与 CI 的既有判读不变；只有"下限 >0 却零 Controller"和"B 在而交付层零对账"这两种此前不存在于判据里的形状开始变红 | S1/S10 vs S2/S3/S4/S5 的退出码对照 |
| 契约 `openapi.yaml` / 前端类型生成 | 未触碰，两个棘轮常量都没抬（E 侧那个是被别人改严到 0） | 真树 `implemented 110/110`、`drift 0/0` |

随本卡一并登记的**卡外发现（只登记不修，§7/§8.3）**：

- **VC-161**（L8）：`assert-v2-only` 空输入即 `hits=0 通过` —— 实测见"六"。
- **VC-162**（L1：`.github/**`）：`ci-v2.yml` 的 `v2-purity` job 无 `pnpm install` 步骤，而三条 node 门禁里只有 `check-contract-sync` 需要 `yaml` ⇒ 该 job 在 CI 上会把契约门禁跑成"抛错 exit 1"（本地有 node_modules 所以从不复现）。这是 fail-closed 不是假绿，但意味着**这条门禁在 CI 上从未真正判过绿**。建议改法：该 job 加 `pnpm install --frozen-lockfile --filter @feige/api-contract...`，或把该步骤改挂 `--require-backend` 前先确认安装面。
- **VC-163**（L1/L8）：campus **没有 `.gitattributes`** 且 `core.autocrlf=true` ⇒ 每棵新工作树把仓库里的 LF 全量展开成 CRLF（实测：本卡基线树 `git status` 一出就是 168 个"已修改"，其中含 `packages/i18n/dist/*`），这正是 approval 侧 NEW-87 同族的"环境身份依赖"。本卡证据文件全部用 LF 写、后缀只用 `.md/.txt/.json/.mjs`，不撞这条。
- **VC-165**（协调项，**已在本分支解决**）：原状态——**主工作树上有别人未提交的 `scripts/v2/check-contract-sync.mjs` 改动** —— `git diff --stat` = 55 插入 / 8 删除，把 `RESPONSE_DRIFT_MAXIMUM` 从 3 降到 0，并在 `scanRequestBodyFields` 里加"同名记录按声明文件解析"的 `resolveRecord`；而 `git log 234e3f5b..codex/v2-foundation -- <该文件>` = **0 笔** ⇒ 这 55 行只活在主树工作区。与本卡改在同一个函数的同一段 ⇒ 后合的必冲突。**那 55 行后来作为 `71d741e5` 的祖先提交进了主树**，本卡分支已把它并进来（`f424034c`）：冲突两块，D 段保留他们的 `resolveRecord(name, sourceFile)`、去掉与我 `contractBodyIndex(doc)` 重复的内联构造，E 段合并成"他们的 `{type,file}` handler 形状 + 我的 `candidates` 计数"，棘轮取主树的 0。合并后全套复跑见 §八。L1 现在并我这根分支是**无冲突**的。
- **VC-164**（协调项，非代码）：**L7 的 `apps/**` 写域曾正被另一会话在途占用**（登记当时：主树 168 个未提交文件）。本轮复核时该在飞面已收敛到 **41 个文件、其中 `apps/**` 只剩 7 个**（`apps/mini-program/src/v2/pages/{dm-list,feed,search}/**` 与 `services/api/content.ts`）⇒ `apps/admin/src/v2/**` 已放开，也确实有页面进来了（A 侧从 22 文件 / 我的基线涨到 30 文件 / 197 调用）。**但本卡仍未动 `apps/**`**：Task 12 剩下的真实缺口是"本人改密"的前端接线，见新登记的 **VC-169**（缺的不是那 30 行，是一个 UX 口径 + 真机验证）。

## 八 · 回滚

- 回滚面只有 `scripts/v2/check-contract-sync.mjs` 一个文件 + `audit-evidence/VC-160/` 一个新增目录，**不连带任何生产代码、迁移或契约文件**；`git revert` 该提交不会碰到别人的文件（提交前按 §3.5-1 比对过 staged 全量）。
- 但**直接 revert 会把四条假绿放回原处**（C2 的"零 Controller ⇒ 通过"、C3 的未捕获异常）。若必须回退，至少要保住 `--selftest`（它是唯一会当场点名这四条的东西），否则退回去是静默的。
- **哪些证据是"当时那一刻"、不该重跑覆盖**：`red-before-fix.txt` 是对**未修改**的旧门禁跑 5 个形状的输出，
  它的价值恰恰是记录旧行为，所以并入主树后**没有**重新生成（里面还写着旧的 C2 名字与"棘轮改成 0"的口径）。
  与之相对，`selftest.txt` / `mutation-check.txt` / `gate-3x.txt` / `gate-json.json` / `after-fix-probe.txt` 描述的是"现在的代码能不能判住"，
  一律按 `f424034c` 重新生成 —— 留着过期证据比留着过期代码更危险：下一个读的人会拿它当现状。
  夹具形状 `C2-unwired-ratchet0` 随之改名 `C2-unwired-with-e-slack`（同值即装饰，见 §五）。
- 行为回退风险点两条，都不需要改代码就能关掉：
  1. 若某天真要让"后端整体未接线"重新算通过 ⇒ 把 `BACKEND_COVERAGE_MINIMUM` 登记为 0（SKIP 分支就是为这个场景留的），而不是把判据删掉；
  2. `--json` 消费方若依赖旧的两行文本混在 stdout 里，会看到行为变化（现在 stdout 是纯 JSON）—— 真实调用点已逐条核过：全仓只有 `ci-v2.yml:56` 与 `package.json:29` 两处**调用**本脚本，两处都不带 `--json`；另有一处 `apps/admin/src/v2/api/contract-shape.spec.ts:9` 只在注释里引用 D/E 段的语义、不调用本脚本，因此没有消费方会被这个改动打到。

## 九 · 复核轮 II（"只报计数、不报名字"是同一个缺陷的下半段；由 VC-169 交付时立项，本轮关闭）

§五留下的尾巴：门禁把"少扫了什么"报成三个数 —— `client.unresolvedExpressions=8`、`bodies 52/57`、`responses.unresolved=6`。
计数只能回答"有没有少扫"，回答不了"我这条路由到底进没进被判定集合"。本轮把三处计数全部改成**逐条点名**，并给每条新判据配反向对照。

### 实现（仍只动 §3.7 点名给 L7 的那一个文件）

| 面 | 改法 | 新判据 |
|---|---|---|
| A 未解析调用点 | `collectClientSide` 收集 `sites`（`file:line METHOD <表达式>`），人读输出逐条打印，`--json` 加 `client.unresolvedSites` | `CLIENT_UNRESOLVED_MAXIMUM = 8` 棘轮：涨了 `CLIENT_UNRESOLVED_GROWTH`，降了 `STALE_ALLOWLIST` 要求同步改小（与 E 棘轮同形状，含"零输入时不许建议改小"的同一条护栏） |
| D 未对账请求体 | `scanRequestBodyFields` 每条 `continue` 前 `skipped.push(原因)`，打印 `52+5=57` | `BODY_DENOMINATOR_BROKEN`：`checked + 点名 ≠ total` 即有一条既没比也没点名 |
| E 未判分响应体 | `scanResponseFields` 两处 `unresolved += 1` 各配一条 `notJudged`（仓库相对路径） | `RESPONSE_DENOMINATOR_BROKEN`：`compared + unresolved ≠ candidates` |

`stripComments` 顺手改成**等长剥离**：原来把整段块注释压成一个空格，剥离后文本里的偏移对不回原文件 —— 我第一版用"搜表达式文本"取行号，给出的 `client.ts:216/217/218` 其实是 interface 声明行（子串 `path` 的第一次巧合，真值是当时该文件里三处 `client.request(...)` 中转 `806/811/818`；并入 `5f4df8ed` 之后 admin 那份被重构挪成 `795/800/807` —— 这组数字本来就只该由 `baselineReadout()` 现场给，样本期望里没钉它）。现在偏移可信，且打印前仍复核"那一行确实看得见这个表达式"，对不上就写 `<行号未证实>`（给错坐标比不给坐标更坏）。

### 点名之后立刻量到的事实（这些是本轮真正的产出）

- **A 侧 8 处全部是传输层自身的泛型转发**：`apps/admin/src/v2/api/client.ts` 与 `apps/mini-program/src/v2/services/api/client.ts` 里各 4 处（点名当时读到 `466/806/811/818` 与 `436/769/773/780`），表达式是 `this.path` / `path`（`request`/`pager` 的中转与 `collect`）。⇒ 不是漏接的路由，也不该靠"改进解析"消掉；上限锁在 8 的含义是：**以后任何人在业务页里写出解析不出的调用形状，当场判红**。
- **D 少比的 5 条**：3 条是已登记豁免（wechat 回调裸 `String`、boards/activities 收 `Object`，都带文件行号），**2 条是后端根本没映射** —— `POST /api/v2/callbacks/tianque/pay`、`POST /api/v2/ai/conversations/{}/messages`。后者归 B 段/覆盖棘轮管，但此前从没人看得见它们没映射。
- **E 未判分的 6 条**里有一条直接指着本号段刚接线的路由：`POST /api/v2/auth/password —— 服务端返回类型 PasswordChangeResult 不是本层可解析的记录（server-v2/feige-web/.../rest/AuthController.java）`。⇒ **改密响应的三个 required 字段没有被任何机器判据对过账**，我是靠点名发现的，不是靠猜；`GET /api/v2/auth/me`（`StudentVerificationApplicationService.CurrentProfile`）同因。另有 4 条返回 `void` 而契约声明了 JSON 响应体（`POST /api/v2/payments`、`GET /api/v2/reconciliation/runs/{}`、两条 admin 动作），归 L6 判。这几条都**不在 L7 写域**，本轮只点名不代改。

### 判定力（`mutation-check.txt`：分母 8 项 = 1 加载证明 + 7 条变异，未达期望 0）

- `S11`（上限压到 `unresolved-1`）/`S12`（抬到 `unresolved+1`）/`S13`（点名内容按基线推导）/`S14`（真删掉一行 `skipped.push` 让 D 分母不闭合）为新判据兜底，样本数从 9 → 13，期望值全部由 `baselineReadout()` 现场量出。
- 新增两条变异：`M6` 删掉 A 侧逐条点名的打印 ⇒ 只有 `S13` 失效（点名与计数不是同一件事）；`M7` 让 `candidates` 少计一条 ⇒ `S1` 与 `S13` 同时失效（分母判据真的在算术上说话，不是恒真）。
- `S14` 的锚点踩到一个新坑：锚点字符串字面量**就写在门禁脚本里**，`split(anchor)` 因此在"我的定义行"和"被变异行"各命中一次，探针当场报"命中 2 处"停住。改成行首正则形状后恰好 1 处 —— 这类自引用以后写变异时都要防。

### 回滚与兼容

- 回滚 = 撤销本轮三段 `push`/打印与三个新常量；点名与判据都不改任何生产代码、不改契约、不改后端。
- `--json` 新增 `client.unresolvedSites`、`bodies.notCompared`、`responses.notJudged` 三个键，**旧键只增不减**；全仓两处调用方（`ci-v2.yml`、`package.json`）都不带 `--json`，无消费方受影响。
- 人读输出多出 A/D/E 三段点名（共 19 行）。CI 里 `check:contract-sync` 只看退出码，日志变长不影响判定。

## 十 · 复核轮 III（点名的三条线索复核到声明处 + C 段"带着命中自称 OK"；本轮关闭）

§九 点名量出来的东西大部分落在别人写域。本轮做三件事：**逐条复核到声明处**、**把复核过程中抓到的 L7 自己的洞修掉**、**把不归我的写成可交接的条目**。

### 缺陷实况（新的一条，属本卡同一族）

`--json` 与 C 段打印行的状态词取自 `scanTenantIdWireType()` 的 `status` —— 它说的是"扫描跑起来了"，打印时却被当"判定结论"用。现网 `wire.hits = 0`，所以这条不一致**平时完全看不出来**；把它逼出来的是一次本为别的用途做的实验：把扫描根 `SHAPE_ROOT` 从交付层包放宽到整个 `server-v2`（探针 `probe-widen-shape-root.cjs`，改→跑→按 sha256 还原），读数打印成 **`C 线格式：OK，… 命中 141`** —— exit=1 却自称 OK。
第二条更基础：**`TENANT_ID_WIRE_TYPE` 这条判据从立项到现在一条承重样本都没有**（14 条样本里覆盖 A/B/C 扫描根/D/E，唯独没人压它）。判据在现网命中 0 ⇒ 它会不会响全凭代码写着，属于"从没被触发过的装饰"这一类，正是 `S14` 为 `BODY_DENOMINATOR_BROKEN` 补的那条对照的漏网兄弟。

### 先红

只加样本 `S15-wire-drift-bites`（`MUTATIONS.plantWireDrift` 往夹具交付层种一条 `WireDriftProbeRecord(long tenantId, …)`）、**不**修打印行：

```
✘ S15-wire-drift-bites｜exit=1｜{"种入线格式漂移":"WireDriftProbeRecord(long tenantId, …)"}｜输出缺 C 线格式：不 OK
[selftest] 分母：14 条样本｜实跑 14 条｜未达期望 1 条
```

红得很干净：`TENANT_ID_WIRE_TYPE` 那半截是过的（规则真的会响，顺手把"零样本"这个洞补掉了），失败点单独指向打印面 —— 这条红不是在测规则，是在测**打印面敢不敢在带病时说自己 OK**。

### 实现（仍只动 §3.7 点名给 L7 的那一个文件 + 本卡证据脚本）

- `check-contract-sync.mjs:1180`（改当时为 `:1115`，§十一 加描述符段后整体下移）：状态词改为跟命中数挂钩（`不 OK —— … 命中 N 处`），`SKIP` 分支与其余字面不动 ⇒ 干净树上人读输出**逐字未变**：`gate-3x.txt` 三段读数 sha 相同（`a48aeb1fbe` ×3），且整个文件与 `gate-json.json` 一起 `git diff HEAD` 为空 —— 改完代码重跑，产物一个字节都没动，这才是"只影响带病时怎么说自己"的证明。
- 新增 `MUTATIONS.plantWireDrift` + 样本 `S15`。种新文件而不是改现有记录：新记录不挂 handler ⇒ D 的 `52/57`、E 的 `101/107` 分母一点不动，样本只压 C 这一支（否则一条样本同时动三支，红了也不知道是谁）。
- 探针 `probe-widen-shape-root.cjs` 自己中了同一枪（直接打印 `s.shape.status` 当判定），改成 `扫描 OK／判定 141 处命中` 两段式。写量具的人对自己写的量具也要走一遍同一条判据。

### 判定力（`mutation-check.txt`：分母 9 项 = 1 加载证明 + 8 条变异，未达期望 0）

`M8-c-status-decoupled-from-hits` 把状态词重新只绑扫描健康度 ⇒ **恰好** `S15` 失效（不是连带红），证明打印面这条断言是承重的。还原校验 `sha256` 一致、还原后 `--selftest` 仍 exit 0。

### 复核到声明处的结果（这三条都不归 L7，全文见 `handoff-L6-L8.md`）

- **H-1a**（E 未判分 2 条）：`PasswordChangeResult` 在 `feige-identity/.../IdentityApplicationService.java:582`、`CurrentProfile` 在同目录 `StudentVerificationApplicationService.java:384` —— 出口在扫描根内、记录在扫描根外，所以判不了。**人工比对结果**：`auth/password` 三字段与契约 `ChangePasswordResult` 的 required 逐一对上（这条就是本号段 VC-169 接的改密路由，形状目前是对的，但**没有任何机器判据为它担保**）；`auth/me` 契约 `CurrentUser` 11 属性 vs Java 9 字段，服务端从不发 `avatarUrl`/`phone`（契约侧可选，不是 required 违约），且 `userId` 契约声明 `UuidV7` 而 Java 是裸 `String`，线格式未经对账。
- **H-1b**（E 未判分另 4 条）：四个 `public void` 不是形状漂移，是**显式 503 未装配桩**（`ErrorCode.java:27` `CAPABILITY_NOT_CONFIGURED(10_008, 503, …, retryable=false)`），注释都写着"显式拒绝而不是伪造 201"。其中 boards/activities 前端已有 `capability.ts` 提示（`:79-84`、`:91-96`），payments/reconciliation 没有。要拍板的只有"长期不做 vs 待装配"。
- **H-2**：D 点名的 2 条"后端未映射"复核成立（`PaymentCallbackController` 类内只有 `:42 /wechat/pay` 一个 mapping；`V2AiController` 只有 `:69 /conversations`、`:90 /usage`，`/conversations/{}/messages` 只在 dm 域有同名形状、不是同一条路由）。另外登记面 `CONTRACT_ONLY_WITH_REASON` 里 `GET /ws/chat`、`GET /sse/remind` 在 `server-v2` **无任何实现**（`SseEmitter|@ServerEndpoint|TextWebSocketHandler` 零命中；唯一的 `/ws/chat` 客户端在 V1 树、打的是 8082 的 V1 口）⇒ 理由文本描述的是还不存在的东西。
- **H-3**：A 侧 8 处未解析复核为传输层泛型转发（`url: \`${resolvePath(spec.path)}…\``），**不需要任何人接线**，写进交接文是为了让下一个人不必再查。

### L7 自己认领、本轮没做的

`apps/admin/src/v2/api/admin.ts:191` 的 `{ path: ADMIN_PATHS.aiMessages(id) }` 暴露出 A 段只认 `apiClient.<method>(path, …)` 与路径表两种形态，**描述符形态完全不在分母里**。实测 `apps/*/src/v2/**` 32 个文件共 17 处（`client-call-shapes.txt`），其中 15 处是客户端内部自身（与 H-3 同源）、1 处在业务代码（就是这条）、2 处是 `capability.ts` 字符串里 jOOQ 的 `.fetch()`（正则假阳性）。
**没有扩形态后直接判红**：真接上会让 A 绑到 112 条、B 当场 `BACKEND_COVERAGE` 红，而红的是后端路由没映射（L6/L8 的活）——单方面把共享分支判红不是 L7 的权限，与扫描根宽化同一个处置口径。下一轮把 17 处从"看不见"变成"点名可见"，红判据等 H-2 清完再抬。

### 回滚与兼容

- 回滚 = 撤销 C 打印那一行的一个三元表达式（当时 `:1115`，现 `:1180`）+ 删 `plantWireDrift`/`S15`/`M8`；**不改契约、不改后端、不改任何生产代码**，`--json` 键零增删（`shape.status`/`wire.status` 语义未动，仍是"扫起来了吗"——本卡明确不改名，改名会牵动 L6/L8 的 CI 解析；这条语义写进 `handoff-L6-L8.md` §5a 供读 JSON 的人）。
- 样本分母 13 → 14（`S8` 依旧因现网漂移归零而不计入）；变异分母 8 → 9。

### 并入 `63117d2e` 之后的复跑（本轮最后一次）

主树又前进 43 笔（带入 140 个文件，含 `openapi.yaml` 与契约生成物）。零冲突并入（`39eb83c1`）后全套复测：门禁 exit 0 且**读数一格没动**（116 操作 / A 32 文件 199 调用 绑 111 / B 111 下限 111 / C 43 文件 151 记录 / D 52/57 / E 101/107 漂移 0）、`--selftest` 14/14、变异 9/9、api-contract 38/38、小程序 131 文件 1283 用例、`vue-tsc` 0。
**动的只有行号**：admin `client.ts` 的 4 个未解析点 `437/795/800/807` → `454/819/824/831`。⇒ 交接文里那 39 处坐标改成脚本按内容复核（`probe-handoff-coordinates.cjs`：消失或锚点不唯一 exit 1，行号挪了报 ⚠ 提示刷新文），因为"每合并一次就有一批行号作废"这件事在本轮实打实发生了三次（`5f4df8ed`、`63117d2e`，以及我自己改门禁脚本把 `:669` 之后全部下移）。宽根实验的读数也随之变成 **851 文件 / 605 记录 / 142 处命中**（原 839/601/141），已同步进 `handoff-L6-L8.md` §5。

### 一条登记给 L1 的洞（`.github/**` 与根 `package.json` 是 L1 写域，L7 不动）

本轮 14 条坏样本、9 项变异，**全仓没有任何地方会跑它们**：`git grep -n selftest HEAD -- ':!audit-evidence' ':!scripts/v2/check-contract-sync.mjs'` 只有 1 处无关命中（`restore-drill.ps1:143` 的一个 SQL 断言标签）。CI（`ci-v2.yml:56`）跑的是不带 `--selftest` 的门禁本体；`.husky/pre-commit` 是 `lint-staged` + `check:bugs`，而 lint-staged 的 glob `*.{ts,vue,js}` 连 `.mjs` 都不匹配。
⇒ 量具的自证目前只靠"有人手动跑 + 证据文件里留着"。修法是一行 CI（`node scripts/v2/check-contract-sync.mjs --selftest`，本机 `6f1a61a5` 上 `real 0m10.191s`，代价可以忽略）或一个 `check:gate-selftest` 聚合脚本 —— 后者还能把 L6/L8 以后新增门禁的 selftest 一起收进来（本仓 `scripts/v2/*.mjs` 里今天只有这一个门禁带 `--selftest`）。**这不是我这一轮能自办的**：动 `.github/**` 会牵动 8 条泳道的合并窗口，且按 §3.7 归 L1。

## 十一 · 复核轮 IV（§十 里我"认领但没做"的那条盲区，本轮做掉）

§十 的 L7 自认领清单里写着：A 段只认 `apiClient.<method>(path, …)` 与 `method: 'X', path: Y` 两种形态，**描述符形态（把路径打包交给别人去 fetch）完全不在分母里**。本轮把这条从"文里认了"变成"量具有读数"。

### 缺陷与判据形状

新增 `extractDescriptorSites`：在 `CLIENT_ROOTS` 的每个 .ts 里找 `path:` / `url:` 带运行时表达式的对象字面量属性，用**同一套** `resolvePathExpression`（路径表 + 常量）去解，能解出契约路由的打 ★。类型位置（`path: string` 这类）用一张显式 `TYPE_NAME_VALUES` 表挡掉。

- `CLIENT_DESCRIPTOR_MAXIMUM = 8`（**现跑量出来的**：我第一版写的是 9，跑出来是 8 ⇒ 改成实测值；写常量之前先跑一次是本卡的老规矩）。
- 判据与 `CLIENT_UNRESOLVED_MAXIMUM` 同形状：涨了 `CLIENT_DESCRIPTOR_GROWTH`（消息里直接把超出那几处 `file:line 表达式` 贴出来），降了 `STALE_ALLOWLIST` 要求同步改小，`files===0` 时不给"改小"建议。
- **不判红、不并入 `client.used`**：唯一那处解得出契约路由的盲区 `admin.ts:191` 指向的 `POST /api/v2/ai/conversations/{}/messages` 后端没映射（§九 已交 L6/L8）；一旦并入绑定，`CONTRACT_ONLY_WITH_REASON` 那条登记会当场 `STALE_ALLOWLIST` 红，而红的内容是"请把登记删掉"——那是让别人删掉一条真实存在的理由说明。可见性归我，判定权留给清完后端的人。

### 点名量到的新事实（这轮真正的产出）

门禁自己数出 **8 处描述符**，分三层（`gate-json.json` 的 `client.descriptors`）：

| 层 | 数 | 是哪些 | 是否盲区 |
|---|---|---|---|
| 已配 `method: 'POST'` 的 `path:` | 2 | `admin/client.ts:634`、`mp/services/api/client.ts:596` 的 `path: REFRESH_PATH`（都在 `rawCall({ method: 'POST', path: … })` 里） | **不是** —— `extractClientCalls` 的第二种形状已经把它算成调用 |
| 未配对、表达式解不出路由 | 5 | 三处 `path: spec.path` / `url: request.url` 转发器 + 两处 `` url: `${resolvePath(spec.path)}${buildQuery(spec.query)}` `` | 与 A 未解析的 8 处同源（传输层），不是新洞 |
| 未配对、且解得出契约路由 | **1** | `apps/admin/src/v2/api/admin.ts:191` `path: ADMIN_PATHS.aiMessages(conversationId)` ⇒ `/api/v2/ai/conversations/{}/messages` | **是** —— 全仓就这一条请求写在 A/B 的分母之外 |

★ 明细只打第三层，所以人读输出只有一行 —— 这就是"看得见"与"看得见且知道哪条要紧"的差别。
第一层的两处值得一提：它们是**刷新 token 走 `rawCall` 而不是 `apiClient`**，靠 `method:` 字面量才被判到。⇒ 以后谁把 `method:` 那行改掉（比如抽成变量），这两处会立刻从"已配对"掉进盲区；上限锁 8 会红，但红的是**总数**，所以 ★ 行也要看着改。

这把 §十 里我自己那个临时正则普查（`client-call-shapes.txt`：17 处）**对上了账**：17 = 8 处真描述符 + 6 处类型位置（`path: string` / `url: string`，本轮用 `TYPE_NAME_VALUES` 挡掉）+ 3 处 `fetch(` 命中（1 处是传输层自己的 fetch、2 处是 `capability.ts` 字符串里 jOOQ 的 `.fetch()` 假阳性）。两个口径 reconciled 之后才敢说"8"不是漏扫出来的数。

### 过程中自己踩的一枪（如实记）

`paired` 判定第一版**恒为 false** —— 我把 `paired` 算出来后没把它抄进 `summary.descriptors.push({…})` 的对象里，于是 `item.paired` 全是 `undefined`，输出一度显示"0 处已配 method:、3 处盲区"，把两处明明已计入调用的刷新点也说成盲区。
发现方式不是看代码，是**两条口径互相咬**：人读行说 0 配对，而我手动 grep 同一处 `path: REFRESH_PATH` 上面两行就是 `method: 'POST',`。补上 `paired: site.paired` 后变成"2 配对 + 1 盲区"。
**教训**：中间量算出来又要往下传的，就得显式传；`x.paired` 读一个不存在的字段在 JS 里是静默 `undefined`， falsy 值还会刚好让"盲区"这个方向看起来更严重，所以不会有人去质疑它。写这条的时候顺手把"三层拆分"的表也逼出来了 —— 单层计数（"8 处描述符 / 3 处可解析"）当时看着完全合理，错得却很明显。

### 判定力（`mutation-check.txt`：分母 10 项 = 1 加载证明 + 9 条变异，未达期望 0）

- `S16`（上限压到 7 ⇒ `CLIENT_DESCRIPTOR_GROWTH`）与 `S17`（抬到 9 ⇒ 要求改小）是这对鉴别力，期望值全部由 `baselineReadout()` 现场量出的 `descriptorCount` 推导。
- `S13` 从"三处点名"改成"**四处**点名"，并把 ★ 明细里的第一条（`admin.ts:191 …`）写进 `mustInclude`；`onlyIf` 相应加 `descriptors > 0 && blindDescriptorSite` —— 一旦哪天描述符归零，这条样本自动退出分母而不是变成恒真。
- 新增 **`M9`**：把 ★ 明细那一行的循环源换成空数组（计数行原样留着）。实跑结果 **恰好 `S13` 失效**，失效原因精确到 `输出缺 apps/admin/src/v2/api/admin.ts:191 path: ADMIN_PATHS.aiMessages(conversationId)` ⇒ 证明"有计数没有明细"在这把量具上不会被当成通过。
- 样本分母 14 → 16（`S8` 仍不计入），变异分母 9 → 10。`--json` 里 `client.descriptorBlind` 给的就是第三层那一条。

### 回滚与兼容

- 回滚 = 删 `extractDescriptorSites` + `TYPE_NAME_VALUES` + `summary.descriptors` 三处填充 + 打印/判据两段 + `S16/S17` + `M9`；**未改任何生产代码、未改契约、未改后端**，也没有把任何路由并进去重集合：`summary.client.bound` 111、`summary.backend.coverage` 的 `{minimum,consumed,implemented,missing}` = `111/111/111/0`，与 HEAD 那份 `gate-json.json` 逐字段相同（现跑 `--json` 与存档 `live==stored`）。
- `--json` 在 `summary.client` 下新增 `descriptors`、`descriptorCount`、`descriptorBlind` 三个键（`descriptorBlind` 给的就是第三层那一条）；旧键实测只增不减：HEAD 的 `files,calls,bound,unresolvedExpressions,unresolvedSites` 五个键一个没丢（`git show HEAD:…gate-json.json` 与现网逐键比对）。CI 只看退出码。
- **新增的退出码风险要如实说**：`CLIENT_DESCRIPTOR_MAXIMUM = 8` 是现值，意味着任何人在 `apps/*/src/v2` 里新写一处 `path:` / `url:` 描述符就会红。这是有意的（本卡的方向就是"盲区只能收紧不能放宽"），但它确实是一条新红通道 —— 归 L7 自己的写域（`apps/**`），所以由我承担这个后果。

## 十二 · 复核轮 V（§十一 之后门禁本体一行没动，动的是证据脚本 + 摘要里三处过期读数；两半同笔提交，因为 `execution.md` 两半都有改动，按文件拆会拆出假 hunk）

提交 §十一 那批判据前顺手对全部门禁产物跑 `npx eslint`，抓到 5 个新问题（3 error / 2 warning）—— 全落在本轮新写的 3 份探针上，门禁文件 0 问题。VC-168 那行"把 `audit-evidence/**/*.mjs` 纳入 lint 入口"还悬着（根配置归 L1），所以这类回潮是我自己的责任，不是配置的锅。

### 探针崩得难看（两条真实负向控制）

不带参数直接跑那两份探针，出来的不是结论而是 Node 栈：

```
probe-client-call-shapes.cjs:9  TypeError [ERR_INVALID_ARG_TYPE]: The "path" argument must be of type string. Received undefined
probe-ledger-ingest-state.cjs   Error: Command failed: git -C <lane 树> show HEAD:docs/最高质量修复执行文档-2026-09-18.md
                                 fatal: path '…' does not exist in 'HEAD'      ← 台账在**审批仓**，不在 campus 树
```

改法：`REPO` 默认取脚本自身所在树（不带参数就能跑）；缺目录/缺文档 ⇒ `exit 2` + 一句话说清该指哪儿，别再抛栈。两条守卫各配一次实跑：

- 无参数指向 lane 树：`[probe-ledger] 失败：… 的 HEAD 上没有 docs/最高质量修复执行文档-2026-09-18.md。台账在**审批工作台仓**（feige-approval）…` ⇒ exit 2
- 把文档指到那份 585 行的《8人并行执行文档》（我这轮真数错过的那个文件）：`[probe-ledger] 失败：… 里没有 「### 附录 D-1」、「### 附录 D-2」 小节 ⇒ 这张表不是 D-1/D-2 台账，所有计数都会是 0。` ⇒ exit 2

### 把钉死的对照数改成现跑

`probe-ledger-ingest-state.cjs` 原来把 L1 量具某天的读数（`D-1 83｜D-2 98`）抄在自己打印行里。抄数就是一条会过期的假基线（NEW-182 那一课的镜像形状）：改成现场 `execFileSync(ledger-edit.mjs --verify-only)` 取当前值，文件不在则打印"跳过"而不是崩。

同一件事把 `L7-入账摘要-2026-09-21.md` 里三处过期读数一起改了 —— 现跑是 `D-1 九格 85（含表头）/前缀 67、D-2 99`，L1 量具 `84｜99｜新卡 99｜已关闭 45｜开放 54`；**`NEW-184` 已被别的泳道占掉**（摘要上一版写的是 `NEW-184~199` 全空）⇒ 额外号从 `NEW-185` 起，摘要 §0/§1/§2 三处同步。

### 门禁那半段

`git diff` 干净：`scripts/v2/check-contract-sync.mjs` 的 sha256 仍是 `1146043644c93f1a…`（与 `mutation-check.txt` 的还原校验行同值），`--selftest` 16/16、变异 10 项未达期望 0、`--json` 与存档逐字段相同 ⇒ 本轮没有把任何判据偷偷改动，改的只是"读别人东西的那双手"。

产物：`client-call-shapes.txt`、`coordinate-check.txt`（39 处：不存在 0／不唯一 0／已挪 0）、`ledger-ingest-check.txt`（新增）现在第一行都带读取树与 `@HEAD`；引用 `check-contract-sync.mjs` 的行号因 §十一 的 +73 行整体下移，已刷新 `:112/:114/:725/:1180` 四处并在文里标"按内容锚点找"。

## 十三 · 第三次并入主树（`27704232`，23 笔 / 51 个文件）—— 这次**有冲突**，冲突面正好 1 个文件 2 处

§十二 交付时"无冲突窗口"那句只对当时的树成立，这次就失效了：L8 的 `44986d0f` 直接在我那一个可写文件 `scripts/v2/check-contract-sync.mjs` 里加了 **B2 后端存在性**（分母换成"契约声明的每个操作"，与前端调不调无关）。冲突 2 处都在打印段，判据代码零冲突。

### 两处冲突怎么解的（每处都能追溯到一件事）

| 冲突 | 对方 | 我这侧 | 解法 |
|---|---|---|---|
| 打印段开头 | `if (backend.status===SKIP) … else { B 后端 / B2 三行 }` | 我的 `A 未解析` 点名块（其收尾 `}` 落在冲突标记之后） | 两侧都留，但**去掉对方那份 B 后端打印**（我这侧本来就有，留着会打两遍），把 B2 的读数并到我 B 段之后、`backend.status==='OK'` 分支里；SKIP 时不重复播报，靠末行既有的"未对账段：B 后端=SKIP"覆盖 |
| 末行"通过" | 按 `backend.status` 分两支打，含 B2 计数，**没有** `!asJson` 守卫 | 我的 `if (!asJson)` + `verdict` 两态 + `shape=` + 未对账段清单 | 合成一条：保留守卫与两态，把 B2 计数接进同一行（`…shape=OK、B2 无处理器 4 条（上限 4）`） |

`CONTRACT_ONLY_WITH_REASON` 里 `POST /api/v2/auth/password` 那条：对方树里还留着（他们分出去的点早于 VC-169 接线），我这侧已摘除 ⇒ 自动合并取摘除版，现跑 `登记未调用 5 条` 里不含它 ✓。

### 并入后全套复测（每一面读数与并入前逐字相同，只多 B2 一行）

```
契约 116 / 88 路径｜A 32 文件 199 调用 绑 111｜A 未解析 8（上限 8）｜A 描述符 8（2 配对 / 1 盲区 ★admin.ts:194）
B OK 29 Controller 112 mapping、已实现 111（下限 111）｜B2 无处理器 4（上限 4）
C OK 43 文件 151 记录 命中 0｜D 52/57 未对账 5｜E 101/107 未判分 6 漂移 0/0
--selftest 16/16（基线：已实现 111 / 漂移 0 / E 比了 101）｜变异 10 项未达期望 0，还原 sha 7c62c7276e8bcfbd…
gate-3x.txt 三段 sha 相同（9489e20a7f ×3）｜坐标复核 40 处：不存在 0／不唯一 0／已挪 0｜宽根实验 853 文件 / 606 记录 / 142 命中（原 851/605/142）
```
⇒ **四个棘轮一个都没动**（`BACKEND_COVERAGE_MINIMUM` / `RESPONSE_DRIFT_MAXIMUM` / `CLIENT_UNRESOLVED_MAXIMUM` / `CLIENT_DESCRIPTOR_MAXIMUM`），因为这次主树没动 A/B 的分母。

### 行号第三次作废（并把坐标从 39 处推到 40 处）

`application.yml` 端口 74→**78**、`admin.ts` 的 `aiMessages:` 39→**42** 与 `path: ADMIN_PATHS.aiMessages` 191→**194**、门禁内 `视图记录里出现` 725→**781** 与 `C 线格式：` 1180→**1247**。
新出现的是**锚点不唯一**：`tianque/pay` 这个 key 现在同时在 `CONTRACT_ONLY_WITH_REASON`（:114）与 `BACKEND_MISSING_WITH_REASON`（:141），探针按"那一行必须含此文本"复核时命中 2 处 ⇒ exit 1。这不是探针坏，是**交接文那句"登记在 :114"从此有歧义**：needle 改成点理由文本，并新增一条 :134 坐标（"分母换口径"这件事值得钉住）。§十二 那句"sha 仍是 `1146043644c93f1a…`"描述的是并入前的树，现值为上文的 `7c62c7276e8bcfbd…`。

### 交接状态变化（写下来，免得下一个人重查）

- 我 §2 交出去的四条（`tianque/pay`、`ai/conversations/{}/messages`、`ws/chat`、`sse/remind`）**全部被 L8 的 B2 登记 + 棘轮接管**，A 侧那 5 条理由文本也被逐条改写成"存在性由 B2 判" ⇒ `handoff-L6-L8.md` §2 从"待清"改成本轮已收编。
- 换来的两条欠账都归我，且都不需要别人配合：**① B2 的三条新规则零承重样本**（`CONTRACT_UNBACKED` / `BACKEND_MISSING_ABOVE_RATCHET` / B2 侧 `STALE_ALLOWLIST`，与我 §十 修掉的 `TENANT_ID_WIRE_TYPE` 同形）；**② §3.7 那句"L7 独占本文件"要 L1 补一句他人改它走什么流程** —— 这次我单方面解了冲突、原样保留判据，不代表这是规矩。
- 一条**只按代码结构陈述、没实测到**的：对方那版把末行"通过"打在 `if (asJson)` 之外（`27704232` 的 :992-1000），判绿时 `--json` 会在 JSON 之后再打一行文本。我把他们那份抽出来单跑 `--json` 想坐实，结果它在本树上报 `STALE_ALLOWLIST :: POST /api/v2/auth/password 已被前端调用，请从 CONTRACT_ONLY_WITH_REASON 中删除`（他们的登记还留着这条，而本树 VC-169 已接线）⇒ 走的是红路径 `process.exit(1)`，压根没走到那行打印。要实测得在**他们的树**上跑绿判定，那不是我该动的树，所以只记结构不记结论。

### 顺带撞到的一个环境洞（不属本卡，但会骗人）

`pnpm -C apps/admin test` 与 `type-check` 在这棵 lane 树上 exit=1，报的是 `'vitest' 不是内部或外部命令` + `WARN Local package.json exists, but node_modules missing` —— **不是代码红，是依赖没装**。`--filter @feige/admin` 那次 install 返回 0 但什么都没链接（根 `node_modules/.bin` 只有 27 个入口、无 vitest），要整仓 `pnpm install --frozen-lockfile` 才补齐。
⇒ "exit=1 就是回归"这个默认推断在这台机器上是错的；报绿灯之前得先确认命令**真的跑起来了**。这也正是我把"打印实读目录/分母"写进量具的同一个病。

## 十四 · 给 L8 的 B2 补承重样本（§十三 那条我自己认领的欠账）

B2 三条规则（`CONTRACT_UNBACKED` / `BACKEND_MISSING_ABOVE_RATCHET` / B2 侧 `STALE_ALLOWLIST`）进我这个文件时一条样本都没有。补法与 §十 的 `S15` 同形：**判据代码一行不改**，只往自证段加样本，反向对照加在证据脚本里。

| 样本 | 种什么 | 期望 |
|---|---|---|
| `S18-b2-ceiling-bites` | `BACKEND_MISSING_MAXIMUM` 压到对方注释里写明的目标值 0 | exit 1 + `BACKEND_MISSING_ABOVE_RATCHET` + **点名 `GET /api/v2/ws/chat`** |
| `S19-b2-unregistered-bites` | 删掉登记里的 ws/chat 整条（键行 + 理由行两行） | exit 1 + `CONTRACT_UNBACKED` + 那条路由名 |
| `S20-b2-stale-registration-bites` | 往登记里塞一条契约中不存在的路由 | exit 1 + `STALE_ALLOWLIST` + `__probe-not-in-contract__` |

反向对照两条：`M10` 把"逐条操作查后端有没有处理器"的循环换成空数组 ⇒ S19 失效；`M11` 把"登记表还有没有作数"的循环换成空数组 ⇒ S20 失效。分母 `12 项 = 1 加载证明 + 11 条变异`，未达期望 0。

### 这一轮真正的收获是一条**新的假绿形状**：样本被变异"自我调适"掉

S18 第一版的期望写成 `retune('BACKEND_MISSING_MAXIMUM', unbacked - 1)`，`unbacked` 取自 `baselineReadout()`。跑 `M10` 时它**没有失效** —— 因为那一刀先把被检对象的 `unbacked` 打到 0，基线读数为 0 ⇒ `onlyIf: unbacked > 0` 不成立 ⇒ **S18 整条退出分母**，`failedSamples` 里当然找不到它。只看"哪些样本失效"的 harness 会把这读成"变异没打动判据"，而实际上样本也从来没有为这条判据担保过。

两处修：
1. S18 的变异值改成**与基线无关的字面量**（压到 0，即对方注释里写明的目标值），并把期望从"规则 ID"升成"规则 ID + 那条路由的名字" ⇒ `0 > 0` 不成立，M10 下这条样本真的会失效（实报确认）。
2. harness 开始**同时解析跳过行**：新增 `skippedSamples` 与每条变异的 `expectSkipped`，且**意外退出分母 = 该变异判失败**。一条样本"悄悄不适用"和"悄悄通过"是同一种腐坏，前者此前完全看不见。
   `S8-response-ratchet-bites`（现网漂移归零后永久不适用）在白名单里，不白名单化就会每次误报。

### 两条自己撞的红（先红留档，逐字）

```
✘ S19-b2-unregistered-bites｜exit=-1｜{}｜探针失效：自证探针失效：B2 的 ws/chat 登记锚点在夹具脚本里命中 0 处（要求恰好 1）
✘ M10-b2-unbacked-loop-gone｜selftest exit=1｜预期失效样本 S18-b2-ceiling-bites,S19-b2-unregistered-bites｜实报 S19-b2-unregistered-bites
```
第一条是锚点写漏：map 条目的收尾是 `'],` 而不是 `',`，`'[^\n]*',` 少了一个 `\]` —— 靠"命中数必须恰好 1"的断言当场报出，没有静默变成空操作。
第二条就是上面那个自我调适。

### 我的量具抓到我自己一次（同一门课的第三遍）

加了 `plantB2Phantom` 之后坐标复核器报 **锚点不唯一**：
```
✘ 歧义 scripts/v2/check-contract-sync.mjs "BACKEND_MISSING_WITH_REASON = new Map" 命中 2 处（134/1428）
```
:1428 就是我自己那条探针里的正则字面量。解法与 §九 记的那次同源：**needle 要包含只有声明行才有的形状**（改成 `… = new Map([`，我的正则里写作 `Map\(\[`，不含裸 `([`）。写量具的人往被检对象里加"能被量具读到的字符串"时，永远会撞这个。

### 判定与回滚

- 现网人读输出**逐字节未变**：`gate-3x.txt` 与上一轮 diff 为空、`gate-json.json` 零改动 ⇒ 这一轮只加了"它能不能失败"的证据，没加任何会改变读数的东西。
- 门禁本体只增自证段（`MUTATIONS.dropB2Registration`/`plantB2Phantom` + 三条样本 + 一行基线读数），判据代码、棘轮数字、`--json` 键全部未动；回滚 = 删这四段。
- 样本分母 16 → 19（`S8` 仍不计入），变异分母 10 → 12；`--selftest` 19/19、变异 12 项未达期望 0、还原 sha `4a966ffb8c064c4e…`（= 当前门禁本体，`--selftest` 的样本声明数在 `coordinate-check.txt` 里同步成 20 条）。

## 十五 · 那一族的最后一处面（登记"未调用 N 条"必须带理由）＋ 坐标改成"按归属决定钉不钉号"

### 1 · 收口：`登记未调用 5 条` 从计数改成逐条点名

§九 起那族"只报计数、不报名字"的缺陷，前面几轮分别收掉了 **A 未解析**、**D 未对账**、**E 未判分**、**A 描述符 ★**。本轮是最后一处：A 侧免对账登记表。判它的理由不是"整齐"，而是——**那句理由是这条登记唯一的合法性来源**；只报条数等于把"哪五条、各是谁的理由、理由今天还成立吗"留给下一个人重查（我自己在本卡里就重查过两遍）。

- 打印面：`A 前端：… 登记未调用 5 条` 之后逐条 `  · <路由> —— <理由>`；四条理由文本现在自带"存在性由 B2 判"，读清单的人不会再把"登记"读成"已实现"。
- `--json`：旧键 `registeredContractOnly` **仍是数字**（有消费者按数字读），名单另起新键 `registeredContractOnlySites` —— 加面不破契约，与 §十一 那轮"未对账从标量换成数组时保留标量键"是同一个处置。
- 承重样本 `S13-blind-spots-named` 从四面扩到五面（新增 `登记未调用 5 条` + 第一条理由文本），`onlyIf` 连带要求 `registered.length === baseline.registeredContractOnly`：**名单与计数不同源时这条样本无从推导期望，宁可不进分母也不许静默少测**。
- 反向对照 **M12**：把点名那行换成空循环 ⇒ 恰好且只有 S13 失效，逐字红因（`mutation-check.txt`）：
  ```
  ✘ S13-blind-spots-named｜exit=0｜{}｜输出缺 POST /api/v2/callbacks/wechat/pay —— 供应商回调：只能由微信服务器调用，前端不得调用（Task 5 回调适配器）
  ```
  这一条同时就是本面的"先红"：M12 的变异体等价于"上一轮那版没有点名的门禁 + 本轮的新期望"，所以不必再造一次旧树复跑来凑顺序。

### 2 · 改了打印面，就要有"只插不改"的机器判据（新量具 `probe-gate-3x-stability.cjs`）

§十四 那轮能宣布"人读输出逐字节未变"；**本轮变了**（多 5 行点名）。"没动既有读数"这句话不能靠人眼看 diff，于是给门禁人读输出加了两把判据：

| 模式 | 判据 | 它自己的坏样本 |
|---|---|---|
| ① 同树连跑三次 | 三段 sha 必须相同；每段先要有结论行（空壳段直接 exit 2，不许参与哈希） | 人为改第一段一个字 ⇒ 三段立刻不同 |
| ② 与上一轮比 | 旧行**全部按序对上**（被删/被改/换序都算破），且新增行每行都得是 `  · ` 形状 | 给末行加一串后缀当"上一轮" ⇒ `removed 1／added 1／非点名形状 1` |

现跑（`gate-3x-stability.txt`）：`三段 sha 666e4f77b1 ×3｜行数 40/40/40`、`旧 35 行 → 新 40 行｜被删改的旧行 0｜新增 5｜非点名形状 0`。

这把量具自己写出过三个洞，全是本卡前面修过的病复发：

1. **"带着命中自称 OK"**（§5a 那枚硬币）。第一版末尾无条件打 `✔ 模式②：新增 40 行全部是点名行`，而同一次运行里 `removed 1／非点名形状 12` —— 判据红、结论文本绿。改成先算 `clean`，不干净就打 `✘` 并把每一处逐条点名。
2. **贪心保序匹配不会诊断**。第一版用"旧行按序在新行里找"分类新增，改一行就报"新增 40"（从那行起全部对不上）。换成 LCS 回溯后同一刀的读数是 `removed 1／added 1`，正好指出是哪一行。**能红但说不出哪儿红，等于没点名** —— 与本卡主题同构。
3. **坏样本不许引用现网读数**。第一版想把 `契约 116 个操作` 改成 117 当坏样本，落笔前停住了：§十四 刚为"把现网数字写进期望"道过歉（契约哪天真的涨到 117，这条自证会反过来误杀整轮）。改成给末行加一串后缀，与任何计数无关。
4. 顺带一条工具层：`npx eslint` 用 `no-regex-spaces` 挡下我写的 `/^  · /`（要求 `/^ {2}· /`）——"数空格"这件事机器确实比我可靠。旧版 `gate-3x.txt` 的分隔符是 `runN exit=`，与本轮生成器的 `EXIT_N=` + `---` 不同；量具**两种都认**，否则跨轮比对会在"切几段"上先炸，看起来像判据坏了而不是格式换了。

### 3 · 坐标复核：钉不钉行号按"这块归谁改"分两类

前五次刷新（`6f1a61a5` → `63117d2e` → `27704232`）每轮都要重写一批 **L7 自己写的文件**的行号，那种"⚠ 挪动"看多了就没人看。现在表里第二列写 `null` 即**故意不钉号**：锚点仍必须唯一命中，现值当场以 `· 现值 文件:行` 打印给人当坐标，但不进判据。别人写域（`server-v2` 的 Java、`pom.xml`、`application.yml`、V1 树那两个文件）照旧钉号 —— 那些挪动了才说明交接文真要看新位置。

规矩与实现第一次对不上是**我自己发现的**：`packages/api-contract/openapi.yaml` 的两条按写域属 L7，却还钉着号。要么改口径要么改表，这里选改表 ⇒ 现值 **40 处锚点 = 27 钉号 + 13 按锚点取行**。

不钉号的**风险方向是"顺手把牙也拔了"**，所以配 3 条负向控制（`probe-coordinate-guard-negatives.cjs`，全程只动临时副本，`finally` 收目录）：

```
✔ NC1-pinned-line-drift-still-bites      行号已挪 1｜exit=0    ← 钉号那一类仍然抓漂移
✔ NC2-unpinned-anchor-loss-still-fatal   不存在 1｜exit=1      ← 不钉号≠不判消失
✔ NC3-ambiguity-still-fatal              锚点不唯一 1｜exit=1  ← 唯一命中这条判据没跟着放松
[probe-guards] 分母：3 条负向控制｜未达期望 0 条
```

三条各自还先断言"这一刀真的改动了东西"（`next === src` 即判探针失效），否则负向控制会靠锚点腐烂静默通过 —— 与 §十四 那条"命中 0 处的变异是空操作"同一条课。

### 4 · 自证接 CI：把"要 L1 写的那一行"降到抄邻居

复核 §5 那条接线缺口时发现两件事：CI 的 `v2-purity` 作业里**别的 v2 门禁都已经各带一条 `--self-test` 步骤**（`check-sql-shape`、`check-v2-migrations`、`assert-surefire-ran`），只有我这个门禁跑的是不带连字符的 `--selftest` ⇒ L1 要接的那一行不能照抄邻居。于是在我唯一可写的那个文件里把别名加上：

- `SELFTEST_FLAGS = ['--selftest', '--self-test']`，两种拼法等价；
- 自证开头打一行 `[selftest] 由 <flag> 触发（…）`，CI 日志能直接读出接线有没有生效；
- **必须是 argv 的完整元素**：若写成 `argv.some(a => a.includes('selftest'))`，`--selftest-typo` 也会跑自证并返回退出码 0（把"参数拼错"读成"跑对了"）。这条松紧由变异 harness 的新判据 **C1** 看着：别名必须触发、拼错必须不触发、**把别名从表里摘掉后必须不触发**（第三条是 C1 自己的变异检验，否则 C1 是装饰）。

harness 分母随之从"1 加载证明 + N 变异"变成 **`14 项（1 加载证明 + 1 CLI 别名判据 + 12 条变异）`**，并新加一条分母自校验：项数不等于 `2 + MUTANTS.length` 就 exit 1（少跑一项不许报"全部达标"）。

### 5 · 跨树复跑顺带把一条 CI 推论钉成实测（同 §L8 那轮的教训）

按"交付前至少一次从被检 HEAD 建 `--detach` pristine 树再跑"的规矩做了一遍，结果分三条：

1. **实测**：pristine 树（`git worktree add --detach`，无任何 `node_modules`）跑门禁 ⇒ `exit=1`、原文 `无法解析 YAML：请先在仓库根执行 pnpm install（yaml 由 packages/api-contract 提供）`。而 `v2-purity` 作业只有 `checkout + setup-node`，**没有 install 步** ⇒ `ci-v2.yml:65` 那一步在 CI 里结构性必然红。方向是 fail-closed（红、不假绿），但"永远红的作业"和"没跑"对使用者是同一件事 ⇒ 这条要 L1 处置（补 install，或把门禁步骤挪到会装依赖的作业里）。**我不单方面改**：`.github/**` 与根 `package.json` 都不在 L7 写域。
2. **同一份代码在 CRLF 检出树上读数一致**：pristine 树里 HEAD 那版 `check-contract-sync.mjs` 是纯 CRLF（1562 行、0 个纯 LF；我这棵工作树的同一文件 1577 行也是纯 CRLF —— 都是 `eol-shape.cjs` 量的，防的就是"同一文件混两种行尾 ⇒ `$` 收尾的多行正则只在其中一种上成立"）；把本轮改动复制进去后，`--selftest` 在 pristine 树 19/19、坐标复核 40 处 `0/0/0/13`、3 条负向控制 3/3 全过，变异 harness 的读数见下一段。
3. 中途我自己踩了一次"跑的是没提交的东西"：直接在 pristine 树跑负向控制 ⇒ `Cannot find module`（那些脚本还是未跟踪状态），退出码 1 看着像判据红。补的做法是把本轮新脚本与改过的门禁**复制进** pristine 树再跑；顺带这条也正是"读产物里的标记，别信包装退出码"（第一次我用 `… | tail -3; echo $?` 量到的是 `tail` 的 0）。

### 6 · 顺手补的一把尺子：本目录的 md 表格形状

本轮往例外表里插了一行（第 7 行），这类动作最容易犯的两种错都是**改了才发现、而 diff 看不出来**：单元格里写进裸竖线（那行被撑成一格、整张表从这行起断掉）、行格数与表头不符（渲染列错位）。⇒ 新量具 `check-md-tables.cjs`（只数**未转义**的竖线；`|---|` 分隔行随表头同块；围栏内的 `|` 按 GFM 不算表格行；围栏奇偶本身也是判据），配 3 条负向控制 `probe-md-table-negatives.cjs`：

```
✔ N1-bare-pipe-in-cell      格数不符的行 1 条   ← 裸竖线被抓
✔ N2-escaped-pipe-still-legal 格数不符的行 0 条 ← 肯定性断言：`\|` 这种合法写法不许误判
✔ N3-unbalanced-fence       格数不符的行 1 条   ← 围栏奇偶：扫描面哑掉不许报绿
[md-neg] 分母：3 条负向控制｜未达期望 0 条
```

现跑：`分母：4 个文件｜扫到表格 17 张｜格数不符的行 0 条`。N2 是**故意反着写**的那一条 —— 只测"坏样本被抓到"的守卫，会把合法写法也一并禁掉（本卡 §十五 之前就有过：判据按一种读法猜，把转义竖线读成断行）。

量具自己也红过一次：第一版把命令行传进来的相对路径按 `__dirname` 解析，从仓根跑就变成双重前缀 ⇒ `读不到 …/audit-evidence/VC-160/audit-evidence/…`、exit 2。**方向是 fail-loud，所以当场暴露**；改成"绝对路径原样用、相对路径按 cwd 解析，只有默认清单按脚本位置解析"。

### 7 · 并行改写第三次上账：连"哪个号还空着"都在本轮内翻掉

`probe-ledger-ingest-state.cjs` 本轮再跑：`D-2 99 行 → 101 行`、`NEW-184~199 已占 [184] → [184,185,186]`。⇒ 入账摘要 §0/§1/§2 三处号段结论全部按新值改写，空闲尾巴从 **`NEW-187`** 起。同时把载荷 `ledger-payload.json._运行时` 里三处死数换成**命令**（`基线HEAD` 现取 merge、`主树在途` 那格原来写"168 个未提交文件全在 apps/** 与 packages/i18n/dist/**"，现跑是 77 个、分布在 server-v2/apps/server/packages/scripts/audit-evidence —— 位置都不对了），并加一格 `行文本为何比这里旧`，点名 8 行台账文本的末值以摘要 §3 为准。

### 8 · 判定与回滚

- 门禁本体改动**只在打印面与自证段**：判据代码、四条棘轮数字、`--json` 旧键类型全未动；`--selftest` 19/19、变异 harness `14 项（1 加载 + 1 CLI 别名 + 12 条变异）未达期望 0`、还原 sha `6dedb3feb81814eb…`（= §十五 收口那一刻的门禁本体；§十六 又动过一次，现值见那节）。
- 唯一进入台账的"读数变化"是那 5 行点名，且由模式②机器判成"只插不改"（`旧 35 行 → 新 40 行｜被删改的旧行 0｜非点名形状 0`）。回滚 = 删点名那两行 + `registeredContractOnlySites` 键 + `SELFTEST_FLAGS` 别名，并把 S13 的期望退回四面、删掉 M12 与 C1。
- 新脚本 6 份（`probe-gate-3x-stability.cjs`、`probe-coordinate-guard-negatives.cjs`、`check-md-tables.cjs`、`probe-md-table-negatives.cjs`、`eol-shape.cjs`、`link-minimal.cjs`），另改 `probe-handoff-coordinates.cjs`（两类钉法）与 `mutate-VC-160.mjs`（C1 ＋ 分母自校验）；`npx eslint scripts/v2/check-contract-sync.mjs audit-evidence/VC-160/` **0 problems**。
- 跨树那一遍的现场已收：`git worktree remove --force` 之前**先 unlink `node_modules` 接点**（否则顺着接点删的是真树的依赖），拆完 `packages/api-contract/node_modules` 仍在、`worktree list` 里那棵临时树已消失。


## 十六 · 我以为还有一处假绿，量出来是"判红早就在、只是不报名字"

§十五 收尾时我列了"剩下最后一处只报计数的面"，然后翻打印面看到 `B 缺口：前端在调而后端未实现 1 条（--list-missing 展开）`，判断是：**这一族里还藏着一条真假绿** —— 前端已经调用一条后端登记为"无处理器"的路由（页面真跑起来是 404），而门禁只打一行计数。于是按本卡口径先写样本再改判据：新变异 `MUTATIONS.plantUnbackedCall`（往夹具的 `admin.ts` 末尾种 `apiClient.get('/api/v2/ws/chat')`）＋样本 **S21**，期望 `exit=1 + BACKEND_ROUTE_UNIMPLEMENTED + 点名`。

第一跑就红，但红得和我写的假设不一样（`s21-red-before-naming.txt`）：

```
✘ S21-inuse-unbacked-bites｜exit=1｜{"种入前端在调而后端缺失":"apiClient.get('/api/v2/ws/chat')"}｜输出缺 BACKEND_ROUTE_UNIMPLEMENTED
…（同一次运行的门禁输出里）
  ✗ STALE_ALLOWLIST: GET /api/v2/ws/chat 已被前端调用，请从 CONTRACT_ONLY_WITH_REASON 中删除
```

**`exit=1` 就是这条假设的反证**：这个交点**本来就判红**，只是红在另一侧 —— A 段的反向对账（"登记成'只有供应商调'的路由被前端调了"）先把 `STALE_ALLOWLIST` 打了。而 B2 那四条"后端无处理器"的路由**同时也都在 A 段登记里**（我现跑核对过：四条逐条对），所以"前端在调一条后端缺的路由"这个状态，只要路由在 B2 表里，就必然撞 A 段那条反向规则。⇒ **我没有再加一条 `BACKEND_ROUTE_UNIMPLEMENTED`**：那会给同一个事实两个规则名、两处红，而且新规则在现网永远不比既有规则多抓一件事（按 §十四 那条课：构造不出"上一条绿、这一条红"的样本，就不该留这条）。

真正剩的只有"不报名字"这半段，也就照 §十五 那族同款收法处理：

- `B 缺口` 改成 `B 缺口：前端在调而后端未实现 N 条：<逐条路由>`；
- 于是 `--list-missing` 这个 flag 失去唯一作用 ⇒ **删掉**（声明、用法行一起删，不留"仍然接受但什么都不做"的装饰参数）；
- **S21** 的期望改成钉真正成立的那件事：`STALE_ALLOWLIST` + 点名 + `B 缺口：… 1 条：GET /api/v2/ws/chat`（样本从"证明新判据有效"改成"钉住两张表不许同时作数"这个交点）；
- **M13**：把 `keys` 的拼接摘掉 ⇒ 恰好 S21 失效，且**退出码仍是 1**（逐字：`✘ S21…exit=1｜…｜输出缺 B 缺口：前端在调而后端未实现 1 条：GET /api/v2/ws/chat`）。这一条顺便把本卡反复用的区分讲干净：**"点名"与"判红"是两条独立的轴** —— 摘掉名字，红还在；摘掉红，名字也还在。只测其中一条的样本，抓不到另一条的腐坏。

现跑：`--selftest 分母：20 条样本｜实跑 20｜未达期望 0`（21 条声明、`S8` 因现网漂移归零不计入）；`mutate 分母：15 项（1 加载 + 1 CLI 别名 + 13 条变异）｜未达期望 0`；还原 sha `593638b965d41b74…`。
**门禁人读输出逐字节未变**（`gate-3x-stability.txt`：三段同哈希 `666e4f77b1`，与上一轮比 `新增 0`，并明确打出"⚠ 模式②本轮零新增：这是'没用上'，不是'通过'"）—— 本轮只动自证面与一条今天不会触发的打印分支。回滚 = 还原 `B 缺口` 那一行的 `keys` 拼接 + 恢复 `--list-missing`，并删 S21/M13 与 `plantUnbackedCall`。

## 十七 · 第四次并入主树（`425d216d`，28 笔 / 82 文件）—— 冲突又落在我那一个文件，这次对方带进来一整段新判据

`git merge --no-commit --no-ff codex/v2-foundation` → **1 个文件 2 处冲突**，还是 `scripts/v2/check-contract-sync.mjs`（连续第二次）。这次的形状与 §十三 不同：不是"同一处打印各写一版"，而是**两侧在同一位置各插入一整块新代码**。

| 冲突 | 我这侧 | 对方那侧 | 解法（每处都能追溯到一件事） |
|---|---|---|---|
| 对账收尾处 | `verdict` 三态 + `skippedSegments` 四段点名 | 新 **F 段**：`checkAdminStateDomains(doc)` 的调用 + `problems.push(…)` | 两侧都留，**F 段放在 verdict 之前** —— 否则 F 的 problems 进不了三态判定，等于 F 只能靠退出码说话。解完用一条断言钉住这个顺序（`tmp-resolve-merge.cjs`：`indexOf('checkAdminStateDomains(doc)') < indexOf('const verdict =')`） |
| 打印段 | C/D/E 的"状态词跟命中数挂钩 + 分母 + 未判分逐条点名" | 旧版 D/E 两行（无分母、无点名）+ 新的 F 打印行 | 取我这侧（同一行信息是我这侧的超集），把对方 F 那行原样接在后面；旧 D/E 两行按正则剔除而不是手抄，避免"解冲突时顺手改了对方的措辞" |

解冲突的脚本留在 `audit-evidence/VC-160/tmp-resolve-merge.cjs`：它先断言"恰好 2 处冲突、两侧各含哪几行特征"，任一不成立就**整个不写文件**。手工解这种两侧都是整块的冲突，最容易犯的错是"留下我以为的那一版"而说不出丢了哪几行。

### 读数变化不是"我改坏的"，也不是"没变"——这次由量具逐条交代

`probe-gate-3x-stability.cjs` 默认口径是"新增只许是点名行、旧行一行不许动"，**并入提交天然不满足它**（第一跑就红：`未声明就消失/被改的旧行 2｜未声明的新增 3`）。我没有去放宽默认口径，而是给它加了**显式声明通道**：`--allow-new <文本>` / `--allow-gone <文本>`，用了就把放行了哪几行原样打成 ⚠，并且自证段反查一句"本轮声明有没有把那条坏样本也一起吞掉"（吞掉就判"这条判据本轮不算有效"）。本轮的三条新增、两条旧行改动逐条是：

```
新增 ★ admin.ts:194→201（对方在该文件加了代码；坐标按 §0 的新规矩不钉号，探针当场打现值）
新增 C 线格式 43→44 个 Java 文件（对方新增一个 Java 文件）
新增 F 管理端筛选值域那一行（新段）
```
⇒ 三段仍逐字节相同（`4544a84bd2` ×3），且每一处读数移动都有归属，不是"看起来差不多"。

### F 段进来了，它带着两处本卡同款缺口（读数我量过，判据我没动）

F 段的实现是认真的：两条清单都从契约**反向派生**一遍（派生出却没登记 / 登记了却派生不出都判红），"解析不到"也不等同于"没得比"（`STATE_DOMAIN_SIDE_MISSING`）。但它和 §十三 那次的 B2 一样：

1. **12 个规则 ID，零条 `--selftest` 样本**（现跑：门禁一共 33 个规则 ID，被样本点过名的 12 个，F 段这 12 个一条都没被点过）—— 现网全绿 ⇒ 没有任何一条样本证明这些规则会响。这条欠账归我（自证段在 L7 写域里），补法与 §十四 同形：不改判据代码，只加样本 + 反向对照。
2. **F 不在 `--json` 的 `summary` 里** —— 人读面有那一行，机器读不到 `compared/derivedParams/derivedEnums`，CI 只能靠退出码。与 §十一 之前 C/D/E 的状态一样。
3. 一条**我量出来但没替对方判**的算术：覆盖度地板写的是 `ADMIN_DOMAIN_PAIRS(8) + ADMIN_PARAM_PAIRS(7) = 15`，而 `compared` 还包含 `ADMIN_PARAM_SUBSET_PAIRS(1)` ⇒ 今天上限 16、地板 15，**差一格**。今天不可利用（每一条 `continue` 路径自己就先 `fail()` 了，地板只是兜底），所以我没有单方面改 L8 刚写下的判据，只把推导交回 §8 让对方决定是"地板加一格"还是"`compared` 不并入子集那一支"。

## 十八 · F 段十二格判据逐条补上样本；§十七 我自己那句"今天不可利用"是错的

### 1 · 交付形状

F 段（`425d216d` 一侧整段并进来的 12 枚规则 ID）现在有 **11 条样本（S22~S32）+ 9 枚反向对照（M14~M22）**，判据代码只动两处，且两处都只往紧里改。`--selftest` 分母 30 → **31 条**（`S8` 仍不计入）、变异 23 → **24 项**、`npx eslint audit-evidence/ scripts/v2/check-contract-sync.mjs` 仍 0 problems。

样本按"每一格判据各自有一刀"来切，而不是按"覆盖面看着全了"来切 —— 这个区别在第 6 节被一枚探针量化了出来（并且立刻抓到一格我原本以为"顺带覆盖了"的，其实没覆盖）。

### 2 · 三条跨行锚点在检出树里命中 0 处：空变异被分母守卫当场抓住

第一跑：`✘ S25｜exit=-1｜{}｜探针失效：adminListCourses 之后找不到 parameters 块`、`✘ S27｜…F 段锚点在夹具里命中 0 处（要求恰好 1）`，末尾 `分母：27 条样本｜实跑 25 条｜未达期望 2 条` + `探针失效：实跑条数与样本数不一致，判绿无效`。

根因与 §十四 那条同源、但不是同一个东西：夹具是 `cpSync` 的**字节拷贝**，这台机器 `core.autocrlf=true` 且没有 `.gitattributes` ⇒ 副本里的 `openapi.yaml` 是 CRLF（实测 4923 处），而我用 `'\n'` 拼多行 needle ⇒ 命中 0 处。**命中 0 处的变异不是"红"，是"这一条今天根本没测"**：如果没有 `editFixture` 那句"恰好 1 处"的断言，夹具会与原始副本逐字节相同，样本会以"exit 与期望不符"的姿态失败，把我引去改判据——而判据没错。

修法：`eolOf(file)`（按**被改文件自己的**行尾拼 needle，不猜全局设置），两条多行 needle 改成数组 `join(nl)`。⇒ 25/27 → 27/27 →（补完 S29~S32）31/31。

### 3 · 覆盖度地板会跟着被掏空的那一段一起缩（收回 §十七 第 3 条的判断）

§十七 我写"差一格今天不可利用，所以不单方面改对方刚写下的判据"。**这句错了**，错在我只从"数据侧"看这一格。现跑同一把刀（把 `ADMIN_PARAM_SUBSET_PAIRS` 那段循环体掏空、清单长度不变）两个版本各一次，留在 `f-floor-before-after.txt`：

```
修前（地板只算两条清单）  门禁 exit=0 ｜ F 管理端筛选值域：15/15 项对账
修后（地板按三条清单求和）门禁 exit=1 ｜ F 管理端筛选值域：15/16 项对账
                        ✗ STATE_DOMAIN_COVERAGE_REGRESSION: F 段对账从 16 降到 15
```

修前那一行才是重点：**它不是"少比了不响"，是"少比了还自称比满了"** —— 人读面把地板印成分母，而地板与 `compared` 少算的是同一段，于是这一段整个没了也读不出来。这正是本卡 §三 起反复杀的那一族（分母自我调适），只不过这次调适的是 F 段自己的分母。所以本轮按"能修就修"改掉：`coverageFloor = 三条清单长度之和`，并把它同时印到人读面（`16/16`）和送进 `--json`。

留在 §8 给 L8 的只剩口径不是代码：子集那一条内部实际做**两**次比较（筛选侧对齐 + 响应侧包含），地板记 1 还是 2 都可自洽（记 2 ⇒ 现网 `17/17` 仍绿），我按"记 1"落地，没有替对方挑更紧的那个。

### 4 · F 段补上机读面（§十七 第 2 条）

`summary.adminDomains = {compared, coverageFloor, derivedParams, derivedEnums}`，实测 `{16,16,8,9}`。旧键一个没动（`--json` 的消费者只读退出码，这条与 §十一 的处置同形：加面不破契约）。判据没变：`gate-3x.txt` 与上一轮相比**只有 F 那一行变了**，且新旧两行都由 `--allow-new/--allow-gone` 显式交代（`gate-3x-stability.txt`：`新增 1（点名 0＋声明 1｜违规 0）｜被删改旧行 1（声明 1｜违规 0）`）。

### 5 · 反向对照加了第二个轴：顺带塌掉别的样本也要登记

`mutate-VC-160.mjs` 原来只断言"预期的样本确实失效"。这一轮把"实报比预期多"也变成失效（`collateral` 白名单，未登记的失效样本直接判 ✘）。它第一次跑就抓到两条：

- `M14`/`M16`/`M21` 摘掉清单循环 ⇒ `compared` 掉到地板以下 ⇒ **`S1-pristine`、`S10-greenfield-skip`、`S13-blind-spots-named` 三条恒绿样本一起塌**。这是好事（覆盖度地板不是装饰），但不写明白，下一个人看到"实报比预期多"就会以为变异打偏了；
- `M16` 还会顺带塌掉 `S32` —— 因为 `STATE_DOMAIN_UNRESOLVABLE` 是在那段循环里由 `resolveSchema` 打的，把循环换掉等于连输入一起抽走。

⇒ 一条变异如果"打塌了一片"，它作为**单点**反向对照的证明力就要打折；登记 collateral 就是把这件事写在脸上。

### 6 · `probe-rule-coverage.cjs`：把本卡手算了四轮的"多少判据有样本"变成现跑

§十四、§十七 我各手算过一次"33 个规则 ID、被点过名的 12 个"。这轮把它做成探针，两侧口径都得可失败（N1 摘一条期望 ⇒ 那枚 ID 立刻变孤儿；N2 注入一枚无样本判据 ⇒ 它进孤儿；N3 期望里的 ID 打错一个字母 ⇒ "空洞期望"抓到）。

**它自己第一版就是装饰的**：N1 我只摘了 `replace()` 的第一处（同一枚 ID 被三个期望数组引用 ⇒ 摘不干净，判据没变孤儿），N3 我按字符串替换打错的第一处其实是**判据调用点**而不是期望（改完 `typo` 反而成了合法的 fired 词表成员）。两条控制当场 ✘，逼我把"摘期望"写成按数组逐个摘、把"打错"限定在期望数组范围内。⇒ 又是一次"量具先证明自己会失败"才配引用（§十四 的同一课，我隔一轮又忘）。

现跑读数（`rule-coverage.txt`）：**会响的判据 33 枚｜被样本点过名 24 枚｜孤儿 9 枚｜样本 32 条｜空洞期望 0 个**。F 侧从"12 枚全零样本"到 **0 枚孤儿**，剩下的 9 枚全在 A/B/D/E 侧（逐条点名已写进 `handoff` §8 末），下一批同样只加样本不动判据。

### 7 · 判定与回滚

- 现网门禁 `exit=0`、`problems=0`、F 行 `16/16`；`--selftest` 31/31、变异 24 项未达期望 0。还原校验的 sha 不抄在这里（抄一次就 rot 一次）：`mutation-check.txt` 的"还原校验"行与 `rule-coverage.txt` 的第 2 行读的是同一份磁盘文件的两个端点，两边应当逐字相同。
- 人读输出与上一轮的唯一差别是 F 那一行（`16` → `16/16`），已按声明放行；除此之外 `gate-3x.txt`/`gate-json.json` 的既有键与读数一格没动。
- 回滚分三块：判据侧删 `coverageFloor` 的第三条清单 + `summary.adminDomains` 一个键；自证侧删 `F_MUTATIONS` 的 11 个成员、`S22~S32` 十一条样本、harness 的 `M14~M22` 与 `collateral` 逻辑；工具侧删 `probe-rule-coverage.cjs`/`f-floor-probe.cjs` 两份脚本与它们的 `.txt` 存档。
- 本轮未碰生产代码、契约、后端、CI；未 push。

## 十九 · 把手算的"多少判据有样本"变成硬判据：33 枚会响的判据现在全部有样本点名

§十八 那枚探针第一次跑点到 9 枚孤儿（除 F 侧一枚之外全在 A/B/D/E 侧）。本轮逐条补到 **0 枚**，并把探针的孤儿口径从"只点名"升成"判红"。

### 1 · 种法：往夹具里写东西，不改真文件的形状

A 侧三枚（`CLIENT_UNBOUND` / `CLIENT_METHOD_MISMATCH` / `CLIENT_UNBOUND_LITERAL`）用 `appendClientProbe`，B 侧四枚（`BACKEND_BAD_PREFIX` / `BACKEND_UNDOCUMENTED` / `BACKEND_METHOD_MISMATCH` / `BACKEND_UNPARSEABLE`）用 `writeProbeController` —— 后者是**往夹具里新写一枚只在自证里存在的 Controller**（类级 `@RequestMapping` + 一枚方法注解），而不是去改真交付文件的注解。为什么：改真文件必然同时动到别格（少一条路由会撞覆盖度棘轮、B2、A 侧绑定数），一条样本就说不清是哪一格响的；新写一枚文件是唯一"只多不少"的种法。`S40` 同理，往夹具契约的 `paths:` 之后插一条孤立操作。

`CLIENT_UNBOUND` 与 `CLIENT_UNBOUND_LITERAL` 分成两条样本（调用位 / 非调用位），因为 `extractClientCalls` 只认"发出去的形状"——抽在常量表里的 URL 永远不进调用集，那一格由兜底判据单独管。

### 2 · 我自己写的第一版期望是假绿的：规则 ID 按子串匹配

`S33` 的期望写的是 `mustInclude: ['CLIENT_UNBOUND', …]`，而 `CLIENT_UNBOUND` 是 `CLIENT_UNBOUND_LITERAL` 的**前缀** ⇒ 摘掉 `CLIENT_UNBOUND` 那一格的变异 `M23` 跑完，`selftest exit=0`、`S33` 照样 ✔（兜底那条判据把期望"顺带满足"了）。是 harness 报出来的，不是我看出来的：

```
✘ M23-client-unbound-gone｜selftest exit=0｜预期失效样本 S33…｜实报（无）
```

修法在样本判定本身：期望里的 token 若属于"本门禁会响的规则 ID 词表"（与 `probe-rule-coverage.cjs` 同口径，只取 `fail(…, 'ID'` 调用点），就按**精确集合**判（从 `  ✗ RULE: …` 行解析实际响了哪些），其余文本仍按子串判。修后逐字（`mutation-check.txt`）：

```
✘ S33-client-unbound-bites｜exit=1｜…｜判据 CLIENT_UNBOUND 没响（实响 CLIENT_UNBOUND_LITERAL）
```

⇒ 这一族又添一枚形状：**"needle 与另一枚判据的名字构成前缀关系"就会让相邻判据替它冒充承重**。§十五 记的是"needle 要包含只有声明行才有的形状"，这里是它的对偶：needle 要有只有**那一格**才有的形状，否则匹配面就是共享的。词表按源码现取，不写死规则清单（写死就变成第二份真相）。

### 3 · E 段那枚闭合式判据没法从夹具种出来

`RESPONSE_DENOMINATOR_BROKEN` 是"比了 + 未判分 = 该比"的闭合断言，任何夹具变异都是往某一侧**加**东西，凑不出"进了候选集却没被任何分支接住"。所以它不配一条坏样本，改钉在 `S1-pristine` 的 `mustNotInclude` 上（真实子树原样拷贝时它必须不响），承重则由既有 `M7`（把 `candidates += 1` 改成 `+= 0`）打塌。**恒绿样本也可以是承重断言处** —— 只要那条断言是"某个名字不许出现"，它就与"某个名字必须出现"一样可被变异打断。

### 4 · 读数

`--selftest` 分母 31 → **39 条**（`S8` 仍不计入）；变异 24 → **32 项**（1 加载 + 1 CLI 别名 + M1~M30），未达期望 0、还原 sha 与 `rule-coverage.txt` 第二行同值；`probe-rule-coverage.cjs`：**会响 33 枚／有样本 33 枚／孤儿 0／空洞期望 0／三条负向控制全部可失败**，退出码 0（现在孤儿非 0 即红）。人读输出**逐字节未变**（`gate-3x-stability.txt`：`新增 0｜被删改旧行 0`，并照例自打"⚠ 模式②本轮零新增：这是'没用上'，不是'通过'"）—— 本轮加的 12 条变异体与 8 条样本都只在自证段里。（那份存档按轮滚动，§十八 引的那一轮读数在 git 历史里，不在当前文件里 —— 这是这类"每轮覆盖同一份证据"的固有代价，读数本身都另存在 `execution.md` 正文里。）

### 5 · 一次自己造的坑：两个 harness 同时在跑

我把新一轮 harness 在上一轮还没结束时就启了（后台任务通知迟到，我以为它已经跑完）。两者都往**同一个磁盘文件**写变异再还原，于是前者的 `finally` 可能把后者的在飞行覆盖回去。这一轮没丢东西（事后 `grep` 确认词表/样本/变异都在，且新一轮 harness 自己报了 `还原校验 sha 一致`＋还原后 selftest exit 0），但过程不可信 ⇒ 以后 harness 只允许**串行**跑，判据是"启动前 `grep -c 'if (false) fail' 必须为 0`、结束后再测一次并为 0"。写在这是为了让下一个人不必再撞一次才知道。

## 二十 · 第五次并入主树（`d4df1f07`，10 笔 / 42 文件）—— 冲突还是那一个文件，这次 4 处；对方带进来整段 G 判据

`git merge --no-commit --no-ff codex/v2-foundation` → **1 个文件 4 处冲突**（连续第三次落在我独占的 `scripts/v2/check-contract-sync.mjs`）。逐处解法由脚本落地并自带断言（`tmp-resolve-merge-5.cjs`：先断言"恰好 4 块 + 每块两侧各含哪几行特征"，任一不成立就整个不写文件）。

| 冲突 | 我这侧 | 对方那侧 | 解法 |
|---|---|---|---|
| ① 用法行 | 两种自证 flag 的说明 | `--list-query` / `--probe-nonadmin` | 两侧都留（拼接） |
| ② F 段收尾 | 覆盖度地板并入子集清单 + 返回 `coverageFloor` | 地板并入 `ADMIN_ENUM_PARAM_PAIRS` + 返回 `derivedEnumParams`，其后追加整段 G 函数 | **地板取两侧并集（四条清单求和）**，返回两侧键都留；对方的 G 函数整段原样接在后面 |
| ③ 对账收尾 | verdict 三态 + `skippedSegments` | G 段调用 + `problems.push(…queries.problems)` | 两侧都留，**G 在 verdict 之前**（否则 G 的差异进不了三态判定）—— 与 §十七 同一条规矩 |
| ④ 末行人读的话 | `if (!asJson) { console.log(…) }` + 结论词跟 verdict | `say(…)`（`--json` 下走 stderr）＋ SKIP 分支带 `backend.reason` | **机制取对方、内容取我方**：结论词仍跟 verdict、仍印 `shape=` 与未对账段点名，B2 未对账时把 `reason` 并进去 |

解完还补了一处对方的 lint error（`REQUEST_PARAM_DECL` 字符类里的 `\[` 属 `no-useless-escape`）—— 它落在我这个文件里，留着就等于我宣称的"L7 名下脚本 0 problems"是假话；改的是一个转义字符，不改语义。

### 读数（合并态全套复跑）

门禁 `exit=0`；F 段 `19/19`（对方新增的 3 枚契约参数把上限与地板一起抬到 19 —— 我的并集地板跟着涨，这正是并集该有的行为）；G 段 `18/20 枚`（12 条管理端 GET 路由、2 枚登记为 filter 缺口、解析面 47 个 GET）；`--selftest` 39/39；`--json` 新键 `summary.queryParams = {routes:12, params:20, bound:18, registered:2, registryFilters:2, handlers:47}`（对方这轮直接给了 G 机读面 —— §十七/§十八 为 F 补的那一课被吸收了）；坐标复核 40 处 0/0/0；人读输出与上一轮的差异**逐条由声明放行**（新增 2 行：F 那行改数、G 那行新增；被改旧行 1 行）；eslint 0 problems。

### G 段带着 18 枚零样本判据进来 —— 探针当场判红，不必再靠人记得去数

`probe-rule-coverage.cjs` 合并态首跑：**会响的判据 51 枚｜被样本点过名 33 枚｜孤儿 18 枚 ⇒ exit 1**，18 枚全是 G 侧（`ENUM_PARAM_*` 六枚 + `QUERY_*` 十二枚）。这就是 §十九 把"孤儿"从"只点名"升成"判红"的第一次兑现：**我没去数对方加了几枚判据，探针自己拦下了**（欠账登记在 `handoff-L6-L8.md` §9，补法与 §十八/§十九 同形：夹具变异 + 样本 + 反向对照，不动判据）。

顺手读了 G 的实现，有一处与 F 当年的毛病**不**同形，记下来免得下一轮去"修一个不存在的问题"：G 的分母 `params` 是从契约**派生**的（不是清单长度），所以"删一行登记"不会把地板一起缩小 —— 那格它天生是安全的。但它也**没有** E 段那种闭合式自证（`RESPONSE_DENOMINATOR_BROKEN` 的对偶：`bound + registered` 与 `params` 谁都不闭合谁，漏一格靠的是 `QUERY_PARAM_NO_HANDLER` / `QUERY_PARAM_UNBOUND` 各自在分支里响）。要不要补一条闭合式，判据口径归 L8；我这侧只保证"18 枚判据各有样本喂"这一格不漏。

## 二十一 · G 段那 18 枚补到 0 孤儿 —— 以及我自己把两样东西弄坏的两笔

### 交付：18 枚零样本判据 → 20 条夹具样本（S41–S60）+ 20 枚反向对照（M31–M50）

为什么要 20 条而不是 18 条：`QUERY_PARAM_UNRESOLVABLE` 与 `QUERY_GAP_STALE` 在源码里**各有两次 `fail` 调用**（悬空 $ref / 没有 name；登记的整条路由没了 / 登记的那枚参数没了）。一刀 `if (false) fail(` 只摘得掉一处，只喂一处的话另一处至死没人证明过会响 —— 于是这两枚各留两条样本、各配一把反向对照（M37/M38、M49/M50）。

| 判据 | 种法（只改夹具副本） | 样本 | 反向对照 |
|---|---|---|---|
| `ENUM_PARAM_PAIR_STALE` | 契约里把 `users#verification` 那四行参数整个摘掉 | S41 | M31 |
| `ENUM_PARAM_SIDE_DRIFT` | `AdminUserRecord.verification` 改抄一份**同值内联**枚举（判"同一枚"不判"同一套值"） | S42 | M32 |
| `ENUM_PARAM_ROW_NOT_REQUIRED` | 把 `verification` 从 `AdminUserRecord.required` 里删掉 | S43 | M33 |
| `ENUM_PARAM_DOMAIN_UNPAIRED` | 删 `ADMIN_DOMAIN_PAIRS` 里 `VerificationStatus` 那一行配对 | S44 | M34 |
| `ENUM_PARAM_UNREGISTERED` | 给 `contents` 加一枚 `$ref → VerificationStatus` 的查询参数 | S45 | M35 |
| `ENUM_PARAM_STALE` | `users#verification` 的 `$ref` 退回裸 `type: string` | S46 | M36 |
| `QUERY_PARAM_UNRESOLVABLE` | ① 把 `users` 的 keyword 换成悬空 `$ref`；② 换成**没有 name** 的参数 | S47 / S60 | M37 / M38 |
| `QUERY_PARAM_NOT_DECLARED` | 契约加一枚 `vc160Undeclared`，处理器参数表里没有它 | S48 | M46 |
| `QUERY_PARAM_UNBOUND` | 真处理器 `V2AdminReadController#users` 方法体里 `requireVerification(verification)` → `(null)` | S49 | M47 |
| `QUERY_GAP_DEAD` | 往 `capability.ts` 插一条 `users#verification` 的 filter 登记（服务端其实读了） | S50 | M45 |
| `QUERY_GAP_KEY_SHAPE` | 插一条少了 `GET ` 前缀的键 | S51 | M48 |
| `QUERY_GAP_STALE` | ① 键指向已消失的**参数**；② 键指向已消失的**路由** | S52 / S53 | M49 / M50 |
| `QUERY_REGISTRY_MISSING` | 删掉 `capability.ts` | S54 | M42 |
| `QUERY_REGISTRY_UNPARSEABLE` | 插一条 `kind: "filter"`（双引号：TS 合法、配对正则不认） | S55 | M43 |
| `QUERY_HANDLER_UNPARSEABLE` | 探针 Controller：`broken(@RequestParam(required = false) String cursor {`（少右括号） | S56 | M39 |
| `QUERY_HANDLER_DUPLICATE` | 给 `GET /api/v2/admin/contents` 种第二个处理器 | S57 | M41 |
| `QUERY_PARAM_DECL_UNPARSEABLE` | 探针 Controller：`bare(@RequestParam)`（markers 1、declared 0） | S58 | M40 |
| `QUERY_PARAM_NO_HANDLER` | 契约插一条带查询参数的管理端 GET 路由，后端无人实现 | S59 | M44 |

几处刻意的选择：

- **`QUERY_PARAM_UNBOUND` 动的是真处理器**，不是探针文件。这一格要证的正是"现网 `users` 路由上真读了 `verification` 的那行代码被摘掉之后，门禁会响"；种在探针文件里只能证明那条正则认识一种形状。锚点失效（L6 改了那行）会以"命中 0 处 = 空变异"当场停住，而不是静默通过。
- **共犯关系写在样本名下**：S41 那一刀同时打塌 `ENUM_PARAM_STALE` 与覆盖度地板（登记失效本该在三个方向上各说一句），S46 同时打塌身份侧与派生侧 —— 所以 M32 的 `expectSamples` 里同时列 S42 与 S46。这与 M14/M16 的 `collateral` 是同一套记账：**顺带塌掉的必须写名，不许"实报比预期多"过去**。
- 悬空 `$ref` 那一刀把 keyword 换成 `$ref`：`users` 的其余参数还在，路由不会被整段跳过 ⇒ 断言的"这一枚读不出"是逐条的，不是"这条路由没了"。
- `ENUM_PARAM_UNREGISTERED`（S45）会让 G 段同时报 `QUERY_PARAM_NOT_DECLARED` —— F 管值域、G 管读没读，两段互为补集，这是**该响两次的形状**，写在样本注里。

### 一处判据侧的改动（越过了"只补样本"那句话，理由与实测都在）

§二十 我说"我这侧只保证 18 枚判据各有样本喂，不动判据代码"。开 S55 的期望时发现做不到干净：`QUERY_REGISTRY_UNPARSEABLE` 原来只报两个数字（`能力登记表有 N 条 key，只解析出 M 条配对`），样本除了钉规则 ID，**没有任何一处能指出是哪条键的形状改了的** —— 而登记表有 30 条。这就是 §九 那一族"只报计数"的最后一处，且这次数落到我自己头上（要拿它当判据的人得挨条翻）。改法与 M12/M13 同形：把 `keyNames` 与 `pairs` 按同一枚键求差，多打的第二行点名"对不上的键"。⇒ 期望从 `['QUERY_REGISTRY_UNPARSEABLE', 'vc160QuoteProbe']` 起，这一条样本真的钉在"点名"上；M43 摘掉那一枚 `fail` 时 S55 当场失效。计数口径没动（还是"配对数 ≠ 键数"就红），改的只是报告面。

### 读数（本轮全套，串行跑完）

门禁 `exit=0`；`--selftest` **59 条样本 / 实跑 59 / 未达期望 0**（声明 60 条，S8 按基线自动退出分母）；F 段 `19/19`、G 段 `18/20 枚`；`probe-rule-coverage.cjs`：**会响 51 枚｜点过名 51 枚｜孤儿 0｜空洞期望 0 ⇒ exit 0**，三条负向控制 N1/N2/N3 全过 ⇒ §十九 立起来的"零孤儿"硬判据从此是常态，谁再加一枚不带样本的 `fail` 就红；harness 全量 **52 项（1 加载证明 + 1 CLI 别名 + 50 条变异）未达期望 0**，还原 sha 一致、还原后 selftest `exit=0`；eslint 0 problems（门禁 + harness 两份）。代价：单条样本 ≈ 0.6 s，selftest ≈ 35 s，harness 全量 ≈ 30 min ⇒ 给 harness 加了 `--only=M31,M32,…` 分批（分母行强制写明"本轮 N 条变异｜全量 50 条"，分批不许伪装成全量），并让锚点体检**始终按全量**跑（没跑到的项也要当场确认锚点还对得上行）。

### 我弄坏的两笔（都记下来，因为都是"探针自己会烂"这一族）

**(1) 两趟 harness 同时在跑，磁盘上留下半截变异。** §十九 第 5 条我刚写下"harness 只许串行跑"，本轮就用后台起了第一趟、通知迟到以为它结束了，又起了第二趟。第二趟读到的 `ORIGINAL` 已经是第一趟的变异体（`backendAbsence` 里 `status: 'LOST'` → `'SKIP'` —— M1 那一刀），于是：M1 报"锚点命中 0 处"、C1 报"别名触发 exit=1"、而工作树里那枚**主判据当场变成死代码**（`else if (backend.status === 'LOST')` 永假）。发现路径恰好是本卡自己的三条样本先红：S2/S3/S5 一起报"判据 BACKEND_COVERAGE_LOST 没响"。
修在三处：① harness 开跑前做**锚点体检**（一次列全所有对不上行的锚点，而不是跑到第 14 项才撞死）；② 加 **pid 锁**（`%TEMP%/fg-vc160-mutate.lock`）：持锁进程还活着 ⇒ 直接拒跑；锁在而进程没了 ⇒ 再比 sha，不一致就拒跑并打印"先 `git diff` 核对现场"；③ `process.on('exit')` 里先还原再销锁（异常路径也还原）。`mutate()` 的替换体也改成函数形式（`source.replace(from, () => to)`）—— 门禁文案里有 `$ref`、`${where}` 这类片段，字符串替换会把 `$&`/`` $` ``/`$'` 当成"插入匹配内容"的特殊记号。
诚实的结论：**光把纪律写在文档里不算防住**，同一句话我第二轮就没守住；机器可查的那一格（锁）才是这一族的收口。

**(2) 我自己的一次性诊断脚本删掉了整个 `scripts/v2/`。** 那支脚本原本写临时文件到 `mkdtemp` 目录、收尾 `fs.rmSync(dir, {recursive:true})`；我为了"让门禁按自身位置解析仓库根"把 `dir` 改指到仓库里的 `scripts/v2`，**收尾那行没跟着改** ⇒ 22 个跟踪文件被递归删除。恢复：`git checkout -- scripts/v2`（全部是跟踪文件，`git status` 里 `??` 只剩我 audit-evidence 下自己写的探针，无未跟踪损失），再把手工改的 245 行重新落一遍，并用 `git diff --stat` 逐行核到"+242 / −3"—— 那 3 行正是我有意替换的 registry 计数行，其余没有偷带。脚本本身已改成：目标文件已存在就拒跑、`finally` 里只删**自己写的那一个文件**且先断言文件名前缀；这一课的读数（下面那段作用域诊断）留在 `resolve-schema-shadowing.txt`。

**(3) 顺带量到的一处暗礁（不是 bug，登记为例外）**：门禁里有两个 `function resolveSchema` —— 713 是 F 段用的 `(doc, refOrSchema, problems, where)`，1651 是 E 段用的 `(doc, schema, depth = 0)`，**两处都顶格写**。ESM 对同作用域重名是 SyntaxError（这轮用两份合成件实测：谁在前都报 `Identifier 'f' has already been declared`）⇒ 只可能一处占模块顶层。用 `Function.length` 当身份指纹注到五处，现跑读数：`模块顶层 4｜F 段函数体内 4｜F 段消费点 4｜E 版定义所在作用域 2｜E 段消费点 2` ⇒ F 版占顶层，E 版被包在 E 段那个外层构造里并遮蔽顶层那枚，两侧各自都对，今天没有行为缺陷。但"两个同名不同形的解析器住在同一个文件里"是改名/搬代码时的一枚雷，登记在 `exceptions.md`，归下一次动 E/F 两段的人收。
这一支诊断本身又坏过两次，都记进 `resolve-schema-shadowing.txt`：① 上一版把注入行号写死（1758/1652/724/714），门禁每长一段就得重对一次，而且**对错了不报错，只给一个落在别人作用域里的假读数** ⇒ 改成按内容取锚点 + 命中数断言；② 它的收尾 `inject(1, 'globalThis.__p = {}')` 把 `#!/usr/bin/env node` 挤到第 2 行 —— 那不是 shebang 了，node 直接 `SyntaxError`，所以**上一版根本没跑出读数**，而文件里那句"已跑过，读数见 …"是先写结论后补证据。这一版把注入放在 shebang **之后**，并留 `KEEP=1` 让我能 `node --check` 定位注坏的行。
还有一支失败的量具值得记：我先写了个"跳过字符串与注释数大括号"的脚本来判作用域深度，它给出 `行 713 深度 −1、行 1651 深度 0` ⇒ "两处都像顶层"，与上面那条 SyntaxError 事实直接矛盾。原因是门禁里有大量含 `{}` 的**正则字面量**，朴素配平把它们当括号数了。这条量具已删除，不进证据链；结论是"绑到哪个定义"这类问题只能问运行时，不能靠文本数括号。

### 收尾：分批拼出来的变异证据，本身也要有量具（`assemble-mutation-check.cjs` + 6 条控制）

`mutation-check.txt` 这一轮**不是一趟全量的原件**，而是四批串行打印拼出来的。理由写在产物表头里：单条变异要把整套 selftest 重跑（≈35–40 s），一趟 52 项 ≈ 30 分钟，而后两回被外部在 10 分钟上限处掐掉（子进程还活着，收尾 echo 没执行到）⇒ 拿不到可靠收尾。既然是拼的，"我拼对了"这句话就不能由我手写在结尾：

- `assemble-mutation-check.cjs` 装配时机器核对四件事 —— 任一 `✘` 逐项行、任一批缺 `[mutate] 分母：` 行、任一批分母不是"未达期望 0 项"、并集与期望集（L0 + C1 + M1–M50）不闭合（缺项或冒出集外 id）—— 任一成立就抛错、产物写不出来；写完还断言产物里没有 NUL 字节（上一版 `mutation-check.txt` 就是被我把 `cat >` 打到一半留下 6,028 个 NUL，git 直接按二进制记账）。
- `test-assemble-negctl.cjs` 给这把装配量具配 **6 条控制**：N1–N5 各喂一种"糊弄"（混进未达期望项 / 批次没跑到收尾 / 分母写着未达期望 1 项 / 拿分批冒充全量 / 冒出集外判据 id），N6 是**正向对照**（真四份输入必须装配成功）。做法是把装配脚本原样复制到临时目录再跑 ⇒ 真证据一个字节都不动。
- 我自己的第一版负向控制就是空变异：`B[0].replace(/^✔ M1-/, '✘ M1-')` 少了 `m` 标志 ⇒ 锚点只在整串开头找、什么都没改，于是"没拦住"被记成了"判据不敏感"。现在每条控制写盘前都断言输入**确实变了字节**（`write(name, text, derivedFrom)`）。这同一条坑上一轮在别处也踩过一次，还是同一个形状：负向控制若不证明"我动过手"，它就只是一个恒绿的正则。

出处要说全：那趟真·全量确实一趟跑完 52 项并打印了收尾两行（`分母：52 项（1 加载证明 + 1 CLI 别名判据 + 50 条变异｜全量 50 条）｜未达期望 0 项` + `FULL-HARNESS exit=0`），**但我事后用一条 `cat > 同一颗文件` 给它写表头，把那趟自己的前半段打印截掉了**。M1–M14 与 C1 的逐项行由批次 1–3 补齐（同一棵干净树、每条都以 sha 还原校验收尾）。产物里逐批标了来源，收尾两行保留原件，没有把分批伪装成一趟。

全套产物按当前磁盘重跑一遍（`audit-evidence/VC-160/` 下同名文件已更新）：`--selftest` 59/59/0（32 s）；`probe-rule-coverage` 51 枚会响 / 51 枚点过名 / 孤儿 0 / 空洞期望 0，N1–N3 全过；坐标复核 40 处 不存在 0 / 不唯一 0 / 已挪 0（树 `@71ac99d6`）；`--json` `exit=0`；人读面连跑三段同 sha `ae2e160dad` 且**与并入前那份逐字节相同**（新增 0 / 被删改 0）⇒ G 段这一整轮的改动对现网报告一个字都没动；`f-floor-probe` 复跑读数是 `18/18 → 18/19`（上一轮那份写的是 15/16，差别来自 F 段并入后派生分母涨到 19 —— 地板跟着分母走正是它该有的行为，两份都现跑、不拿旧截图交差）。eslint 这轮把名下四个脚本的头部修对了（`console` 不许出现在 `/* global */` 里、未用的 `__dirname`/`module` 去掉、`finally` 里的 throw 挪到动手之前）⇒ `audit-evidence/VC-160/*.cjs` + `*.mjs` + 门禁本体一起跑是 0 problems。

**还欠一条没闭**：本轮所有会就地改写门禁的探针（harness / f-floor / scope）都跑在**未提交的工作树**上。这本身就是 §二十 那两笔事故的形状 —— 出事时"还原"没有可信基线。已提交之后跑才是正解，所以这条留到下一轮的第一格：先 `git commit`，再全量跑一趟 harness，把产物落在干净基线上。

`ledger-payload.json` 的 `_运行时` 也一并钉成脚本（`refresh-payload-runtime.cjs`）：那格里每个数都从**产物文件**正则取，取不全就抛错不写盘 —— 之前它是手写的，而"手写 + 每轮换数"正是台账死读数的来源。**第一版自己就差点交出去一个错数**：那条匹配变异分母的正则先命中了"只跑 C1"那批的 `1 加载证明 + 1 CLI 别名判据 + 0 条变异｜全量 50 条`，于是把分母印成 **2 项**；形状与全量行只差那个 0，肉眼扫过去完全看不出来。现在筛的是"本轮变异数 == 全量变异数"且**恰 1 条**，0 条或多条都抛。

产物面还更正了一处自相矛盾：`gate-json.json` 旧文件末尾粘着一条人读的 `[check-contract-sync] 通过…` —— 那是我当时用 `2>&1` 把 stderr 一起收进了"stdout 是纯 JSON"的那份产物里（handoff §6 第 4 条正是这么声明的）。本轮分开重定向 ⇒ 现在它是 `JSON.parse` 得过的一份文件，删掉的只有那一行。

## 二十二 · 第六次并入主树（`ba57e2c7`，22 文件）—— 冲突还是那一个文件，这次 3 处；对方带进来整段 H 判据 + G 段反向扫

`git merge --no-commit --no-ff ba57e2c7` → **1 个文件 3 处冲突**（连续第四次落在我独占的 `scripts/v2/check-contract-sync.mjs`）。解法由 `tmp-resolve-merge-6.cjs` 落地：先断言"恰好 3 块 + 每块两侧各含哪几行特征"，任一不成立就整个不写文件。

| 冲突 | 我这侧 | 对方那侧 | 解法 |
|---|---|---|---|
| ① 用法行 | 两种自证 flag 的说明（`--selftest` / `--self-test`） | `[--list-query] [--list-emit] [--probe-nonadmin]` | 两侧都留；对方的 `--list-emit` 是新加的 H 段逐格开关 |
| ② 登记表解析失败那条消息 | 我方把"G 段的第三边"改成**点名对不上的那条键**（§9.1） | 措辞升成"G/H 段的第三边"，但用的是 `${keys}` | **机制取我方、措辞取对方**；变量名必须落回 `keyNames` —— 自动合并已把我方那行留在冲突块外，照抄对方那侧的 `keys` 就是 ReferenceError |
| ③ 对账收尾 | `verdict` 三态 + `skippedSegments` | H 段调用 + `problems.push(…emissions.problems)` | **H 在 verdict 之前**（§十七 同一条规矩：新段的 problems 晚于三态判定，就只能靠退出码说话，结论词照样印 PASS） |

### 解冲突脚本自己也被拦下一次：`replace(undefined, …)` 命中了文件里真存在的单词

第一版写的是 `out.replace(b.whole, RESOLVED[i])`，而 `b` 是原始 match 数组、`b.whole` 是 **undefined** ⇒ `String.replace` 把它当成字面量 `"undefined"` 去找 —— 门禁源码里确实有这个词（`?? undefined`、`typeof x === 'undefined'` 之类），于是"替换生效了、改到的却是别处"。我那条 `if (next === out) throw` 的**空操作守卫被一次巧合绕过了**；最后拦下它的是收尾那条"残留冲突标记必须为 0"。
**How to apply**：改文本的守卫不能只问"字节变了吗"，要问"改完的形状对吗"——这一轮之后每条替换都带**命中数恰 1** 的断言（`split(anchor).length - 1`），且锚点一律取自 match 数组的 `b[0]` 而不是自造字段。

### 覆盖度这把尺第二次兑现，并且第一次把我自己算进去

现跑 `probe-rule-coverage.cjs`：**会响的判据 70 枚｜点过名 51 枚｜孤儿 19 枚 ⇒ exit 1**（明细与归属在 `handoff-L6-L8.md` §9.3：H 段 13 枚 + G 段反向扫 5 枚归 L8，另 1 枚是我自己造的）。我这轮还给它加了一格：每枚 ID 打印 `fail` **调用点数**，>1 的明说"按每处一刀配样本"—— 这正是 §二十一 那两枚（`QUERY_PARAM_UNRESOLVABLE` / `QUERY_GAP_STALE`）教会我的形状，现在它变成读数的一部分而不是我脑子里的一条经验。

那 1 枚我自己造的孤儿来自一次真拦截：并入后磁盘上有两枚同名不同义的 `QUERY_PARAM_DECL_UNPARSEABLE`（`@RequestParam` 与 `@PathVariable` 各一处），**harness 的开跑前锚点体检当场报"M40 锚点命中 2 处（要求恰好 1）"并整趟拒跑**（磁盘一点没动，sha 与锁里记的一致）—— 这是 §二十一 那三处加固第一次在真场景里挡住事，而不是在负向控制里。处理：把 `@PathVariable` 那一支改名 `QUERY_PATHVAR_DECL_UNPARSEABLE`（消息一字未动、判据形状未动），于是它会暂时没有样本 ⇒ 探针把它点名成第 19 枚孤儿，这笔账记在我名下。

另并两格：`PATH_VARIABLE_DECL` 字符类里那颗多余的 `\[` 去掉转义（`no-useless-escape`，与 §二十 我修的那颗同一形、同一"落在我文件里就得由我消"的理由）；`--selftest` 59 条在改名与去转义之后仍 **59/59/未达期望 0**。

### 读数（合并态全套现跑）

门禁 `exit=0`；`--json` 新键 `summary.emissionCells`（H 段机读面，旧键一格没动）；F 段 `20/20`（L8 新增一枚契约参数把派生分母与地板一起抬上去，行为与 §十八 那条并集地板一致）；G 段 `18/20 枚`＋反向扫（14 个处理器 44 枚 `@RequestParam` 声明、契约外参数 0 条、5 个带路径变量的处理器模板与绑定全合）；H 段 `27 枚派生 / 25 登记 / 25 有调用点 / 25 过闸 / 2 登记不发`；人读面三段同 sha `a72b3321be`，与并入前比 **5 增 / 4 改**全部逐条 `--allow-new`/`--allow-gone` 声明（其中两条 `· 显式豁免` 行只差一个行号 —— L8 在 `V2AdminOperationController.java` 里加了 3 行，属正常漂移，交接文里那 4 处钉号已刷新）；坐标复核 40 处：不存在 0／不唯一 0／已挪 4（即上面那 4 处，刷完归零）；`eslint` 合并态 0 problems。

**本轮没做的两件事，写清楚免得被当成做了**：① harness **全量 52 项没有在这份文本上复跑** —— 只跑了开跑前锚点体检（50 枚锚点各命中 1 处 ✔）+ 8 枚抽查（M7/M13/M19/M25/M31/M37/M43/M49，全绿、还原 sha 一致）；全量那一趟留在下一笔，且按 §二十一 末段那句话跑在**已提交**的基线上。② H 段 18 枚判据的样本与反向对照不在本轮范围（欠账与补法在 `handoff-L6-L8.md` §9.3，加上我自己那枚共 19 枚待补）。

一处**没解释干净的现象**记在这：并入后、去掉那颗多余转义之前，那次探针跑的是"18 枚孤儿、列出来 19 行"（`EMIT_CALLSITE_UNREGISTERED` 出现两次）。现在同一份文本上，新旧两版探针都列 18 行、新计数判据也过。两者唯一的差别是那一颗 `\[[\]`，而它与打印面之间我说不出因果 —— 当时的输出没留副本，无法复查。我按"现象记下、不当已解释"处理：`measure()` 的孤儿名单来源是 Set 派生、结构上不可能重复，并且现在有一条显式断言（列出行数 ≠ 枚数 或名单里有重复 ID ⇒ 抛错），这一格不再依赖我记得去看。

## 二十三 · 把"先提交再跑"从纸面变成实跑：52 项在已提交基线上分 6 批全绿

§二十一 末尾我留了一句"**还欠一条没闭**：本轮所有会就地改写门禁的探针都跑在未提交的工作树上"。这一格本轮闭掉了：先落 `91aa0b0d`（VC-160 交付）与 `7570cd39`（第六次并入），再在**干净树**上把 harness 全量 52 项跑完 —— 6 批串行（9/9/9/9/9/5 项 + `C1`），每批之间人工确认 `git status --porcelain` 为空，跑完再确认一次：树仍干净、`grep -c 'if (false) fail'` = 0、pid 锁已销、门禁 sha 回到 `b3ae8fa632`。总代价 **六批实测合计 1,865 秒 ≈ 31 分**（326 / 324 / 326 / 328 / 328 / 233 秒，逐批由 `$SECONDS` 现取；与 §二十一 那句"≈30 分钟"对得上）。

结果：**52 枚逐项打印全 ✔，未达期望 0**（`mutation-check.txt` 的汇总那行是 `assemble-mutation-check.cjs` 算出来的，不是我手写的）。这一趟在 H 段并入之后跑 ⇒ 它同时回答了一个 §二十二 没答的问题：L8 新并 459 行之后，M1–M50 的锚点是否还各自唯一（开跑前体检 50/50 ✔，且每批都重跑一次体检）。

装配量具这轮被自己的控制用例教了两次，都记下来：

1. **签名换了，控制也得跟着换**：`--full` 变成可选项之后，"没有一趟全量的原件"这条新形状必须能装配成功（N8 正向对照），同时得拦住"把别的文件冒充成全量原件"（N7：`--full` 指的文件里没有 `分母：52 项` 那一行 ⇒ 抛错）。
2. **两条负向控制自己写坏了，而且都是"看着像拦住其实没改到东西"**：
   - N6 第一版拿 `M7` 那一行去 hb4（M28–M36 那批）里"造重复" ⇒ 那是**跨批**重复，批内判据当然不响。修法是从被改的那一批里取它**自己已有**的行，并且不再写死 id（`pickMutant()`：取该批第一条 `✔ M<数字>-`，取不到就抛"用例前提变了"）。
   - 顺着这条洞补了一格真判据：**同一枚判据不许在一份证据里有两份正文**（`L0` 每批都跑，是唯一豁免）。跨批重复以前是"看不见"的 —— 并集照样 52、缺项 0，只有把每条打印计数摊开才会发现代价被算了两次。现在 N9 专喂这一形。
   最终 **9 条控制全过**（N1–N7、N9 + N8 正向对照）。
3. 装配产物里那三行 `--note=` 也是判据的一部分：它把"跑在哪个提交上、每批几项、跑完树是否干净"打在文件头上，而不是只写在我的会话记忆里。

`exceptions.md` 第 9 行那句"还缺的是'开跑前断言工作树干净'"这轮**部分兑现**：顺序上我做到了"先提交再跑"，但那条断言本身仍是纸面的（harness 现在只比 sha、不看 `git status`）。剩下那一格要动的是提交节奏而不是判据，仍记在第 9 行。第 10 行的两格欠账现在只剩 ①（H 段 18 枚 + 我这枚共 19 枚待喂样本）；② 已闭。

## 二十四 · 19 枚零样本判据补到孤儿 0：样本 60→80、反向对照 50→70，判据一条没动

§二十二 并进来那 18 枚（H 段 13 + G 段反向扫 5）加上我自己改名分出的 `QUERY_PATHVAR_DECL_UNPARSEABLE`，共 19 枚"会响却没有一条样本钉住"。本轮按 §十九 立的硬判据把它清到 0：现跑 `probe-rule-coverage.cjs` ⇒ **`70 枚会响｜70 枚点过名｜孤儿 0`、样本 80 条、空洞期望 0、exit 0**（上一轮这份读数是 70/51/19 ⇒ exit 1）。

**判据语义一条没动** —— H 段与 G 反向扫是 L8 写的，本卡只补"它真的会响"的证据。补法与前几轮同形：夹具变异 + 样本点名规则 ID + 一枚反向对照。新增样本 S61–S80（20 条）、新增变异 M51–M70（20 枚）。

几处不是"照着写就行"的判断，记下来给下一个补样本的人：

1. **同一枚规则 ID 的两次 `fail` 要按文案分开钉，不能只钉 ID**。`EMIT_REGISTRY_UNPARSEABLE` 在源码里是两处：`close < 0`（配对括号读不出）与 `entries.length !== declared`（键+常量配不上对）。第一版两条样本都只断言 ID ⇒ M60 摘掉"括号"那一处之后，夹具会顺着往下走到"配对"那一处、ID 照样响，**这条变异就永远检测不出来**。现在 S70 钉 `配对括号`、S71 钉 `对"键+常量"`，两侧各有一枚只摘自己那一刀的变异（`git grep -n "EMIT_REGISTRY_UNPARSEABLE"` 现跑：1534 / 1543 两处）。
2. **"分母塌了"这一类判据，样本必须让那一段真的跑到底**。`QUERY_REVERSE_EMPTY` 的触发面是"正向判到管理端路由、反向一个处理器都没扫到"。最省事的写法是拿现成的 `stripMappings`（摘掉全后端 `@*Mapping`）—— 但那样 `handlers.size === 0`，G 段在更早的地方就整段跳过了，这条判据一次都跑不到，样本会以"另一条判据也红了"的名义蒙混过去。所以新写一刀：只摘 `rest/admin` 下的映射注解（`touched === 0` 当场拒跑），保住"后端仍在、管理端处理器没了"这个形状。
3. **有些格只能动真文件，探针文件反而证不到**。`QUERY_PARAM_UNDOCUMENTED` 的反向那一半先查 `contractParams.get(route)` —— 种一枚契约外的探针 Controller 会在这里被直接 `continue`，永远不会进反向清单 ⇒ 只能给真 `users()` 加一枚契约里没有的 `@RequestParam`。反过来 `EMIT_CALLSITE_UNREGISTERED` 必须**只**动调用点：塞进真控制器会顺带动到 B/C/D/E/G 五张分母，所以新写 `writeAdminProbeCallsite()` 往 `rest/admin` 种一枚不带任何 `@*Mapping` 的普通类。
4. **"键前缀写错"这种失效，改的是门禁自己的常量**。`EMIT_CELLS_EMPTY` 要的是"契约侧一枚枚举格都派生不出来"，而这是 `ADMIN_QUERY_SCOPE` 写错的直接后果（H 段注释里自己点名的失效方式）⇒ 新增 `retuneString()` 改夹具里那份脚本的常量声明，判据本体一个字不碰。
5. **两条判据结构上同生，就一条样本钉两条**：`EMIT_GAP_CALLSITE_CONFLICT` 只在"登记说不发 + 登记表里没这一格 + 仍有调用点"时响，而这第三个条件本身就是 `EMIT_CALLSITE_UNREGISTERED` 的触发条件 ⇒ S79 同时点名两枚，M65 摘后者会让 S79+S80 一起塌（`expectSamples` 里两条都登记着，不是 collateral）。

三处自伤，都被自己的量具当场逮住：

- `retuneString()` 用 `src.split(正则)` 数命中 —— **带捕获组的正则被 split 用时，捕获内容也进数组**，"命中 1 次"读成 2 次，于是这条守卫把自己的 S68 判成"锚点不唯一"而停住（第一跑 `✘ S68｜探针失效`）。改成 `matchAll().length`，并把"为什么不能用 split"写进注释。
- 单引号串里写 `\'X\'` 再接一个 `'` 会**提前闭合字符串**（两份量具的报错文案里各踩一次）⇒ `node --check` 直接报 `missing ) after argument list`。教训：报错文案里不要塞引号杂技。
- 新夹具锚点先写了一份只读探针 `tmp-emit-anchors.cjs` 现跑核对（10 条锚点在检出树上**各命中 1 处**、行尾 CRLF），再动手写变异 —— 这是 §二十一 之后固定下来的顺序，本轮第一次跑就零空变异、S61–S80 里 19 条一次过（只有上面那条 S68 需要修）。

全量复跑：72 项 = L0 + C1 + M1–M70，**10 批串行**（b1 = `C1` + M1–M6，b2…b9 各 7 条，b10 = M63–M70），跑在已提交的 `2b5fee99` 上、每批开跑前 `git status --porcelain` 现跑为空。实测每条变异 ≈62 s（样本从 60 涨到 80 之后比上一轮的 ≈37 s 慢了近一倍）、每批 ≈6.5 分钟，**十批合计 ≈63 分钟**。结果 **81 行逐项打印全 ✔、0 行 ✘**，每批收尾"sha256 还原一致 + 还原后 selftest exit=0"，`grep -c 'if (false) fail'` = 0、pid 锁已销。

装配量具这一轮跟着升了一格：**期望集不再钉 `M1–M50`，改从探针自己的 `id: 'M..'` 列表现派生**，并加"编号必须连续"守卫 —— 钉死的那版本轮补到 M51+ 的那一刻起，就会把"少跑一批"读成"分母本来就少一项"。负向控制 9→10 条，新增 **N10** 专打这条派生（把 `M70` 改成 `M700` ⇒ 必须抛"变异编号不连续"），另把 N4/N5/N7/N8 里写死的 `M50`/`52 项`/"六批"全部改成现派生。现跑 **10 条控制全过、未拦住 0 条**。

配套读数一并刷新：`gate-3x.txt` 与上一轮**逐字节相同**（三段同 sha 前 10 位 `a72b3321be`，本轮只加自证夹具、不动打印面），稳定性探针照实标出"模式②本轮零新增：它无从证明任何事"；`gate-json.json` verdict=PASS；`eslint` 对本轮全部动过的脚本 **0 problems**。

卡内还欠的只有两格，都不在本轮能闭的位置：第 9 行那句"开跑前断言工作树干净"仍是纸面的（本轮顺序上做到了，探针自己不断言）；第 7 行 CI 的 install 步归 L1。

## 二十五 · 第七次并入的 15 枚补完之后，按 89 项重跑变异证据 —— 以及一次"用例行没坏、喂进去的批次坏了"

`facae941`（并主树 `9389610e`）把 H 段从一刀长成四刀，`probe-rule-coverage.cjs` 当场点名 15 枚零样本；那 15 枚在 `4487d61d` 补到 0（判据本体一个字没动）。那一笔只落了提交说明，没在本文立节 —— 本轮先把它的现跑读数钉在这里，再补它欠的那件事：**变异证据的分母还停在 72 项，探针已经长到 87 条**。

现跑口径（全部为磁盘现取，不抄上一轮）：

- 覆盖度：`85 枚会响｜85 枚点过名｜孤儿 0`、样本 96 条、期望数组 100 个、空洞期望 0，N1/N2/N3 三条负向控制全过。
- 门禁自测：`分母：95 条样本｜实跑 95 条｜未达期望 0 条`（声明 96 条，`S8` 因现网漂移归零不计入）。
- 变异 harness：**89 项 = L0 + C1 + M1–M87**，跑在已提交的 `4487d61d`（门禁 sha 前 10 `1bddf3ec24`）上。开跑前与每批之间 `git status --porcelain` 现跑为空；跑完复核：树仍干净、`grep -c 'if (false) fail'` = 0、还原 sha 一致、每批收尾 selftest `exit=0`。批次是 C1 单独一趟 + M1–M87 分 9 批（10/10/10/10/10/8/10/10/9 条），逐批实测 **72 / 394 / 401 / 420 / 429 / 427 / 353 / 402 / 380 / 357 秒，合计 4,035 秒 ≈ 67 分钟**；结果 98 行逐项打印全 ✔、0 行 ✘（98 = 89 枚 + L0 每批各跑一次的 9 份重复，`L0` 是装配量具里唯一登记在案的豁免）。
- 单位代价：本轮 **4,035 秒 ÷ 98 行逐项打印 ≈ 41 s/行**（分母里含 L0 每批一次）。上一轮记的是"每条变异 ≈62 s"，那是**只按变异条数摊**的口径 ⇒ 两个数不可直接比。可比的是总账：72 项 10 批 ≈63 分钟 → 89 项 10 批 ≈67 分钟，项数涨 24% 而总时间涨 6%。上一轮那句"慢是因为样本从 60 涨到 80"因此**不能当规律用**：本轮样本涨到 96、项数涨到 89，摊下来反而快了。这一格我没有解释，只把读数记在这里。

为什么不沿用上一轮那 10 批的打印：它们跑在 `2b5fee99`，此后门禁自己又改了 234 行（样本 80→96 + 常量块搬家）。每条变异的期望失效样本集合是**逐条精确断言**，新增夹具完全可能让某枚旧变异多打掉一条样本 —— 那时长批的 ✔ 就是错的读数。跨基线拼接能省 60 分钟，代价是让这份证据失去"我跑的就是磁盘上这一版"这句话，所以 M1–M70 全部重跑。

装配量具这轮被抓到两处，都在自己的控制用例里：

1. **`test-assemble-negctl.cjs` 不给文件名时回扫 `%TEMP%/hb*.txt`**，本轮一跑就在 N4 抛"`M87` 不在最后一批里"。这句话读起来像**用例坏了**，实际是用例喂了上一轮残留的批次文件。修在两处：装配量具现在核对**每批自报的"全量 N 条"必须等于探针当前的变异条数**（旧批次当场拒），控制脚本则在读入阶段就报"这几份不是本轮探针的读数 ⇒ 把本轮批次按名字传进 argv"。新增 **N11** 专打这条新守卫（把某批的 `全量 87 条` 改成 86 ⇒ 必须拒），控制 10→**11 条、未拦住 0**。通用形状：**只要一个量具的默认输入是"上一个目录里长得像的文件"，它就一定会在某个分母变大的早上咬人。**
2. **我自己的 `--note` 差点写错分母**：第一版照抄了 `4487d61d` 提交说明里的"配 16 条"，现数 `^    id: 'M(7[1-9]|8[0-7])-'` 是 **17 条**（15 枚孤儿里 `EMIT_SHAPE_UNPARSEABLE`、`SCALE_CUT_INERT` 各两处 fail ⇒ 13 + 2×2 = 17）。产物表头改以现数为准。**从自己的提交说明里抄分母，和从文档里抄行号是同一件事** —— 那个数在写下那一刻就开始过期。

配套产物一并刷新到与磁盘一致（`mutation-check.txt` 之外）：`selftest.txt`（95 条）、`rule-coverage.txt`（85/85/0）、`gate-json.json`（尾部结论行 = 通过）、`gate-3x.txt` 每段 48 行、三段同 sha 前 10 位 `e27e939239`；`gate-3x-stability.txt` 这次模式②**不是零新增**：人读面被 L8 的 H 段第二/三/四刀改了 `6 增 1 改`，逐条用 `--allow-new/--allow-gone` 声明放行（新增里最多的是"逐发射点／必发格到场／折算口径"那几行），坏样本自证仍红、声明没把它吞掉；`coordinate-check.txt` 复核 40 处 `不存在 0｜不唯一 0｜已挪 0`（`@4487d61d`）；`f-floor-before-after.txt` 追加本轮复跑 `19/19 → 19/20`（真基线 `20/20`）；`resolve-schema-shadowing.txt` 追加 §4 的运行时绑定指纹（顶层 4／E 段 2／F 段 4）；`md-tables` 4 份文档 22 张表 0 条形状问题；`eslint` 对两份动过的量具 **0 problems**。

还有一笔自伤要记：刷 `ledger-ingest-check.txt` 时漏了它必需的审批仓路径参数，探针把**用法说明**当成输出写进了产物（`exit≠0` 我当场用 `;` 串掉了没看见）。发现后 `git checkout --` 还原、带参数重跑，产物与上一轮逐字相同（`台账 …1346 行`、D-1 84／D-2 102、已关闭 46／开放 56）。教训不是"记得看退出码"这么轻：**一批产物逐个重跑时，判据是"每份的首行是不是我预期的那种句子"，不是"文件有没有被写出来"** —— 失败用法也会写出一个文件。

卡内还欠的仍是那两格：第 9 行"开跑前断言工作树干净"依旧是人做的事（本轮顺序上又做到了，探针自己还是不断言）；第 7 行 CI 的 install 步归 L1。**（第 9 行已在 §二十六 闭掉、第 7 行推进成"判据已备好、动作仍在 L1"；保留这句原文是为了让下一个人看见这两格各自是什么时候、以什么形状闭的。）**

补一笔**运行时**的交代，因为这一轮和上一轮不是同一个 node：89 项变异读数出在 **v26.4.0**（我忘了 §6 那句 `export PATH=…/node22/…`，仓约的是 v22.18.0；`ledger-payload.json` 的 `_运行时.node` 记的是**最近一次刷新那趟**的运行时，会随每次刷新变，别把它当"这批读数的运行时"——那要读本节）。换运行时不是可以"想相信没事"的地方，所以拿四条量具做了跨运行时对照，全部在 `4487d61d` 这棵树上现跑：`--selftest`、人读面（与 `gate-3x.txt` 首段比）、`--json`、`probe-rule-coverage.cjs` 四份产物在 v22.18.0 下与 v26.4.0 的产物**逐字节相同（差异 0 行）**；另在 v22 下重跑 `--only=M71,M72,M73,M87`，四条 `✔ M…` 逐项行与证据里那四条**差异 0 行**（失败样本 `✘` 明细本来就打在逐行之后，一起比掉了）。⇒ "89 项"这句话对两个运行时都成立。但**这是本轮实测出来的结论，不是规律**：下一轮若换了正则或 `structuredClone` 之类的运行时敏感写法，得重新量，别引这一节当"node 版本无关"的依据。

## 二十六 · 把卡内最后两格欠账各自往前推了一格：第 9 行升成机器判据，第 7 行从"一次实测"升成可复跑判据

两格都在 §二十五 结尾写着"仍欠"。本轮没有并入主树（门禁本体一个字节没动，`1bddf3ec24` 不变 ⇒ 89 项证据仍然有效，见下），做的是这两件。

**第 9 行：`mutate-VC-160.mjs` 起手自己断言工作面干净**（`1a0bf941`）。改写门禁之前跑
`git status --porcelain -- scripts/v2/check-contract-sync.mjs`，非空即 `exit 2` 并点名那几行。
理由从"我每次都记得先提交"升级成判据：还原写回的是**我进来时读到的那份字节**，若那份字节里躺着
别人的未提交改动，跑完 sha 一致但那些改动从没进过任何一次判定 ⇒ 绿描述的是"HEAD + 半截改动"
的一次性混合态。面**只取 TARGET 一个路径**：别的文件脏不影响这趟读数可信，把整棵树判脏只会逼人
去 stash 别人的活（这一条是我自己的树此刻就躺着 5 个未跟踪证据文件时想到的）。豁免必须带理由
（`--allow-dirty-workface=<为什么>`），裸 flag 不算豁免，理由打进输出。另加 `--guard-only`
（只走"工作面 + 锁"，一个变异不跑）给正对照一条便宜出口；它**排在锚点体检之前**是有意的——
检出树行尾未必等于开发树，别让 CRLF 噪音混进"守卫放行与否"的判据。

配套 `probe-workface-guard.cjs` 五条控制，全跑在 `git worktree add --detach` 的临时树里（G1 要把
真文件改脏，这种动作绝不许出现在任何人的工作树），读数 `workface-guard.txt`：G2 干净放行、
G1 脏面拒且**被检文件字节不变**、**G3 把守卫那一行摘掉后同一棵脏树必须不再报那句拒跑**、
G4 豁免要理由、G5 真树全程未动。G3 是这一格的要点：没有它，G1 完全可以靠"临时树反正跑不起来"
永远绿着退休，红得毫无归因。探针自己也守它教的那条规矩（判据取自 HEAD ⇒ harness 未提交就拒跑）
——写完它立刻被自己挡了一次，报的正是"先提交再来"，这算是这条判据的第一次现网生效。

顺带确认 89 项证据没有被这次改动动摇：`git diff 4487d61d HEAD -- mutate-VC-160.mjs` 的删除侧只有
两行 import（`spawnSync` / `dirname, join` 加宽成含 `execFileSync`、`relative` 的那两行），
M1–M87 的定义与期望集合一行未动。

**第 7 行（VC-162）：`.github/**` 不在我写域，那一行 install 我补不了，能补的是判据。**
`probe-ci-node-deps.cjs` 逐作业对账"跑 node 脚本的步骤之前有没有装过依赖"，裸依赖**沿相对 import
闭包展开**（只 `import './lib.mjs'` 而 lib 要 `yaml` 那一型必须看得见），`node:` 前缀与内置模块不算。
现跑 `6 个跑 node 的作业｜违例 2 个`（读数 `ci-node-deps.txt`）——除登记那处 `v2-purity`，
**又多抓一处，而且更糟**：`evidence`（证据归档）作业同样没有 install，却把六个门禁的输出用
`|| true` 吞掉再上传成"门禁证据" ⇒ 归档件里的 `contract-sync.log` 常年是"请先在仓库根执行
pnpm install"的报错原文，**而且永远不会红**。这一处不是 L8 的判据问题，是"证据"这两个字自己的
假绿。⇒ 给 L1 的修法从"补一行 install"升成"两个作业各补一条 + 把 `|| true` 摘掉"，
VC-162 的出口判据从一句描述变成"这一支 `exit 0`"。
`--self-test` 五形：缺 install 必违例 / 补上即消 / **install 排在门禁之后仍须红**（顺序是判据的一部分，
这一形是第一版没有的，加了之后才敢说"我不认 install 出现在文件里、只认它在涉事步骤之前"）/
只用内置不算违例 / 作业面解析为空走"无从判起"而不是报通过。

**第 9 行闭、第 7 行不闭**（第 7 行的动作在 L1 那侧，我这轮只把判据和出口条件备好）。
卡内现在欠的是：第 7 行的 install 步（L1）、以及 §8 那条老规矩——这一支判据和 §十九 那把尺一样，
**仓里没有任何地方会自动跑它**，它红着也没人看见；要真闭得等 L1 把它接进某个装了依赖的作业。

## 二十七 · 再往下一层：89 项证据与"磁盘上这一版判据"之间也没有机器判据（第 9 行闭完之后才看见的一格）

写 §二十六 的时候复核了一遍 `mutation-check.txt` 的头部，撞见一件事：那批读数跑在 `4487d61d`，
而**之后改动的正是"跑变异的那个东西"本身**——`1a0bf941` 给 `mutate-VC-160.mjs` 加了工作面守卫。
第 9 行管的是"开跑前工作树干不干净"，它完全不管另一头：**旧证据今天还描述不描述得动磁盘上这一版**。
两件事形状不同，危害是同一种——人会拿一份已经过期的读数去签"判据承重"那一格。

当时的实际状态是：变异定义确实没改，但担保只有"我读了 diff、删除侧只有两行 import"这一条目测。
本卡整张主题就是"读数不许靠人记得"，所以这一格也得有判据。新探针 `probe-evidence-continuity.cjs`，
**四面**（现跑 5 条 ✔、exit 0，读数 `evidence-continuity.txt`）：

- **F1 被测面**：`git diff 4487d61d..HEAD -- scripts/v2/check-contract-sync.mjs` 命中 0 个文件，
  且磁盘上门禁的 sha 前 10 == 证据头部记录的那个值。**基线号和 sha 都从证据文件现读**，
  不写进探针——写死就等于再埋一颗"别人把它改好了我就假红"的雷（本卡 §十五 第 3 条同族）。
- **F2 判据定义面**：从两个提交里各切出 `const MUTANTS = [ … ]` 那段文本比 sha
  （25968 / 25968 字符、表内 87 条 id、sha 前 12 `405784b41064` 两边相同）。
- **F3 F2 的负对照**（这一条才是让 F2 不算"恒真"的东西）：分别改表内**第一条**与**最后一条**
  id 的一个字符 ⇒ 切片 sha 两次都必须变。任一侧不变，就说明切片其实没覆盖到那一头，F2 是个假判据。
- **F4 端到端实跑**：真跑证据里的第一条（`M1-coverage-lost-becomes-skip`）与最后一条
  （`M87-scale-inert-page-gone`）变异，把 harness 现在打印的逐项行与证据里那两行**逐字**比 ⇒ 两行相同，
  收尾"还原 sha 一致 + 还原后 selftest exit=0"。为什么要这一面：F1–F3 全是"读文本"，
  读不出"改的虽然只是守卫，但它确实动了判据行为"这种形状。耗时 ≈2 分 4 秒。
  它起手要求 TARGET/HARNESS 工作面干净（非空 `exit 2`）—— 第 9 行那条规矩在这里是**继承**来的，不是我另写一份。

**两条要如实带走的限定**：① 中间 85 条变异没有被实跑，靠的是 F2 的**整张表逐字节相同**——
表内任一条被改 F2 就红，所以这不是"抽两条赌其余"；② 这一支同样**没有任何地方会自动跑**
（和第 7 行那支、§十九 那把尺同一个处境），它只是一条"谁跑谁负责"的复核入口。

自伤一处，按老规矩记下来：第一版把 `ids === 87` 写死在 F2 里，**正是本卡 §十五 第 3 条与 §二十五
"期望集改由探针自己派生"判过的那一种形状**（期望里钉现网读数）。改成从证据头部现读"N 条变异（M1–Mn）"，读不到就 `exit 2` 并说"条数没有真源，
不许拿自己心里的数当期望"。运行时：先在 v26.4.0 上跑，再按 §二十五 的漏法补跑 v22.18.0，
**两份输出逐字节相同**（`diff` 无差异）；转录以 v22 那份为准。

`--skip-rerun` 的出口码改过一次：第一版跳过 F4 仍 `exit 0`，只在分母行后面挂一句警告。这正是本卡
一路在杀的形状——**主动降级看起来像通过**。现在它计进未达期望，`分母：4 面（实跑 3 面，F4 未跑）｜未达期望 1 面`、
**exit 1**。同一轮里另一处自我更正更难看：复核坐标读数时我打开的是 `%TEMP%` 里两份**上一轮**的探针输出
（写着"样本声明 60 条"、capability 24/26 条），差点据此去"修"一次不存在的坐标漂移；现跑真值是 40 处、
三类漂移全 0、声明 96 条。与 §二十五 那次"装配量具收了旧批次文件"同族，差别是这次咬的是**我用眼睛读文件**。
⇒ 一个数要么来自这一趟的 stdout，要么它不是数；`/tmp` 在八条泳道之间是同一个目录，里面永远有旧东西。

