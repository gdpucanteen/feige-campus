# 社区面按 Threads 规格改造 —— 规划（2026-10-04）

规格底稿：`threads-ui-spec-20261004.md`（同目录，浏览器实测）。
**这份规划的第一条结论不是"怎么改"，而是：你说的"接上可视化前端编辑器"，现在这个编辑器接不上社区面。**

## 0. 一句话现状

lowcode 平台今天是一台**静态块渲染器**：30 个节点类型、**节点是扁平列表（没有 children/slots）**，
`container/stack/row/grid/card` 只渲染占位文字（"纵向堆叠"/"N 列网格"/"卡片"`LowcodeNode.vue:49-56`），
数据源只有 4 个白名单（`data-source-registry.ts:77-128`：活动列表/活动详情/商品摘要/商品列表，**没有内容/帖子/板块/通知/主页**），
异步翻页是死代码（fetcher 支持 cursor，但 `use-lowcode-page.ts:139-142` 从不传、也不返回 loadMore；`load-more` 是个静态文案），
`data-list` 的卡片体被硬编码成 `title|description|status` 且不派发任何事件（`LowcodeDataList.vue:9-11`），
动作只有 8 种且全是导航/展示类（`navigate, login-gate, open-modal, copy-text, call-phone, share, track-event, native-business-action`，
**没有任何写操作**），30 个类型里**没有一个是输入控件**；`visibleWhen` 在契约里声明、入库时被置 null、渲染器一次都没读。
编辑器侧更直接：`useLowcodeDocument.ts` 只暴露节点增删/改 props/改 style/改 pageMeta，
**actions 与 dataBindings 在编辑器里根本不能创作**，只存在于 3 个手写模板里。可编辑的 pageKey 只有 `home / activity-detail / product-detail`。

既有文档也早判过同一件事：`docs/lowcode-platform-batch-a-migration-2026-10-02.md:24-46` 把
**ZoneHost（原生页内嵌一个 lowcode 区块）**列为不存在的缺口 G-A1，`docs/page-inventory-2026-09-30.md:20-31`
把 feed / dm-list / profile / chat 标为"不可迁移到低代码"（瀑布流、点赞、切 Tab 明确要留在原生）。

⇒ 所以"改的时候接上可视化编辑器"必须先选一条路，不能默认它接得上。

## 1. 三条路线

| | 做什么 | 代价 | 交付后能配什么 |
|---|---|---|---|
| **A. 分层（建议）** | 社区面保持原生 Vue；编辑器只负责**运营可配的那几块**：首页/板块头图、活动位、话题榜、推荐关注卡、发布引导卡 | 小；只需补 ZoneHost 最小版（原生页里插一个 region 宿主） | 运营能改流中插入卡与入口，动不了卡片本体 |
| **B. 卡片可配** | 在 A 之上，给 `data-list` 加**逐条数据绑定 + 逐条事件上下文**，把 feed 卡片的字段/按钮组合变成可配 | 中；要改契约（node 增加 slot/repeat 语义）、渲染器、编辑器面板 | 运营能改卡片显示哪些字段与哪几个动作 |
| **C. 全量可视化驱动** | 社区面整体搬进 lowcode | 大；需要嵌套节点或真卡片槽、输入类节点（正文/回复/搜索框）、异步分页驱动、**变更类动作**、编辑器里能创作 actions+dataBindings、新增 content/community datasource | 全可配，但等于重做一遍渲染平台 |

**路线 A 是本仓既有文档已经同意的口径**（编辑器当运营载体，不当论坛基座）；
C 的工作量按当前 30 节点 + 无输入 + 无翻页 + 无写动作的起点看，是**整个批次里最贵的一项**，
而它换来的可配性对论坛类页面收益有限（论坛卡的时序、@、投票、引用是结构性的，不是运营参数）。

## 2. 前置阻塞（不做这条，后面全不可验证）

提交链不自足：`d7f96837` 上已提交的页面 import 了从未 `git add` 的
`FeigeErrorPhase.vue / FeigeActionSheet.vue / FeigeEmojiPicker.vue / shared/icons.scss / index.utils.ts`，
以及 `page-utils` 的 `describePageError`/`PageErrorKind`、`trade.ts` 的 `rateSecondhandOrder` 等
（`git check-ignore` 对这些路径无匹配 ⇒ 是没 add，不是被忽略）。
**b4630393 / 9ddbf8d2 / 94c25a45 / d7f96837 这几笔独立拉出来必然构建失败。**
改造前必须由并行流把它们补落链（或明确由我补一笔 `chore(mini): 补齐被 import 但未 add 的共享件`）。

## 3. 任务卡（按可独立提交切，顺序即依赖顺序）

| 卡 | 内容 | 落点 | 后端事实 / 缺口 |
|---|---|---|---|
| **T0** | 修链（§2） | `src/v2/pages/shared/*`, `shared/icons.scss`, `services/api/*` | 无 API 变更 |
| **T1** | feed 卡片对齐规格。**已做**（本卡内）：时间戳改**链接语义**（点时间进详情，`.v2-feed__post-time` + `@tap.stop`）、操作行第四键（转发 `db3bc31b`）、**多图等高横向胶片条**（1/2/4 宫格与 `+N` 蒙层整体删除，改 `scroll-view scroll-x` + 等高 300rpx 单行）、单图限高不限宽去圆角。**未做**：流内插 `推荐关注/推荐话题` 卡 | `pages/feed/index.vue` | 插卡要新端点或前端合成（现无 /suggestions）；先做"前端合成 + 显式标注来源"。**新登记缺口**：`Media`/`MediaDownloadUrl` 无 width/height ⇒ 规格 §3 的"宽按原比例"做不到，现降级成等高**定宽**；要补就得在上传期量宽高落库（契约加两字段），或前端逐图 `Taro.getImageInfo`（域名白名单 + 每图一次往返 + 首屏抖动） |
| **T2** | 详情排序条（已做 `db3bc31b`）+ 楼中楼「查看更多回复」文案对齐 + 回复框三档能力（展开编辑框）。**2026-10-05 复核：这卡已基本落地，不必重做**——排序条两档文字分段（`COMMENT_SORTS` HOTTEST/近期，content-detail/index.vue:366）；楼中楼折叠自带计数（`—— 展开 {{ comment.replyCount }} 条回复`，:143，且 `replyCount` 读侧真库有值：`JooqCommentThreadQueryAdapter.replyCountsOf` 单条 group by，`V2ContentSocialE2EIT:158` 钉着）；回复抽屉 = 展开编辑框（底部胶囊栏 → sheet，textarea min-height 220rpx + emoji 行 + 码点计数）。**唯一没做的两键是硬缺口**：`CommentCreateRequest.mediaIds` 虽在契约里，但注释明写"携带即 503 CAPABILITY_NOT_CONFIGURED"，动图更没有任何端点 ⇒ "附加影音内容/添加动图"不做假键 |
| **T3** | 发布器改成**块序列**。**已做**（2026-10-05 本卡内）：离开确认「存为草稿？」三枚整宽纵排（保存/不保存/取消）——现状是 `取消` 直连 `resetForAnother` + `watch(form)` 每次变更写 storage，**等于静默把草稿覆盖成空**；新做法按规格 §14 先问再走，且 sheet 内每枚都 `@tap.stop`（§14 实测到对手"子层取消会穿透关掉整个面板"，我们不复制这个缺陷）。红测 7 例先行，产物回看 8 条判据（详见 verification §7）。**未做**：投票块 / 长文块（B I U S Highlight）/ 引用块 / 话题行内输入 / 服务端草稿箱。**硬缺口（实测，不是推测）**：`ContentCreateRequest` 只有 `kind/boardId/title/body/mediaIds/visibility/anonymous`，**没有 `pollOptions`**；该字段只在读侧 `Content` 声明（openapi.yaml:5393），而 `V2ContentController:77-81` 明写"领域出口不携带这些事实，响应里一律省略"；`server-v2` 全模块 grep `pollOptions` = 0 命中（只在 controller 注释里），Flyway 迁移目录 grep `poll` = 0 个文件 ⇒ 投票既写不进也读不出，要做就得 **迁移 + 领域 + 契约** 三处一起补。话题/草稿同理（无 `topics` 字段、草稿箱只在本地 storage，`ContentKind` 里那个 `DRAFT` 是领域值、controller:73-74 已说明契约无枚举位）。**发布器类型胶囊刻意只有 帖子/提问/图片**（`KIND_OPTIONS`，publish/index.vue:171-176），不摆 POLL 假开关——这条已经是对的，别"对齐 Threads"时改错。⚠ **与并行流撞车**：主树 WIP 正在 `publish/index.vue` 上加 emoji 浮层与"定时发布"抽屉（带"通道接入中：当前提交仍会立即发布"的显式降级），合并时以主树那份为底，本卡只带离开确认这一层 |
| **T4** | 帖子选项三组：谁能回复和引用（四档单选）+ 先审后放开关 + 同时分享到 | `pages/publish/index.vue` + 契约 | **契约无字段**，`Visibility` 只有可见范围 ⇒ 必须后端先加 `replyQuoters`/`requireApproval`，前端不得先做假开关 |
| **T5** | 搜索：输入即联想（话题词 + 用户行带关注钮）→ SERP 三档 热门/最新/用户 → 筛选面板 | `pages/search/index.vue` | `/search/contents` 只收 `q`（`kind/from/to` 是**有意删掉**的，见 b3aa424f）⇒ "最新"档需要后端加 sort 参数；用户联想需要 `/search/users`（现无） |
| **T6** | 通知分类 chips 6 档 | `pages/notifications/index.vue:22` | `listNotifications` 已支持 `category` ⇒ **纯前端可闭环**，性价比最高 |
| **T7** | 主页 4 分段（串文/回复/影音/转发）+ 空账号任务清单 + 门槛式引导 | `pages/profile/index.vue`, `pages/user-profile/index.vue` | `/users/{id}/contents` 只有 cursor/limit ⇒ 回复/影音/转发三档要后端加分流参数。**更正我这行原先写的"任务清单需要关注数/帖子数读数（已有）"——没有，实测**：契约全篇 grep `ollower\|ollowingCount` 只命中 `FollowState.following: boolean` 一处；`JooqFollowRepository` 无任何 count 方法（`grep -n "count"` 0 命中）；`/users/{id}/contents` 响应只有 `items + hasMore`，没有 total；也没有 `bio`/头像 URL 字段（`pages/user-profile/index.vue` 现在能拿到的只有 昵称/handle/关注态/内容列表）。⇒ 规格 §8 那串「请完善你的主页 · 剩余 3」（签名/首帖/关注 N 人/头像）**每一项都缺一个读数**，要先立一张"主页头档"读侧（三项计数 + 签名头像，纯读侧聚合，理论上不需要迁移），而这是一张后端卡，**且主树并行流此刻正脏着 `packages/api-contract/openapi.yaml` + `feige-social` 7 个文件** ⇒ 现在开必撞车，等他们落一次提交再动（见 `merge-coordination-20261005.md`）。成效分析那张 100 粉门槛卡同理：先有粉丝数才谈得上门槛 |
| **T8** | 帖子 `···` 菜单 9 项按本仓语义收敛（收藏/不看/举报/复制已有一部分） | `pages/feed/index.vue`、`pages/favorites/index.vue` | **先纠一条我早先的误判**：`favorites/index.vue:275` 用 `FavoriteItem.id` 调 `DELETE /reactions/{id}` **不是 bug**——`FavoriteApplicationService:151/205` 造 `FavoriteItemView` 时第一位放的就是 `reaction.reactionId()`（`favorite_item` 表本身没有 id 列，PK 是 `(folder_id,target_type,content_id)`），且 `cancelById` 不按 kind 过滤、`revoke` 里成对调 `unregisterFavoriteItem`。契约不给 `/favorites/.../items` 开 DELETE 是**设计如此**。**真正的缺陷是另一条（2026-10-05 一次性真库探针已坐实；读数 + surefire 产物 + 结论见 `audit-evidence/favorites-folder-move-20261005/`，探针已删、不留红测在链上）**：`uk_reaction (account_id,target_type,target_id,kind)` **不含 folder_id**，而 `favorite_item` PK 含 folder_id ⇒ 把同一目标先后收藏到 A、B 两夹时走"幂等重放 + 补登记"，实测 **2 行条目 / 1 条事实**；取消收藏（唯一入口 `DELETE /reactions/{id}` → `cancelById` → `revoke`）只删 **1 行** ⇒ **残留 1 行孤儿条目**，再点取消返回 `false`（事实已撤、`findByTargetAndActor` 取不到 active 行），`existsInFolder(残留夹)=false` —— **这行再也删不掉**。**先前静态推断的方位错了，按实测纠正**：假设是"事实仍属旧夹 A ⇒ 删 A 留 B"，真库回读到的 folderId 是 **B**（于是删 B、**孤儿落在 A**）；成因是 `FOLDER_ID` 根本不是列，而是 `JooqReactionRepository` 里的相关子查询 `(select i.folder_id from favorite_item i join favorite_folder f … where i.content_id = ? limit 1)` ⇒ **`limit 1` 无 `order by` ⇒ 归属不确定**，同一份数据两次读可归到不同夹、删哪行也随之不定，这条不确定性比残留本身更危险，修法不能只盯"删干净"。用户可见症状（**由读数导出、非直接实测**，探针没走到 FolderView 那层）：`JooqFavoriteFolderRepository` 注释写明 item_count 无列、按 `favorite_item` 实时 COUNT ⇒ 残留行使该夹**计数 1 条但点进去看不到**。判据（要 Docker 起真库跑 `-Pintegration`，蓝本本轮已跑通）：收藏到 A→收藏到 B→断言 `favorite_item` **行数 == 1 且落在 B**、事实回读 `folderId == B` 且**重复读 20 次同值**（把"归属确定"钉死）→`revoke`→断言**行数 == 0** 且 `existsInFolder(B)==false`；同一序列必须在**改前 blob** 上跑出红作正对照（本轮已如此证过一次）。修法二选一：**A 移动语义**（无迁移、与现有 DB 不变量同向）——已有生效事实而其条目行不在请求夹时，先删该目标在其它夹的 `favorite_item` 行再登记请求夹，并给子查询补 `order by i.created_at desc`（或按 folder_id 精确定位）消除不确定归属，代价是"同一内容只属于一个夹"要写进契约文案；**B 多夹并存**（要迁移）——`uk_reaction` 加 folder_id、取消收藏按事实行精确删，代价是 `tally`/`publicCountable`/`existsInFolder`/`pageOfFolder` 的 join 条件全要跟着改，且 FAVORITE 不再是"一目标一事实"，通知扇出与计数语义要重判。**已拍板走 A（移动语义，2026-10-05 业主授权代拍；B 未选：要迁移且要重判 tally/通知扇出语义）**；两种都要连带回归 P1-N4 三轮修过的补登记路径（`JooqReactionRepository:119-122、137-139`）与 `SocialFixtures` 内存替身的行版本语义（替身与真库语义不同，见记忆「跨栈缺陷陷阱六条」）。**下手前提（2026-10-05 现读）**：并行流此刻正握着 `JooqReactionRepository` / `ReactionApplicationService` / `port/ReactionRepository` / `V2ReactionController(+Test)` / `SocialFixtures` 写**另一件事**（新增 `pageOfTarget` 互动明细读端，不是本修法），且在**他们当前工作树那份字节**上 `JooqReactionRepository:69–72` 的子查询仍 `limit 1` 无 `order by` ⇒ 根因没被顺手修掉，但也别在他们手上整片握着这四个文件时另开一版（两棵树同底、彼此的未提交面 git 互相看不见）；等他们落提交，先重跑 `conflict-forecast.mjs` 再动刀，读数量记在 `merge-coordination-20261005.md` §5。
  **落地情况（2026-10-05 本轮，A 已实现并真库验证）**：实测两树改动面**不压同一段基线行**——他们那五个反应文件的
  hunk 全是纯插入（`@@ -320,0`、`@@ -158,0`、`@@ -51,0`、`@@ -80,0`/`-124,0`，`SocialFixtures` 另有一处
  `@@ -147` 是 `NotificationApplicationService` 构造参数），我改的是 `FOLDER_ID`（:69–72）、`registerFavoriteItem`、
  `unregisterFavoriteItem` 与新增的 `deleteFavoriteItems`，逐条错开 ⇒ 可以下手。三处改动：① 登记前先清本人其它夹的
  同目标条目（移动语义，**必须**经 `favorite_folder.account_id` join 定位，`favorite_item` 没有所有者列，
  少这层就是越权删）；② 取消收藏改按"本人 + 该目标"全清而非按回读到的那一个夹清（顺带**自愈**修法上线前的孤儿），
  闸门从 `folderId == null` 换成 `kind().requiresFolder()`；③ `FOLDER_ID` 子查询补 `order by i.created_at desc,
  i.folder_id desc`。判据 `FavoriteFolderMoveIT`（真库 MySQL 8.4 + Testcontainers）6 例：改前红 3 条
  （`favorite_item` **2 行 / 1 条事实**、revoke 后**残留 1 行**、归属 20 次读不同值），改后 **6 例全绿**；
  两条 P1-N4 回归钉（重放补登记、复活回指定夹）改前改后都绿 ⇒ 没把旧修复改掉。
  SQL 形状单测 `JooqReactionRepositoryTest` 跟着语句序更新（多一条 DELETE：2→3、3→4、5→6），
  并加钉"清理语句带 `favorite_folder`/`account_id`/`folder_id <> ?`"，**12 例全绿**；
  `SocialFixtures` 内存替身同步走移动语义（`registerIntoFolder`），`feige-social` 44 例全绿。
  契约文案按 A 的代价补齐：`POST /api/v2/favorites/folders/{id}/items` 的 description 明写"同一目标只属于一个夹、
  换夹即迁移、重复收藏幂等、取消收藏清本人在该目标上的全部条目"（纯 description，`check-contract-sync.mjs` 退出 0）。
  ⚠ 登记一条**主树带来的**存量 flake：`JooqNotificationPreferenceGatewayTest.upsertReplacesMutedKindsOnly`
  在全量跑时红（`LIKE,MENTION` ↔ `MENTION,LIKE`，集合序依赖），单跑绿——已在**干净 HEAD 的临时树全量复现**，
  且泳道自基线起没碰过那两个文件（`git log d7f96837..HEAD -- <gateway 两文件>` 为空）⇒ 不是本卡引入，归 B9 那条链。
  复跑：`mvn -B -ntp -o -Pintegration -pl feige-bootstrap -am test -Dtest=FavoriteFolderMoveIT`。 |
| **T9** | 私信按规格收：收件箱/陌生消息两档 + 新消息=推荐人列表 + **"把串直接发给人"** | `pages/dm-list`, `pages/chat` | 已有 `/dm/conversations`、`/dm/messages`、`recall`、`read`；**陌生消息(requests) 无对应端点** |
| **T10** | 编辑器接入（路线 A/B/C 任选其一） | `apps/admin/src/v2/views/page-editor-v3`、`src/v2/lowcode/*`、契约 | 见 §1 代价表 |

**T4/T5/T7/T9 的接口缺口是硬的**：按本仓 AGENTS.md「未配置的外部能力必须显式降级或拒绝，不能伪装成功」，
这几张卡在契约补齐前只能做到"能看不能发"+ 明示降级文案，不能摆一个假开关。

## 3.1 第二遍实测（规格书 §14–§19）新增与修正的卡

新增卡按"本仓契约有没有对应字段"排序——前三条今天就能闭环，后三条要先立契约。

| 卡 | 内容 | 落点 | 后端事实 / 缺口 |
|---|---|---|---|
| **T11** | **撤销横幅三件套**：不可逆代价低的操作（不看 / 静音 / 隐藏）即时生效，页顶常驻"你已 X，`撤销`"横幅 + 指向设置的管理出口。**已做第一枚实例（2026-10-05，收藏面，链上 `7322974c`；落链后在链上字节重建产物复验过，见 `verification-20261004.txt` §9）**：`pages/favorites/index.vue` 的取消收藏原先弹 `showModal` 确认，改成**即时生效 + 常驻撤销横幅**，反向通道用既有 `POST /favorites/folders/{id}/items` 同夹重放；横幅记下**目标夹**而不是"当前视图"，所以退回夹列表、换进别的夹之后仍可撤销，撤销失败则把错误讲在横幅上并保留入口。⇒ **这不等于 T8 修好**：本卡的撤销永远回到**同一个夹**，正好绕开 T8 那条"换夹留孤儿"，两卡各自的口径别再混。剩下没做的：**feed/notifications 侧的触发点**（`pages/feed/index.vue`、`pages/notifications/index.vue` 此刻都在并行流的未提交改动里，见 `merge-coordination-20261005.md`）；"不看/静音"这类**本仓没有对应端点**（全仓无 block/mute/restrict 路由）⇒ 不给假入口。 | `pages/favorites/index.vue`（已做）、`pages/feed`、`pages/notifications` | 退订（`mutedKinds`，见 `/api/v2/notifications/unsubscribe`）与收藏/取消收藏（`DELETE /reactions/{id}` 走 `cancelById`）都是可回滚写 ⇒ 纯前端能闭环；**但"撤销"要求反向调用可重放**，而 T8 那条"换夹收藏留孤儿条目"正是重放语义不完整的实例，两卡要一起收 |
| **T12** | 举报面板对齐语义档：理由逐条整行 + **声明"你的举报是匿名的"** + 安全兜底话 + "升级到举报这个人" | `pages/feed/index.vue` 的 `···` → 新 `FeigeReportSheet.vue` | 契约已有 `POST /api/v2/contents/{id}/reports`，`reason` 枚举 **8 档**（PORN/VIOLENCE/POLITICAL/ADVERTISEMENT/HARASSMENT/PRIVACY_LEAK/FRAUD/OTHER）+ `detail` ≤1000（领域 500 码点）。Threads 的 10 档里 **自杀自残 / 机器人假帐户 / 虚假信息 / 侵犯知识产权 / 只是不喜欢** 五档无对应值 ⇒ 前端先按现有 8 档渲染并**显式合并**（不要摆一个提交后被 400 拒掉的选项）；扩枚举是后端卡 |
| **T13** | 楼主徽标：被作者认可的回复用**文字徽标"原作者赞过"**而不是把赞高亮 | `pages/content-detail/index.vue` 回复行 | **契约无此读数**（`Comment` 不带 authorLiked 之类字段）⇒ 缺"该回复是否被帖子作者赞过"；不补字段就不做，别用"作者头像+红心"猜 |
| **T14** | 计数可见性：**按帖**隐藏获赞/浏览/转发/分享数（默认关，仅自隐藏） | `pages/feed`、`pages/content-detail`、`pages/profile` + 契约 + 管理端 | 全仓 grep `spoiler|altText|shareCount|hiddenWord|authorLiked` = **0 命中**；`Content.stats` 只有 reaction/reply/repost/view 计数，**没有可见性开关字段** ⇒ 硬缺口，需要 `statsVisibility` 一类字段 + V2x 迁移 |
| **T15** | 关键词影子隐藏：命中词的内容**仅发布者本人可见**（不是公开屏蔽） | `server-v2` 审核策略 + 管理端配置页 + 契约 | 现无 `hiddenWords` 端点，`mutedKinds` 只管**通知类型**（且 REPORT/DIRECT_MESSAGE/SYSTEM 不可退订）⇒ 这是策略层新能力，且必须能声明"他人视角不可见"；做成公开屏蔽就等于没抄到判断 |

**对既有卡的修正（实测推翻了规划里的三处假设）**

- **T3**：工具条不是"9 键恒在"——**附件/投票/音乐三态各自收键**（有媒体剩 4 键、有投票剩 3 键、有音乐剩 5 键），且被收的键是**从渲染里消失而不是 disabled**。发布器要落一张互斥矩阵（媒体⊥{动图,投票,引用,附加文字}；投票⊥{媒体,音乐,引用,附加文字}；音乐⊥{动图,投票,引用}），照 §14 那张表实现，否则用户点到一半才发现不能共存。
  另：表情键盘实测 **1848 格 / 8 类 / 42×42 / 6 列 / 搜索 + "找不到表情"空态**，分类头不吸顶（我们该吸顶）；`附加文字` 的 B/I/U/S 之外第五键实测是**高亮**，且其可访问名未本地化——文案我们自己出。
- **T4**：`预设发布时间` 在网页端**是死键**（`cursor:not-allowed`，填了正文也不亮），所以"定时发布"**没有对标可抄**，别把它当成"对标 Threads"来讲；要做就是自己的需求，得单独立契约。
  `帖子选项` 的对标结论更硬：单选**点完即收起且跨帖持久**（账号级默认），开关**不收起面板** ⇒ 我们的设置页要做"即时保存 + 不关闭"，这一点 T6 已按此实现（`notifications` 的 chips 与开关分离）。
  跨端同步那条要抄的是**两档同意**（只分享一次 / 始终分享），而不是一个 toggle。
- **T5**：搜索筛选实测**只有 3 项**（该日期之后 / 该日期之前 / 来自主页…），且**点一项立即生效并在搜索框下生成可撤 chip**（日期 chip 默认落今天、作者 chip 里直接嵌输入框）——不是"填完再提交"的表单。
  我们 `/search/contents` 的 `kind/from/to` 是被有意删掉的（b3aa424f），所以**这 3 项里"日期两档"要后端重新收参数**、"来自主页"需要 `authorId` 之类过滤；前端可先做 chip 交互骨架并显式标注"该筛选未生效于服务端"是不行的——要么接上，要么不给这个键。
- **T9**：陌生消息档在 Threads 带**三条硬约束**（限条数、禁照片/视频/链接、由收件人决定是否入箱）。我们既无 requests 端点，就必须三条一起设计，不能只抄"收件箱 / 陌生消息"两个入口的形状。

## 4. 每张卡的验证判据（沿用本轮已跑通的这套）
先写红测（新用例必须先红）→ 实现 → 页面 spec 全绿 → 全量 `vitest`（存量红必须在回退到母本后红点逐字相同才算存量）→
`vue-tsc` 只看本次文件 0 error → `eslint` → `taro build --type weapp` **Compiled successfully** →
**产物回看**：`v-for` 节点的 class/中文落在页面 JS 的转义形态、`CONTENT_PATHS` 在 `common.js`，
探针要带一条"不存在的类名必须判假"的阳性对照（本轮 `ui-lookback.mjs`，14/14）。
微信真机仍需另行验证；**H5 这一层本轮补上了"编得出来 + 产物对得上"的判据**（`h5-lookback.mjs` 分母 16 红 0，
`rpx→rem` 因子在两份产物间中位 40.000000 处处一致，四张卡的关键口径与两段文案都在 H5 侧在场，
读数与三条量具自伤见 `verification-20261004.txt` §11）——但 H5 **没有跑起来点过**，浏览器里的真实渲染与手势仍未验。`@tarojs/taro-h5` 的 `showModal` 没有 `editable`（实测 `modal.js` 0 处 input/textarea），
凡依赖可编辑弹窗的能力在 H5 必须显式不提供（本轮转发的引用档就是这么处理的）。

## 5. 明确不做

- 不逐像素搬 Threads 的外观、图标、文案、素材（备案站侵权风险落在你自己身上）。
- 不为了"可配"把论坛结构塞进静态块渲染器（路线 C 的成本会在 T10 才暴露，届时再决定）。
- 不在后端没有字段时摆假开关、假倒计时、假"已发送"。
