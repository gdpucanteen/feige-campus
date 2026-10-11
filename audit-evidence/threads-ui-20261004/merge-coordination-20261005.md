# 泳道 fg-threads-ui → codex/lowcode-platform-foundation 合并对账（2026-10-05）

做这件事的原因：泳道已落 8 笔提交（`db3bc31b`→`d20ab4ac`），而主树同一时刻有并行流的
**146 个未提交文件**，两边压在同一批小程序页面上。"要不要现在合、合的时候会撞什么"
必须用读数回答，不能靠印象。

## 1. 方法（两步，都是确定性比较）

1. **基线行段交集**：两侧都是对同一 base `d7f96837` 的编辑 ⇒ 取各自 `git diff -U0` 的
   **基线侧**区间 `@@ -a,b @@`，逐对求交集；交集非空 = 两边改了同一段基线行 = 真冲突候选。
   跑具：`conflict-forecast.mjs`。
2. **新增行重合度**：对冲突候选，比两侧 `+` 行的集合，算"逐字相同 / 只有泳道加 / 只有主树加"。
   重合 100% = 同一批补链动作被两边各做一遍（取任一即可）；两边各有独有内容 = 必须人工读。
   跑具：`overlap-detail.mjs`。

两个跑具都在本目录（`conflict-forecast.mjs` / `overlap-detail.mjs`），**用绝对路径读两棵树**，
在任何目录下 `node <该文件>` 都能重跑；它们只读不写，不下结论时请当"那一刻的读数"看（§3 第 5 条）。

**量具自证（跑过才敢用）**：把脚本判出的 15 个交集里两条逐行核对过——
`feed/index.vue` 报"基线 151 行相交"，原始 hunk 确实是泳道 `@@ -151 +143 @@` 与主树 `@@ -151 +157 @@`
**都压在同一行 import 上**（两边各加各的 import，git 会自己合掉，但这是"看着没事"的那类）；
`notifications/index.spec.ts` 报"不相交"，两侧 hunk 分别是 `45 / 263` 与 `123`，确实离得开。
另外 `-U0` 下"纯插入"的基线区间是 `[a,a]`（脚本对 `count` 缺省按 1 处理），所以**两条插在同一行的
插入会被判相交**——这是要的语义（同一插入点 = 必须人工看一眼），不是误报。

⚠ **量具的坑（本轮踩到并修）**：并行流那批补链文件在主树是 **untracked**，`git diff` 对未跟踪
文件 **0 hunk** ⇒ 直接读会得出"主树没改这个文件"的假事实。所以 add/add 那一类改用
`git show <lane>:<file>` 与主树工作树文件 **逐字节比**（先 `tr -d '\r'`，本仓有 EOL 归一化）。

## 2. 读数

- 泳道改动 26 个文件；主树未提交 146 个；**交集 15 个**。
- **对已提交历史的合并本身是空的**：`git merge-base --is-ancestor d7f96837 fg-threads-ui` = YES
  ⇒ 泳道是 base 的后代，`git merge fg-threads-ui` 就是 fast-forward。
  ⇒ "自动合并没报冲突"这句**不含任何信息**，风险全在那 146 个未提交文件落链之后。

**A. add/add 5 个：逐字节相同，随便取一边**

| 文件 | 泳道行 | 主树行 | 差异行 |
|---|---|---|---|
| `pages/shared/FeigeActionSheet.vue` | 92 | 92 | **0** |
| `pages/shared/FeigeEmojiPicker.vue` | 120 | 120 | **0** |
| `pages/shared/FeigeErrorPhase.vue` | 44 | 44 | **0** |
| `v2/shared/icons.scss` | 71 | 71 | **0** |
| `pages-trade/listing-publish/index.utils.ts` | 72 | 72 | **0** |

（泳道 T0 补链时是**原样拷贝**并行流的 WIP，所以字节一致不是巧合。合并时若主树后来又改了这些
共享件，取主树那份，然后**重跑泳道验证链**。）

**B. 行段重叠 5 个：4 个是一边的子集，1 个是真冲突**

| 文件 | 泳道新增 | 主树新增 | 逐字相同 | 判定 |
|---|---|---|---|---|
| `src/app.scss` | 8 | 163 | 8 | 子集 ⇒ 取主树那份（泳道的 `.feige-press` + `@import icons.scss` 已在其中） |
| `pages/shared/page-utils.ts` | 29 | 29 | 29 | 同一批补链，取一边 |
| `services/api/lowcode.ts` | 33 | 33 | 33 | 同一批补链，取一边 |
| `services/api/trade.ts` | 9 | 9 | 9 | 同一批补链，取一边 |
| **`pages/feed/index.vue`** | **83** | **81** | **16** | **真冲突：两边各写不同的东西** |

**C. 唯一需要人工读的那处，具体是什么**

- 泳道侧（T1，`1cb83db5`）：`.v2-feed__post-time` 改链接语义（`@tap.stop="openDetail"`）+
  单图限高 460rpx 去圆角 + ≥2 图等高横向胶片条（`scroll-view scroll-x` + `v2-feed__strip-cell`），
  **删掉了 2/4 宫格与 `+N` 蒙层**。
- 主树侧（WIP）：给 feed 卡片挂 `<feige-action-sheet :visible="menuVisible" :actions="menuActions">`，
  即 `···` 操作面板接线（T8/T12 那一族）。
- 基线行段只在 **151 行一处**相交 ⇒ 大概率不会报文本冲突，但**这两件事都在改卡片的尾部结构**：
  一边删宫格、一边在卡片里插组件。**"git 没报冲突"不等于"合对了"**——这是本仓
  [[跨栈缺陷陷阱]] 里"文本级自动合并可以干净地合出坏页面"的形状。

**D. 行段不相交、但仍要复验的 4 个**（`content-detail/index.vue` 8/28 处、`notifications/index.vue`
18/6、`notifications/index.spec.ts` 2/1、`publish/index.vue`+`spec` 4/9 与 2/16）：
其中 `publish/index.vue` 最险——泳道在模板 104 行后插"存为草稿？"三按钮，主树在同一页插
emoji 浮层（82 行）与定时抽屉（94–103 行），**紧邻但不相交**。
另外主树那批 WIP 正在把 `publish` 的类型/标题门禁改口径（测试从"标题栏常驻"改成"默认 POST 无标题栏"），
泳道跟着他们那份走，不另立主张。

## 3. 建议的合并顺序（谁来做都行，判据写在这）

1. **等并行流把这 146 个文件落一次提交**（现在合，等于拿他们未定型的 WIP 当基线）。
2. 合 `fg-threads-ui`（fast-forward 或普通 merge 都一样），A 组与 B 组前 4 行**不做人工判断**，直接取主树版本。
   ⇒ **这条被 §5 收窄了**：A 组"免人工"的前提是合并那一刻再比一次 sha（他们还没提交）；
   而"各有独有内容"的**不是 1 个而是 5 个**文件，见下面第 3 步。
3. **人工读的是这五个**（行段不相交只意味着 git 不报冲突，不意味着合对）：
   `pages/feed/index.vue`、`pages/content-detail/index.vue`、`pages/notifications/index.vue`、
   `pages/publish/index.vue`、`pages/publish/index.spec.ts`。
   其中 `pages/feed/index.vue` 以主树版本为底，把泳道这三件事逐条搬回去——
   ① 时间戳 `@tap.stop="openDetail(item.id)"` + `.feige-press`；② 单图 `v2-feed__post-cover`（460rpx、无圆角）；
   ③ 多图 `scroll-view` 胶片条（`.v2-feed__strip` / `.v2-feed__strip-cell` 300rpx 等高单行），
   并确认**旧宫格类与 `+N` 蒙层在合并结果里仍然是 0 命中**（`grep -c v2-feed__grid` 必须为 0）。
   `pages/notifications/index.spec.ts` 另有一处**不是加行而是删行**（§5 那条实录）：主树删掉了
   `formatDateTime('2026-09-28T08:00:00Z')` 那条断言，链上泳道那份第 130 行还留着 ⇒ 合完必须是删掉的状态。
4. 合完必须重跑泳道整条验证链，**不接受"没报冲突"当绿灯**：
   `npx vitest run`（分母与红名单逐条对，见 verification §7 末尾的 4 条存量红归属）→ `vue-tsc` →
   `eslint --max-warnings=0` → `npx taro build --type weapp` → `node ../../audit-evidence/threads-ui-20261004/ui-lookback.mjs`
   （分母随卡增长，**以脚本自己打印的那行为准**：T3 后 41，T11 后 53 = 判据 44 + 阳性对照 9）。
5. 链上一旦两边都提交，`merge-base` 就不再是 `d7f96837` ⇒ 本文第 1 节的两个脚本要**现重跑**，
   别引用这张表的数字（这些数字是 2026-10-05 01:20 那一刻的读数）。

## 4. 顺带登记：为什么这轮不开新实现卡

主树此刻脏着的面积：**`packages/api-contract/openapi.yaml` + 生成类型 + 契约测试 15 个文件、
`server-v2/feige-social` 7 个、`feige-infrastructure` 5 个、`feige-bootstrap` 8 个**。
剩下的卡里，T4/T5/T7/T9/T12/T13/T14/T15 与 T3 的投票/长文/引用块**全是契约卡**，
T10（编辑器路线 C）压在 `lowcode/*` 与 `page-editor-v3` 上——那是并行流的主战场。
⇒ 现在开任何一张都必然和他们同时改 `openapi.yaml` / `lowcode`，冲突面比 feed 那处大得多。
可先动的只有等他们落提交，或做**不碰上述文件**的事（本轮就做这个对账）。

## 5. 同日重跑追记（2026-10-05 01:5x，泳道落 T11 与其复验之后）

身份现读：泳道 `fg-threads-ui` HEAD = `3efc129b`，主树 HEAD = `d7f96837`，
`git merge-base fg-threads-ui d7f96837` = `d7f96837c6bad710a997a9d9c4802b0bf1d3a0b1`
⇒ **底还是那一笔，§2 的"fast-forward ⇒ 零冲突是空读数"这条结论不变**。
分母变了：泳道改动 26 → **31** 个文件；主树未提交 **146** 个（现读 93 `M` + 53 `??`）；交集仍 **15** 个。

**A 组复核（5 个 add/add）：仍逐字节相同**，但这次把 sha 写下来，免得下次只能凭"看起来一样"。
比较姿势 = `git show fg-threads-ui:<f>` 与主树工作树文件各自 `tr -d '\r'` 再 sha256（本仓有 EOL 归一化）：

| 文件 | sha256 前 12 位（两边同值） |
|---|---|
| `pages/shared/FeigeActionSheet.vue` | `27540d3b72ed` |
| `pages/shared/FeigeEmojiPicker.vue` | `3c1632938302` |
| `pages/shared/FeigeErrorPhase.vue` | `e07537e82500` |
| `v2/shared/icons.scss` | `e0efacefdb02` |
| `pages-trade/listing-publish/index.utils.ts` | `583e99e124e7` |

⇒ §3 第 2 步"直接取主树那份"要加一句前提：**这五份他们还没提交**，"相同"只在取数那一刻成立；
合并那一刻必须现比重跑，相同才免人工。

**真正"两边各写不同东西"的是 5 个文件，不是 1 个。** §2 D 组当时只说"行段不相交、仍要复验"，
这次按新增行集合量化，读数是（泳道新增 / 主树新增 / 逐字相同）：

| 文件 | 泳道 | 主树 | 相同 |
|---|---|---|---|
| `pages/content-detail/index.vue` | 45 | 101 | **4** |
| `pages/feed/index.vue` | 83 | 81 | **16** |
| `pages/notifications/index.vue` | 70 | 68 | **7** |
| `pages/publish/index.vue` | 61 | 155 | **13** |
| `pages/publish/index.spec.ts` | 115 | 45 | **49** |

行段不相交只证明 **git 不会报文本冲突**，不证明合完页面是对的——这五个都要人工读过合并结果，
其中前四个合并后必须重跑 `ui-lookback.mjs`（它只认构建产物，正好治"文本看着对"）。

**量具又一新坑（本轮实录，第 9 条）：`overlap-detail.mjs` 的"子集"判定只看 `+` 行集合，
对方"新增 0 行"会被判成"一边是另一边的子集 ⇒ 取超集那一份就完事"——这句话能直接骗过执行者。**
实测就是 `pages/notifications/index.spec.ts`：主树那 1 个 hunk 是**纯删一行**
（删掉 `expect(wrapper.text()).toContain(formatDateTime('2026-09-28T08:00:00Z'))`），
而链上泳道那份第 130 行**仍保留**这条断言 ⇒ 真按"取超集那份"合，会把别人故意删掉的断言复活，
且 git 一声不响。⇒ 判"取哪一边"要比**整文件 blob** 或走真三方合并；`+` 行集合只配用来判
"同一批补链动作被两边各做一遍"，不配用来下"随便取一边"的结论（脚本那句判定文案已越权，别再照抄）。

跑具已就地改（`overlap-detail.mjs`），四类判定各有当场跑到的样本：
**未跟踪**（A 组 5 个文件）、**一行都没加**（`notifications/index.spec.ts`）、
**+ 行子集**（`app.scss`、`page-utils.ts`、`lowcode.ts`、`trade.ts`）、
**各有独有内容**（上面那 5 个）。改前/改后对照（同一条命令、同两个文件）：

| 判据 | 改前（`HEAD` 那份，sha `3abfcd243ed7`） | 改后 |
|---|---|---|
| 越权那句"就完事"命中数 | **1**（`page-utils.ts` 被它判成"取超集那一份就完事"） | **0** |
| 不带参数（= 0 交集时长得像"查过了"） | 输出 **0 行、退出码 0**（空转，最坏的一种假干净） | 直接 `throw`，退出码 **1** |

⚠ 我自己在这里先写错过一次：改后那条对照我本想打印"改前同一命令为 2"，**现跑实测是 1**
（`feed/index.vue` 走的是"各有独有"分支，不产那句）⇒ 数红因的判据要落成命令现读，不能凭印象写进表里。

**主树新动向，与 T8 直接相关**：并行流此刻正握着 `JooqReactionRepository.java`、
`ReactionApplicationService.java`、`port/ReactionRepository.java`、`V2ReactionController.java`(+Test)、
`SocialFixtures.java`，并新建未跟踪 `ReactionActorsTest.java`。读他们的 diff：加的是
`pageOfTarget`（互动明细读端，按 `(created_at, account_id, kind)` 倒序复合 keyset，游标
`epochMicros:actorId:kind`）——**不是 T8 的换夹归属**。在**他们当前工作树那份字节**上现读
`JooqReactionRepository.java:69–72`，`FOLDER_ID` 相关子查询仍是
`... where i.content_id = {1} limit 1` 且**没有 `order by`**
⇒ T8 的根因在最新状态下依然成立、**目前没人修**。
⇒ 但 T8 要动的那四个文件正整片被另一棵树握着，两棵树同一个底、彼此的未提交面 git 互相看不见：
现在下手 = 两边各写一版仓储，合的时候只能整片选一遍。**等他们落提交**，届时先重跑 §1 两个跑具再动刀。

## 6. 顺手量出来的一条：**合并目标自己不自足**（详见 `verification-20261004.txt` §10）

新跑具 `chain-import-audit.mjs` 按**提交树**坐标审计"页面 import 的目标在不在那一棵树上"，读数：

| 被审树 | 缺失 |
|---|---|
| `d7f96837`（= `codex/lowcode-platform-foundation` 尖端，合并目标） | **18 处，退出码 1** |
| `db3bc31b`（泳道第一笔功能提交） | 18 处（同基线，未新增） |
| `622975c3`（泳道 T0 补链） | **0 处** |
| `fg-threads-ui`（泳道 HEAD） | **0 处** |

18 处 = `v2/pages/shared/FeigeErrorPhase.vue`（13 + 4 两处相对路径写法）+ `pages-trade/listing-publish/index.utils`（1 处）。
⇒ **主线上这两份文件从未进链，却被链上 17 处 import 指着**；主树现在能构建，只是因为它们躺在**未跟踪**状态。
干净检出 / CI 从零构建 / 单独 cherry-pick 那几笔提交，都会在解析阶段直接失败。

对合并的含义（两条路都通，内容同一份）：
- 合 `fg-threads-ui` 会**顺带修好**它（泳道 T0 补的两份与主树工作树**逐字节相同**：`e07537e82500`、`583e99e124e7`，见 §5 表）；
- 或并行流先把这两个文件 `git add` 再提交——那 §5 A 组那五个 add/add 里有两份就顺势不再是 add/add。
- 复跑判据：`node audit-evidence/threads-ui-20261004/chain-import-audit.mjs <ref>`，**退出码 0 才算自足**；
  别用工作树 `existsSync` 量（本案里它是瞎的，它看得见未跟踪的那两份）。
