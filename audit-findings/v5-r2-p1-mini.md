# V5-R2 交叉复审报告 — P1 批次小程序侧（第五轮 · 只读复审）

- **复审对象**: `git show 08313ff -- apps/mini-program`（组局付费加入 / 活动核销码 / AI 聊天增强 / 课表今日高亮与冲突检测 / 二手发货单号 / config 清单），28 文件 +1993/-147
- **审查人**: Taro/Vue3 资深审查（第五轮交叉复审 · R2-P1-mini）
- **方法**: 逐文件 diff + 全文上下文精读；后端契约交叉核对（PaymentServiceImpl / PartyServiceImpl / SignUpServiceImpl / ActivityController / SecondhandServiceImpl）；新增 spec 抽样精读 7 份并**本地实跑**（9 文件 96 用例全绿，1.07s）
- **定性**: P0=阻断/安全，P1=主要功能缺陷，P2=功能/体验缺陷（含资金链路死角），P3=轻微/一致性/健壮性

---

## 一、专项核查结论

### 1. party-detail 支付加入（package_trade/pages/party-detail）

| 核查项 | 结论 |
|---|---|
| 支付取消/失败状态复位 | **PASS** — `acting` 在 `finally` 复位；`requestPayment` cancel 经 `errMsg.includes('cancel')` 识别并单独文案；可立即重试 |
| 轮询超时后 joinParty 兜底提示 | **缺陷 F1/F3** — 有提示但语义误导；且"已 PAID 未加入"用户存在 UI 死循环（见下） |
| isVirtualPayResult 分支参数完整性 | **基本 PASS** — 两分支均传齐 timeStamp/nonceStr/pkg/signType/paySign，virtual 另有 mode/currency；但 virtual 分支无参数预校验（F5） |
| 与"已加入"互斥渲染 | **PASS** — v-if 链 `!isActive → isCreator → joined → isFull → join`，joined 优先于满员；`/v1/party/{id}/joined` 查询失败按未加入处理、后端 joinParty 兜底校验 |
| 轮询缓存 | **PASS** — `paymentApi.queryStatus` 带 `skipCache: true`（core.ts GET 10s TTL 不会吞回调状态）；金额服务端报价、客户端不可篡改 ✅ |

**F1 (P2) 已支付未加入的用户在 UI 上无路可走（与后端幂等语义不匹配）**
- 位置: `apps/mini-program/src/package_trade/pages/party-detail/index.vue:161-167, 191-202`
- 链路: 用户支付成功 → 9s 轮询超时（`PAY_POLL_MAX_TIMES=6 × 1.5s`）→ 提示"需完成支付后才能加入组局"返回。此后重试 `handleJoin` **永远先走 `paymentApi.create`**，而后端 `quotePartyPayment`（PaymentServiceImpl.java:1603-1609）对已有 PAID 记录直接抛 `ORDER_ALREADY_PAID "已支付过该组局报名费，请直接加入"`——toast 完 return，**永远到不了 `partyApi.join`**。代码注释声称的兜底（"稍后重试 join 仍可凭 PAID 记录放行"）在 UI 层不成立：不存在任何绕过 create 直达 join 的路径。回调履约（fulfillBusinessOrder → joinParty）是唯一安全网；若回调履约被永久业务拒绝（满员/关闭，后端仅告警不重试、走人工退款 SOP），已扣款用户在前端陷入"重试→报错"死循环。
- 建议: catch 中识别 ORDER_ALREADY_PAID（错误码或文案）后直接调用 `partyApi.join(id)` 放行；或 join 按钮旁提供"我已支付，直接加入"入口。

**F3 (P3) 轮询超时文案误导**: `requestPayment` 已 success、仅回调未达时提示"需完成支付后才能加入组局"——用户实际已扣款。应改为"支付确认中，请稍后重试/稍后在已加入状态查看"。

**F4 (P3) PaymentBizType 类型漂移被断言掩盖**: `payment.ts:48` 联合类型未新增 `'PARTY'`，调用处 `'PARTY' as PaymentBizType` 绕过——运行时正确但契约失真，后续维护者无法从类型发现 PARTY 通道。

**F5 (P3) virtual 分支无参数预校验**: wx 分支有四参数非空校验（index.vue:224），virtual 分支缺参时直接发起 `requestVirtualPayment` 靠 fail 回调兜底，报错不友好。

### 2. activity-verify 核销页（package_misc/pages/activity-verify/index.vue，新增）

| 核查项 | 结论 |
|---|---|
| 连续核销输入清空/焦点 | 清空 ✅（成功后 `code=''`，失败保留便于重试）；**焦点缺陷 F7** |
| 错码/重复核销错误区分 | **PASS** — 服务端文案明确区分：`核销码无效，请确认用户出示的签到码`(NOT_FOUND) vs `该核销码已核销，请勿重复核销`(CONFLICT，含 CAS 防并发双核)；前端原样透出到错误卡片 |
| 组织者身份判断依据 | **PASS（服务端权威）** — 前端不做本地 ownerId 判断、无可伪造视角；后端 `verifyByCode` 以 `activity.getOwnerId()`（DB）+ `SecurityUtils.isAdmin()` 判权，附 `@RateLimit(30/min)`。入口问题见 F2 |
| 结果列表泄露他人手机号 | **PASS** — `VerifyResultVO` 仅 userId/name/checkedInTime/checkedInCount；SignUpInfo.phone 有 @JsonIgnore，participants 端点 S8/A-5 脱敏口径未回退 |
| 计数展示 | **缺陷 F6** |

**F2 (P2) 组织者核销入口仅存在于"已报名"块内，未报名的组织者无任何 UI 入口**
- 全仓唯一入口: `sign-up/index.vue:85-89` 的"我是组织者 · 核销签到"按钮，位于 `v-else-if="hasSignedUp"` 块内。组织者本人未报名自己的活动（常态）时，核销页不可达；workaround 是组织者给自己报名（额外占一个名额，荒谬）。后端权限与服务端核销能力均正常，纯入口缺陷。建议把 isOwner 入口提升到 content 层（不依赖 hasSignedUp）。

**F6 (P3) 已核销计数初始渲染空**: `checkedInCount = ref<number|null>(null)`，头部模板 `{{ checkedInCount }}` 首屏渲染为"已核销  人"（无数字）。应 `checkedInCount ?? 0`。

**F7 (P3) 连续核销未重聚焦点**: 成功清空后无 `focus` 属性/编程聚焦，核销下一位需再点输入框（现场连续核销场景摩擦）。

**F8 (P3, 后端关联) verify 端点未调 `ensureActivitySchool(activityId)`**: 同文件 checkIn/mySignUp/participants 均有校内校验，verify 端点（ActivityController.java:223-247）缺失—— ownerId 判权仍兜底，属纵深防御不一致。

### 3. sign-up 签到码卡片（package_misc/pages/sign-up/index.vue）

| 核查项 | 结论 |
|---|---|
| 码展示条件（仅本人报名+本人查看） | **PASS** — 卡片在 `hasSignedUp` 块内且依赖 `activityApi.mySignUp`（GET /my-signup，JWT 本人记录）；存量记录后端懒生成；无任何本地存储/共享路径泄露 verifyCode |
| "向组织者出示"引导 | **PASS** — 卡片常驻提示 + `handleCheckIn` 拦截弹 modal 出码（有码时不再发无码 check-in 请求，与服务端拒绝语义一致） |
| 已核销态 | **PASS（含瑕疵 F9）** — `state===1` 显示"已核销签到 · 时间"并隐藏签到引导按钮 |

**F9 (P3)**: 无码存量记录 `state=1`（历史上已自签）时，普通"活动签到"按钮仍显示（`v-else-if="!myInfo || !myInfo.verifyCode"` 不排除已签态），点击由服务端 CAS 拒绝——以报错代替按钮隐藏。

### 4. ai-chat（package_ai/pages/ai-chat）

| 核查项 | 结论 |
|---|---|
| 停止生成 abort 后 SSE 残留 | **PASS** — WX 端 `task.abort()` 使 `await task` reject，chunk 回调同步处理、无竞态；残留半行 buffer 仅在成功路径 flush（index.vue:527-531），abort 后 pending 行丢弃 = 符合"停止"预期；H5 端 AbortError 同口径 |
| 半条 Markdown 渲染兜底 | **PASS** — 未闭合围栏吃到结尾当代码块（markdown.ts:56-69）、未闭合 `**`/反引号字面展示（spec 显式断言）；停止后追加"（已停止生成）"纯文本 |
| 重新生成期间禁用完整性 | **PASS** — send（thinking 短路 + 按钮切换为停止）、onNewSession/onSelectSession/onDeleteSession 全部 thinking 拦截；操作区对生成中末条隐藏；`@tap="onNewSession()"` 修正了事件对象误入 silent 参数的隐患；均有 spec 断言 |
| 复制裁剪/失败处理 | **缺陷 F10** |
| 余额胶囊刷新时机 | **缺陷 F11** |
| markdown.ts 健壮性 | **PASS（含性能注记 F12）** — 逐行状态机零递归（无超深嵌套风险）；超长行 parseInline 线性；未闭合标记不丢字；memo 键=完整原文（未闭合状态天然含于键内，不会串态） |
| 流式全量重解析性能 | **注记 F12 (P3)** |

**F10 (P3) copyMessage 无 fail 回调、无长度上限**（index.vue:315-321）: `Taro.setClipboardData({ data, success })` 失败（部分平台超长内容会失败）时无任何反馈，用户点"复制"无响应。建议补 fail 分支与超长截断/降级。

**F11 (P3) 余额胶囊刷新时机不全**: 仅 onMounted + 每次回复 finally 后刷新；从充值页返回（`goRecharge` → 充值 → back）无 `useDidShow` 刷新，胶囊滞留旧值；未登录时永久显示"余额..."占位。

**F12 (P3) 流式渲染性能与列表序号**: ① 每 chunk 全量重解析为 O(n²) 总开销，`blockCache` 把每个流式中间态都入缓存（长回复上百条目、到 200 整表 clear）——memo 只对历史消息重渲染有效，流式期间纯内存churn，万字符级回复低端机可能掉帧（建议流式期间只解析、结束后才入缓存，或对末段做增量）；② 有序列表渲染 `${li + 1}.` 重新编号，`3)` 起始的列表会显示成 `1.`（OL_RE 支持任意起始但渲染丢弃原序号）；③ `mdPlainText` 生产未使用（仅 spec 引用，轻微死代码）。

### 5. schedule 今日高亮 + 冲突检测（package_schedule）

| 核查项 | 结论 |
|---|---|
| 时区 | **注记 F13 (P3)** — `new Date()` 客户端本地时间，未锚定 Asia/Shanghai；设备时区非 +8（海外机型）时今日列/当前节次/周次整体偏移。校园场景多数可接受，建议至少注释声明口径 |
| 60s 定时器清理 | **PASS** — `todayTimer` 于 `onUnmounted` clearInterval；注：useDidHide 不暂停（后台页面持续空转，电量微损） |
| 跨周/无课日渲染 | **PASS** — `isCurrentWeekView` 门控（翻周即灭今日高亮/节次高亮，spec 断言）；无课日仅底色差异；跨午夜场景 60s 内自愈 |
| 冲突检测边界 | **PASS（含 F14 注记）** — `intervalOverlap` 双端闭区间，spec 覆盖 8/16 边界重叠、节次倒置规范化、周次缺省=不限必冲突、end<start 跳过 |
| 高亮存储联动 | **PASS** — `feige-time-schedule:<uid>` 键与 settings 页 `STORAGE_PREFIX` 一致；useDidShow 重读 |

**F13 (P3) 时区 + 定时器**: 见上表。

**F14 (P3) 周次模型与描述不一致**: ① 数据模型无单/双周标记，"单周课"按 1-15 连续区间参与冲突判定（保守误报，可强制添加，可接受的设计限制，但未在文案中说明）；② `describeConflict` 把 `startWeek/endWeek = null`（不限周次）显示为"第1-16周"，语义失真；③ 判定用 min/max 规范化节次但描述文案用原始顺序（倒置输入显示"第6-5节"）；④ `add/index.vue` 提交侧 `startWeek>endWeek` 既不拦截也不规范化（与 conflict.ts 判定口径不一致，脏数据入库）。

### 6. my-center 发货表单（package_trade/pages/secondhand/my-center.vue）

| 核查项 | 结论 |
|---|---|
| 单号校验与后端一致性 | **PASS** — 前端 `parseDeliveryNo`（trim+非空+≤64，无字符集正则）与后端 `markDelivered`（SecondhandServiceImpl.java:358-364，trim+非空+≤64，同样无字符集限制）逐条一致；输入框 maxlength=64 同步从 32 放宽 |
| 重复提交防护 | **基本 PASS（注记 F15）** — `confirmDialog` 先 `visible=false` 再回调，弹窗本身不会重入；连点竞态由后端"同单号幂等 + CAS 状态机"兜底 |
| 改价/擦亮/下架回归 | **PASS** — bump/price/offShelf 路径未动；删除的 shippedFlags/auth 依赖确认无残留引用（本地实跑 + 类型检查通过）；`isShipped` 从"sold tab + 本地标记"改为"全局 + deliveryNo 真数据源"，买家侧 badge/运单号行为为预期增强 |
| localStorage 过渡方案清理 | **PASS** — FlagStorage/markShipped/loadShippedFlags 整链删除，utils 同步精简 |

**F15 (P3) 乐观时间戳为 UTC**: `item.deliveredTime = new Date().toISOString()`（UTC），`formatShortTime` 直接截取展示 → 刚标记发货时卡片时间早 8 小时，直到下次拉取才被服务端 LocalDateTime 纠正。建议乐观值本地格式化或不做 deliveredTime 乐观赋值。另：卡片级无 busy 态，连点双发（后端幂等兜底，同降价弹窗既有模式）。

### 7. 通用一致性 + spec 真实性

- **config 双清单**: `config/index.ts` 与 `src/app.config.ts` 均新增 `pages/activity-verify/index`，分包（package_misc）一致 ✅（check-api-route-sync 类门禁覆盖范围外，但两处手工同步无误）。
- **新页面框架一致性**: activity-verify 有 loading/空参 toast/错误卡片，无触底场景（表单页合理）；**F16 (P3)**: 全局 `enablePullDownRefresh: true` 下未处理 `usePullDownRefresh/stopPullDownRefresh`，下拉后转圈不消失（与多数 misc 页一致的既有欠账，非本批新引入的孤例）。
- **i18n**: 新文案（"在线支付后加入，平台代收"/"生成中，请先停止"/"已停止生成"等）未入 `packages/i18n/src/locales/*.json`；经查存量文案（"加入组局"/"活动签到"）同样未入——全模块依赖 vue-i18n key-fallback，属既有惯例而非本批新欠账，不计缺陷（动态模板串 key `t(\`...¥${fee}...\`)` 本就无法命中词条，多语言若将来启用需整体治理）。
- **spec 真实性抽查（抽 7 份精读 + 实跑）**: 全部为真实断言，无空转用例——
  1. `ai-chat/index.spec.ts`（254 行）: 真挂载组件 + 可注入 thenable SSE task，断言停止按钮切换/部分保留+标注/重生成 URL 携带同一 message+sessionId/气泡替换非追加/欢迎语无操作区——**高质量组件级测试**；
  2. `markdown.spec.ts`: 未闭合围栏/行内标记/嵌套标题/混排文档逐条断言解析产物；
  3. `today-info.spec.ts`: 星期口径/NaN 容错/三段合并排序/边界含起止时刻；
  4. `schedule/index.spec.ts`: 真挂载 + 存储注入，断言今日列恰好 1 列高亮、翻周即灭、节次窗口外不高亮；
  5. `conflict.spec.ts`: 边界重叠/倒置规范化/null=不限必冲突；
  6. `party-join.utils.spec.ts`: 费用解析/状态常量/描述截断（对齐 PAY_STATE）；
  7. `activity.spec.ts`: checkIn 携带 verifyCode 随 body、verify POST code 字段。
  本地实跑: `9 files / 96 tests passed`（含 order-console.utils.spec.ts 与 add/index.spec.ts 的弹窗流断言）。

---

## 二、缺陷清单汇总

| 编号 | 级别 | 模块 | 摘要 |
|---|---|---|---|
| F1 | **P2** | party-detail | 已 PAID 未加入用户 UI 死循环：create 被后端 ORDER_ALREADY_PAID 拒绝后无直达 joinParty 兜底，注释声称的兜底在 UI 层不成立 |
| F2 | **P2** | sign-up/activity-verify | 组织者核销入口仅在"已报名"块内，未报名的组织者无法进入核销页（workaround：给自己报名占名额） |
| F3 | P3 | party-detail | 轮询超时文案"需完成支付"对已扣款用户误导 |
| F4 | P3 | services/api/payment | PaymentBizType 未加 'PARTY'，`as` 断言掩盖类型漂移 |
| F5 | P3 | party-detail | virtual 支付分支缺参数预校验（wx 分支有） |
| F6 | P3 | activity-verify | checkedInCount 初始 null，头部渲染"已核销  人" |
| F7 | P3 | activity-verify | 连续核销清空后不重聚输入焦点 |
| F8 | P3 | 后端 ActivityController | verify 端点缺 ensureActivitySchool（同文件其他端点均有） |
| F9 | P3 | sign-up | 无码存量已签记录仍显示"活动签到"按钮（靠服务端报错兜底） |
| F10 | P3 | ai-chat | copyMessage 无 fail 回调、无长度上限，失败静默 |
| F11 | P3 | ai-chat | 余额胶囊充值返回不刷新（无 useDidShow）；未登录永久"余额..." |
| F12 | P3 | ai-chat/markdown | 流式 O(n²) 全量重解析 + 中间态全量入缓存；有序列表 li+1 重编号丢原序号；mdPlainText 生产未用 |
| F13 | P3 | schedule | 今日/节次/周次依赖客户端本地时区（未锚定 Asia/Shanghai）；定时器隐藏期不暂停 |
| F14 | P3 | schedule/add | 周次无单双周模型（保守误报）；describeConflict 把"不限周次"显示为"第1-16周"；倒置节次描述未规范化；提交侧 startWeek>endWeek 不拦截 |
| F15 | P3 | my-center | 乐观 deliveredTime 用 UTC ISO，展示早 8 小时直至刷新；卡片级连点双发（后端幂等兜底） |
| F16 | P3 | activity-verify | 全局 enablePullDownRefresh 下无 stopPullDownRefresh，下拉转圈不消失（既有惯例欠账） |

**正面确认（关键资金/安全面均守住）**: 支付取消复位可重试 ✅；金额服务端报价 + 轮询 skipCache ✅；互斥渲染状态机 ✅；核销码服务端权威鉴权 + 限流 + CAS + 错误区分 + 无手机号泄露 ✅；签到码仅本人 JWT 可见 + 出示引导 + 已核销态 ✅；停止生成双端 abort、残留丢弃正确、半条 Markdown 有兜底 ✅；重新生成期间全操作禁用 ✅；冲突检测闭区间边界正确且可强制添加 ✅；前后端单号校验逐条一致 ✅；config 双清单同步 ✅；测试为真实断言且 96/96 实跑通过 ✅。

---

**统计: 共 16 项 = P0×0 + P1×0 + P2×2（F1 组局支付 UI 死循环、F2 核销入口不可达） + P3×14；抽检 spec 7 份均真实断言，本地实跑 9 文件 96 用例全绿；资金安全面（金额服务端化、幂等、脱敏、鉴权限流）未发现 P0/P1 级问题。**
