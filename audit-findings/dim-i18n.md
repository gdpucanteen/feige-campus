# I18n 国际化维度审计报告 (dim-i18n)

- 审计日期：2026-09-10
- 审计方式：只读静态扫描（程序化 key 比对 + 引用交叉核对 + 人工抽查），未修改任何源文件
- 审计范围：
  - 后端：`server/feige-common/src/main/resources/i18n/messages*.properties`（默认 zh-CN / en_US / zh_TW / ja_JP）
  - 共享语言包：`packages/i18n/src/locales/{zh-CN,en-US,zh-TW,ja-JP}/`（11 个模块文件 + 顶层聚合 `{lang}.json`）
  - 管理后台：`apps/admin/src`（vue-i18n，`@feige/i18n`）
  - 小程序：`apps/mini-program/src`（t('中文原文') 回退模式）

---

## 总体结论

| 维度 | 结论 |
|---|---|
| 后端四语言 | **全对齐**（45 key × 4 语言，0 缺失，占位符 0 差异）；ja_JP 有明显机翻感（项目已自知，I18N-004 标记 needs-native-review） |
| 后端引用完整性 | **全覆盖**：35 个 ErrorCode messageKey + GlobalExceptionHandler 10 个硬编码 key = 45 = 文件 key 总数，无缺失、无死 key；`ErrorCodeI18nCoverageTest` 守护了这两类 |
| admin 四语言 | 模块文件 key **全对齐**（ja-JP 每模块多 1 个 `@review` 审校标记，属预期）；但存在 **聚合文件与模块文件漂移**（3 个 key 只在聚合文件里 → 运行时显示原始 key）与 **6 个 en-US 空值** |
| admin t() 模式 | **混合模式**：60 个 `admin.*/common.*` 点号 key 全部存在；另有 **1073 处 t('中文原文')** 完全绕过语言包（任何语言下都显示中文） |
| 小程序 | t('中文') 包装约 1924 处；**未包装硬编码中文约 400+ 处（122/159 个 .vue 文件）**；其中 `pages/dynamic/renderers/` 整个目录 **58 个组件 0 处 t()** |
| 插值/复数/格式化 | 后端 `{0}` 与前端 `{x}` 占位符四语言一致；**全项目零复数处理**；金额 `¥` 硬编码 80+ 处；日期格式不随 locale 变化 |
| 语言切换链路 | admin 完整可用（切换器 → 响应式 → 持久化 → 后端同步 → Element Plus 跟随）；**小程序无语言切换入口**（链路其余环节已通） |
| 守护设施 | 后端有测试守护；**前端 check-missing/check-modules/verify-all 脚本存在但未接入 CI**，且不校验"聚合↔模块漂移"与"被使用 key 存在性" |

---

## A 表：后端缺失矩阵

程序化比对结果（key 数）：messages.properties = messages_en_US = messages_zh_TW = messages_ja_JP = **45**。

| 检查项 | 结果 |
|---|---|
| key 缺失（任意语言） | **0** |
| key 多余（任意语言） | **0** |
| `{0}`/`{1}` 占位符跨语言差异 | **0** |
| ErrorCode messageKey 缺失 | **0**（34 个枚举常量 + VALIDATION_ERROR 共 35 key，逐一核对） |
| GlobalExceptionHandler 硬编码 key 缺失 | **0**（10 个：common.missing_param / method_not_supported / resource_not_found / auth_failed / system_error_retry / duplicate_submit / illegal_argument / malformed_request / type_mismatch / unsupported_media_type） |
| 文件中定义但从未被引用的死 key | **0**（45 = 35 ErrorCode + 10 handler，精确 1:1） |

**守护测试覆盖面**（`server/feige-common/src/test/java/com/feige/common/result/ErrorCodeI18nCoverageTest.java`）：
- 覆盖：全部 ErrorCode messageKey × 4 bundle + handler 硬编码 10 key × 4 bundle。足够，因为当前生产代码中 `MessageUtils.get("字面量")` 全部集中在 GlobalExceptionHandler。
- 不覆盖（潜在漏网）：① Bean Validation 注解消息 —— **13 个 DTO/Java 文件、40 条硬编码中文 message**（如 `PartyCreateDTO` 的 `@NotBlank(message = "标题不能为空")`），这些走 Hibernate Validator 直接返回，不经 MessageSource，任何语言下都是中文；② 未来新增的非 ErrorCode 调用点无强制扫描。
- 回退行为：`useCodeAsDefaultMessage=true`（注释确认）→ 缺 key 时把 key 原样返回给用户；该风险已被守护测试压制。

**文案质量抽查**：
- en_US：自然、无机翻感（如 `common.too_many_requests=Too many requests, please try again later`）。
- zh_TW：整体正确、采用台湾用语（支援/資料/重新整理/帳號/檔案）；小瑕疵：`type_mismatch=參數類型不匹配`（台湾惯用「型別不符」）、`validation.error=參數校驗失敗`（台湾惯用「參數驗證」）。
- ja_JP：机翻感明显，与 I18N-004 "需母语审校" 标记一致。例：
  - `common.too_many_requests=リクエストが多すぎます。後でもう一度お試しください`（「後で」接续生硬，惯用「しばらくしてからもう一度お試しください」）
  - `common.duplicate_submit=操作競合。重複送信しないでください`（名词堆叠）
  - `user.wechat_api_error=WeChat API呼び出し失敗`（体言止め风格不统一）
  - `errand.*=お使い注文`（「お使い注文」不自然，惯用「お使い依頼/代行」）

---

## B 表：admin / packages/i18n 缺失与缺陷

模块文件 key 数（zh-CN / en-US / zh-TW / ja-JP）：

| 模块 | key 数 | 备注 |
|---|---|---|
| admin | 516/516/516/517 | ja-JP 多 1 个 `@review` 审校标记（预期） |
| payment | 83/83/83/84 | 同上 |
| social | 110/110/110/111 | 同上 |
| user | 52 | 同上 |
| content | 61 | 同上 |
| common | 51 | 同上 |
| errand | 27 | 同上 |
| trade | 22 | 同上 |
| ai/course/validation | 5/6/6 | 同上 |
| 合计 | 939（聚合文件 942，见 B-1） | |

跨语言缺失：**0**（以 zh-CN 为基准逐语言比对）；跨语言占位符差异：**0**。

| 编号 | 严重度 | 问题 | 位置 | 说明 |
|---|---|---|---|---|
| B-1 | **高** | 聚合文件与模块文件漂移：`admin.reportHandleConfirm` / `admin.reportActionApprove` / `admin.reportActionReject` 存在于 4 个顶层聚合 `{lang}.json`，但**不存在于任何运行时实际加载的 `{lang}/admin.json` 模块文件** | 使用点 `apps/admin/src/views/content/reports.vue:61-64`；漂移对比 `packages/i18n/src/locales/*.json` vs `*/admin.json` | 运行时 `createI18n` 初始消息 + `initLocaleModules()` 只加载 common.json + 10 个模块文件，聚合文件不参与运行时。因此举报处理弹窗在**所有语言下显示原始 key 文本 `admin.reportHandleConfirm`**。zh-CN 聚合文件(9/9 01:50)比模块 admin.json(8/16) 新，说明是手工改了模块后聚合未重跑或反向漏同步 |
| B-2 | **中** | en-US 存在 6 个空值 key：`admin.monitor.person`、`admin.pageBuilder.blocks.rank`、`admin.dashboard.unitPerson/unitPost/unitComment/unitYuan` | `packages/i18n/src/locales/en-US/admin.json` | 英文用户对应位置渲染为空白（单位后缀如「人/篇/条/元」缺失） |
| B-3 | **高** | 混合 t() 模式：admin 源码共 1136 个去重 t() key，其中**点号 key 仅 60 个**，**中文原文 key 1073 个** | `apps/admin/src/views/**`（如 activity.vue 全部 t('活动管理')/t('暂无活动数据')…） | vue-i18n 无 missing handler、`fallbackLocale:'zh-CN'`：中文 key 在 4 种语言下都查不到 → 返回 key 本身。**效果：切到 English/日本語/繁體后，这 1073 处仍显示简体中文**。语言包中 942 key 的四语言翻译只有 60 个点号 key 在消费，其余 ~880 key/语言为闲置资产 |
| B-4 | 低 | 回退行为确认（无崩溃风险）：缺失 key 的 vue-i18n 默认行为 = 返回 key 原文（开发环境另有 missingWarn 控制台告警） | `packages/i18n/src/index.ts:115-125`（未配置 `missing` 钩子） | zh-CN 下 t('中文') 恰好"看起来正常"，掩盖了 B-3 |
| B-5 | 中 | 数据与翻译比较的反模式（BUG-35 同类）：`v-if="wechatConfig.privateKeyContent === t('已上传')"` | `apps/admin/src/views/mini-program/pay-config.vue:91` | 服务器返回值与 t() 结果比较，非 zh-CN 语言下永远为 false。小程序侧同类 bug 已修（`package_schedule/pages/review-add/index.vue:80` 注释），admin 侧仍有残留 |
| B-6 | 低 | ja-JP 每个模块多出的 `@review: "needs-native-review"` 标记 key 会被 flatten 为 key（无消费者，无害但混入 key 空间） | 11 个 `ja-JP/*.json` | 建议改用文件级注释或独立 manifest |

抽样说明：任务要求抽样 50 个模板 t() key 核对存在性 —— 实际**全量**核对了全部 60 个点号 key（0 缺失）+ 全部 1073 个中文 key（在语言包中均"不存在"，依赖回退显示原文）。

---

## C 表：小程序硬编码中文 Top 30（用户可见）

统计口径：`apps/mini-program/src` 全部 159 个 .vue；剥离注释/绑定表达式后仍含 CJK 的模板文本节点、模板属性字面量、script 中 showToast/showModal/空态配置等的 title/content/label/text 字段（排除 t() 包裹项与注释）。**未包装中文约 400+ 处，分布于 122/159 个文件**；t() 已包装中文 key 约 1924 处（包装率约 82%）。

| # | 文件 | 处数 | 示例（已人工核实） | 必须包 t() 的理由 |
|---|---|---|---|---|
| 1 | pages/search/index.vue | 22 | `label: '综合排序'`、`label: '最新发布'`（排序 action sheet，script 222-262 行，同文件相邻行已用 t('帖子') 形成不一致） | 高频入口，同数组混用两种风格 |
| 2 | package_trade/pages/party/publish/index.vue | 16 | `{{ '📅 日期:' }}` 等表单标签；另 `payType === '在线收费'` 以中文字符串做业务枚举值 | 表单标签需翻译；业务枚举建议改 code 值 + 显示层映射 |
| 3 | package_schedule/pages/add/index.vue | 10 | `+ 添加时间段` | 按钮 |
| 4 | package_trade/pages/secondhand/publish.vue | 10 | `label: '全新'`（成色选项） | 选项标签 |
| 5 | pages/dynamic/renderers/LotteryWheelBlock.vue | 10 | `title: '参与成功'/'参与失败'`、`'幸运抽奖'`（**整文件 0 处 t()**） | toast + 页面标题 |
| 6 | package_schedule/pages/edu-system/index.vue | 9 | `• 使用教务系统的学号和密码登录` | 帮助说明整段 |
| 7 | package_schedule/pages/schedule/index.vue | 8 | `{{ ['一','二','三','四','五','六','日'][d-1] }}`（星期数组，28 行） | 星期名必须随 locale |
| 8 | package_trade/pages/secondhand/index.vue | 8 | 主要为多行属性内的误报，实为已包装 | 复核后多可豁免 |
| 9 | pages/index/index.vue | 8 | `Taro.showToast({ title: '页面打开失败' })`（311 行） | 首页错误 toast |
| 10 | package_schedule/pages/settings/index.vue | 7 | `分钟`（单位） | 单位后缀 |
| 11 | package_trade/pages/secondhand/my-center.vue | 7 | `text: '暂无在售商品'`、`hint: '把闲置挂上来…'`、`actionText: '去发布'`（201 行空态配置对象） | 空态整组 |
| 12 | pages/chat/index.vue | 7 | 多行属性误报为主（`t('聊天')` 已包装） | 复核后多可豁免 |
| 13 | pages/dynamic/renderers/SignCalendarBlock.vue | 7 | `每日签到`（标题）、`title: '签到成功'`（44 行 toast，**整文件 0 处 t()**） | 标题+toast |
| 14 | pages/my-follow/index.vue | 7 | 多行属性误报为主 | 复核后多可豁免 |
| 15 | pages/my-posts/index.vue | 7 | 同上 | 同上 |
| 16 | package_errand/pages/errand-publish/index.vue | 6 | 多行属性误报为主 | 同上 |
| 17 | package_misc/pages/recharge/index.vue | 6 | `1. 资源点及会员用于论坛的AI搜索、悬赏等增值功能的使用，具体以服务界面为准;`（55 行起的规则长文） | 付费规则文案，合规敏感 |
| 18 | package_trade/pages/secondhand/my-orders.vue | 6 | `text: '暂无订单'`、`hint: '看中的好物就大胆下单…'`、`actionText: '去逛逛'`（175 行） | 空态整组 |
| 19 | pages/chat-list/index.vue | 6 | 多行属性误报为主 | 同上 |
| 20 | pages/dynamic/renderers/ActivitySignupListBlock.vue | 6 | `title: '报名成功'`（toast，**整文件 0 处 t()**） | toast |
| 21 | pages/dynamic/renderers/ClockInCalendarBlock.vue | 6 | `title: '打卡成功'`（toast，**0 处 t()**） | toast |
| 22 | pages/dynamic/renderers/PlateGridBlock.vue | 6 | `title: '操作失败'`、`'板块'`（**0 处 t()**） | toast+标签 |
| 23 | pages/my-fans/index.vue | 6 | 多行属性误报为主 | 同上 |
| 24 | pages/notification/index.vue | 6 | 多行属性误报为主 | 同上 |
| 25 | components/OnboardingOverlay.vue | 5 | `title: '校园论坛'`（引导弹窗标题） | 首次启动可见 |
| 26 | package_ai/pages/ai-chat/index.vue | 5 | `思考中...` | AI 会话状态文案 |
| 27 | package_misc/pages/hot-posts/index.vue | 5 | `热度`（榜单列头） | 列头 |
| 28 | package_misc/pages/verify/index.vue | 5 | `您好！作为一款针对中国高校用户的论坛社区类产品，根据2017年网…`（合规声明长文） | 合规文案 |
| 29 | pages/dynamic/renderers/VipCardBlock.vue | 5 | `到期` 等（**0 处 t()**） | 卡片标签 |
| 30 | pages/vote/index.vue | 5 | 多行属性误报为主 | 同上 |

结构性补充：
- **pages/dynamic/renderers/ 共 58 个 .vue 组件，0 处 t()** —— 页面装修渲染器是后台可配置直接触达 C 端用户的整块功能，完全未国际化（其中 LotteryWheel/SignCalendar/ClockInCalendar/ActivitySignupList/PlateGrid/VipCard/InvitePoster/PartyList/RatingCard/ErrandList/RiderRanking/SecondhandList/ExchangeGrid/WalletCard/SevenDayEntry 均在上表或同类）。
- 误报说明：表中标注"多行属性误报"的行，扫描器把 `:placeholder="t('…')"` 跨行属性中的中文计为未包装，人工复核后多为已包装；即使全部剔除，实打实的未包装中文仍在 **300+ 处**（以 renderers、search、secondhand、schedule、recharge、verify 为主）。

---

## D 结构性建议

1. **修复 B-1（唯一用户可直接看到原始 key 的缺陷）**：把 `reportHandleConfirm/reportActionApprove/reportActionReject` 补入 4 个 `{lang}/admin.json`，或重跑 `pnpm --filter @feige/i18n verify-all` 前先修脚本。根因是双份数据源（模块文件 + 聚合文件）无一致性校验。
2. **消灭双数据源**：聚合 `{lang}.json` 无运行时消费者（admin/mini 均只加载模块文件），建议生成物化（构建产物或 .gitignore）或加 CI 校验"聚合 = Σ模块"。
3. **前端 i18n 守护接入 CI**：`packages/i18n/scripts/{check-missing,check-modules}.mjs` 存在但 `ci.yml` 未调用；且二者都只查"语言间缺失"，不查"聚合↔模块漂移"（B-1）与"被使用 key 存在性"（可仿照后端 ErrorCodeI18nCoverageTest：扫描 `t('...')` 字面量 → 校验存在于当前语言包或符合中文回退约定）。
4. **admin 收敛 t() 模式**：1073 处 `t('中文')` 建议逐步迁移到点号 key（语言包已有 942×4 的存量翻译可用）。迁移前先给 vue-i18n 配 `missing` 钩子或约定 `t('中文')` 仅允许出现在 zh-CN 单语言部署场景；否则 en/ja 用户看到的 admin 一直是中文壳 + 局部翻译。
5. **小程序补语言切换入口**：链路已通（`getStorageSync('lang')` → vue-i18n locale、`Accept-Language` → 后端、`syncLocaleToBackend`），只缺 UI（packages/ui 的 LanguageSwitcher 仅 admin layout 使用）。没有入口意味着四语言语言包在小程序侧完全不可达；同时小程序无一处点号 key，939×4 的共享语言包对 mini 而言基本是死数据（仅 common 模块被两端的点号 key 消费）。
6. **整块功能优先**：`pages/dynamic/renderers/`（58 组件）与 secondhand/search/schedule/recharge/verify 页面是硬编码重灾区，建议按"渲染器组件 props 默认值 → toast/空态 → 页面标签"顺序批量包 t()；注意 party/publish 的 `'在线收费'` 是业务枚举，需先改数据契约再翻译，否则会出现"文案改了逻辑就坏"。
7. **补齐复数与格式化**：全项目无任何复数处理（vue-i18n 管道语法与后端 ChoiceFormat 均未使用），中文不敏感但 en/ja 下「1 条评论/2 comments」类文案只能写死；金额 `¥` 硬编码 80+ 处、日期格式固定 zh 风格（仅 VersionHistoryDialog 用了浏览器默认 `toLocaleString()`，语言不随应用 locale），如认真支持 en/ja 建议统一 `Intl.NumberFormat/DateTimeFormat` 并随 locale 切换。
8. **Bean Validation 消息国际化**：40 条硬编码中文 message（13 个 DTO）建议改为 `{key}` 占位引用 ValidationMessages.properties，或沿用现有 ErrorCode 通道抛 BusinessException，否则日文/英文用户提交表单时错误提示仍是中文。
9. **ja-JP 母语审校落地**：I18N-004 标记已存在（needs-native-review），后端 ja_JP 的机翻感（「後で」「操作競合」「お使い注文」）与前端 ja 翻译同源风险，正式发布 en/ja 市场前安排一次人工审校；zh_TW 仅需微调 2 处大陆用语（不匹配→不符、校验→驗證）。

---

## 统计（末行）

**后端 45 key × 4 语言：缺失 0 / 多余 0 / 占位符差异 0；ErrorCode 引用 35 + handler 10 = 45 全覆盖，死 key 0；未国际化盲区：Bean Validation 中文 message 40 条（13 文件）。admin/共享包：模块 key 全对齐（939×4），聚合漂移 3 key（运行时显示原始 key），en-US 空值 6，点号 key 消费 60 / 中文 key 消费 1073（后者全语言显示中文），闲置翻译 ~880 key/语言；占位符差异 0。小程序：159 个 .vue 中 122 个含未包装中文，合计约 400+ 处（复核后 ≥300），renderers 整目录 58 组件 0 国际化，t() 包装率约 82%；金额符号硬编码 81 处，复数处理 0，语言切换入口 admin 有 / mini 无，i18n 守护脚本未接 CI（后端有测试守护）。**
