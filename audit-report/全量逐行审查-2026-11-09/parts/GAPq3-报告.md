# GAPq3 审查报告 — 小程序侧 services/shared/stores 补缺

- **审查人**: GAP@wave1
- **日期**: 2026-11-09
- **范围**: apps/mini-program/src/v2/ 下 services/api (24 文件)、services (2 文件)、shared (45 文件)、stores (6 文件)，共 77 文件 / 10,429 行
- **起点**: inventory GAPq3.txt 全部 start=0，即从第 1 行读至末行

## 总体评价

本批次为小程序 V2 服务层、共享工具层与 Pinia stores 的补缺审查。代码整体质量较高：

1. **API 层纪律严明**：资金/状态机写操作普遍标注 `skipRetry: true`，幂等键由 apiClient 统一注入；匿名端点（login/register/captcha）显式标注 `anonymous: true`；切校重签令牌落盘 + 清缓存（identity.ts:178-188）有回归测试钉住。
2. **安全意识到位**：content.ts 全路径段 `seg()`=encodeURIComponent；device.ts 用纯 TS FNV-1a 替代 BigInt 以兼容老移动内核；media.ts 内置纯 TS SHA-256 并通过 FIPS 180-4 测试向量；realtime-notify.ts 靠负载键而非 type 区分通知帧与聊天帧。
3. **测试覆盖充分**：每个 API 模块都有接线 spec（mock Taro.request，断言 URL/方法/鉴权头/请求体透传）；关键并发与生命周期逻辑（refresh-lease、realtime-notify、tokens-lifecycle）有针对性的确定性测试。
4. **降级路径完整**：媒体上传 H5/weapp 三源降级（media.ts:114-130）；低代码资产解析失败返回空串不伪造 CDN URL（lowcode.ts:49）；提现能力查询前置禁用（money.ts:79-81）。

## 发现汇总

| 编号 | 严重度 | 类别 | 文件 | 行 | 摘要 |
|------|--------|------|------|----|------|
| GAPq3-001 | P3 | 安全加固 | trade.ts | 110-191 | 路径段插值未 encodeURIComponent，与 content.ts 的 seg() 不变量不一致 |
| GAPq3-002 | P4 | 死代码 | trade.ts | 150-155 | TRADE_PATHS.pay 与 secondhandOrderPay 重复 |
| GAPq3-003 | P4 | 文档-代码不一致 | trade.ts | 962-965 | useAddress 注释称"失败静默吞掉"但无 catch |
| GAPq3-004 | P4 | 格式 | content.ts | 143 | contentThreadPager 函数体挤在签名行 |

## 逐模块备注

### services/api/
- **content.ts**：628 行内容/社交/DM/通知/媒体聚合层。路径段编码规范。投票/组局/收藏/关注/拉黑/举报/批量下载 URL 全覆盖。
- **trade.ts**：949 行二手+跑腿+骑手+地址簿最大模块。状态机动作端点纪律好（skipRetry）。跑腿 V4 履约契约（定位同意、阶段证据、收货码、联系窗口、交接）完整。
- **identity.ts**：289 行认证/学生认证/MFA/密保/切校。deleteAccount 用 DELETE 带 body 是刻意选择（reason 不进 access log）。
- **media.ts**：209 行含纯 TS SHA-256（FIPS 向量通过）、三源文件读取降级、H5 同源代理上传。
- **device.ts**：148 行设备 ID + 指纹。FNV-1a 两遍不同初值拼接，Number 精度内无 BigInt 依赖。
- **growth.ts**：153 行积分/签到/邀请/任务/兑换商城。
- **money.ts**：93 行钱包/支付/退款/提现。金额 *Minor 整数口径。
- **refresh-lease.ts**：167 行跨标签刷新单飞协调（Web Locks 原子化 + 心跳续期 + 三类明确结局）。
- **lowcode.ts**：62 行低代码运行时页拉取 + 资产 URL 缓存与在途去重。
- **nav.ts / support.ts**：13/19 行简单 GET 包装。

### services/
- **realtime-notify.ts**：249 行通知实时帧消费端。generation 代次防晚到回调，退避重连，未登录不连。

### shared/
- 45 个文件覆盖匿名头像/昵称、剪贴板、并发原语、崩溃缓冲、表情历史、错误上报、导航配置、离线横幅、引导、海报生成（5 文件）、隐私授权、下拉刷新手势、搜索高亮、分享链接、壳事件总线、订阅消息、TabBar 角标、主题、Toast，以及 design-tokens.scss / icons.scss 样式令牌。
- 普遍为小而精的工具函数，配套 spec 覆盖核心分支。

### stores/
- **pinia.ts** (16 行)：createPinia 实例导出。
- **locale.ts** (33 行)：语言选择持久化。
- **draft.ts** (147 行)：草稿自动保存与恢复。
- **session.ts** (71 行)：会话态同步（token 生命周期事件订阅）。

## 未验证项

- 本批为只读静态审查，未运行 `pnpm test` 或 `pnpm type-check`；测试通过性以仓库既有 CI 为准。
- SHA-256 纯 TS 实现的 FIPS 向量已在 media.upload.spec.ts:28-33 钉死，但未做超大文件（>100MB）性能实测。
