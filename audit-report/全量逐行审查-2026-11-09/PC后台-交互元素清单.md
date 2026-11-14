# PC 后台 v2 交互元素清单（合并版）

> 合并来源：`parts/W1-18-交互清单.md`（F4-admin-trade）、`parts/W1-19p1-交互清单.md`、`parts/W1-19p2-交互清单.md`、`parts/F5-admin-sys-3-交互清单.md`、`parts/F5-admin-sys-4-交互清单.md`
> 口径：只读静态读码；不新造未审过元素。
> 列：页面路径 | 页面名 | 元素/按钮 | 交互 | 副作用（写什么数据） | 二次确认 | 权限/角色可见 | 异常态与兜底 | 缺陷编号
> ★ = 危险操作（发布全员公告/群发推送/角色授权/导出/退款/封禁/配置开关）

---

## 一、交易与资金域（W1-18）

### 1. secondhand/catalog.vue（二手商品管理）
来源 W1-18｜筛选：keyword 输入（回车/搜索按钮）、state radio、category select、学校/租户过滤（服务端按身份上下文，前端不传 tenantId）；el-pagination 分页。
- ★行操作-上架（ON_SALE）：POST 上架，**ElMessageBox.confirm 二次确认**，按状态 disabled，服务端 403 兜底。
- ★行操作-下架（OFF_SHELF）：POST 下架，confirm。
- ★行操作-封禁（BLOCK）：POST 封禁，confirm。
- 行操作-编辑（弹窗）：PATCH 商品。
- 金额：priceMinor 走 formatMoneyMinor。

### 2. secondhand/disputes.vue（二手仲裁）
来源 W1-18｜筛选 status/orderId。
- 行操作-受理（ACCEPT）：POST 受理。
- ★行操作-裁决（弹窗：赔偿金额+理由）：POST 裁决，**资金动作，二次确认+理由必填**。
- 行操作-关闭：POST 关闭。
- 终态不显示按钮；服务端 403 兜底。

### 3. secondhand/fee-snapshots.vue（费率快照）
来源 W1-18｜只读列表，无操作。

### 4. secondhand/review.vue（二手审核）
来源 W1-18｜筛选 state radio（REVIEWING 默认）/keyword/category。
- 行操作-通过（APPROVE）：POST 通过（轻量，直接调）。
- ★行操作-拒绝（REJECT，理由必填）：POST 拒绝，**ElMessageBox.confirm**。
- ★行操作-下架（TAKE_DOWN）：POST 下架，confirm。
- 无批量。

### 5. secondhand/settings.vue（二手设置）
来源 W1-18｜板块：佣金率、会员套餐表（增删行）、审核开关。
- ★保存：PUT 配置，**expectedVersion 乐观锁 + reason 必填**；保存后 toast 版本号+前端 reload；热生效由服务端 Supplier 保证。
- 默认值：佣金 5%、套餐默认 MONTHLY。

### 6. secondhand/user-profile.vue（用户二手资料）
来源 W1-18｜只读：二手资料/成交记录/积分流水。
- ★行操作-封禁/解封：POST，**confirm + reason**。

### 7. orders/index.vue（订单资金重页）★
来源 W1-18｜筛选 orderId/state/channel/时间范围/学校/租户。
- ★行操作-发货（SHIP）：POST，ElMessageBox。
- ★★行操作-强制退款（FORCE_REFUND，金额输入+OTP）：POST，**资金动作，OTP(MFA)+reason，ElMessageBox 二次确认**，submitting ref 锁。
- ★行操作-放款（RELEASE）：POST，ElMessageBox。
- ★行操作-仲裁裁决（ARBITRATION，弹窗）：POST，OTP+reason。
- ★行操作-关单（CLOSE）/强制完成/强制取消：POST，ElMessageBox。
- 权限：isOrderActionBlocked 按 channel（ERRAND/SECONDHAND）屏蔽不适用按钮；服务端 403 兜底。
- ★导出：CSV 前端 Blob，BOM 头（基于已加载页，不触发后端流式）。

### 8. trade/compensation-cases.vue（补偿案件）
来源 W1-18｜筛选 status/caseId。
- 行操作-受理（resolve approve/reject+note）：POST。
- ★行操作-红冲（reverse，选原事件）：POST 资金动作。
- ★行操作-重试退款（retryRefund）：POST，confirm。
- ★行操作-释放退款（releaseRefund，prompt reason）：POST。
- **缺陷：reverse/retry/release 都是资金动作，confirm 框未展示金额**（W1-18-002/003）。
- 409 并发就地刷新+"已被他人处置"。

### 9. trade/funds-ledger.vue（资金台账）
来源 W1-18｜只读：流水台账，筛选 eventType/方向/时间，无写操作。

### 10. riders/index.vue（骑手管理）
来源 W1-18｜筛选 状态/学校/keyword。
- 行操作-审核通过/拒绝：POST，approvalId(UUIDv7)+reason+confirm。
- ★行操作-暂停（suspendUntil 日期+reason）：POST。
- 行操作-恢复：POST。
- ★行操作-保证金调整：POST 资金动作，approvalId+reason+confirm。

### 11. riders/earnings.vue（骑手收益）
来源 W1-18｜只读：骑手收入明细/结算单。

### 12. errand/index.vue（跑腿订单）
来源 W1-18｜筛选 orderId/state/学校/骑手。
- ★行操作-改派：POST，approvalId+reason+confirm。
- ★行操作-取消：POST，同上。
- ★行操作-仲裁（弹窗）：POST 资金动作。
- ★行操作-放款：POST，同上。

### 13. errand/risk-appeals.vue（跑腿风险申诉）
来源 W1-18｜筛选 status。
- 行操作-裁决（UPHELD/OVERTURNED+conclusion 2~500 字）：POST。
- **缺陷：无 ElMessageBox 层二次确认（弹窗本身即确认，W1-18-007）**。

### 14. errand/settings.vue（跑腿设置）
来源 W1-18｜板块：已发布/待生效/草稿/历史。
- 操作-新建草稿（整存整取）：POST。
- ★操作-发布（approvalId+立即/定时）：POST。
- ★操作-回滚（toVersion+reason+approvalId）：POST。
- 操作-撤销待生效：POST。
- 发布后 toast 新版本；定时由服务端调度器切；默认值 defaultDraftForm() 32 格与后端 DEFAULTS 逐字对齐。

### 15. errand/sla-tasks.vue（SLA 任务）
来源 W1-18｜筛选 status/layer/kind。
- 行操作-关单（result 2~500 字 prompt）：POST。
- 开任务：折叠面板，orderId UUIDv7 校验。

### 16. errand/zones.vue（跑腿区域）
来源 W1-18｜筛选 campusId（UUIDv7 校验）。
- 操作-新建/编辑区域（campusId/name/openMinute/closeMinute/serviceable）：POST/PUT。
- 409 并发冲突刷新。

### 17. dashboard/index.vue（运营大盘）
来源 W1-18｜筛选时间窗（today/yesterday/last7/last30/custom）；7 张 totals 卡+3 张 derived 卡+trend/order/queue 图+6 队列跳转卡+覆盖矩阵；刷新/进大屏（45s 轮询）。**无写操作**。口径 from/to 本地自然日边界（含头不含尾）。

### 18. overview/index.vue（概览）
来源 W1-18｜同 dashboard 口径，今日速览+队列+快捷入口。**无写操作**。

### 19. operational-reports/index.vue（运营报表）
来源 W1-18｜筛选 7/30 天预设；Tab 用户增长/内容趋势/交易/留存。
- ★导出：每 Tab 一个 CSV 按钮（前端 Blob）。
- **无写操作**。口径 UTC 滚动窗口（**与 dashboard 不一致，W1-18-004**）。

### 20. rewards/index.vue（积分奖励）
来源 W1-18｜Tab 目录(catalog)/兑换(redemptions)，按权限键 growth.rewards/growth.redemptions 隐藏。
- 目录：新建/编辑弹窗、上下架（askReason prompt）。
- 兑换：核销（claimCode+reason）、撤销（askReason）。
- 无金额操作（积分制）。

### 21. approvals/index.vue（审批中心）★
来源 W1-18｜筛选 state/action；汇总卡 pendingCount。
- 操作-新建审批单（action/targetType/targetId/amountMinor/reason）：POST。
- 操作-详情抽屉/同意/拒绝（decision dialog）：POST。
- 资金：FORCE_REFUND/ARBITRATION_RULE 带金额。
- **缺陷：同意不要求意见（W1-18-011）**。

### 22. settings/campuses.vue（校区）
来源 W1-18｜新建/编辑校区（name/policy/经纬度）；★启停（confirm）。**权限：服务端 403 兜底（按钮恒可见）**。

### 23. settings/feed.vue（推荐流设置）
来源 W1-18｜★推荐模式三档（ON/OFF/COLD_START）radio，**reason 必填+乐观锁**；排序权重后端未登记，UI 已禁用。

### 24. settings/payment.vue（支付渠道）★
来源 W1-18｜只读状态 configured/missing/maskedValue。
- ★操作（权限 settings.payment.manage）：上传凭据（弹窗，材料只进不出）、启用/停用（confirm+reason prompt）。
- 无在线改密钥。

### 25. settings/switches.vue（功能开关）★
来源 W1-18｜**18 个开关+10 个数字项，reason 必填+expectedVersion 乐观锁**；热读（服务端 Supplier 每请求读）；默认值开关=1（开）。

### 26. settings/withdrawals.vue（提现审核资金重页）★
来源 W1-18｜筛选 state；**全局 MFA 输入框（顶部所有裁决共用）**。
- ★行操作-放款（complete，reason prompt+OTP）：POST。
- ★行操作-驳回（reject）：POST。
- ★行操作-确认到账（succeeded）/确认失败（failed）：POST。
- 状态闸：PENDING 才能 complete/reject；PAYOUT_ACCEPTED/STUCK 才能 confirmChannel。
- **缺陷：prompt 内未展示金额（W1-18-005）**。

---

## 二、内容/运营/系统域（W1-19p1）

### 27. access-policy/index.vue（学校访问策略）★
来源 W1-19p1｜7 元素。mode 单选(OFF/VERIFIED_ONLY/VERIFIED_SAME_SCHOOL)、理由 textarea、MFA otp 输入、保存/重置按钮。
- 写路径：保存→updateAccessPolicy(mode+expectedVersion+reason[+otp])。
- 保护：理由空拦前端；409 OPTIMISTIC_LOCK_CONFLICT 自动重读；成功后清空理由/otp（防审计串条）。

### 28. activities/index.vue（校园活动）
来源 W1-19p1｜约 18 元素。state 筛选下拉；新建对话框(title/capacity/ticketAmountMinor/startsAt/endsAt)；行编辑；行取消；现场签到；列表。
- ★写路径：createActivity、updateActivityCopy、**cancelActivity（同事务作废报名+退款）**、checkIn（幂等）。
- 保护：起期在过去本地拦；**取消有确认**；签到只对 SIGNED_UP 生效。

### 29. agreements/index.vue（协议政策）★
来源 W1-19p1｜约 10 元素。列表；编辑对话框(title/content/version/reason, wangEditor)。
- ★写路径：updateAgreement、**publishAgreement（发布）**、**offlineAgreement（下线）**（均带 reason+幂等键）。
- 保护：发布/下线经 ElMessageBox.prompt 理由闸，取消不发请求。

### 30. ai/index.vue（AI 工作台）
来源 W1-19p1｜约 8 元素。对话输入框/发送/停止/新建对话/重试/用量抽屉。
- 写路径：createAiConversation(幂等)、streamAiMessage(SSE 重连用同 idempotencyKey+Last-Event-ID)。
- 保护：流式中重复提交拦；401/403/429/503 分别文案不自动重发；超时 abort。

### 31. announcements/index.vue（公告）★★重点
来源 W1-19p1｜约 12 元素。state 筛选；新建/编辑对话框(title/body/publishImmediately 开关/offlineAt)。
- 写路径：createAnnouncement、updateAnnouncement、withdrawAnnouncement。
- 保护：空标题/空正文/离线时刻无时区拦前端；撤回有 ElMessageBox.confirm；
- **★★缺陷 F01：发布(publishImmediately=true)无二次确认**。

### 32. audit-logs/index.vue（审计日志）
来源 W1-19p1｜约 10 元素。actorId/action/from/to/state 筛选；游标列表。
- ★操作-导出按钮：createExport（导出 job）。
- 脱敏：identifier/ipPrefix 由服务端脱敏；对撞库尝试 accountId 为 null。

### 33. boards/index.vue（板块）
来源 W1-19p1｜约 10 元素。名称本地筛选；新建对话框(name/slug/requiresVerification/sortIndex)；编辑。
- 写路径：createBoard、updateBoard（slug/kind 不可改）。
- 保护：slug 非法本地拦；409 同 slug 透传不假装成功。

### 34. contact-config/index.vue（客服联系方式）
来源 W1-19p1｜约 6 元素。微信客服二维码上传；客服公告 textarea；理由 textarea；保存。
- ★写路径：updateContactConfig(expectedVersion+reason)。
- 保护：乐观锁+理由；未配置时两字段缺席+version0。

### 35. content-review/index.vue（内容审核）★★重点
来源 W1-19p1｜约 30 元素。state/reviewOnly 筛选。
- 行动作（按状态表）：APPROVE/REJECT/DELETE/FOLD/TOP/UNFOLD/RESTORE/UNFOLD。
- 理由对话框（≥2 字）；正文抽屉；作者揭示；评论列表；评论删除；一键禁言/拉黑（时长+理由+otp）。
- 写路径：moderateContent(notifyAuthor 恒 true)、adminDeleteComment、muteUser、blacklistUser。
- 保护：状态机动作表；理由≥2 字拦；乱序详情响应丢弃(seq)；揭示后才给处置；MFA 失败透传；批量 reason 必填。
- **★缺陷 F02：评论删除用 window.prompt 无二次确认；F03：adminDeleteComment 无幂等键**。

### 36. courses/index.vue（课程导入）
来源 W1-19p1｜约 8 元素。keyword 筛选；导入对话框(semesterCode/semesterStartDate/rowsJson/dryRun/batchKey)；回执。
- ★写路径：importCourses（dryRun 试算不写库；batchKey 幂等）。
- 保护：非法 JSON/缺字段/负学分本地拦不发请求。

### 37. error/404.vue
来源 W1-19p1｜1 元素：返回首页按钮。

### 38. feedback/index.vue（用户反馈）
来源 W1-19p1｜约 5 元素。列表；详情抽屉；回复 textarea；提交。写路径 replyFeedback。

### 39. forum/sensitive-words.vue（本地敏感词）★
来源 W1-19p1｜约 5 元素。单词/批量输入；添加；启用开关；删除。
- 写路径：addSensitiveWords(words+reason)、setSensitiveWordState(expectedRevision+reason)、removeSensitiveWord(reason)。
- 保护：乐观锁+理由。

### 40. forum/settings.vue（论坛设置）★
来源 W1-19p1｜约 15 元素。13 键运行参数表单；理由 textarea；保存。
- 写路径：updateForumSettings(expectedVersion+reason)。
- 保护：整数语义；乐观锁；理由进审计。

---

## 三、登录/审核/监控/低代码域（W1-19p2）

### 41. login/index.vue（后台登录）
来源 W1-19p2｜用户名输入；密码输入（显隐切换）；验证码输入+刷新；登录按钮（loading 防重）；忘记密码链接→向导弹窗（Step1 手机+姓名+验证码 / Step2 安全问答 / Step3 新密码+确认+密码强度计+提交 loading）。

### 42. media-review/index.vue（媒体审核）
来源 W1-19p2｜状态筛选 tabs（全部/待审/通过/拒绝）；游标分页列表。
- ★行-通过：ElMessageBox.prompt（理由 4-200 字）。
- ★行-拒绝：ElMessageBox.prompt（理由 4-200 字）。
- 刷新；**无批量审核按钮**。

### 43. monitoring/errors/index.vue（错误监控）
来源 W1-19p2｜级别筛选；分页列表。
- 行-标记已处理：ElMessageBox.prompt（理由≥2 字）。
- 刷新；**只读，无删除/批量**。

### 44. nav-config/index.vue（导航配置）★
来源 W1-19p2｜左插槽树（新增/删除插槽 confirm）；中条目列表（新增/编辑/删除条目 confirm）；右条目属性表单（图标/路由/标题/排序）；图片上传（createMedia→PUT→complete）。
- ★顶栏-保存：**理由≥2 字**。
- 顶栏-重置：confirm。
- **缺陷：取消按钮无 dirty 确认（丢弃未保存）**。

### 45. notification-channels/index.vue（通知渠道）
来源 W1-19p2｜渠道列表；编辑弹窗（模板ID/路由模板/启用开关）；保存（单条）。**无群发/发送按钮**。

### 46. notifications/index.vue（管理员通知收件箱）
来源 W1-19p2｜通知列表分页；行-标记已读；顶栏"全部标记已读"→ElMessageBox.confirm。**只读收件箱，无群发/发送**。

### 47. operation/ad-slots.vue（广告位）
来源 W1-19p2｜广告位列表。
- ★行-启用/暂停：ElMessageBox.confirm。
- 状态徽标；**明确标注"未接入客户端"提示条**。

### 48. page-editor-v3/index.vue（低代码页面编辑器）★
来源 W1-19p2｜顶栏：模板选择下拉；页面标题输入；保存草稿（loading）；
- ★**保存并发布按钮（无二次确认）**；JSON 导入/导出；撤销/重做/快捷键；H5 预览（noopener）；历史面板/保存点/服务端修订面板。
- 左组件面板：搜索框；分组组件列表（点击/拖拽插入）。
- 中画布：iframe（正常）/回退画布（降级）；节点树（点击选中/Ctrl 多选/拖拽排序）；节点 chip 复制/删除（**回退画布删除无确认**）。
- 右属性面板：按 schema 动态渲染；样式面板（白名单键+锁定键禁用行）；数据绑定编辑器；条件显隐编辑器；素材选择器（重入守卫）；页面设置；校验问题列表定位。
- 安全守卫：页面载回旧修订 confirmDiscardChanges；页面离开 beforeunload+路由守卫；409 冲突 confirm 重载。
- composables/useLowcodeDocument.ts（F5-admin-sys-3）：模板实例化/增删改/复制粘贴/拖排/撤销重做(COW)/数据绑定配额/嵌套深度上限/交易关键组件禁挂 visibleWhen。

---

## 四、用户/角色/推送/安全/审核域（F5-admin-sys-3）

### 49. users/index.vue（用户管理）★★
来源 F5-admin-sys-3｜约 30 元素（2047 行）

| 元素/按钮 | 交互 | 副作用 | 二次确认 | 权限/角色可见 | 异常态与兜底 | 缺陷编号 |
|---|---|---|---|---|---|---|
| 关键字/认证状态/账号状态/注册日期筛选 | 本地/服务端筛选 | GET | — | admin | localNote 如实提示；服务端未补列前只筛已加载行 | 无 |
| 刷新/导出全量/导出记录 | tap | GET/**createExport 异步导出 job** | — | admin | excel.busy 防重；导出走 useExportJob | F5-P2-002 |
| ★禁用/启用按钮 | 弹理由+OTP | POST 禁用/启用 | prompt(reason 2-500)+OTP | admin | 本人禁用、DELETED 拦截 | 无 |
| ★指派角色按钮 | 对话框 | POST 授权角色 | 无明确第二因子（§9 待确认） | **canAssignRoles 才 v-if 显** | 服务端防提权 | §9 待确认 |
| ★授予/回收版主 | 行内 | POST | 无 | platformOnly 授予才锁校级管理员 | GRANT 锁校级；回收不锁 | 无 |
| 重置密码(禁用) | 行内 | — | — | admin | SMS 未接线时禁用+notice；fail-closed 503 | 无 |
| ★禁言/拉黑对话框 | 档案抽屉 | POST mute/blacklist | reason 2-500+OTP | admin | MUTE 带 durationMinutes；UNMUTE/拉黑不带 | 无 |
| ★手动认证对话框 | 档案 | POST 认证 | 学号≥4+理由≥2+OTP | 仅校级/平台管理员入口显 | 409/403 如实提示 | 无 |
| DM 治理 tab | 档案 | GET DM | — | canViewDm 控 tab | 理由≥2 才解锁；ID 只显前8位；未解锁无正文 | 无 |
| 行为时间线 6 tab | 懒拉 | GET | — | admin | 各自 loading/error/empty | 无 |

### 50. roles/index.vue（角色管理）★★
来源 F5-admin-sys-3｜12 元素

| 元素/按钮 | 交互 | 副作用 | 二次确认 | 权限/角色可见 | 异常态与兜底 | 缺陷编号 |
|---|---|---|---|---|---|---|
| 新建角色 | 头部 | POST | 无 | **canManageRoles 才 v-if 显** | **未加载 fail-open** | F5-P3-005 |
| 编辑/停用/删除 | 行内 | PATCH/DELETE | 删除 confirm | 仅自定义+canManageRoles | 内置只读；409 引导 | 无 |
| 编辑器权限勾选树 | 对话框 | PUT 权限集 | 无（saving 防连点） | canManageRoles | name≥2+至少1键；403 点名越界键 | §9 待确认 |
| 停用确认 | toggleStatus | PATCH | 二次确认 | canManageRoles | 409/403 如实 | 无 |
| 成员列表/移除指派 | 成员对话框 | DELETE 指派 | confirm | canManageRoles | 游标翻页；assignAccountRole(roleId:null)；busy 守卫 | 无 |

### 51. push/index.vue（群发推送）★★重点
来源 F5-admin-sys-3｜8 元素

| 元素/按钮 | 交互 | 副作用 | 二次确认 | 权限/角色可见 | 异常态与兜底 | 缺陷编号 |
|---|---|---|---|---|---|---|
| 标题/正文输入 | 表单 | — | — | admin | 必填+长度校验；空拦截 | 无 |
| 目标范围 ALL/SCHOOLS/TIER | 表单 | — | — | admin | SCHOOLS 需校ID，TIER 需勾选项；空拦截 | F5-P3-006 |
| 预览 | tap | POST dryRun 估人数 | 无（previewing 防重） | admin | 失败红条 | F5-P3-004 |
| ★★立即发送 | tap | **POST 全量群发推送** | ElMessageBox 确认人数 | admin（无动作级第二因子门禁） | sending 防连点 | **F5-P2-001** |
| 历史列表 | 卡片 | GET 送达统计 | — | admin | 无游标；错误条+重试 | F5-P3-003 |

> 小结：广播全量发送前端无权限/二次因子门禁是本切片最该补的动作级闸。

### 52. security/index.vue（自助安全）
来源 F5-admin-sys-3｜10 元素。改密(8-72 位+确认一致)、TOTP 注册(需当前密码)、安全问题、会话列表/吊销(当前会话警示)。本人自助，服务端裁决；异常态按 code 呈现。

### 53. security/policy/index.vue（安全策略）★
来源 F5-admin-sys-3｜6 元素。高风险安全策略保存统一收集 MFA code（:133-135 同页复用）；IP 白名单增删带 OTP。fail-closed。

### 54. verification-review/index.vue（学生认证审核）★
来源 F5-admin-sys-3｜10 元素。通过/驳回/撤销三动作：expectedVersion 乐观锁(fail-closed 缺 version 拦下)、reason 封闭枚举必填、OTP 输入、409 先 reload 再提示、凭证签名 URL 短时有效不进日志。

### 55. report-review / ratings / topic / page-release / security/login-logs
来源 F5-admin-sys-3｜均为 useCursorList 或自管 phase 的只读+受控动作页：reason min2/max500、busy 防连点、409 冲突如实提示、空态/错误条+重试齐备。0 明确缺陷。

---

## 五、外壳与路由（F5-admin-sys-4）

### 56. layout/index.vue（后台外壳）
来源 F5-admin-sys-4｜13 元素

| 元素/按钮 | 交互 | 副作用 | 二次确认 | 权限/角色可见 | 异常态与兜底 | 缺陷编号 |
|---|---|---|---|---|---|---|
| 侧边栏折叠按钮 | tap | 本地 pinia | — | 全部 | 纯本地开关 | — |
| 一级直达菜单/分组叶子（11 组~50 项） | tap | — | — | **hasPermission(leaf.permission) 过滤；未加载权限时 fail-open 全显** | 权限失败 403 服务端兜底 | F5-P2-001（图标错配） |
| 审批角标红点 | 60s 轮询 | GET 审批数 | — | 无 trade.orders 权限不发请求 | 失败静默 catch；onUnmounted 清定时器 | — |
| 校区切换下拉（触发器） | visible-change 懒加载 | GET 校区 | — | 403 整体隐藏 | **接口瞬时失败即永久隐藏切校器直到刷新** | F5-P3-005 |
| ★校区切换确认弹窗 | tap | **重签令牌并整页 reload** | ElMessageBox 二次确认 | admin | switchingSchool 重入守卫；先 saveTokens 再 reload；403 弹 ElMessage.error | — |
| 暗色/亮色/跟随循环 | tap | 本地 localStorage | — | 全部 | 无网络 | — |
| 语言切换器 | @change | 本地 locale | — | 全部 | 防动态 import 第二实例 | — |
| 用户头像下拉 | tap | — | — | 登录 admin | profile/登出两选项；未知命令静默 | — |
| ★登出项 | tap | **POST 撤销服务端会话** | 无（finally 必清本地） | 登录 admin | 撤销失败弹 warning 但 finally 必清 token+resetPerms+跳会话页 | — |
| 主内容区路由出口 keep-alive | — | — | — | 全部 | max=15 按 route.name 缓存；切页滚动复位 | — |
| 身份加载 me() | onMounted | GET 我 | — | 登录 admin | 失败回退"管理员"文案、切校器保持隐藏；不拦路 | — |
| ★路由守卫会话门 | 全局 router/index.ts:431-475 | — | — | 无会话→/v2/session；有权限才放行 | **权限层加载失败放行（服务端拦截器裁决）**；MODERATOR 防死循环 | F5-P3-006 |

---

## 六、缺失页（分片清单未覆盖）

| 页面路径 | 缺失原因 |
|---|---|
| page-skin/index.vue | 后台视图目录存在此文件，但 W1-18/W1-19p1/W1-19p2/F5-admin-sys-3/F5-admin-sys-4 分片均未列出；本轮无分片审过 |

> 另：page-editor-v3/ 下 ColorPicker/FallbackCanvas/FallbackNode/FontControls/SizeInput.vue 为编辑器内部组件，login/PasswordStrengthMeter.vue 为登录页内部组件，未单独逐元素清单化（行为在宿主页体现）。

---

## 七、统计表

| 指标 | 数值 |
|---|---|
| 已覆盖页面数 | 56（W1-18 26 + W1-19p1 14 + W1-19p2 8 + F5-admin-sys-3 ~11 + F5-admin-sys-4 外壳 1 + 跨切片去重） |
| 缺失页面数 | 1（page-skin） |
| 交互元素总数（分片自报合计） | 约 320+（W1-19p1 ~145 + F5-admin-sys-3 ~76 + F5-admin-sys-4 13 + W1-18 各页估计 ~90） |
| **★危险操作数** | 见下 |
| 缺二次确认数 | 见下 |
| 缺前端权限校验数 | 见下 |
| 异常态缺失数 | 见下 |

### ★危险操作清单（按风险类别）

| 类别 | 位置 | 二次确认 | MFA/OTP | 备注 |
|---|---|---|---|---|
| **发布全员公告** | announcements/index 发布按钮(publishImmediately=true) | **无（F01）** | 无 | 最该补 |
| **群发推送** | push/index 立即发送 | ElMessageBox 确认人数 | 无第二因子 | F5-P2-001 |
| **角色授权** | users/index 指派角色、授予/回收版主；roles/index CRUD 权限树 | 部分（删除/停用有 confirm） | **角色写是否要求第二因子待确认（§9）** | v-if 门控 canAssignRoles/canManageRoles |
| **导出** | orders CSV、operational-reports 每 Tab CSV、users 导出全量（useExportJob）、audit-logs 导出 job | 无（导出类常规） | 无 | 前端 Blob 基于已加载页；users 走异步 job |
| **退款** | orders FORCE_REFUND（金额+OTP）、trade/compensation-cases reverse/retry/releaseRefund、settings/withdrawals complete/reject/succeeded/failed（顶部共用 MFA） | ElMessageBox/prompt | OTP | **缺陷：compensation-cases/withdrawals confirm 框未展示金额**（W1-18-002/003/005） |
| **封禁/禁言/拉黑** | users 禁用启用+禁言拉黑、secondhand/user-profile 封禁解封、content-review 一键禁言/拉黑、media-review 通过/拒绝、verification-review 通过/驳回 | reason prompt/confirm | OTP（部分） | users 本人禁用/DELETED 拦截 |
| **配置开关** | settings/switches 18 开关+10 数字、secondhand/settings 佣金率/会员套餐、errand/settings 发布/回滚、forum/settings 13 键、contact-config、access-policy、settings/feed 三档、settings/payment 启停、errand/zones、campuses 启停、sensitive-words 增删 | reason 必填+expectedVersion 乐观锁 | access-policy 带 OTP | 热生效由服务端 Supplier 保证 |
| **仲裁裁决** | secondhand/disputes 赔偿金额、orders ARBITRATION、errand/index 仲裁、errand/risk-appeals UPHELD/OVERTURNED | 弹窗即确认 | 部分 | **risk-appeals 无 ElMessageBox 层（W1-18-007）** |
| **协议发布/下线** | agreements/index publish/offline | ElMessageBox.prompt 理由闸 | 无 | — |
| **活动取消（同事务退款）** | activities/cancelActivity | confirm | 无 | 同事务作废报名+退款 |
| **低代码页面发布** | page-editor-v3 保存并发布 | **无二次确认** | 无 | 离开页 beforeunload 兜底 |
| **导航配置保存** | nav-config 保存 | prompt 理由≥2 字 | 无 | 取消按钮无 dirty 确认 |
| **校区切换** | layout 切校弹窗 | ElMessageBox | 无 | 重签令牌+整页 reload |
| **广告位启停** | operation/ad-slots | ElMessageBox.confirm | 无 | 已标注未接入客户端 |

### 缺二次确认清单
1. announcements 发布（publishImmediately=true）——F01
2. page-editor-v3 保存并发布——W1-19p2 明确标注
3. content-review 评论删除用 window.prompt——F02
4. errand/risk-appeals 裁决——W1-18-007
5. nav-config 取消按钮无 dirty 确认——W1-19p2
6. page-editor-v3 回退画布节点删除无确认——W1-19p2（Ctrl+Z 撤销兜底）
7. roles 新建/编辑/权限树保存无第二因子（§9 待 PM 拍板）

### 缺前端权限校验（前端层）说明
- 菜单级：layout 按 hasPermission 过滤；**未加载权限时 fail-open 全显**（F5-P2-001/F5-P3-006，服务端拦截器裁决）。
- 页面级：users 指派角色 canAssignRoles v-if；roles canManageRoles v-if；rewards 按 growth.rewards/growth.redemptions 隐藏；settings/payment.manage；verification-review 仅校级/平台管理员入口显。
- 服务端 403 兜底为统一口径；前端隐藏≠权限。
- 提权风险条数：0（无角色编辑 UI 服务端 ⊆ 约束；W1-19p1 自报）。

### 异常态缺失/已立案 finding 清单
- W1-18-002/003 compensation-cases 资金 confirm 框未展示金额
- W1-18-005 withdrawals prompt 未展示金额
- W1-18-004 dashboard vs operational-reports 时间口径不一致（本地自然日 vs UTC 滚动）
- W1-18-007 risk-appeals 无 ElMessageBox 二次确认
- W1-18-011 approvals 同意不要求意见
- W1-19p1 F01 announcements 发布无二次确认
- W1-19p1 F02 content-review 评论删除 window.prompt 无二次确认
- W1-19p1 F03 adminDeleteComment 无幂等键
- F5-P2-001 push 群发无动作级第二因子门禁
- F5-P2-002 users 导出 useExportJob
- F5-P2-001 layout 菜单图标错配
- F5-P3-003 push 历史列表无游标
- F5-P3-004 push 预览失败红条
- F5-P3-005 roles 新建未加载 fail-open；layout 切校器接口瞬时失败永久隐藏
- F5-P3-006 路由守卫每跳重拉权限待确认
- F5-P3-006 push 目标范围条件显隐空拦截

---

## 八、合并冲突及取舍

1. **layout 外壳归属**：F5-admin-sys-4 专审 layout/index.vue（13 元素）+ 路由守卫；其他分片均只引用其消费端。**取舍：以 F5-admin-sys-4 为准**，不重复计数。
2. **page-editor-v3 归属**：W1-19p2 审 page-editor-v3/index.vue 页面外壳与交互（顶栏/左/中/右三栏）；F5-admin-sys-3 审 composables/useLowcodeDocument.ts（1775 行文档核心逻辑）。**两者互补**：页面交互以 W1-19p2 为准，文档操作能力以 F5-admin-sys-3 为准，并列保留不合并。
3. **users/roles/push 等归属**：F5-admin-sys-3 专审 users/roles/push/security/verification-review；W1-18 覆盖 trade/dashboard/settings 资金域；W1-19p1 覆盖 content-review/announcements/activities 内容运营域；W1-19p2 覆盖 login/media-review/nav-config/低代码编辑器。**目录边界清晰，无同页重复**。
4. **secondhand/user-profile vs users/index**：前者是二手业务域用户资料只读+封禁解封（W1-18），后者是平台用户中心全量治理（F5-admin-sys-3，2047 行）。不同页面，并列保留。
5. **login/index.vue 归属**：W1-19p1 声明"login/index.vue 不在 inventory，仅 login/index.spec.ts"；W1-19p2 实际审了 login/index.vue。**取舍：以 W1-19p2 为准**。
6. **未覆盖 page-skin/index.vue**：后台视图目录存在但无任何分片列出，标注缺失，不编造元素。
7. **命名不一致产物清单**：以下三份分片以非 W1-19/W1-16 前缀命名，实为同批产物，已并入本清单：
   - `F5-admin-sys-3-交互清单.md` = W1-19p3（users/roles/push/security/verification-review/report-review/ratings/topic/page-release/login-logs；含 push/index.vue:197 广播群发零动作级权限闸 F5-P2-001、roles 权限树无第二因子待 §9 确认）→ 本清单 §49–§55。
   - `F5-admin-sys-4-交互清单.md` = W1-19p4（admin 外壳 router/stores/menu/layout；含 layout 菜单未加载权限 fail-open 全显、切校器接口瞬时失败即永久隐藏 F5-P3-005）→ 本清单 §56。
   - 小程序侧 `F3-mini-p3-交互清单.md` = W1-16p3（shared 面板组件 + subscribe-manage/tasks/topic-feed/topics/user-profile）→ 见《小程序-交互元素清单》§21–§27。注：该文件实际未含 reports/rewards/school-switch（此三页在 W1-16p2），按文件实际内容搬运，未补造。
