# VC-160 · 契约门禁把"空输入"当成"零结果"判绿 —— 交付记录

- 泳道/会话：**L7/qoder-l7**（归属按本文档 §3.4：`<泳道ID>/<会话代号>`）
- 卡：**VC-160**（L7 号段 VC-160~169 的第一张），对应本文档 §5 · L7 · **Task 12** 括号内的硬判据
- 唯一可写文件：`scripts/v2/check-contract-sync.mjs`（§3.7 矩阵把 `scripts/v2/` 整体划给 L8，只把这一个文件点名给 L7 ⇒ 本卡未碰其它 v2 脚本）
- 如何复跑（§6.5 口径：运行时 + 树身份 + HEAD 记在证据里，不进表格）：
  ```bash
  export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"   # Node v22.18.0
  # 树 = C:/Users/Admin/AppData/Local/fg-L7-campus（隔离工作树，分支 qoder/L7-0921，基线 HEAD 234e3f5b）
  node scripts/v2/check-contract-sync.mjs --selftest          # 10 条坏样本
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
  - `L0` 先把磁盘上的 `RESPONSE_DRIFT_MAXIMUM` 改成 77，要求真树输出出现 `漂移 3/77` ⇒ 自证"改的就是运行时读的那份"（否则改 A 测 B 就是假判定）。
  - `M1` `'LOST'`→`'SKIP'` ⇒ S2/S3/S5 三条同时失效；`M2` 关掉 `SHAPE_SCAN_LOST` ⇒ S4 失效；`M3` 去掉 `&& responses.compared > 0` ⇒ S10 复现"零对账也建议改小棘轮"；`M4` 让 E 在零对账时自称 `OK` ⇒ S10 失效；`M5` 去掉"扫描根之外还有多少个 @*Mapping"诊断 ⇒ S4 的"包路径漂移"归因消失。
  - 每条变异锚点强制"恰好命中 1 处"，命中 0 处直接抛错（空变异会被当成"判据有效"）；全部还原后 sha256 校验一致，并复跑 `--selftest` 确认回绿。
- **未被样本覆盖的一项（诚实口径）**：`scanResponseFields` 里 `handlers.get(key) ?? ''` 是防崩兜底（旧版正是这里抛 TypeError），本卡没有构造出"路由已声明但返回类型签名解析失败"的现网形状样本，所以它只是防御性修复，不计入判定力分母。
- **复核轮又抓到自证自己的两个缺陷**（已在第三笔提交里修，均带实测）：
  1. **样本把现网数字钉死**。第一版把"漂移 3 / 已实现 110"写进 S7~S9 的常量里，而复核时发现另一会话正把 `RESPONSE_DRIFT_MAXIMUM` **合法降到 0**（最后三条漂移被真修掉）—— 那一刻 S8 会从"证明判据有效"变成"证明判据坏了"。现在 S7/S8/S9 的常量由 `baselineReadout()`（跑一次 `--json` 量出来的 `implemented` / `drift` / `compared`）推导，漂移归零时 S8 显式打印"不适用，不计入分母"，而不是静默少一条或假红。
  2. **同值 retune 会自崩**。`retuneConstant` 原来拿 `next === src` 当"探针失效"，可在 `MAX` 已经是 0 的世界里 S3 就是要把 0 改成 0 ⇒ 自证当场抛栈。在一次性校验树里把常量改成 0 复现了它（旧版：`Error: 自证探针失效…`；新版：S3 正常判住，唯一红的是 S1，而 S1 红得对——漂移 3 确实超过已声明的 0）。
  3. 顺带把样本循环改成逐条 try/catch + `finally` 清目录：单条样本自己崩了记成"探针失效"并继续跑完，否则一条异常会吞掉整个分母并留下临时目录。

## 三 · 实现

改动集中在四件事，都在 `scripts/v2/check-contract-sync.mjs` 一个文件内（+354 −70）：

1. **交付层扫描根只推导一次**：新增 `SHAPE_ROOT` 常量 + `inspectShapeRoot()`，C/D/E 三段改为共用它（旧版三处各自 `join(BACKEND_ROOT,'com','feige','v2','web')`，一处漂移即三段静默失明）。
2. **B 侧三态**：`SKIP`（覆盖下限登记为 0 ⇒ 交付面尚未起步，本轮不判分）/ `LOST`（下限 >0 却扫不到任何 `@*Mapping` ⇒ 判 `BACKEND_COVERAGE_LOST`）/ `OK`。新增规则 `SHAPE_SCAN_LOST`：B=OK 而交付层零对账时判失败，并把可归因信息带上（扫描根之外还有 29 个带 `@*Mapping` 的文件 ⇒ 就是包路径搬家）。
3. **每段自带分母**：C 报 `Java 文件数 / 记录声明数 / 命中数`，D 报 `checked/total/handlers/records`，E 报 `candidates/compared/unresolved/drift/ratchetMaximum`；打印行的状态按"到底比了多少"给，零对账时不再自称 OK。
4. **结论可机器判读**：`verdict ∈ PASS | PASS_WITH_SKIP | FAIL` + `skippedSegments[]` 逐段点名，全部进 `--json`；`--json` 模式下 stdout 只剩 JSON（原先混入的两行文本已移入报告段），`--list-missing` 语义保留。
5. **`--selftest`**：10 条样本，夹具是**真实子树拷贝**（956KB / 92 文件，逐个拷进 `tmp`）再施加变异，并把**磁盘上的本文件**拷进每个夹具作为子进程入口 ⇒ 变异检验天然自证。

## 四 · 真实依赖复验

本卡不涉库（纯静态源码/契约扫描），真库判据不适用；"真实依赖"在这里的含义是**判据必须打在现网真实形状上，而不是造的入参上**：

- 真树复跑（`gate-json.json`）：`verdict=PASS`，`skippedSegments=[]`，`backend.coverage={minimum:110,consumed:110,implemented:110,missing:0}`，`bodies={checked:52,total:57,handlers:77,records:146}`，`responses={compared:101,candidates:107,unresolved:6,drift:3,ratchetMaximum:3}`，`wire={records:153,hits:0}`。
- 棘轮不变：`BACKEND_COVERAGE_MINIMUM=110`、`RESPONSE_DRIFT_MAXIMUM=3` 两个数字**一个字没抬**（S7/S8 证明它们仍然咬得住）。
- 连跑 3 次不抖：见"五"。

## 五 · 门禁

| 命令 | 结果 |
|---|---|
| `npx eslint scripts/v2/check-contract-sync.mjs` | 0 error 0 warning |
| `npm run check:contract-sync` | exit 0，`verdict=PASS` |
| `node scripts/v2/check-contract-sync.mjs --selftest` | **分母：10 条样本｜实跑 10｜未达期望 0**（约 4.6s） |
| `node audit-evidence/VC-160/mutate-VC-160.mjs` | **分母：6 项｜未达期望 0**，还原后 sha256 一致、selftest 复绿 |
| `node audit-evidence/VC-160/probe-empty-input-false-green.mjs`（修复后重跑） | C0 exit 0；C1/C2/C4 → `BACKEND_COVERAGE_LOST`；C3 → `SHAPE_SCAN_LOST` 带归因；**四条假绿全部消失** |
| `--selftest` 连跑 3 次 | 3/3 同一读数（`gate-3x.txt`） |
| `.github/workflows/ci-v2.yml` | **未改**（`.github/**` 非 L7 写域；见"七"的 VC-162） |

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
| 契约 `openapi.yaml` / 前端类型生成 | 未触碰，棘轮两个常量未抬 | 真树 `implemented 110/110`、`drift 3/3` |

随本卡一并登记的**卡外发现（只登记不修，§7/§8.3）**：

- **VC-161**（L8）：`assert-v2-only` 空输入即 `hits=0 通过` —— 实测见"六"。
- **VC-162**（L1：`.github/**`）：`ci-v2.yml` 的 `v2-purity` job 无 `pnpm install` 步骤，而三条 node 门禁里只有 `check-contract-sync` 需要 `yaml` ⇒ 该 job 在 CI 上会把契约门禁跑成"抛错 exit 1"（本地有 node_modules 所以从不复现）。这是 fail-closed 不是假绿，但意味着**这条门禁在 CI 上从未真正判过绿**。建议改法：该 job 加 `pnpm install --frozen-lockfile --filter @feige/api-contract...`，或把该步骤改挂 `--require-backend` 前先确认安装面。
- **VC-163**（L1/L8）：campus **没有 `.gitattributes`** 且 `core.autocrlf=true` ⇒ 每棵新工作树把仓库里的 LF 全量展开成 CRLF（实测：本卡基线树 `git status` 一出就是 168 个"已修改"，其中含 `packages/i18n/dist/*`），这正是 approval 侧 NEW-87 同族的"环境身份依赖"。本卡证据文件全部用 LF 写、后缀只用 `.md/.txt/.json/.mjs`，不撞这条。
- **VC-165**（协调项，本卡复核轮实测）：**主工作树上有别人未提交的 `scripts/v2/check-contract-sync.mjs` 改动** —— `git diff --stat` = 55 插入 / 8 删除，把 `RESPONSE_DRIFT_MAXIMUM` 从 3 降到 0，并在 `scanRequestBodyFields` 里加"同名记录按声明文件解析"的 `resolveRecord`；而 `git log 234e3f5b..codex/v2-foundation -- <该文件>` = **0 笔** ⇒ 这 55 行只活在主树工作区。与本卡改在同一个函数的同一段 ⇒ 后合的必冲突。**L7 未覆盖主树那份**（§3.1 主树禁写 + §3.7 写域），两条判据互不排斥，合并目标是"两条都在"。
- **VC-164**（协调项，非代码）：**L7 的 `apps/**` 写域正被另一会话在途占用** —— campus 主工作树 `codex/v2-foundation` 上 168 个未提交文件（`apps/mini-program/**` 为主的样式/结构重构，+4204 −4116）。按 §3.1「主工作树是公共物」与 §3.7，本轮**不动 `apps/**`**，Task 12 的前端页面续作需先与该会话定档交接。

## 八 · 回滚

- 回滚面只有 `scripts/v2/check-contract-sync.mjs` 一个文件 + `audit-evidence/VC-160/` 一个新增目录，**不连带任何生产代码、迁移或契约文件**；`git revert` 该提交不会碰到别人的文件（提交前按 §3.5-1 比对过 staged 全量）。
- 但**直接 revert 会把四条假绿放回原处**（C2 的"零 Controller ⇒ 通过"、C3 的未捕获异常）。若必须回退，至少要保住 `--selftest`（它是唯一会当场点名这四条的东西），否则退回去是静默的。
- 行为回退风险点两条，都不需要改代码就能关掉：
  1. 若某天真要让"后端整体未接线"重新算通过 ⇒ 把 `BACKEND_COVERAGE_MINIMUM` 登记为 0（SKIP 分支就是为这个场景留的），而不是把判据删掉；
  2. `--json` 消费方若依赖旧的两行文本混在 stdout 里，会看到行为变化（现在 stdout 是纯 JSON）—— 真实调用点已逐条核过：全仓只有 `ci-v2.yml:56` 与 `package.json:29` 两处**调用**本脚本，两处都不带 `--json`；另有一处 `apps/admin/src/v2/api/contract-shape.spec.ts:9` 只在注释里引用 D/E 段的语义、不调用本脚本，因此没有消费方会被这个改动打到。
