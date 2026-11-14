# F3-mini-p3 shared 组件 + 订阅/任务/话题/个人主页 逐行审查报告（L1）

> 审查范围：`apps/mini-program/src/v2/pages`（shared/ + subscribe-manage/ + tasks/ + topic-feed/ + topics/ + user-profile/），38 文件 / 6,761 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线；1–3 校。**

## 1. 结论摘要

- 覆盖：清单 38 文件，完整读 38，部分读 0，未读 0（合计 6,761 行全部读到末行）。
- 发现：P0 0 / P1 0 / P2 3 / P3 5；A 7 / B 1 / C 0。
- 一句话判断：本切片整体质量高（三态/失败降级/代际守卫/防连点/错误码文案体系完备），**不阻断上线**；3 条 P2 均为体验层（下拉转圈卡死、错误码匹配错位、切换筛选白屏），可随下个迭代修。

## 2. 最致命的 3 条

1. **F3-mini-p3-P2-001** `apps/mini-program/src/v2/pages/tasks/index.config.ts:3`：页面声明 `enablePullDownRefresh: true`，但 `tasks/index.vue:52-53` 从未注册 `usePullDownRefresh`、也从不调 `Taro.stopPullDownRefresh()`（全仓 grep 佐证）。微信端用户下拉后刷新头空转，既不刷新也不收。
2. **F3-mini-p3-P2-002** `apps/mini-program/src/v2/pages/shared/FeigeAddressPicker.vue:368-373`：`saveErrorTextOf` 对**展示文案**做 `text.includes('QUOTA_EXCEEDED')`/`includes('CONFLICT')`——信封命中时 `errorTextOf` 返回的是服务端人话 message，稳定错误码在 `V2ApiError.code` 上，这两个专属提示分支永远不会命中；地址簿超 50 条/并发冲突时用户只看到通用保存失败。
3. **F3-mini-p3-P2-003** `apps/mini-program/src/v2/pages/shared/NotificationsPanel.vue:525-528`（配合 315-318）：点「只看未读」开关走非 silent 的 `load()`，已渲染的 20 条列表被整页 spinner 替换成白屏；弱网下秒级空窗。同类 `switchCategory` 也走 `load()`。

## 3. 逻辑正确性判读

- **状态机**：本切片无订单/支付状态机；内容状态标签（PENDING_REVIEW/REMOVED 等）一律走共享 `content-status`，与 feed/详情同口径（topic-feed:44、user-profile:93 一致）。举报回执 `RECEIVED` vs 其它如实分文案，不谎报（user-profile:261）。
- **并发/幂等**：写操作均有 submitting/working/busy 守卫；列表加载全部带 `loadGeneration` 代际守卫，切类目/切筛选的在途旧响应不污染新列表（NotificationsPanel:232-234,330; topic-feed:125,131）。`markAll` 双源 `Promise.all` 后按 `markedCount` 扣减，失败 toast 不提前翻状态。
- **金额账务**：仅 user-profile:390-395 价签展示，`Math.floor(minor/100)` + 整数分拼接，无浮点；`page-utils.formatMoney/parseYuanToMinor` 整数分运算、拒收三位小数，测试钉住旧浮点写法的错处（page-utils.spec.ts:241-248）。无金额写路径。
- **租户/越权**：本切片全部为已登录用户的自助读/写；管理待办入口纯前端 `can()` 能力显隐（NotificationsPanel:664），前端隐藏≠权限，后端二次校验不在本切片（属后端切片）。拉黑确认框带后果说明，不夸大"内容互不可见"（user-profile:128 注释如实写 DM 作用域 v1）。
- **失败态/降级**：本切片整体纪律很好——平台流失败不拖垮社交流（NotificationsPanel:331-336）；橱窗/计数/好评率 allSettled 静默降级（user-profile:324-346）；订阅配置失败绝不伪装"暂未开通"（subscribe-manage:127-132）；分享无 origin 时明说"暂不可用"不复制死链（topic-feed:219-224）。未发现"伪装成功"。
- **契约一致性**：举报原因 8 项、表态 5 档均按共享枚举与后端对齐；reaction 配置失败不写缓存、可下次重试（reaction-kinds.ts:49-55）。未能确认：`TopicSummary.contentCount` 是否契约 required（见 P3-003）。
- **可观测性**：错误一律上屏服务端文案/traceId 经 `diagnosticOf` 可取；`markRead` 失败静默是有注释的产品决策（NotificationsPanel:425-426）。

## 4. 功能完备性缺口

本切片为展示/交互层，**无阻断性缺口**。3 条 P2 均不阻断上线做生意，建议下个迭代内修（合计约 1.5 人日）：
- P2-001 任务页下拉接线（0.5 人日）
- P2-002 地址簿错误码改判 `V2ApiError.code`（0.5 人日）
- P2-003 通知筛选改 silent load（0.5 人日）

P3 5 条可随日常维护带掉。

## 5. findings 明细

见 `F3-mini-p3-findings.csv`（8 条：P2×3、P3×5；A×7、B×1）。要点：
- F3-mini-p3-P2-001 tasks 下拉无处理器（A）
- F3-mini-p3-P2-002 地址簿错误码匹配错位（A）
- F3-mini-p3-P2-003 通知筛选整页白屏（A）
- F3-mini-p3-P3-001 通知胶囊 REPLY/FOLLOW/DM 文案非响应式（A）
- F3-mini-p3-P3-002 任务未知 code 兜底成"交易"（A）
- F3-mini-p3-P3-003 topics contentCount 未判 undefined（B：待契约确认）
- F3-mini-p3-P3-004 订阅重授权无 catch（A）
- F3-mini-p3-P3-005 用户主页橱窗封面取链串行（A）

## 6. 覆盖账本摘要

38/38 文件完整读至末行，无部分读、无未读。详见 `F3-mini-p3-ledger.csv`。

## 7. 旧结论复核

本切片文件内注释多处自称修过的历史缺陷，逐条回读成立：
- 通知"类目空+hasMore 死路"（P1-11）：load() 保 success（NotificationsPanel.vue:358-360），spec 两例钉住（NotificationsPanel.spec.ts:64-106）——**成立**。
- 下拉刷新被 5 秒读缓存吞掉（P2-8）：两处均 `skipCache:true` 且测试钉住参数（topic-feed:128; topics:65）——**成立**。
- reaction 配置失败不写缓存（P3-7）：reaction-kinds.ts:49-55 inflight 清空可重试，spec:67-79 钉住——**成立**。
- 举报结果通知自己把结论说完（PMX-P1-12）：decisionReason 渲染 + route 跳转 + 历史行无 route 不猜落地页——**成立**。

## 8. 死代码与半成品清单

**无死代码文件**。grep 证据：
- 5 个页面全部注册于 `apps/mini-program/src/app.config.ts:24,25,33,47,53`；入口：topics/topic-feed 由 feed 页进入（feed/index.vue），user-profile 由 content-detail/search/follows/secondhand-order 多处进入，subscribe-manage 由 profile/index.vue:139 进入，tasks 由 growth/index.vue:170 进入。
- shared 组件全部有真实宿主：FeigeAddressPicker 被 errand-publish/listing-publish/secondhand-order 引用（3 处），ReactionPanel 被 feed/content-detail 引用，OnboardingGuide 被 feed/index.vue:34 挂载。
- `report-reasons.ts`/`report-guard.ts`/`hidden-contents.ts`/`reactions.ts`/`reaction-kinds.ts` 均被本切片及 feed/content-detail 引用（举报向导在他切片，本切片只消费枚举）。

## 9. 本次审不出结论的问题

- 通知行内「关注」按钮无防重（NotificationsPanel.vue:103-110）：弱网连点是否会造成两次 setFollow 写、服务端幂等是否兜底，需真机弱网复测（归 L3）。
- 微信订阅消息 `requestSubscribe` 在真实微信容器内的 reject 形状（用户拒绝 vs 网络失败）未真机验证，P3-004 的影响面待 L3 确认。
- `TopicSummary.contentCount` 是否契约 required，需查 openapi.yaml（B 类）。
- weapp 原生下拉刷新在 tasks 页的实际表现（刷新头是否真的不收）需真机验证；按 weapp 机制推断为缺陷。

## 10. 自检

- 抽 3 条 finding 回读源码核对：
  1. P2-001：`tasks/index.config.ts:3` 原文 `enablePullDownRefresh: true,` ✓；`tasks/index.vue:52` 仅 `import { onMounted, ref } from 'vue'`，grep 全仓 usePullDownRefresh 列表无本页 ✓。
  2. P2-002：`FeigeAddressPicker.vue:370` 原文 `if (text.includes('QUOTA_EXCEEDED')) return t(...)`，text 来自 `errorTextOf(cause, ...)`（:369），信封命中时为 `error.message` ✓。
  3. P3-001：`NotificationsPanel.vue:175/177/178` 确为 `REPLY: t(...)` 静态绑定，:174 等为 getter ✓。
- ledger 行数与 inventory 38 行一一对应（已逐行核对文件清单）。
- 未出现"读目录当读文件"：38 个文件均实际 Read 至末行。
