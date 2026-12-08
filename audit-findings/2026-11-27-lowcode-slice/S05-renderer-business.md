# S05 渲染器（业务组件语义 + 文案可控性）切片报告

- 切片：`apps/mini-program/src/v2/lowcode/render/components/` 18 个业务/表单组件及其 spec、对应注册表块
- 审查模式：只读（未改业务代码/配置/测试，未做 git 写操作）；取证脚本位于本代理工作目录 `work/scan-s05.mjs`、`work/scan-s05.json`、`work/matrix.md`
- 对照基线：`audit-findings/2026-11-27-lowcode-editor-review.md`（只对照/推翻，不复述）
- 日期：2026-11-27；环境：Windows 本机 / PowerShell 7 / Node 22 / vitest 5.1.0

## 摘要块

1. 本片 18 个组件共检出 `t('mini.*')` 文案引用 **135** 处；脚本统计逐文件分类（标题/按钮 CTA/状态空态/错误/标签元信息），剔除注释后**模板内硬编码中文 UI 串为 0**；脚本 payload 内另有 2 处硬编码字面量（见 F2、F10 备注）。
2. 内含真实服务端写操作的组件 **3 个**：`settings-account`（注销/登出）、`settings-consent`（记录同意）、`settings-notification`（偏好全量覆盖）；其余 15 个为只读展示或本地表单态，写动作全部上抛事件回原生页。
3. 订单/骑手/钱包/邀请/反馈卡片**不自行拉数**，全部走注册表 GET 数据源（tenant scope，role/state 来自路由上下文参数，服务端脱敏）；仅 3 个 settings 组件内部 `import('services/api/*')` 走 apiClient token。
4. 17 个存在 spec 的组件 **85 例全绿**（两轮 vitest，`--no-cache --no-fsModuleCache`）；`LowcodeAddressPicker.vue` **无 spec**。
5. i18n 门禁 `check-i18n-keys.mjs` 通过：2683 个字面量 key 在 zh-CN/en-US/zh-TW/ja-JP 四语全部可解析。
6. 高优先级问题：F1 登出/注销后本机搜索历史残留；F2 注销 reason 写死中文且基线文案统计漏算脚本字面量；F3 通知开关连点竞态 + 回读失败留假态；F4 用户卡"关注"按钮事件被卡片 tap 吞掉；F5 自带写路径的组件被注册表标成 `free/content`。
7. 与原生页漂移最大的一组：原生 settings 页的私信策略/展示开关/服务端保存 CTA 在低代码四块设置组件中**无对应实现**；原生交易页的状态机写按钮在低代码订单卡片中**整段移除**，只读列表 + 回详情是有意决策，但缺"无 actionId 时不可点"的兜底提示。
8. 合规护栏缺口：注销入口、同意历史、通知类别开关均可被运营布尔开关隐藏，组件层无最低可见性约束；表单输入框无 maxlength、无密码/脱敏类型。
9. 本片登记发现 **18** 条（P1×4、P2×6、P3×6、P4×2），其中新发现或对基线实质修正 **12** 条；可执行证据 **8** 条。
10. 未能验证：H5/小程序真机渲染与读屏、服务端写接口幂等与鉴权、运营面板字段暴露实况、壳层分页/加载态编排、原生巨型交易页逐分支比对（详见末节）。

---

## 1. 范围与方法

### 1.1 组件清单（注册表类型 → Vue 文件）

| 注册表 componentType | Vue 文件 | 行数(实测) |
| --- | --- | --- |
| settings-account | LowcodeSettingsAccount.vue | 223 |
| settings-appearance | LowcodeSettingsAppearance.vue | 261 |
| settings-consent | LowcodeSettingsConsent.vue | 198 |
| settings-notification | LowcodeSettingsNotification.vue | 192 |
| secondhand-order-card | LowcodeSecondhandOrder.vue | 346 |
| errand-order-card | LowcodeErrandOrder.vue | 272 |
| rider-onboarding-card | LowcodeRiderOnboarding.vue | 305 |
| invite-tier-list | LowcodeInviteTier.vue | 151 |
| wallet-ledger-list | LowcodeWalletLedger.vue | 170 |
| feedback-thread-list | LowcodeFeedbackThread.vue | 130 |
| help-faq-list | LowcodeHelpFaq.vue | 267 |
| user-card | LowcodeUserCard.vue | 161 |
| post-card | LowcodePostCard.vue | 165 |
| address-picker | LowcodeAddressPicker.vue | 142 |
| switch-row | LowcodeSwitchRow.vue | 111 |
| radio-group | LowcodeRadioGroup.vue | 128 |
| form-input | LowcodeFormInput.vue | 116 |
| form-button | LowcodeFormButton.vue | 61 |

### 1.2 取证命令与结果

- 文案/属性/写操作/内调 API 扫描：`work/scan-s05.mjs`（Node 22，正则逐行解析，输出 `work/scan-s05.json` + `work/matrix.md`）。
- spec 执行（两轮，`apps/mini-program/` 下）：
  - 第一批 10 文件：`Test Files 10 passed / Tests 51 passed`（2.18s）。
  - 第二批 7 文件：`Test Files 7 passed / Tests 34 passed`（1.15s）。
  - 合计 **17 文件 85 例全绿**；`LowcodeAddressPicker` 无对应 `.spec.ts`。
- i18n 门禁：`node scripts/v2/check-i18n-keys.mjs` → `通过：2683 个字面量 key 在 zh-CN/en-US/zh-TW/ja-JP 四种语言里全部可解析`。
- 静态检索：`services/api/*` 导入、`Taro.request`、`api.` 调用、`fieldKey`/事件接线均经 Grep 复核。

---

## 2. 总览矩阵：组件 × 可配字段 × 写死文案 × 内含写操作

> "业务 props" 剔除纯样式令牌；"t() 数"为模板/脚本中 `t('mini.*')` 出现次数；分类口径见 `work/matrix.md`。

| 组件 | 运营可配业务字段（propsSchema 已登记） | 改不了什么 | t() 数 | 内含写操作 |
| --- | --- | --- | --- | --- |
| settings-account | title、description、showAgreements、showDeleteAccount、showLogout | 协议名/注销警告文案/二次确认按钮文案/登出确认文案；注销 reason | 21 | **DELETE** `/api/v2/auth/account`；**logout**（当前会话） |
| settings-appearance | title、description、showLanguage、showTheme、showFont | 语言/主题/字号选项文案与枚举值；本地偏好落库口径 | 20 | 无服务端写；写本地 locale/theme/fontScale 存储 |
| settings-consent | title、description、showHistory | 同意按钮文案、版本/状态文案、错误与已保存提示；可同意的文档清单 | 11 | **POST** `/api/v2/consents`（recordConsent） |
| settings-notification | title、description、showEntry、showKinds | 六类通知名称、退订/保存失败提示；类别枚举 | 15 | **PUT/POST** 通知偏好全量覆盖（updateNotificationPreferences） |
| secondhand-order-card | items、title、emptyText、openLabel、12 个可见性开关、样式令牌 | 状态徽标文案、明细前缀（交付方式/运单号/取件/跑腿/担保放款/各时间）；动作按钮（支付/发货/确认/退款/仲裁） | 12 | 无；只读列表，点击上抛 tap 回原生详情 |
| errand-order-card | items、title、emptyText、openLabel、7 个可见性开关、样式 | 地点/物品/悬赏/到手/期望时间前缀；接单/转交/取送/确认动作 | 10 | 无；只读列表 |
| rider-onboarding-card | 14 个数据字段、title、emptyText、openLabel、6 个可见性开关、样式 | 资格/在线/材料/收益各段标签与状态文案；入驻/上传材料/考试/条款勾选动作 | 23 | 无；只读展示 + 入口跳转 |
| invite-tier-list | summary/code/invitedCount/pointsEarned/tiers、title、emptyText、showCode/showStats/showTiers | 邀请码标签/统计标签/阶梯名/奖励/达成态文案；邀请动作本身 | 12 | 无 |
| wallet-ledger-list | items、account、available/frozen/currency、showAccount、title、emptyText、showBalance | 可用/冻结/笔后余额标签；充值/提现/转账动作 | 4 | 无 |
| feedback-thread-list | items、title、emptyText、replyLabel、noReplyText、样式 | 分类/状态枚举译名；提交反馈/回复动作 | 3 | 无 |
| help-faq-list | items、title、searchPlaceholder、emptyText、askLabel、showSearch/showCategories/showAsk、样式 | 默认 12 条 FAQ 词条；分类枚举；提问写动作（仅上抛 askActionId） | 3 | 无；askAbout 只 emit action |
| user-card | name、bio、isVerified、followStatus、disabled、disabledText、样式 | 关注/私信按钮的真实行为；身份角标文案 | 1 | 无；follow-tap 上抛（见 F4） |
| post-card | authorName、authorAvatar、content、imageUrl、time、likeCount、commentCount、样式 | 点赞/评论动作与计数刷新；正文截断行数 | 0 | 无 |
| address-picker | label、placeholder、value、fieldKey、options、disabled、样式 | 地址簿数据源绑定（options 为静态手填）；地址校验 | 0 | 无；只上抛 change |
| switch-row | label、description、fieldKey、value、disabled、样式 | 开关标签的 i18nKey；服务端偏好持久化（靠页面 form-submit 接线） | 0 | 无；本地态 + emit change |
| radio-group | label、description、fieldKey、value、direction、options(含 label/hint/各 i18nKey)、样式 | 选项值枚举的服务端合法性校验 | 0 | 无；本地态 + emit change |
| form-input | placeholder、value、type(text/number/textarea)、fieldKey、样式 | maxlength、脱敏/密码类型、输入校验规则 | 0 | 无；emit input |
| form-button | label、样式 | 按钮提交目标/loading/防双击（靠页面动作接线） | 0 | 无；emit tap |

---

## 3. 逐组件结论（对照任务 1–4、6–7）

### 3.1 settings-account（法律与账号区块）

- **可自定义**：区块标题/说明；协议两条、注销入口、退出按钮各自的显隐；一组配色。
- **改不了**：两条协议名（`mini.settings.userAgreement/privacyPolicy`）、注销警告与二次确认三段文案、登出确认弹窗文案、注销请求 reason。
- **写操作**：`handleDeleteAccount`（双 modal 确认 → `deleteAccount(reason)`，`skipRetry`）；`handleLogout`（单 modal → `logout({scope:'CURRENT_SESSION'})`，失败被 catch 吞掉后仍清本地态）。
  - 鉴权：走 apiClient token；组件内不读请求体里的租户/身份。
  - 幂等：`deleting`/`loggingOut` 标志位防重入；注销接口本身的服务端幂等本片未验证。
  - 失败态：注销失败弹失败框、不清凭证不回登录页（spec `LowcodeSettingsAccount.spec.ts:115` 覆盖）；登出失败仅 `catch(() => undefined)`。
  - 乐观更新：无（先请求后清态）。
  - 双击保护：标志位在 modal 确认后置位；两个 modal 等待期间可重复点入口（低风险）。
- **数据拉取**：无远端读；`onMounted` 从本地 sessionStore 同步登录态。
- **态**：未登录不渲染退出按钮；注销成功 toast 后 `reLaunch` 到 auth 页。

### 3.2 settings-appearance（外观区块）

- **可自定义**：标题/说明；语言、主题、字号三组显隐；配色。
- **改不了**：选项枚举与文案（`zh-CN/zh-TW/en-US/ja-JP`、`system/light/dark`、五档字号）；`en-US` 标签字面量 `'English'` 未走 i18n（L142）。
- **写操作**：无服务端写；`applyTheme/applyFontScale` 写本地 `useTheme/useFontScale`，语言写 localeStore。
- **漂移**：原生 settings 页的私信策略四选一、四个展示开关、服务端"保存设置"在本组件无对应（见 F6）。

### 3.3 settings-consent（协议同意区块）

- **可自定义**：标题/说明；历史记录显隐；按钮配色。
- **改不了**：同意按钮、版本/已同意/未同意、空态、错误、已保存文案；应同意文档清单来自服务端 `listConsentsRequired()`。
- **写操作**：`agree(doc)` → `recordConsent({docKey, version})`；`busyDoc` 按 docKey 防重；成功后 `load()` 重载；失败 toast 如实提示，不打勾、不重载（spec `LowcodeSettingsConsent.spec.ts:80` 覆盖）。
  - 鉴权：apiClient token；幂等键 = docKey+version（服务端口径，本片未验后端）。
  - 乐观更新：无（成功后重载）。
- **合规**：不预置勾选，未同意才出操作按钮；历史记录默认展示。
- **态**：loading / error（点击重试）/ ready 三态齐全。

### 3.4 settings-notification（通知偏好区块）

- **可自定义**：标题/说明；通知设置入口、按类别开关显隐；配色。
- **改不了**：六类名称（评论/回复/点赞/收藏/转发/关注/提及）、加载失败与保存失败文案；类别枚举。
- **写操作**：`toggleKind(kind)` → 乐观翻转 `mutedKinds` → `updateNotificationPreferences({mutedKinds})`，循环直到服务端回收集合收敛；失败 toast + 回读 `getNotificationPreferences()` 重同步；重同步也失败时保留乐观态（L166-167 注释自认）。
  - 双击/竞态：`writeInFlight` 守卫，但守卫在本地翻转**之后**判断（L137-143），快速连点第二次会先翻转本地态再被拦；详见 F3。
- **态**：loading / error（点击重试）/ ready 三态齐全。

### 3.5 secondhand-order-card / errand-order-card（订单卡片）

- **可自定义**：标题/空态/查看文案、字段显隐开关、配色字号；数据经 `items` 绑定 `ds-secondhand-orders` / `ds-errand-orders`。
- **改不了**：状态徽标译名、各明细前缀与时间标签；所有履约写动作（支付/发货/确认/退款/放款/仲裁/接单/转交/取送/确认收货）。
- **写操作**：无。卡片 `open(item)` 仅在 `actionId` 存在时上抛 `action`；未配置 actionId 时 tap 静默 return（见 F7）。
- **数据**：注册表 GET，`role`/`state` 为路由上下文参数（pattern 受限），不从表单取；`desensitization: 'masked'`。
- **态**：组件内只有空态；loading/error 由页面壳按数据源 `failureState` 编排（本片未验壳层，见未能验证）。

### 3.6 rider-onboarding-card（骑手入驻卡片）

- **可自定义**：14 个数据绑定字段、标题/空态/入口文案、资格/档案/收益/材料/时间五段显隐、配色。
- **改不了**：资格三段（可接/不可接/未评估）、在线/离线、材料前后缀、驳回理由、各收益桶标签；入驻申请、材料上传、培训考试、条款勾选全部回原生页。
- **写操作**：无；`openEntry` 上抛 tap。
- **态**：无档案走空态（`noProfile`），资格区按 `eligible/evaluatedAt` 分支。

### 3.7 invite-tier-list / wallet-ledger-list / feedback-thread-list / help-faq-list

- **invite-tier**：绑定 `ds-invite-summary`；空态默认文案复用错误键 `mini.invite.loadFailed`（F8）；无写操作。
- **wallet-ledger**：绑定 `ds-wallet-ledger` + `ds-wallet`；可用/冻结/笔后余额标签锁定；无充值/提现/转账动作。
- **feedback-thread**：绑定 `ds-feedback`；分类/状态枚举与原生反馈页同源映射，未知枚举原样露出；无提交/回复写动作。
- **help-faq**：默认内置 12 条静态词条，`items` 可覆盖；搜索/分类为本地过滤；`askAbout` 仅在 `askActionId` 存在时上抛事件，不自带写接口。

### 3.8 user-card / post-card（展示卡片）

- **user-card**：`followStatus` 为纯展示文本；按钮 `follow-tap` 在 `LowcodeNode.vue:759` 被接到与卡片 tap 同一个 `onShellZoneTap`（F4）；未登录/不可用态走 `disabledText`（`mini.lcTxt.account-unavailable`）。
- **post-card**：无 i18n 文案；正文无行数截断（F11）；点赞/评论计数仅展示，无交互。

### 3.9 address-picker / switch-row / radio-group / form-input / form-button（表单族）

- 全部本地态 + 事件上抛，组件内无请求、无写接口；`fieldKey` 供页面级 formState 收集（接线在 `LowcodeNode.vue`，本片只确认存在 `@change/@input` 映射）。
- `form-input`：`type` 仅 `number → number`，其余一律 `text`（L68）；无 password/脱敏类型、无 maxlength（F10）。
- `switch-row`：有 `role="switch"` + `aria-checked`；默认 `value=false`；`radio-group` 无等价 ARIA 语义（F12）。
- `address-picker`：options 静态手填（≤30），未接 `ds-address-book`；无 spec（F16）。

---

## 4. 发现清单

### P1-1（新发现）登出/注销后本机搜索历史未清理，残留上一账号关键词

- 证据：`LowcodeSettingsAccount.vue:85-98` `clearAuthAndExit()` 清 token store、session、apiClient 缓存后 `reLaunch`，**未调用** `Taro.removeStorageSync('v2_search_history')`；全组件目录 Grep `v2_search_history|removeStorage|searchHistory` 命中 0。
- 对照：原生 `pages/settings/index.vue:576`（注销）与 `:639`（登出）均显式 `Taro.removeStorageSync('v2_search_history')`，注释为隐私残留清理。
- 后果：低代码设置壳替代原生页后，退出/注销用户的历史搜索关键词仍留在本机存储，换机/共用设备场景下可被下一个使用者看到。
- 建议：与原生口径对齐，在 `clearAuthAndExit()` 补同键清理（含存储不可用静默兜底）。

### P1-2（对基线 P1-8 的实质修正）文案统计漏算脚本字面量：注销 reason 写死中文，且不可被运营/i18n 覆盖

- 基线 P1-8 只给了模板 `t()` 计数。本片脚本扫描剔除注释后模板硬编码中文为 0，但脚本 payload/字面量层另有：
  - `LowcodeSettingsAccount.vue:159` `deleteAccount('用户主动在设置页申请注销')` —— 注销理由是写死中文字符串，进入服务端审计/客服工单，不随语言切换，运营也无字段可改。
  - `LowcodeSettingsAppearance.vue:142` 语言选项 `label: 'English'` 字面量（其余三语走 t()）。
- 对照：原生 `settings/index.vue:556` 同样写死该 reason，属**继承自原生的既有问题**，不是低代码新引入；但低代码复制了该行为，且注册表未提供 reason 字段。
- 完整链条（关键 CTA，回应基线要求）：
  1. **关键 CTA 识别**：注销流程两道确认里 `deleteAccountContinue`（继续注销）、`deleteAccountConfirm`（确认注销）、`consentAction`（同意协议）是不可逆/合规关键 CTA；`openDetail/openEntry/askThis` 是导航 CTA。
  2. **改了会怎样**：注销确认文案若被弱化（如把"确认注销"改成普通"确定"），会降低用户对不可逆操作的感知；同意协议文案若被替换，可能影响知情同意的证据链；导航 CTA 文案被改则可能误导用户以为卡片内可完成交易。
  3. **为什么现在改不了**：这些文案在组件内直接 `t('mini.*')` 取词典；`settings-account`/`settings-consent` 的 `propsSchema` 只登记 title/description/show* 与配色，**没有** confirmText/actionLabel 字段；schema `additionalProperties:false`，编辑器面板无法暴露；运营只能改区块标题和显隐开关，关键 CTA 文案必须发词典版本才能改。
  4. **可被运营改的 CTA**：订单/骑手卡的 `openLabel`、FAQ 的 `askLabel`、反馈的 `replyLabel/noReplyText` 已登记为字符串 props；但其 i18nKey 变体（`openLabelI18nKey` 等）未进 schema（F9）。

### P1-3（新发现）通知偏好开关：连点竞态 + 回读失败时保留乐观假态

- 证据：`LowcodeSettingsNotification.vue:136-172`。本地翻转 `mutedKinds.value = next`（L141）在 `writeInFlight` 置位（L143）之前；第二次快速点按会先翻转本地态再被 `if (writeInFlight) return` 拦下。失败分支回读 `getNotificationPreferences()`，若回读也失败（L163-167），保留乐观态，注释明确"下一次切换会带全量集合重写"。
- 对照 spec：`LowcodeSettingsNotification.spec.ts:75` 只覆盖单次写失败回读；未覆盖连点竞态与回读二次失败。
- 后果：弱网/快速连点下界面可能显示与服务端不一致的开关态；用户误以为某类通知已退订（或已恢复）。
- 建议：守卫前置到翻转之前；回读失败时回滚到翻转前快照并提示"状态未同步"；补竞态用例。

### P1-4（新发现）用户卡"关注"按钮事件被卡片 tap 吞掉，无法绑定独立关注动作

- 证据：`LowcodeUserCard.vue:91` 按钮 `emit('follow-tap')`；`LowcodeNode.vue:759` `@follow-tap="onShellZoneTap"`，而 `onShellZoneTap`（L1450）只 fire `rootTapActionId`；注册表 `user-card` `eventSchema: [{event:'tap'}]`（L1327 块），无 follow-tap 事件登记。
- 后果：视觉上独立的"关注/已关注"按钮，点击行为与整卡跳转完全相同；模板里无法给按钮配独立关注动作，也无法表达"已关注 → 取关"状态。`followStatus` 是纯展示文本，运营可填任意 promo 文案。
- 建议：要么事件表登记 `follow-tap` 并支持独立 actionId，要么组件去掉按钮形态、明确为卡片内展示段。

### P2-5（新发现）自带服务端写路径的组件被注册表标为 `free/content`，未走受控组件口径

- 证据：`component-registry.ts` —— `settings-consent` L561-562 `orchestration:'free', securityClass:'content'`；`settings-notification` L538-539 同；`settings-account` L585-586 `navigation`。校验规则 L278-283 要求 controlled 必须 business、free 不得 business，但未要求"内含写接口"的组件标受控。
- 后果：运营可在任意页面壳摆放注销/同意/偏好写入口；写动作不经页面动作表接线，组件自带端点、自带确认弹窗；审计与权限闸门无法按"受控写组件"统一收口。
- 建议：复核分类口径，将直连写接口的 settings 组件标 `controlled/business`，或在注册表增加 `builtinWrites` 声明供门禁扫描。

### P2-6（漂移）原生 settings 页的私信策略/展示开关/服务端保存在低代码四块中无对应

- 对照原生 `pages/settings/index.vue`：私信策略四选一（`DIRECT_MESSAGE_POLICY`）、四个展示开关、`save()` 调 `updateProfilePrivacy`，并有 `saveError/savedAt` 反馈态。
- 低代码侧：Appearance 仅语言/主题/字号；Account 仅协议/注销/登出；Consent 仅同意记录；Notification 仅通知类别。**无组件承接私信策略与展示偏好**。
- 后果：若低代码设置壳上线替代原生页，这两组服务端持久化偏好静默消失；同一功能两套行为（漂移风险）。
- 建议：补齐对应受控组件，或在低代码设置壳显式保留原生页跳转入口。

### P2-7（漂移风险）订单卡片无 actionId 时整卡可点但静默无操作，缺兜底提示

- 证据：`LowcodeSecondhandOrder.vue` / `LowcodeErrandOrder.vue` 的 `open(item)` 在无 `actionId` 时直接 return；卡片根节点仍挂 `@tap="open(item)"`，无 disabled/不可点视觉态。
- 对照原生：`pages-trade/secondhand-order/index.vue:343-473` 按状态渲染付款/发货/确认/退款/仲裁按钮且 `pendingOrderId` 防重；`errand-order/index.vue:203-219` 有接单/转交/撤回/确认动作与骑手资格闸门。
- 低代码侧有意不复制交易状态机（注册表注释 L759-761、L743-744 已写明决策），但卡片未配置跳转动作时，用户点击无任何反馈。
- 建议：无 actionId 时卡片去除点击态/加"仅展示"提示，或默认回原生订单详情页。

### P2-8（新发现）邀请阶梯空态复用错误文案键，且被测试固化

- 证据：`LowcodeInviteTier.vue:5` `emptyText || t('mini.invite.loadFailed')`；`LowcodeInviteTier.spec.ts:57` 断言空态文本为"邀请信息加载失败"。
- 后果：无邀请数据（正常空态）与加载失败（错误态）展示同一句"加载失败"，误导用户；测试把错误文案钉为空态预期，后续修正会先撞测试。
- 建议：拆分为中性空态键 `mini.invite.empty`，错误态由数据源壳层 `failureState:'error'` 承接。

### P2-9（契约漂移）Vue props 与注册表 schema 不对齐：i18nKey 变体与个别样式键未登记

- 证据：
  - SecondhandOrder/ErrandOrder/RiderOnboarding/HelpFaq 的 Vue 定义接受 `titleI18nKey/emptyTextI18nKey/openLabelI18nKey/searchPlaceholderI18nKey/askLabelI18nKey`，注册表 propsSchema 仅登记直填 `title/emptyText/openLabel/...`（schema `additionalProperties:false`）。
  - `address-picker` Vue 支持 `textAlign`、`borderStyle`，schema 未登记。
- 后果：编辑器面板无法配置这些键；手工写 JSON 带入未知键的归宿（校验是否剥离）本片未在契约包内发现节点级 props 校验器，行为待 S04/契约侧确认。
- 建议：补齐 schema 或从 Vue 定义中移除未登记变体。

### P2-10（新发现）表单族事件未登记入 eventSchema，值收集仅靠 fieldKey 内部映射

- 证据：`switch-row`/`radio-group`/`form-input`/`address-picker` 注册表 `eventSchema: []`；值收集在 `LowcodeNode.vue:118/133/221/92` 按 `fieldKey` 内部回调，不经过页面动作表。
- 后果：无 `fieldKey` 的输入控件不参与收集，且无文档化契约；表单提交/校验链路出问题时，组件层无可观测事件轨迹。
- 建议：在注册表补 `change/input` 事件声明或文档化 fieldKey 收集协议。

### P3-11（新发现）FormInput 无 maxlength、无脱敏类型，手机号/验证码类输入明文且长度不限

- 证据：`LowcodeFormInput.vue:68` `inputType` 仅区分 number/text；模板无 `maxlength`/`password`；schema `type` 枚举 text/number/textarea。
- 合规关联：组件本身不展示已存手机号（地址簿源只下发 `phoneMasked`，注册表 L192-199），但作为通用表单控件被用于收集手机号/验证码时，无长度约束与掩码输入。
- 建议：补 `maxlength`、`password/phone` 类型与输入校验钩子。

### P3-12（可访问性）卡片/按钮/单选缺 ARIA 语义；配色无对比度护栏

- 证据：仅 `switch-row` 有 `role="switch"`/`aria-checked`；`user-card` 按钮、订单/FAQ 行、`radio-group`、`form-button` 均无 role/aria-label；`radio-group` 选中态无 `aria-checked`。
- 配色 props（textColor/accentColor/buttonTextColor 等）为自由颜色串，schema 不约束与背景的对比度；运营可配成近背景色文字。
- 建议：补按钮/单选语义与标签；深色/浅色对比度校验列入编辑器侧检校。

### P3-13（合规护栏）注销入口、同意历史、通知类别可被运营布尔开关隐藏，无最低可见性约束

- 证据：`showDeleteAccount/showLogout`（account schema L591-592）、`showHistory`（consent L566）、`showKinds`（notification L544）均为运营可关布尔。
- 后果：页面编排可把账号注销入口、协议同意记录、通知退订类别整体隐藏；从产品合规角度，主体注销权与同意透明度入口不应随页面布局被摘除。
- 建议：对合规相关开关加最低可见性约束（如注销入口不可在已登录壳中隐藏），或在发布门禁中校验。

### P3-14（正向确认）订单/骑手/钱包/邀请/反馈卡片不自行拉数；settings 三块走 token 鉴权，租户不可被参数注入

- 证据：数据卡片组件内无 `services/api`/`Taro.request` 导入（扫描 `apiHits` 仅命中三个 settings 组件）；数据源注册表 `ds-secondhand-orders` L757-774、`ds-errand-orders` L741-755、`ds-rider-*` L776-812 均 `method:'get'`、`scope:'tenant'`，`role/state` 为 contextParams 且带正则白名单，注释明确"来自路由，不从表单取"；`desensitization:'masked'`。
- settings 三块经 `apiClient`（token store + session），组件 props 不接收 tenantId/schoolId。
- 备注：服务端鉴权与租户隔离本片未跑后端集成测试（见未能验证）。

### P3-15（继承风险）登出远端失败被吞后仍清本地态，弱网下远端会话窗口仍有效

- 证据：`LowcodeSettingsAccount.vue:187` `logout(...).catch(() => undefined)`，`finally` 清本地态；与原生 `settings/index.vue:630-641` 同形。
- 后果：登出请求失败时本地已退、远端会话未撤销；低代码与原生口径一致，属继承风险，非本片新引入。
- 建议：远端登出失败时提示"未能退出远端会话"并提供重试，而非静默清态。

### P3-16（新发现）PostCard 正文无截断，长文撑高卡片；计数未传时空白

- 证据：`LowcodePostCard.vue:143-146` content 仅 `word-break:break-word`，无 `-webkit-line-clamp`；模板 L30/L34 直接渲染 `likeCount/commentCount`，组件自身无零值兜底（`LowcodeNode.vue:710-711` 在分发层 `?? 0`，单独挂载组件时空白）。
- 建议：补行数/省略 props；计数缺省显示 0。

### P4-17（测试缺口）AddressPicker 无直测 spec；未绑定地址簿数据源

- 证据：components 目录 17 个 `.spec.ts`，无 `LowcodeAddressPicker.spec.ts`；options 为静态数组，注册表 `ds-address-book`（L600-606）未被该组件引用。
- 建议：补显隐/禁选/选择上抛用例；评估是否接地址簿源。

### P4-18（观察）时间格式化在组件内重复实现，未确认与共享 formatDateTime 同源

- 证据：`FeedbackThread.vue:90-97`、`InviteTier.vue`、Account 历史时间各自 pad 到分钟；非法日期原样露出（不伪造"刚刚"，口径正向）。
- 建议：时间格式化收敛到共享工具，避免各组件时区/精度分叉；本片未比对共享层实现。

---

## 5. 原生页对照漂移（settings / secondhand / errand 三组）

| 维度 | 原生实现 | 低代码组件 | 漂移风险 |
| --- | --- | --- | --- |
| **settings 字段** | 协议、注销、登出 + 私信策略 4 选 1 + 4 个展示开关 + 通知偏好 + 同意记录；隐私表单 `updateProfilePrivacy` 持久化 | 四块拆分：Appearance(语言/主题/字号)、Account(协议/注销/登出)、Consent(同意记录)、Notification(类别开关)；无私信策略/展示开关/保存 CTA | 低代码壳上线后两组服务端偏好静默消失（F6） |
| **settings 交互/错误** | `saveError/savedAt` 反馈；注销/登出清搜索历史；`describePageError` 分类错误 | 注销/登出不清搜索历史（F1）；Appearance 本地偏好直写无保存反馈；错误态仅 settings 三块有 | 残留隐私数据；偏好保存成败无感知 |
| **settings 权限** | 页面级会话守卫；`getProfilePrivacy` 失败进 error 态 | Account 按本地 sessionStore 显隐登出按钮；Consent/Notification 直接拉接口，401 进 error 态，无登录引导 CTA | 未登录访问低代码设置壳时仅见错误/重试，无去登录入口 |
| **secondhand 字段** | 订单列表 + 详情；状态机全字段、截止时间、费用拆分、仲裁态 | 只读卡片：订单号/对方/金额/退款/交付/担保/时间/取件/仲裁/跑腿单/留言，12 个显隐开关 | 字段子集一致；截止时间文案与倒计时未在卡片呈现（原生有 deadline 展示） |
| **secondhand 交互** | 按状态出付款/发货/确认/退款/仲裁按钮，`pendingOrderId` 防重 | 无任何写按钮；整卡 tap 回原生详情，未配 actionId 时静默（F7） | 有意收敛，但缺"仅展示"兜底；交易关键动作在低代码页不可达 |
| **secondhand 错误处理** | 页级加载/空态/动作失败 toast；按钮禁用态 | 组件内仅空态；loading/error 依赖壳层数据源状态 | 壳层编排失误时卡片可能空挂 |
| **errand 字段** | 发单/接单双视角；悬赏/到手/取送点/物品/估值/期望时间/来源/交接 | 只读卡片同子集；`showRiderNet/showLocations/...` 7 个开关 | 基本对齐；交接/转交上下文不在卡片 |
| **errand 交互** | 接单/转交/报价/撤回/确认 + 骑手资格闸门（`riderGate`） | 无写动作；资格判断在 `rider-onboarding-card` 独立呈现 | 低代码跑腿列表不可承接履约流程，入口必须回原生 |
| **errand 错误处理** | 各动作独立失败 toast；交接目标校验 | 组件无动作失败路径；仅空态 | 同上，依赖壳层 |

---

## 6. 空态 / 加载态 / 错误态 / 长列表长文本

- **三态覆盖**：Consent、Notification 组件内有 loading/error/ready + 点击重试；Account 无远端读，按本地登录态显隐；Appearance 本地态无错误路径。
- **数据卡片**：Secondhand/Errand/Rider/Invite/Wallet/Feedback/HelpFaq/UserCard/PostCard 组件内只实现空态；loading/error 由数据源 `failureState` 与页面壳承接（本片未验壳层实现）。
- **长列表**：schema `items.maxItems = 50`；组件 `v-for` 无虚拟滚动/分页游标处理，分页续加载属壳层职责。
- **长文本**：PostCard 正文无截断（F16）；订单标题、反馈正文、FAQ 答案未见行数约束；Rider `deniedReason` 上限 512 字（schema）。
- **空态文案问题**：InviteTier 空态误用错误键（F8）；其余空态文案可经 `emptyText` prop 覆盖。

## 7. 可访问性与合规

- **隐私同意默认值**：Consent 不预置勾选，未同意才出按钮；同意记录默认可见（可被 `showHistory` 隐藏，F13）。
- **通知开关默认值**：初始态来自服务端 `mutedKinds`，无本地默认开启；失败回读（F3 竞态除外）。
- **手机号/地址明文**：地址簿源只下发 `phoneMasked`（注册表 L192-199）；订单/跑腿字段标 `masked`；本片组件内未发现直出明文手机号的路径。AddressPicker options 为运营手填，若手填明文号码需编辑器侧约束。
- **ARIA**：见 F12。
- **写操作合规**：注销双确认 + 危险色；同意按 docKey+version 记录；偏好全量覆盖。注销 reason 写死中文（F2）；表单收集手机号/验证码的掩码与长度约束缺口见 F11。

## 8. "运营可编排"与"业务正确性"冲突点

| 暴露给运营的字段 | 所在组件 | 可能后果 |
| --- | --- | --- |
| `showDeleteAccount` / `showLogout` | settings-account | 隐藏注销/退出入口，主体注销权不可达（F13） |
| `showHistory` | settings-consent | 隐藏同意记录，削弱知情同意透明度（F13） |
| `showKinds` | settings-notification | 隐藏通知退订类别，用户无法按类退订 |
| `openLabel`（自由文本 ≤24） | 订单/骑手卡 | 文案可写成"去付款/去接单"等动作暗示，但卡片内并无对应写动作，误导用户（F7） |
| `followStatus`（自由文本） | user-card | 可填任意 promo 文案；按钮行为却只是卡片跳转（F4） |
| `options`（radio/address 自由选项） | radio-group / address-picker | 选项值不经服务端枚举校验，错误值进入表单提交面 |
| `textColor/accentColor/buttonTextColor` 等自由颜色 | 全部 | 可配成与背景低对比文字，可读性/无障碍受损（F12） |
| `items` 覆盖（FAQ/订单/卡片） | help-faq 等 | 运营直填文案绕过词典，多语言下出现单语内容；FAQ 答案可被改成不实信息（内容治理需复核） |
| `fieldKey` | 表单族 | 同名 fieldKey 覆盖服务端期望字段名，提交映射错位（收集链路在 S04） |

---

## 9. 可执行证据清单

1. **E1** 文案/属性/写操作矩阵：`work/scan-s05.mjs` 扫描 18 文件，结果 `work/scan-s05.json`、`work/matrix.md`；命令 `node work/scan-s05.mjs`（在代理工作目录）。
2. **E2** spec 全绿：`apps/mini-program/` 下 `npx vitest run --no-cache --no-fsModuleCache <17 个 spec>` → 17 文件 85 例 passed；AddressPicker 无 spec。
3. **E3** i18n 门禁：仓库根 `node scripts/v2/check-i18n-keys.mjs` → 2683 key 四语可解析。
4. **E4** 注销 reason 字面量：`LowcodeSettingsAccount.vue:159`；原生对照 `pages/settings/index.vue:556`。
5. **E5** 搜索历史清理缺失：组件目录 Grep `v2_search_history|removeStorage` 命中 0；原生 `settings/index.vue:576,639`。
6. **E6** follow-tap 事件复用：`LowcodeNode.vue:759` 绑定 `onShellZoneTap`；L1450 实现；注册表 `user-card` eventSchema 仅 tap。
7. **E7** 数据源只读/租户隔离：`data-source-registry.ts:741-812`（GET、scope tenant、contextParams 正则白名单、masked）。
8. **E8** 写组件分类：`component-registry.ts:538-539, 561-562, 585-586` orchestration/securityClass 取值；校验规则 L278-283。

## 10. 未能验证

- **真机/H5 渲染**：jsdom 下组件结构与事件已验；小程序 WebView、暗色模式、长列表真实滚动与图片加载未在真机验证。
- **服务端写接口**：recordConsent / updateNotificationPreferences / deleteAccount / logout 的服务端幂等键、权限拦截、401/403 分支未跑后端集成测试；本片只核到客户端 API 封装与契约路径。
- **运营面板实况**：schema 字段是否在编辑器面板暴露、未知 props 是否被剥离，属 S02/S04 范围，本片未核前端编辑器与发布校验链路。
- **壳层三态与分页**：数据源 loading/error/empty 编排、游标续载、失败重试 UI 在页面壳（LowcodePage/数据源适配器），本片未深入；组件内空态之外的表现以壳层为准。
- **原生交易页全量对照**：secondhand-order(4859 行)/errand-order(2314 行) 仅按状态按钮、闸门、失败提示抽样比对，未逐分支核对全部截止时间/费用拆分/仲裁文案。
- **表单提交链路**：fieldKey 收集、settings-save/form-submit 动作映射在分发层，本片只确认事件接线存在，未验证提交报文与服务端校验。
- **存储可用性兜底**：`Taro.removeStorageSync` 等本地存储在不可用环境的行为，本片未模拟。

## 11. 本片验收标准（对照 SPEC §3）

- [x] 18 个组件逐组件列出可自定义字段与改不了的文案/行为（§3、矩阵 §2）。
- [x] `t('mini.*')` 逐文件计数 + 分类 + 样例行号（`work/scan-s05.json`）；区分标题/CTA/状态/错误/标签。
- [x] 夹带写操作的组件逐个标注鉴权、幂等、失败态、乐观更新、双击保护（§3.1/3.3/3.4、F3/F15）。
- [x] 自行拉数 vs 注册表数据源结论成文（§3.5、F14）。
- [x] settings / secondhand / errand 三组原生对照漂移矩阵（§5）。
- [x] 空态/加载态/错误态/长列表长文本结论（§6）。
- [x] 可访问性与合规：同意默认值、通知默认值、明文手机号/地址（§7、F11/F13）。
- [x] 编排冲突点字段级清单（§8）。
- [x] 发现 ≥15（本片 18）；新发现/实质修正 ≥8（本片 12）；可执行证据 ≥5（本片 8）；矩阵 ≥1；未能验证一节；含对基线 P1-8 的修正（F2）。
