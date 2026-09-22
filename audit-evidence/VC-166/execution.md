# VC-166 · 提交进仓库的 TS 生成物与契约脱钩时，现有门禁全绿 —— 交付记录

- 泳道/会话：**L7/qoder-l7**；卡 **VC-166**（L7 号段 VC-160~169），落在本文档 §5·L7·**Task 5（OpenAPI 面）**
- 写域：`packages/api-contract/**`（§3.7 归 L7）。**没碰** `apps/**`、`scripts/v2/*`、任何 `package.json`、`.github/**`
- 如何复跑：
  ```bash
  export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"   # Node v22.18.0
  # 树 = C:/Users/Admin/AppData/Local/fg-L7-campus（隔离树，分支 qoder/L7-0921，基线 HEAD 234e3f5b）
  node audit-evidence/VC-166/prove-generated-blind.mjs     # 两态自证探针（注入漂移 → 老套件绿 / 新门禁红 → 还原 → 新门禁绿）
  node audit-evidence/VC-166/prove-coverage-bites.mjs      # 变异：改掉一个契约路由键 ⇒ 必须红在"分母齐备"并打印 87/88
  node audit-evidence/VC-166/prove-env-guard.mjs           # 第三条变异：把 CLI 指向不存在的文件，要求报"环境没装好"而非"契约漂移"
  pnpm -C packages/api-contract test                       # 37 条（34 老 + 3 新）
  npx eslint --max-warnings=0 packages/api-contract/tests/generated-sync.spec.ts
  ```
  三个探针都会**临时改写**一个仓库内文件再按 sha256 还原（blind 改 `openapi.yaml`、coverage 改 `generated/typescript/schema.d.ts`、env-guard 改 `tests/generated-sync.spec.ts`）
  ⇒ 只在工作树干净时跑；跑到一半被 Ctrl-C 会留下被改过的文件，此时 `git diff` 一眼可见，`git checkout -- <那个文件>` 即可。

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
- 分母断言：两侧必须各自覆盖契约路径全集（当前 88 条，实测两侧都 88/88）。不钉覆盖的话，"两边都缺同一批路由"也能算通过。
- **复核轮补的第二条变异**（`prove-coverage-bites.mjs` / `coverage-bites-probe.txt`）：分母那条判据本身也要能红。
  做法是把生成物里第一个**确实在契约里出现**的路由键改名（`/api/v2/auth/register` → 加尾缀 `X`），要求
  **exit≠0 且红在"分母齐备"这一条、并打印 `只覆盖 87/88 条契约路径` 和被点名的键**。实测三项全真，sha256 还原一致（`541aef1e…`）。
  探针自己还带两条"尺子断了"的前置断言：生成物里解析不出路由键、或解析出的键一个都不在契约里 ⇒ 直接 exit 1 拒绝动手，
  绝不把"没测到"报成"通过"。
- **复核轮补的第三条变异**（`prove-env-guard.mjs` / `env-guard-probe.txt`）：守卫里那句"找不到 CLI 就报`环境没装好`"是新写的分支，没被验过就等于没写。
  做法是把 spec 里的 CLI 常量临时指向不存在的文件名（先断言锚点恰好命中 1 处），跑 vitest，要求 **exit≠0 且打印`环境没装好`、且不打印`api:generate`那条修法提示**，再按字节还原并校验 sha256。
  实测：`exit=1 报"环境没装好"=true 误报成"契约漂移"=false`，还原 `sha256 一致 bde323d2484b61f2`。第三条判据是这张卡存在的理由本身 —— 环境问题如果被报成契约漂移，会把人赶去跑 `api:generate`，而那是完全无关的动作。

## 三 · 实现

新增一个文件：`packages/api-contract/tests/generated-sync.spec.ts`（3 条用例）。刻意没有做的三件事：

1. **不改 CI yaml、不改任何 `package.json`** —— 守卫接在 `pnpm test` 上，而 `v2-frontend` job 已经在跑 `pnpm test`，所以它自动进 CI；同时避开 §3.7 里 `.github/**` 与 `package.json` 归 L1 的写域。
2. **不自己拼 `transformSchema + astToString` 另起一条生成路径** —— 那等于换一把新尺子量"同步"。改为 `process.execPath` 直接跑仓库自带的 `node_modules/openapi-typescript/bin/cli.js`（不经 shell、Linux/Windows 同一条路），输出到临时文件，比对后立刻回收。
3. **不逐字节比** —— 按 eol 归一后比，理由见"一"的 ②；这条恰好把 `api:check` 不可用的根因绕开了。

复核轮改的两处（都不是装饰）：

- **临时文件从 `packages/api-contract/` 挪到 `os.tmpdir()`**。原先写在包目录里，而那个目录既被 `assert-v2-only` 扫、又没进 `.gitignore` ⇒ 一旦 `rmSync` 没跑成（进程被杀、只读盘），我给全仓留下一个未跟踪的 `.d.ts`，还可能变成别人的红。
  同时**没有**为删除加"重试 5 次"那种兜底：那条路径平时永不执行，等于一条未验证的守卫 —— 与"守卫必须被验过才算数"是同一条纪律。
  实测回收：跑完 spec + 三个探针后 `Temp/` 下无 `feige-v166-*`（spec 用）/`fg-vc166-fresh-*`（blind 探针用），仓库内 `git status` 无残留。
- **CLI 缺失时判"环境坏了"而不是"契约漂移"**：`existsSync(CLI)` 不成立就抛 `环境没装好，不是契约坏了：找不到 …，请先在仓库根 pnpm install`。这条分支本身也被变异检验过，见"二"的最后一条。
- **分母判据改成"只从契约侧数"**（原写法 `生成物里的路由键数 == 契约路径数`，且键的正则写死 `/api/v2/` 前缀）。三处隐患：
  ① 前缀耦合 —— 契约改版成 v3 或加一条非 v2 路径，这条用例会以"覆盖不是满的"假红，而它其实在说"我数不出来"；
  ② 反向也假红 —— 生成物里只要出现任何一个以 `/` 开头的普通对象属性，键数就会虚高；
  ③ 它并没有多拦住什么：`两侧都必须含全 yaml 里那 88 条`这一条已经同时挡住"生成物整体为空""只生成半截""两侧都缺同一批路由"三种空转。
  现在剩下的两条是：`yamlPaths.length > 0`（空输入）与逐条成员判断（覆盖），失败信息里带 `只覆盖 n/88` 的分母和被点名的键。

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
| `node audit-evidence/VC-166/prove-generated-blind.mjs` | ⓪漂移成立 / ①老套件绿 / ②新门禁红 / 还原后新门禁绿 / **sha256 还原一致**（复核轮把临时产物挪到 tmpdir 后**重跑**，输出与已提交的 `probe-output.txt` **逐字节相同**） |
| `node audit-evidence/VC-166/prove-env-guard.mjs` | ✔ 缺 CLI 被判成"环境没装好"、未被误报成契约漂移，sha256 还原一致（`env-guard-probe.txt`） |
| `node audit-evidence/VC-166/prove-coverage-bites.mjs` | ✔ 改掉一个契约路由键 ⇒ 红在"分母齐备"、打印 `只覆盖 87/88` 并点名该键，sha256 还原一致（`coverage-bites-probe.txt`） |
| 泄漏复查 | spec + 三个探针跑完后：`Temp/` 下无 `feige-v166-*`（spec 用）/`fg-vc166-fresh-*`（blind 探针用），`git status --porcelain -uall` 无我产生的残留 |
| `node scripts/v2/check-contract-sync.mjs --selftest`（VC-160） | 9/9 实跑仍绿（现网漂移归零后另有 1 条打印"不适用、不计入分母"）—— 本卡没有把上一张卡的判据带偏 |

**复核轮纠正的一个读数错误**：上一轮我记录 "`vitest exit=1`" 其实读的是管道里 `grep` 的退出码，不是 vitest 的。
重跑并单独取 `${PIPESTATUS[0]}` ⇒ **真实退出码 0，Test Files 2 passed / Tests 37 passed**。这条写在这里是因为它和这张卡判的是同一类问题：把"控制台的中间量"当成结论，就会既可能误报红也可能误报绿。

**全新检出复跑**（`git worktree add --detach <临时树> HEAD`，再把 `node_modules` 与 `packages/api-contract/node_modules` 两个目录用 `fs.symlinkSync(..., 'junction')` 接进临时树；跑完**先 unlink 接点**再 `git worktree remove --force` ⇒ 主树 `node_modules` 全程不动）：

| 项 | 结果 |
|---|---|
| `check-contract-sync.mjs` | exit 0，读数与开发树完全一致（B 112 条 @*Mapping / 已实现 110、E 比了 101、漂移 3/3） |
| `check-contract-sync.mjs --selftest` | 9/9 实跑 + 1 条带理由不适用 |
| `mutate-VC-160.mjs`（VC-160 的变异检验） | 6/6（1 加载证明 + 5 变异），sha256 还原一致 |
| `vitest run`（本包） | exit 0，**37/37** |
| `tsc --noEmit` + `eslint --max-warnings=0` | 均 exit 0；并用 `tsc --listFilesOnly` 证明 `tests/generated-sync.spec.ts` **确实在类型检查的文件集里**（否则"类型检查绿"对我这个新文件就是空话） |
| 三个探针 | 结论与已提交证据一致；输出差异只剩两处，且都能解释（见下） |

顺带被这轮实测钉死的一件事：新检出的 `schema.d.ts` 是 **7467/7467 行全 CRLF**（`core.autocrlf=true` 且无 `.gitattributes`，见 VC-163），而生成器吐 LF。
本卡的判据在这种"真实 Windows 检出形态"下仍然 37/37 绿 ⇒ **eol 归一不是便利，而是这条门禁能在 Windows 上活着的唯一原因**；
反过来，两处输出差异都由此解释得通：① 探针第一行打印的是自己的树路径；② sha 行取值随文件 eol 形态不同（`prove-env-guard.mjs` 的 spec：LF 开发树 `bde323d2…` / CRLF 检出树 `1824d154…`）——
它的还原校验是**同树内**比对，所以两棵树各自都报"一致"。env-guard 证据里那段 vitest 代码帧带行号，spec 增删行时必然漂移 ⇒ 已按最终版重新生成 `env-guard-probe.txt`（两棵树现在除 sha 行外逐字节相同）。
上表那一轮跑在 tip `3a378323` 的全新检出里（其后到本行为止的提交只动 `audit-evidence/**` 的文档与证据文本，不含代码），不是复述上一轮。
**新树跑完后 `git status --porcelain -uall` 为空** —— 这条本身就是证据：三个探针各自改过 `openapi.yaml` / `schema.d.ts` / spec，全都还原到位，没给下一个使用者留脏树。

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
| **在途会话**（原"主树 `packages/api-contract/**` 有未提交改动"） | **已落地并验证**：那批改动（`openapi.yaml` 12 行 + `schema.d.ts` 23 行）随 `71d741e5` 的祖先进了主树，本分支在 `f424034c` 并进来；合并后 `vitest 37/37` ⇒ 他们确实重生成过，本卡这条断言在他们那份上是绿的。**这正是本卡要的后续状态**：谁哪天改了契约忘了重生成，`pnpm test` 当场点名，而不是等到 CI 里"重新生成再测"把过期状态原地抹掉 |

## 八 · 回滚

- 回滚面 = 新增 1 个 spec + 新增 `audit-evidence/VC-166/`，**不连带任何生产代码**；删掉即回到今天的状态（不会留下半个引用）。
- 若未来"故意让提交物落后"（不应该，但真会发生：改契约的人在 CI 里被这条判红挡住、又拿不到重生成权限）⇒ 正确动作是跑 `pnpm -C packages/api-contract api:generate` 把生成物一并提交，而不是把这条用例改成 `it.skip`。探针 `prove-generated-blind.mjs` 会在任何时刻重新量出这条判据还咬不咬得住。
- 与 **VC-165**（另一会话对 `check-contract-sync.mjs` 的改动）：本卡始终没碰那个文件；那次冲突由 **VC-160** 一侧在合并提交 `f424034c` 里解掉（解法与复跑记录见 `audit-evidence/VC-160/execution.md` §五/§八）。合并后本卡的 `vitest 37/37` 与 `tsc 0` 已复测。

## 九 · 复核轮（VC-169 交付时撞见的一次 flake，实测后修在判据之外）

同一条 `generated-sync.spec.ts` 在 06:33 那次跑里 **1 failed / 36 passed**，随后 8 + 3 次连跑全绿（未能复现，失败详情当时只留了 `tail -4` ⇒ 没拿到用例名，这条如实记为"未复现"）。能确定的是**机理窗口**，不是猜：

- 第一条用例里藏着一次真子进程调用（`openapi-typescript` 生成 7468 行产物），spec 从来没给显式超时 ⇒ 吃 vitest 默认 **5000ms**。
- 实测这条用例自身耗时：空闲机器 **738ms**；三份小程序套件（各 135 文件）并发时 **2389ms**（3.2 倍）。本机同时还有 7 个泳道在跑 Maven ⇒ 越过 5s 的窗口是真实存在的，只是这次没抓到现行。
- 修法只动"等多久"：**三条用例各加 `{ timeout: 60_000 }`**，判据一字未改。
- 反向自证（两条都是真跑）：① `--testTimeout 1` ⇒ 3/3 仍绿，证明 per-test 选项**确实覆盖** CLI 全局（不是写了个不生效的参数）；② 三份并发满载下 `--testTimeout 2300` ⇒ 3/3 绿（同形状下 1.02s），证明这条防护在满载时咬得住。
- 为什么不在 CI 侧放宽：CI 的 `pnpm test` 是全仓入口，放宽全局超时会把**别的**真超时一起藏掉；超时属于这一条用例自己的成本，就该写在它身上。
