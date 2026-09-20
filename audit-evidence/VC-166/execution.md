# VC-166 · 提交进仓库的 TS 生成物与契约脱钩时，现有门禁全绿 —— 交付记录

- 泳道/会话：**L7/qoder-l7**；卡 **VC-166**（L7 号段 VC-160~169），落在本文档 §5·L7·**Task 5（OpenAPI 面）**
- 写域：`packages/api-contract/**`（§3.7 归 L7）。**没碰** `apps/**`、`scripts/v2/*`、任何 `package.json`、`.github/**`
- 如何复跑：
  ```bash
  export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"   # Node v22.18.0
  # 树 = C:/Users/Admin/AppData/Local/fg-L7-campus（隔离树，分支 qoder/L7-0921，基线 HEAD 234e3f5b）
  node audit-evidence/VC-166/prove-generated-blind.mjs     # 两态自证探针（注入漂移 → 老套件绿 / 新门禁红 → 还原 → 新门禁绿）
  pnpm -C packages/api-contract test                       # 37 条（34 老 + 3 新）
  npx eslint --max-warnings=0 packages/api-contract/tests/generated-sync.spec.ts
  ```

## 一 · 缺陷实况（含"为什么一直没被抓住"）

`packages/api-contract/generated/typescript/schema.d.ts` 是**提交进仓库、客户端直接 import** 的那一份（README 明写"提交进仓库，客户端直接消费"）。三条链路本应收住它，实际一条都没收：

| 环节 | 现状（实测） | 后果 |
|---|---|---|
| `packages/api-contract` 自带 `api:check`（`openapi-typescript --check`） | **全仓零调用方** —— `grep -rn "api:check"` 只命中定义它的那个 `package.json` | 唯一能判红这条漂移的手段没人跑 |
| CI `ci-v2.yml` 的 `v2-frontend` job | 跑的是 `pnpm api:generate`（**在 runner 的检出里重新生成**）→ `pnpm type-check` → `pnpm test`；**从不 `git diff --exit-code`** | runner 里那份永远是新的 ⇒ 判绿；仓库里那份永远是旧的 ⇒ 消费者拿到过期类型 |
| `pnpm test` 里的生成物断言 | `contract.spec.ts:841-850` 只断言"文件存在 + 有自动生成分节头 + 含 88 条路径字符串 + 含 8 个 operationId + 不含 schoolId" | 属性改名/枚举增删/必填变更全都不动这些子串 ⇒ 看不见 |

**实测（`probe-output.txt`）**：把 `openapi.yaml` 里 `ProfileUpdateRequest.nickname` 改成 `nickName`（真实形状：改了契约忘了重生成），

- ⓪ 重新生成 vs 提交物 → **不一致**（漂移确实成立，不是我以为的）
- ① `contract.spec.ts` → **exit 0，34 passed** ⇒ 客户端正按过期类型编译，而 CI 这一步就是它的判绿依据
- ③ `openapi-typescript --check` → **exit 1 `Generated types are not up-to-date!`** ⇒ 工具判得住，只是没人调

**为什么一直没被抓住**：① `--check` 在本仓**根本不可用** —— 它按逐字节比，而 campus 没有 `.gitattributes` 且 Windows 侧 `core.autocrlf=true`，工作区那份 `schema.d.ts` 必然是 CRLF、生成器吐 LF ⇒ **干净树上也报红**（实测：未注入任何漂移时 `--check` 就 `exit 1`）。一条在 Windows 上永远红的门禁，结局必然是"没人调"，这正是 VC-163 的直接受害者；② 生成物被默认当成"派生物"，而它在这个仓里其实是**合约本体**（客户端 import 的就是它）；③ CI 用"重新生成再测"代替"核对提交物"，把过期状态在 runner 里原地抹掉了。

## 二 · 先红与判定力

新守卫是**预防性**的（今天提交物与契约实测一致：`重生成 == 提交物` 逐字节归一后相等），所以"红"只能靠注入漂移来证。探针设计成**两态自证**，落地前后重跑都给出同一结论：

- ① 老套件在漂移下 **34/34 全绿** ⇒ 证明"这个洞是真的"，不是我对工具的想象；
- ② 新门禁在**同一条**漂移下 **1 failed / 2 passed** ⇒ 证明"这条判据真的咬得住"；
- 还原后复跑新门禁 **3/3 绿** ⇒ 证明它不在干净树上误伤（否则下一轮就被静音）；
- 判据内部还带一条**负对照**用例：往新生成物里注入一处标识符改动，断言比较器既报不等、又给出 `第 N 行起不同`（比较器自己失效时这条先红）；
- 分母断言：两侧路由键数必须各自 `== 契约路径数`（88/88、88/88）。不钉数量的话，"两边都缺同一批路由"也能算通过。

## 三 · 实现

新增一个文件：`packages/api-contract/tests/generated-sync.spec.ts`（3 条用例）。刻意没有做的三件事：

1. **不改 CI yaml、不改任何 `package.json`** —— 守卫接在 `pnpm test` 上，而 `v2-frontend` job 已经在跑 `pnpm test`，所以它自动进 CI；同时避开 §3.7 里 `.github/**` 与 `package.json` 归 L1 的写域。
2. **不自己拼 `transformSchema + astToString` 另起一条生成路径** —— 那等于换一把新尺子量"同步"。改为 `process.execPath` 直接跑仓库自带的 `node_modules/openapi-typescript/bin/cli.js`（不经 shell、Linux/Windows 同一条路），输出到临时文件，比对后立刻回收。
3. **不逐字节比** —— 按 eol 归一后比，理由见"一"的 ②；这条恰好把 `api:check` 不可用的根因绕开了。

失败时给的是：第一个差异行号 + 两侧原文 + `pnpm -C packages/api-contract api:generate` 的修法，而不是"两个字符串不相等"。

## 四 · 真实依赖复验

不涉库。"真实依赖"在这里 = 跑**真生成器**对**真契约源**生成**真产物**，不是夹具断言：
`openapi.yaml` 116 操作 / 88 路径 → CLI 152~162ms → `schema.d.ts` 7468 行。三条用例、老 34 条用例、`tsc --noEmit` 全绿。

## 五 · 门禁

| 命令 | 结果 |
|---|---|
| `npx eslint --max-warnings=0 packages/api-contract/tests/generated-sync.spec.ts` | 0 error 0 warning |
| `npx prettier --check`（该文件） | 通过（先 `--write` 过一次） |
| `pnpm -C packages/api-contract test` | **37 passed**（老 34 + 新 3） |
| `pnpm -C packages/api-contract type-check` | exit 0 |
| `node audit-evidence/VC-166/prove-generated-blind.mjs` | ⓪漂移成立 / ①老套件绿 / ②新门禁红 / 还原后新门禁绿 / **sha256 还原一致** |
| `node scripts/v2/check-contract-sync.mjs --selftest`（VC-160） | 10/10 仍绿 —— 本卡没有把上一张卡的判据带偏 |

## 六 · 同族清扫

`packages/api-contract` 内其余"提交进仓库的派生物"面：`events/*.yaml`（6 个）不是派生物而是**源**，且被 `contract.spec.ts` 与 `EventKind.java` 双向对账钉住。
全仓"提交进仓库的 `generated/` `dist/`"根只有两个（实测 `git ls-files | grep -E "(generated|dist)/"` 归并）：
`packages/api-contract/generated`（1 个产物，本卡已钉）与 **`packages/i18n/dist`（50 个文件，无任何同步门禁）**。
⇒ 登记 **VC-167**（同款风险，未逐条实测其生成命令与消费方，只登记不修，§8.3）。

## 七 · 兼容矩阵

| 轨 | 影响（消费方按真实 import 点实测，不按推测） |
|---|---|
| V1（`server/`、`apps` 下 v1 面） | 无：`grep -rln "@feige/api-contract\|generated/typescript/schema"` 的命中全部落在 `apps/admin/src/v2/**`（`api/{admin,auth,client,content,money,trade}.ts` + `views/verification-review/index.vue` 等），**没有一处 V1 代码 import 这份生成物** |
| V2 管理端（`apps/admin/src/v2/**`） | 无行为变更；只是"提交物过期"从不可见变成 `pnpm test` 判红。当前实测两侧路由键 88/88 一致 ⇒ 不会给在途的 `apps/**` 重构添红（那条在途见 VC-164） |
| V2 后端 | 无：本卡不读 Java，与 `check-contract-sync` 的 D/E 段（yaml ↔ Java）互补不重叠 —— **此前 yaml ↔ 生成 TS 这一段是空的**，三端里只有这一对没人比 |
| 非 Windows | 归一 eol 后比较 ⇒ LF 检出与 CRLF 检出同结论 |
| **在途会话**（主树 `packages/api-contract/**` 有未提交改动） | **实测不挡**：主树当前 `openapi.yaml` 有 5 处 `description:` 增补 + `generated/typescript/schema.d.ts` 同步改过，用只读方式（生成到 tmp、不改仓库）量得"重生成 == 工作区那份"= `true` ⇒ 他们已经重生成过，本卡这条断言对他们就是绿的。反过来说：如果他们哪天忘了重生成，这条会当场点名 —— 正是本卡要的那件事 |

## 八 · 回滚

- 回滚面 = 新增 1 个 spec + 新增 `audit-evidence/VC-166/`，**不连带任何生产代码**；删掉即回到今天的状态（不会留下半个引用）。
- 若未来"故意让提交物落后"（不应该，但真会发生：改契约的人在 CI 里被这条判红挡住、又拿不到重生成权限）⇒ 正确动作是跑 `pnpm -C packages/api-contract api:generate` 把生成物一并提交，而不是把这条用例改成 `it.skip`。探针 `prove-generated-blind.mjs` 会在任何时刻重新量出这条判据还咬不咬得住。
- 与 **VC-165**（另一会话在主树未提交的 `check-contract-sync.mjs` 改动）**无冲突**：本卡没碰那个文件。
