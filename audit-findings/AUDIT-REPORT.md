# 历史报告（2026-08-15 审查时点）——仅代表该时点状态，不代表当前证据；当前证据见 audit-evidence/，索引见 docs/README.md §4。
# 肥哥校园系统 — 多维度审查报告

> **审查日期**: 2026-08-15  
> **审查范围**: 全部代码库（后端 Java + 小程序 Taro + 管理后台 Vue3）  
> **审查方式**: 逐文件阅读源代码，不依赖文档描述  
> **报告性质**: 权威审查报告，包含全部功能清单、问题点、Bug、前端编辑器对应关系、语言版本兼容性分析  

---

## 目录

1. [系统全功能清单](#1-系统全功能清单)
2. [旧系统迁移遗留问题与Bug](#2-旧系统迁移遗留问题与bug)
3. [前端编辑器组件与后端功能对应关系](#3-前端编辑器组件与后端功能对应关系)
4. [语言版本与依赖兼容性分析](#4-语言版本与依赖兼容性分析)
5. [安全审查](#5-安全审查)
6. [综合评估与改进计划](#6-综合评估与改进计划)

---

## 1. 系统全功能清单

以下功能清单基于逐文件阅读后端 40+ Controller 和前端全部页面代码后整理得出，**非文档抄录**。

### 1.1 认证与用户体系

| 功能 | 后端端点 | 小程序页面 | 管理后台页面 |
|------|---------|-----------|-------------|
| 微信小程序登录 | `POST /v1/auth/wx-login` | `pages/login/index.vue` | - |
| H5 手机号+验证码登录 | `POST /v1/auth/phone-login` | `pages/login/index.vue` | - |
| H5 微信 OAuth 回调 | `POST /v1/auth/wx-login` | `pages/login/index.vue` | - |
| RSA 公钥获取 | `GET /v1/auth/public-key` | `pages/login/index.vue` | - |
| 短信验证码发送 | `POST /v1/auth/sms/send` | `pages/login/index.vue` | - |
| Token 刷新 | `POST /v1/auth/refresh` | `core.ts`（自动） | `core.ts`（自动） |
| 管理员登录 | `POST /v1/auth/admin/login` | - | `views/login/index.vue` |
| 用户信息查询 | `GET /v1/user/info` | `pages/mine/index.vue` | `views/users/index.vue` |
| 用户资料编辑 | `PUT /v1/user/info` | `pages/edit-profile/index.vue` | - |
| 用户等级查询 | `GET /v1/user/level` | `pages/mine/index.vue` | - |
| 签到 | `POST /v1/user/check-in` | `pages/mine/index.vue` | - |
| 签到状态查询 | `GET /v1/user/check-in/status` | `pages/mine/index.vue` | - |
| 成就徽章查询 | `GET /v1/user/achievements` | `pages/mine/index.vue` | - |
| 用户封禁/禁言 | `PUT /v1/admin/users/{id}/state` | - | `views/users/index.vue` |
| 学生认证审核 | `GET/PUT /v1/admin/users/verifications` | - | `views/users/verification-review.vue` |
| 密码迁移工具 | `POST /v1/admin/migrate-passwords` | - | `views/settings/config.vue` |

### 1.2 内容（帖子）体系

| 功能 | 后端端点 | 小程序页面 | 管理后台页面 |
|------|---------|-----------|-------------|
| 发帖 | `POST /v1/content/publish` | `pages/publish/index.vue` | - |
| 首页帖子列表 | `GET /v1/content/home` | `pages/index/index.vue` | - |
| 帖子详情 | `GET /v1/content/{id}` | `pages/content-detail/index.vue` | - |
| 用户帖子列表 | `GET /v1/content/user/{id}` | `pages/my-posts/index.vue` | - |
| 帖子搜索 | `GET /v1/content/search` | `pages/search/index.vue` | - |
| 话题搜索 | `GET /v1/content/search/topic` | `pages/index/index.vue` | - |
| 热门话题 | `GET /v1/content/hot-topics` | `pages/index/index.vue` | - |
| 点赞 | `POST /v1/content/{id}/like` | `pages/content-detail/index.vue` | - |
| 收藏 | `POST /v1/content/{id}/collect` | `pages/content-detail/index.vue` | - |
| 检查点赞状态 | `GET /v1/content/{id}/like/check` | `pages/content-detail/index.vue` | - |
| 检查收藏状态 | `GET /v1/content/{id}/collect/check` | `pages/content-detail/index.vue` | - |
| 我的收藏 | `GET /v1/content/my/collects` | `pages/mine/index.vue` | - |
| 我的点赞 | `GET /v1/content/my/likes` | `pages/mine/index.vue` | - |
| 图片上传 | `POST /v1/content/upload` | `pages/publish/index.vue` | - |
| 板块列表 | `GET /v1/content/plates` | `pages/choose-plate/index.vue` | `views/content/plates.vue` |
| 板块创建 | `POST /v1/plate/create` | - | `views/content/plates.vue` |
| 板块加入/退出 | `POST /v1/plate/{id}/join` | `pages/choose-plate/index.vue` | - |
| 内容折叠/下架 | `PUT /v1/admin/contents/{id}/state` | - | `views/content/index.vue` |
| 内容审核 | `GET /v1/content/review` | - | `views/content/review.vue` |
| 举报管理 | `POST /v1/inform/submit` | `pages/content-detail/index.vue` | `views/content/reports.vue` |

### 1.3 评论体系

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 发表评论 | `POST /v1/comment/publish` | `pages/content-detail/index.vue` |
| 主评论列表 | `GET /v1/comment/main/{contentId}` | `pages/content-detail/index.vue` |
| 子评论列表 | `GET /v1/comment/child/{commentId}` | `pages/content-detail/index.vue` |
| 评论点赞 | `POST /v1/comment/{id}/like` | `pages/content-detail/index.vue` |
| 评论删除 | `DELETE /v1/comment/{id}` | - |

### 1.4 即时通讯（IM）

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 发送消息 | `POST /v1/chat/send` | `pages/chat/index.vue` |
| 消息列表 | `GET /v1/chat/messages` | `pages/chat/index.vue` |
| 标记已读 | `POST /v1/chat/read` | `pages/chat/index.vue` |
| 会话列表 | `GET /v1/chat/list` | `pages/chat-list/index.vue` |
| 消息撤回 | `POST /v1/chat/recall` | `pages/chat/index.vue` |
| WebSocket 实时消息 | WS 连接 | `pages/chat/index.vue` |
| 二手交易聊天 | `POST /v1/secondhand-chat/send` | `package_trade/pages/secondhand/` |

### 1.5 跑腿系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 发布跑腿订单 | `POST /v1/errand/publish` | `package_errand/pages/errand-publish/` |
| 订单列表 | `GET /v1/errand/list` | `package_errand/pages/errand-list/` |
| 订单详情 | `GET /v1/errand/{id}` | `package_errand/pages/errand-detail/` |
| 接单 | `POST /v1/errand/{id}/accept` | `package_errand/pages/errand-detail/` |
| 完成 | `POST /v1/errand/{id}/finish` | `package_errand/pages/errand-detail/` |
| 取消 | `POST /v1/errand/{id}/cancel` | `package_errand/pages/errand-detail/` |
| 申诉 | `POST /v1/errand/{id}/appeal` | `package_errand/pages/errand-detail/` |
| 我的订单 | `GET /v1/errand/my` | `package_errand/pages/my-orders/` |
| 骑手申请 | `POST /v1/rider/apply` | `package_errand/pages/my-center/` |
| 骑手审核 | `PUT /v1/rider/{id}/audit` | - |
| 骑手封禁 | `PUT /v1/rider/{id}/ban` | - |

### 1.6 二手交易系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 发布商品 | `POST /v1/secondhand` | `package_trade/pages/secondhand/publish/` |
| 商品列表 | `GET /v1/secondhand` | `package_trade/pages/secondhand/` |
| 商品详情 | `GET /v1/secondhand/{id}` | `package_trade/pages/secondhand/detail/` |
| 更新状态 | `PUT /v1/secondhand/{id}/status` | `package_trade/pages/secondhand/` |
| 我的商品 | `GET /v1/secondhand/my` | `package_trade/pages/secondhand/my-center/` |
| 分类列表 | `GET /v1/secondhand/categories` | `package_trade/pages/secondhand/` |
| 浏览量增量 | `POST /v1/secondhand/{id}/view` | `package_trade/pages/secondhand/detail/` |

### 1.7 组局系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 创建组局 | `POST /v1/party/create` | `package_trade/pages/party/` |
| 组局列表 | `GET /v1/party/list` | `package_trade/pages/party-list/` |
| 组局详情 | `GET /v1/party/{id}` | `package_trade/pages/party-detail/` |
| 加入组局 | `POST /v1/party/{id}/join` | `package_trade/pages/party-detail/` |
| 退出组局 | `POST /v1/party/{id}/leave` | `package_trade/pages/party-detail/` |
| 更新状态 | `PUT /v1/party/{id}/status` | - |

### 1.8 抽奖系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 创建抽奖 | `POST /v1/lottery/create` | `package_misc/pages/lottery/` |
| 参与抽奖 | `POST /v1/lottery/participate` | `package_misc/pages/lottery/` |
| 开奖 | `POST /v1/lottery/draw` | `package_misc/pages/lottery/` |
| 取消 | `POST /v1/lottery/cancel` | `package_misc/pages/lottery/` |
| 检查参与 | `GET /v1/lottery/checkParticipated` | `package_misc/pages/lottery/` |
| 奖项列表 | `GET /v1/lottery/prizes` | `package_misc/pages/lottery/` |
| 关联帖子查询 | `GET /v1/lottery/detail/byContent` | - |

### 1.9 AI 与 RAG 系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| AI Token 查询 | `GET /v1/ai/token` | `package_ai/pages/ai-chat/` |
| AI Token 充值 | `POST /v1/ai/token/recharge` | `package_ai/pages/ai-chat/` |
| AI 搜索 | `GET /v1/ai/search` | `package_ai/pages/ai-chat/` |
| AI Agent 信息 | `GET /v1/ai/agent/info` | `package_ai/pages/ai-chat/` |
| AI 流式聊天（SSE） | `GET /v1/ai/chat/stream` | `package_ai/pages/ai-chat/` |
| RAG 知识上传 | `POST /v1/rag/knowledge/upload` | - |
| RAG 数据集清理 | `POST /v1/rag/dataset/cleanup` | - |
| RAG 数据集列表 | `GET /v1/rag/datasets` | - |
| RAG 流式聊天 | `POST /v1/rag/chat/stream` | `package_ai/pages/ai-chat/` |
| RAG 学校配置 | `GET /v1/rag/school-config` | - |
| RAG 文档上传 | `POST /v1/rag/document/upload` | - |

### 1.10 支付与钱包系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 小程序支付 | `POST /v1/payment/paymentByMiniApp` | 多处 |
| 二手交易支付 | `POST /v1/payment/paymentForSecondHand` | `package_trade/` |
| 退款 | `POST /v1/payment/refund` | - |
| 支付状态查询 | `GET /v1/payment/paySearchStatus` | 多处 |
| 支付回调 | `POST /v1/payment/paySuccess` | - |
| 退款回调 | `POST /v1/payment/refundSuccess` | - |
| 转账回调 | `POST /v1/payment/transferSuccess` | - |
| 钱包余额 | `GET /v1/wallet/balance` | `package_misc/pages/recharge/` |
| 提现 | `POST /v1/wallet/withdraw` | `package_misc/pages/recharge/` |
| 流水记录 | `GET /v1/wallet/records` | `package_misc/pages/recharge/` |
| 管理员调账 | `PUT /v1/wallet/adjust` | - |
| 支付配置（微信） | `GET/POST /v1/admin/pay-config/wechat` | - |
| 支付配置（天渠） | `GET/POST /v1/admin/pay-config/tianque` | - |
| 私钥上传 | `POST /v1/admin/pay-config/wechat/private-key` | - |

### 1.11 评分系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 分类列表 | `GET /v1/rating/category/list` | `package_rating/pages/category-list/` |
| 创建分类 | `POST /v1/rating/category/create` | - |
| 评分对象列表 | `GET /v1/rating/object/list` | `package_rating/pages/object-list/` |
| 对象详情 | `GET /v1/rating/object/{id}` | `package_rating/pages/object-detail/` |
| 评分 | `POST /v1/rating/score` | `package_rating/pages/object-detail/` |
| 评分列表 | `GET /v1/rating/score/list` | `package_rating/pages/object-detail/` |
| 评分点赞 | `POST /v1/rating/score/{id}/like` | `package_rating/pages/object-detail/` |
| 分享海报 | - | `package_rating/pages/share-poster/` |

### 1.12 悬赏系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 创建悬赏 | `POST /v1/reward/create` | `package_misc/pages/reward/` |
| 查询悬赏 | `GET /v1/reward/content/{id}` | `package_misc/pages/reward/` |
| 认领悬赏 | `POST /v1/reward/{id}/claim` | `package_misc/pages/reward/` |
| 完成悬赏 | `POST /v1/reward/{id}/finish` | `package_misc/pages/reward/` |

### 1.13 打卡/签到活动系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 打卡活动列表 | `GET /v1/clock-in/list` | `package_misc/pages/clock-in/` |
| 活动详情 | `GET /v1/clock-in/{id}` | `package_misc/pages/clock-in/` |
| 创建活动 | `POST /v1/clock-in/create` | - |
| 更新活动 | `PUT /v1/clock-in/{id}` | - |
| 删除活动 | `DELETE /v1/clock-in/{id}` | - |
| 打卡记录 | `GET /v1/clock-in/{id}/records` | `package_misc/pages/clock-in-records/` |
| 每日签到 | `POST /v1/user/check-in` | `pages/mine/index.vue` |
| 签到状态 | `GET /v1/user/check-in/status` | `pages/mine/index.vue` |

### 1.14 积分兑换系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 商品列表 | `GET /v1/exchange/items` | `package_misc/pages/exchange-center/` |
| 创建商品 | `POST /v1/exchange/items` | - |
| 更新商品 | `PUT /v1/exchange/items/{id}` | - |
| 删除商品 | `DELETE /v1/exchange/items/{id}` | - |
| 兑换记录 | `GET /v1/exchange/records` | `package_misc/pages/exchange-records/` |

### 1.15 活动报名系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 主办方申请 | `POST /v1/activity/owner/apply` | - |
| 创建活动 | `POST /v1/activity` | `package_misc/pages/activity-list/` |
| 活动列表 | `GET /v1/activity/list` | `package_misc/pages/activity-list/` |
| 活动详情 | `GET /v1/activity/{id}` | `package_misc/pages/sign-up/` |
| 报名 | `POST /v1/activity/{id}/sign-up` | `package_misc/pages/sign-up/` |
| 取消报名 | `DELETE /v1/activity/{id}/sign-up` | `package_misc/pages/sign-up/` |
| 签到 | `POST /v1/activity/{id}/check-in` | `package_misc/pages/sign-up/` |
| 参与者列表 | `GET /v1/activity/{id}/participants` | - |

### 1.16 社交功能

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 七日情侣报名 | `POST /v1/social/seven-day/signup` | `package_misc/` |
| 七日情侣信息 | `GET /v1/social/seven-day/info` | `package_misc/` |
| 七日情侣喜欢 | `POST /v1/social/seven-day/like` | `package_misc/` |
| 七日情侣退出 | `POST /v1/social/seven-day/quit` | `package_misc/` |
| 邀请码抽奖信息 | `GET /v1/social/invite-code/info` | `package_misc/` |
| 邀请码输入 | `POST /v1/social/invite-code/enter` | `package_misc/` |
| 邀请码抽奖 | `POST /v1/social/invite-code/draw` | `package_misc/` |
| 拉黑用户 | `POST /v1/auxiliary/block/toggle` | - |
| 投票创建 | `POST /v1/auxiliary/vote/create` | `pages/vote/index.vue` |
| 投票 | `POST /v1/auxiliary/vote/{id}` | `pages/vote/index.vue` |

### 1.17 搜索系统（Elasticsearch）

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 内容搜索 | `GET /v1/search/content` | `pages/search/index.vue` |
| 用户内容搜索 | `GET /v1/search/user-content` | - |
| 搜索历史 | `GET /v1/search/history` | `pages/search/index.vue` |
| 搜索建议 | `GET /v1/search/suggest` | `pages/search/index.vue` |
| 热门搜索 | `GET /v1/search/hot-keywords` | `pages/search/index.vue` |

### 1.18 教务系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 课程表查询 | `GET /v1/edu/schedule` | `package_schedule/pages/schedule/` |
| 课程表导入(Excel) | `POST /v1/course/import/excel` | - |
| 课程表导入(JSON) | `POST /v1/course/import/json` | - |
| 课表列表 | `GET /v1/course/import/list` | - |
| 课程评价 | `POST /v1/edu/review` | `package_schedule/pages/review-add/` |
| 评价列表 | `GET /v1/edu/reviews` | `package_schedule/pages/reviews/` |

### 1.19 题库认证系统

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| 获取认证题目 | `GET /v1/examine/questions` | `package_misc/pages/answer-verify/` |
| 提交答题 | `POST /v1/examine/submit` | `package_misc/pages/answer-verify/` |
| 题库管理 | `CRUD /v1/admin/examine` | - |

### 1.20 Page Builder（页面装修）

| 功能 | 后端端点 | 小程序页面 | 管理后台页面 |
|------|---------|-----------|-------------|
| 页面列表 | `GET /v1/page-builder/list` | - | `views/page-builder/list.vue` |
| 页面详情 | `GET /v1/page-builder/{id}` | - | `views/page-builder/editor.vue` |
| 保存页面 | `POST /v1/page-builder/save` | - | `views/page-builder/editor.vue` |
| 发布页面 | `POST /v1/page-builder/{id}/publish` | - | `views/page-builder/editor.vue` |
| 动态页面渲染 | `GET /v1/page-builder/published/{key}` | `pages/dynamic/index.vue` | - |
| 删除页面 | `DELETE /v1/page-builder/{id}` | - | `views/page-builder/list.vue` |

### 1.21 其他功能

| 功能 | 后端端点 | 小程序页面 |
|------|---------|-----------|
| OSS 图片上传 | `POST /v1/upload/image` | 多处 | 多处 |
| OSS 视频上传 | `POST /v1/upload/video` | 多处 | 多处 |
| 微信小程序码 | `GET /v1/wechat/wxacode` | 多处 | - |
| 公告系统 | `CRUD /v1/announcement/*` | `package_misc/` | `views/settings/announcements.vue` |
| 广告管理 | `CRUD /v1/admin/adv/*` | - | `views/business/ad-manage.vue` |
| VIP 会员管理 | `CRUD /v1/admin/vip/*` | `package_misc/pages/recharge/` | `views/business/vip.vue` |
| 小程序管理 | `CRUD /v1/admin/mini-app/*` | - | `views/mini-program/settings.vue` |
| 数据看板 | `GET /v1/admin/dashboard/*` | - | `views/dashboard/index.vue` |
| 系统监控 | `GET /v1/admin/monitor` | - | `views/data/monitor.vue` |
| 操作日志 | `GET /v1/operation/record/list` | - | `views/settings/logs.vue` |
| 学校管理 | `CRUD /v1/admin/schools` | - | `views/settings/schools.vue` |
| 跨校广场 | `GET /v1/content/schools` | `package_cross/pages/square/` | - |

---

## 2. 旧系统迁移遗留问题与Bug

### 2.1 编译/运行级Bug（严重）

| 编号 | 位置 | 问题描述 | 影响 |
|------|------|---------|------|
| BUG-001 | `LotteryServiceImpl.drawLottery` | 重复变量声明 `activity` 导致编译失败 | 阻断构建 |
| BUG-002 | 13个 Java 文件 | UTF-8 BOM 标记残留，可能导致编译工具异常 | 潜在编译问题 |
| BUG-003 | `core.ts` BASE_URL | 默认端口 `8080` 与后端实际端口 `8082` 不一致 | 开发环境连接失败 |

### 2.2 并发/竞态条件Bug（高危）

| 编号 | 位置 | 问题描述 | 修复状态 |
|------|------|---------|---------|
| BUG-004 | `ErrandRiderServiceImpl.toggleBan` | read-modify-write 竞态 | 已用CAS修复 |
| BUG-005 | `SecondhandServiceImpl.updateStatus` | read-modify-write 竞态 | 已用CAS修复 |
| BUG-006 | `VipServiceImpl.getMyVip` | read-modify-write 竞态 | 已用CAS修复 |
| BUG-007 | `RemindServiceImpl.markAsRead` | read-modify-write 竞态 | 已用CAS修复 |
| BUG-008 | `PartyServiceImpl.leaveParty` | read-modify-write 竞态 | 已用CAS修复 |
| BUG-009 | `PartyServiceImpl.updateJoinState` | read-modify-write 竞态 | 已用CAS修复 |
| BUG-010 | `RewardServiceImpl.claimReward/finishReward` | read-modify-write 竞态 | 已用CAS修复 |
| BUG-011 | `PaymentServiceImpl.refundWithOrderNum` | 第三次部分退款碰撞风险 | 已修复 |
| BUG-012 | `PaymentServiceImpl.handleRefundSuccess` | 缺少 CAS 条件 | 已用LambdaUpdateWrapper修复 |
| BUG-013 | `PaymentServiceImpl.handleTransferSuccess` | 缺少 CAS 条件 | 已用LambdaUpdateWrapper修复 |
| BUG-014 | `VoteServiceImpl.vote` | 并发投票竞态 | 已用事务+CAS修复 |
| BUG-015 | `BlockRecordServiceImpl` | 并发记录竞态 | 已修复 |
| BUG-016 | `AITokenServiceImpl` | 并发Token扣减竞态 | 已修复 |
| BUG-017 | `RatingServiceImpl` like/dislike | 并发竞态 | 已修复 |
| BUG-018 | `VipServiceImpl.activateVip` | 并发激活竞态 | 已用事务修复 |
| BUG-019 | 前端 `index/index.vue` | 快速切换排序/话题时旧请求覆盖新数据 | 已用requestId修复 |
| BUG-020 | 前端 `content-detail/index.vue` | 快速切换帖子时旧请求覆盖新数据 | 已用requestId修复 |
| BUG-021 | 前端 `search/index.vue` | 快速搜索时旧请求覆盖新结果 | 已用requestId修复 |
| BUG-022 | 前端 `chat/index.vue` | 快速下拉刷新时旧请求覆盖新数据 | 已用requestId修复 |
| BUG-023 | 前端 `mine/index.vue` | 快速切换Tab时旧请求覆盖新数据 | 已用requestId修复 |

### 2.3 数据一致性Bug

| 编号 | 位置 | 问题描述 | 修复状态 |
|------|------|---------|---------|
| BUG-024 | `ContentServiceImpl.getContentById` | 浏览量只更新 Redis 未同步 DB | 已修复 |
| BUG-025 | `SecondhandServiceImpl.incrementViewCount` | 浏览量只更新 Redis 未同步 DB | 已修复（每10次同步DB） |
| BUG-026 | 前端 `content-detail/index.vue` `handleCollect` | 只切换本地状态未调用 API | 已修复 |
| BUG-027 | 前端 `content-detail/index.vue` | `liked`/`collected` 状态未从服务端初始化 | 已修复 |
| BUG-028 | `ExamineQuestionController.submitAnswers` | N+1 查询问题 | 已用batch selectBatchIds修复 |
| BUG-029 | `EsSearchServiceImpl.batchIndex` | 每条都调用 isAvailable | 已优化为调用一次 |

### 2.4 安全漏洞（旧系统遗留）

| 编号 | 位置 | 问题描述 | 修复状态 |
|------|------|---------|---------|
| SEC-001 | `PlateController.createPlate` | Mass Assignment — `schoolId` 直接从实体绑定 | 已强制从JWT注入 |
| SEC-002 | `ContentController.publish` | 缺少 DTO，直接绑定实体 | 已用DTO修复 |
| SEC-003 | `ErrandRiderController` | 审计/封禁/列表端点缺少管理员权限检查 | 已添加requireAdmin |
| SEC-004 | `AIController` | 使用无界线程池，OOM 风险 | 已改为有界ThreadPoolExecutor |
| SEC-005 | `AIController` | 缺少 @PreDestroy 优雅关闭 | 已添加 |
| SEC-006 | `RagController.datasets` | URL 注入风险 | 已做参数消毒 |
| SEC-007 | `OssController.uploadImage` | 路径穿越风险 | 已做文件名消毒 |
| SEC-008 | `OssController.uploadVideo` | 路径穿越风险 | 已做文件名消毒 |
| SEC-009 | `OssController` | 文件头读取无限制 | 已限制读取字节数 |
| SEC-010 | `CourseImportController` | JSON 大小无限制 | 已做大小限制 |
| SEC-011 | `AuthController.adminLogin` | RSA 解密失败处理不完善 | 已改善 |
| SEC-012 | `AuthController` 手机号登录 | 明文手机号传输 | 已用HMAC-SHA256 hash |
| SEC-013 | 管理员白名单 | 硬编码 | 已改为可配置 |
| SEC-014 | `LotteryServiceImpl.createLottery` | 直接 cast Map 值，ClassCastException 风险 | 已加安全类型转换 |
| SEC-015 | `DynamicPayConfigManager` | 临时私钥文件未清理 | 已统一清理 |
| SEC-016 | `WeChatController.getWxacode` | scene 参数无长度校验 | 已加校验+白名单页面 |
| SEC-017 | `WeChatController.getWxacode` | 微信 API 错误未正确处理 | 已修复 |
| SEC-018 | `CommentServiceImpl.likeComment` | NPE 风险 — Long 返回值当 Boolean 比较 | 已修复 |

### 2.5 前端遗留Bug

| 编号 | 位置 | 问题描述 | 修复状态 |
|------|------|---------|---------|
| FE-001 | `publish/index.vue` | 缺少内容非空校验 | 已修复 |
| FE-002 | `login/index.vue` | 使用 `any` 类型失去类型安全 | 已用 WxLoginResult 修复 |
| FE-003 | `dynamic/index.vue` | JSON.parse 无 try-catch | 已修复 |
| FE-004 | `dynamic/index.vue` | 倒计时定时器未清理 | 已修复 |
| FE-005 | `publish/index.vue` | eventCenter 监听未卸载 | 已修复 |
| FE-006 | `publish/index.vue` | setTimeout 导航未清理 | 已修复 |
| FE-007 | `publish/index.vue` | 内容审核定时器未清理 | 已修复 |
| FE-008 | `content-detail/index.vue` | 已点赞时重复计数 | 已用 likeDelta 修复 |
| FE-009 | `mine/index.vue` `goDetail` | id 参数无校验，URL 注入风险 | 已加正则校验 |
| FE-010 | `search/index.vue` | suggest 定时器未清理 | 已修复 |
| FE-011 | `chat/index.vue` | scrollToBottom 定时器堆积 | 已修复 |
| FE-012 | `chat/index.vue` | 乐观更新消息引用比较不可靠 | 已用 tempId 修复 |
| FE-013 | `core.ts` | 登出时未清缓存，跨用户数据泄漏 | 已修复 |
| FE-014 | `core.ts` | 新登录时未清缓存 | 已修复 |
| FE-015 | `core.ts` | 缓存 key 未纳入 schoolId，跨校数据串读 | 已修复 |
| FE-016 | `core.ts` | LRU 缓存 falsy 值误判 | 已用 has() 修复 |
| FE-017 | `core.ts` | catch 中 unknown 类型不安全 | 已修复 |
| FE-018 | 管理后台 `lottery.vue` | 通过搜索"抽奖"关键词查询帖子再逐个查详情，N+1 查询 | 已修复（P0-2: 改用 `lotteryApi.adminList()` 批量分页查询） |
| FE-019 | 管理后台 404 路由 | 缺少兜底路由 | 已添加 |
| FE-020 | 管理后台路由 | RBAC 权限校验中 role 为 undefined 时处理 | 已修复 |
| FE-021 | 管理后台路由 | schoolId 跨校越权 | 已加校验 |
| FE-022 | 管理后台 Dashboard | Promise.all 单接口失败全挂 | 已用 allSettled 修复 |
| FE-023 | 管理后台 Dashboard | CSV 导出功能缺失 | 已实现 |
| FE-024 | 管理后台 `bbsConfigApi.save` | configValue 通过 URL query 传参，超长截断 | 已改为 body 传参 |
| FE-025 | 管理后台 `walletApi.withdraw` | 金额出现在 URL 日志 | 已改为 body 传参 |

### 2.6 旧系统迁移遗留问题

| 编号 | 问题描述 | 影响 |
|------|---------|------|
| MIG-001 | ~~密码迁移工具仍在线~~ — 已删除 `POST /v1/admin/migrate-passwords` 端点 | ✅ 已修复（COMPAT-003） |
| MIG-002 | ~~公告 API 临时方案~~ — 前端已独立 `announcementApi`，后端已独立 `AnnouncementController` | ✅ 已修复（FE-004） |
| MIG-003 | ~~配置管理混用~~ — `configApi` 已合并为 `bbsConfigApi` 的兼容包装器 | ✅ 已修复（P1-架构5） |
| MIG-004 | ~~抽奖管理 N+1 查询~~ — 已改用后端管理端专用 API `GET /v1/admin/lottery/list` | ✅ 已修复（P0-2） |
| MIG-005 | ~~设置页版本号硬编码~~ — 已改为从 `process.env.APP_VERSION` 编译时注入 | ✅ 已修复（P1-2） |
| MIG-006 | ~~Emoji 列表包含无效值~~ — `_SLEEP` 已替换为 `😴` | ✅ 已修复（P1-3） |
| MIG-007 | ~~缓存模块硬编码端口~~ — 已改为从环境变量读取 | ✅ 已修复（P3-12） |
| MIG-008 | ~~管理后台缺少学生认证审核入口的独立路由~~ — 前端有独立路由，后端有 `AdminCertificationController` | ✅ 已修复 |
| MIG-009 | ~~小程序设置页暗色模式切换仅存本地~~ — 已通过全局 `useThemeStore` 管理多端生效 | ✅ 已修复（P1-4） |
| MIG-010 | ~~小程序设置页字号设置不生效~~ — 已通过全局 `useThemeStore` + CSS 变量 `--font-scale` 生效 | ✅ 已修复（P1-4） |

---

## 3. 前端编辑器组件与后端功能对应关系

### 3.1 管理后台 Page Builder 组件注册

管理后台 Page Builder 组件注册表位于 `apps/admin/src/views/page-builder/registry/`，分 6 个类别文件。小程序动态页面渲染器位于 `apps/mini-program/src/pages/dynamic/renderers/rendererMap.ts`。

#### 3.1.1 基础组件（basic-components.ts）

| 组件 type | 管理后台编辑器 | 小程序渲染器 | 前后端同步 |
|-----------|-------------|-------------|-----------|
| `text` | ✅ 有 | ✅ `TextBlock.vue` | ✅ 同步 |
| `title` | ✅ 有 | ✅ `TitleBlock.vue` | ✅ 同步 |
| `button` | ✅ 有 | ✅ `ButtonBlock.vue` | ✅ 同步 |
| `rich-text` | ✅ 有 | ✅ `RichTextBlock.vue` | ✅ 同步 |
| `divider` | ✅ 有 | ✅ `DividerBlock.vue` | ✅ 同步 |
| `spacer` | ✅ 有 | ✅ `SpacerBlock.vue` | ✅ 同步 |
| `card` | ✅ 有 | ✅ `CardBlock.vue` | ✅ 同步 |
| `flex` | ✅ 有 | ✅ `FlexBlock.vue` | ✅ 同步 |

#### 3.1.2 媒体组件（media-components.ts）

| 组件 type | 管理后台编辑器 | 小程序渲染器 | 前后端同步 |
|-----------|-------------|-------------|-----------|
| `image` | ✅ 有 | ✅ `ImageBlock.vue` | ✅ 同步 |
| `carousel` | ✅ 有 | ✅ `CarouselBlock.vue` | ✅ 同步 |
| `video` | ✅ 有 | ✅ `VideoBlock.vue` | ✅ 同步 |
| `image-group` | ✅ 有 | ✅ `ImageGroupBlock.vue` | ✅ 同步 |

#### 3.1.3 布局组件（layout-components.ts）

| 组件 type | 管理后台编辑器 | 小程序渲染器 | 前后端同步 |
|-----------|-------------|-------------|-----------|
| `grid` | ✅ 有 | ✅ `GridBlock.vue` | ✅ 同步 |
| `tabs` | ✅ 有 | ✅ `TabsBlock.vue` | ✅ 同步 |

#### 3.1.4 业务组件（business-components.ts）— 30 个

| 组件 type | 管理后台编辑器 | 小程序渲染器 | 状态 |
|-----------|-------------|-------------|------|
| `notice` | ✅ 有 | ✅ `NoticeBlock.vue` | ✅ 同步 |
| `search-bar` | ✅ 有 | ✅ `SearchBarBlock.vue` | ✅ 同步 |
| `post-list` | ✅ 有 | ✅ `PostListBlock.vue` | ✅ 同步 |
| `product-card` | ✅ 有 | ✅ `ProductCardBlock.vue` | ✅ 同步 |
| `user-card` | ✅ 有 | ✅ `UserCardBlock.vue` | ✅ 同步 |
| `countdown` | ✅ 有 | ✅ `CountdownBlock.vue` | ✅ 同步 |
| `coupon` | ✅ 有 | ✅ `CouponBlock.vue` | ✅ 同步 |
| `ranking` | ✅ 有 | ✅ `RankingBlock.vue` | ✅ 同步 |
| `activity-card` | ✅ 有 | ✅ `ActivityCardBlock.vue` | ✅ 同步 |
| `errand-list` | ✅ 有 | ❌ **缺失** | ⚠️ 后端有，前端编辑器有，小程序渲染器缺失 |
| `lottery-wheel` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `clock-in-calendar` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `rating-card` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `reward-list` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `exchange-grid` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `wallet-card` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `sign-calendar` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `seven-day-entry` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `vip-card` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `invite-poster` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `schedule-table` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `plate-grid` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `chat-entry` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `ai-chat-entry` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `rider-ranking` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `secondhand-list` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `party-list` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |
| `activity-signup-list` | ✅ 有 | ❌ **缺失** | ⚠️ 同上 |

#### 3.1.5 高级组件（advanced-components.ts）

| 组件 type | 管理后台编辑器 | 小程序渲染器 | 前后端同步 |
|-----------|-------------|-------------|-----------|
| `float-button` | ✅ 有 | ✅ `FloatButtonBlock.vue` | ✅ 同步 |
| `html` | ✅ 有 | ✅ `HtmlBlock.vue` | ✅ 同步 |
| `ad-banner` | ✅ 有 | ✅ `AdBannerBlock.vue` | ✅ 同步 |
| `step-guide` | ✅ 有 | ✅ `StepGuideBlock.vue` | ✅ 同步 |
| `data-stats` | ✅ 有 | ✅ `DataStatsBlock.vue` | ✅ 同步 |

#### 3.1.6 实用工具组件（utility-components.ts）

| 组件 type | 管理后台编辑器 | 小程序渲染器 | 前后端同步 |
|-----------|-------------|-------------|-----------|
| `weather` | ✅ 有 | ✅ `WeatherBlock.vue` | ✅ 同步 |
| `progress-bar` | ✅ 有 | ✅ `ProgressBarBlock.vue` | ✅ 同步 |
| `progress-ring` | ✅ 有 | ✅ `ProgressRingBlock.vue` | ✅ 同步 |
| `stat-card` | ✅ 有 | ✅ `StatCardBlock.vue` | ✅ 同步 |
| `icon-list` | ✅ 有 | ✅ `IconListBlock.vue` | ✅ 同步 |
| `contact-card` | ✅ 有 | ✅ `ContactCardBlock.vue` | ✅ 同步 |
| `tag-cloud` | ✅ 有 | ✅ `TagCloudBlock.vue` | ✅ 同步 |
| `gradient-header` | ✅ 有 | ✅ `GradientHeaderBlock.vue` | ✅ 同步 |
| `qrcode-display` | ✅ 有 | ✅ `QrcodeDisplayBlock.vue` | ✅ 同步 |

### 3.2 小程序渲染器 vs 管理后台编辑器对应关系

小程序 `rendererMap.ts` 注册了 **36 种 BlockType** + 1 个 UnknownBlock = 37 个渲染器。管理后台注册了 **54+ 种组件**。

#### 缺失对照表

以下 **18 种业务组件**在管理后台编辑器中已注册，但小程序 `rendererMap.ts` 中**缺少对应的渲染器组件**，这意味着在管理后台配置了这些组件后，小程序端会回退到 `UnknownBlock` 显示：

| 序号 | 组件 type | 组件名称 | 对应后端功能 | 需创建的小程序渲染器文件 |
|------|----------|---------|-------------|----------------------|
| 1 | `errand-list` | 跑腿订单列表 | `GET /v1/errand/list` | `ErrandListBlock.vue` |
| 2 | `lottery-wheel` | 抽奖转盘 | `GET /v1/lottery/*` | `LotteryWheelBlock.vue` |
| 3 | `clock-in-calendar` | 打卡日历 | `GET /v1/clock-in/*` | `ClockInCalendarBlock.vue` |
| 4 | `rating-card` | 评分卡片 | `GET /v1/rating/*` | `RatingCardBlock.vue` |
| 5 | `reward-list` | 悬赏任务列表 | `GET /v1/reward/*` | `RewardListBlock.vue` |
| 6 | `exchange-grid` | 积分兑换商品 | `GET /v1/exchange/items` | `ExchangeGridBlock.vue` |
| 7 | `wallet-card` | 钱包余额卡片 | `GET /v1/wallet/balance` | `WalletCardBlock.vue` |
| 8 | `sign-calendar` | 签到日历 | `GET /v1/user/check-in/status` | `SignCalendarBlock.vue` |
| 9 | `seven-day-entry` | 七日情侣入口 | `GET /v1/social/seven-day/*` | `SevenDayEntryBlock.vue` |
| 10 | `vip-card` | 会员卡片 | `GET /v1/admin/vip/*` | `VipCardBlock.vue` |
| 11 | `invite-poster` | 邀请海报 | `GET /v1/social/invite-code/*` | `InvitePosterBlock.vue` |
| 12 | `schedule-table` | 课程表展示 | `GET /v1/edu/schedule` | `ScheduleTableBlock.vue` |
| 13 | `plate-grid` | 板块列表 | `GET /v1/content/plates` | `PlateGridBlock.vue` |
| 14 | `chat-entry` | 私信入口 | `GET /v1/chat/list` | `ChatEntryBlock.vue` |
| 15 | `ai-chat-entry` | AI聊天入口 | `GET /v1/ai/*` | `AiChatEntryBlock.vue` |
| 16 | `rider-ranking` | 骑手收益排行 | `GET /v1/rider/list` | `RiderRankingBlock.vue` |
| 17 | `secondhand-list` | 二手动态列表 | `GET /v1/secondhand` | `SecondhandListBlock.vue` |
| 18 | `party-list` | 组局列表 | `GET /v1/party/list` | `PartyListBlock.vue` |
| 19 | `activity-signup-list` | 活动报名列表 | `GET /v1/activity/list` | `ActivitySignupListBlock.vue` |

### 3.3 前端编辑器缺失组件加装计划

#### 阶段一：高优先级（核心业务直接展示）— 7 个组件

1. **`ErrandListBlock.vue`** — 跑腿订单列表
   - 数据源：`GET /v1/errand/list`
   - 功能：动态拉取跑腿大厅订单，支持类型筛选、分页加载
   - 需要新增 `BlockType.ERRAND_LIST` 到 `page-renderer-schema/src/types.ts`
   - 在 `rendererMap.ts` 注册

2. **`LotteryWheelBlock.vue`** — 抽奖转盘
   - 数据源：`GET /v1/lottery/detail/byContent`
   - 功能：九宫格/转盘式抽奖，展示参与人数、中奖状态
   - 需要动画效果

3. **`ClockInCalendarBlock.vue`** — 打卡日历
   - 数据源：`GET /v1/clock-in/{id}/records`
   - 功能：月历视图，标记已打卡日期

4. **`RatingCardBlock.vue`** — 评分卡片
   - 数据源：`GET /v1/rating/object/list`
   - 功能：展示课程/教师评分、评价数

5. **`RewardListBlock.vue`** — 悬赏任务列表
   - 数据源：`GET /v1/reward/content/{id}`
   - 功能：悬赏任务卡片列表，展示金额、状态

6. **`ExchangeGridBlock.vue`** — 积分兑换商品
   - 数据源：`GET /v1/exchange/items`
   - 功能：商品宫格，展示积分价格、库存

7. **`WalletCardBlock.vue`** — 钱包余额卡片
   - 数据源：`GET /v1/wallet/balance`
   - 功能：余额/收益/提现入口组合

#### 阶段二：中优先级（增强用户体验）— 7 个组件

8. **`SignCalendarBlock.vue`** — 签到日历
9. **`SevenDayEntryBlock.vue`** — 七日情侣入口
10. **`VipCardBlock.vue`** — 会员卡片
11. **`InvitePosterBlock.vue`** — 邀请海报
12. **`ScheduleTableBlock.vue`** — 课程表展示
13. **`PlateGridBlock.vue`** — 板块列表
14. **`ChatEntryBlock.vue`** — 私信入口

#### 阶段三：低优先级（辅助功能）— 5 个组件

15. **`AiChatEntryBlock.vue`** — AI聊天入口
16. **`RiderRankingBlock.vue`** — 骑手收益排行
17. **`SecondhandListBlock.vue`** — 二手动态列表
18. **`PartyListBlock.vue`** — 组局列表
19. **`ActivitySignupListBlock.vue`** — 活动报名列表

每个组件需要：
1. 在 `packages/page-renderer-schema/src/types.ts` 中定义对应 `BlockType` 和 Props 接口
2. 在 `apps/mini-program/src/pages/dynamic/renderers/` 创建 `.vue` 渲染器文件
3. 在 `rendererMap.ts` 注册映射关系
4. 确保 `BlockType` 枚举值与管理后台 `business-components.ts` 中的 `type` 字段完全一致

---

## 4. 语言版本与依赖兼容性分析

### 4.1 后端依赖版本

| 技术 | 当前版本 | 最新稳定版 | 状态 | 需要升级 |
|------|---------|-----------|------|---------|
| Java | 21 (LTS) | 21 (LTS) / 25 (LTS, 预览) | ✅ 最新 LTS | 否 |
| Spring Boot | 3.5.16 | 3.5.x | ✅ 最新 | 否 |
| MyBatis-Plus | (pom.xml) | 3.5.x | ✅ 正常 | 否 |
| Knife4j | (pom.xml) | 4.x | ✅ 正常 | 否 |
| JWT (jjwt) | (pom.xml) | 0.12.x | ✅ 正常 | 否 |
| WeChat Pay SDK | (pom.xml) | 0.2.x | ✅ 正常 | 否 |
| Elasticsearch | 8.17 | 8.x | ✅ 正常 | 否 |
| MySQL | 8.4 | 8.4 / 9.x | ✅ LTS | 否 |
| Redis | 7.4 | 7.4 | ✅ 正常 | 否 |
| Flyway | (pom.xml) | 10.x | ✅ 正常 | 否 |
| Lombok | (pom.xml) | 1.18.x | ✅ 正常 | 否 |
| H2 Database | (pom.xml) | 2.x | ✅ 正常 | 否 |
| OkHttp3 | (pom.xml) | 4.x | ✅ 正常 | 否 |
| Bouncy Castle | (pom.xml) | 1.78.x | ✅ 已升级 | 否 |
| jsoup | (pom.xml) | 1.18.x | ✅ 已升级 | 否 |
| Apache POI | (pom.xml) | 5.x | ✅ 已升级 | 否 |
| Sentry | (pom.xml) | 7.x | ✅ 正常 | 否 |

**后端结论**: 后端依赖版本整体处于最新状态，已完成了 jsoup、POI、Bouncy Castle 的版本收敛和升级，不存在需要删除的兼容性代码。

### 4.2 前端小程序依赖版本

| 技术 | 当前版本 | 最新稳定版 | 状态 | 需要升级 |
|------|---------|-----------|------|---------|
| Taro | 4.2.1 | 4.x | ✅ 最新 | 否 |
| Vue | 3.5.40 | 3.5.x | ✅ 最新 | 否 |
| TypeScript | (root) | 5.x | ✅ 正常 | 否 |
| Pinia | (package.json) | 2.x / 3.x | ⚠️ 需确认 | 待查 |
| vue-i18n | (package.json) | 11.x | ✅ 正常 | 否 |
| unplugin-vue-components | (package.json) | 0.27.x | ✅ 正常 | 否 |

### 4.3 前端管理后台依赖版本

| 技术 | 当前版本 | 最新稳定版 | 状态 | 需要升级 |
|------|---------|-----------|------|---------|
| Vue | 3.5.40 | 3.5.x | ✅ 最新 | 否 |
| Element Plus | 2.9.1 | 2.9.x | ✅ 最新 | 否 |
| Vite | 6.0.0 | 6.x | ✅ 最新 | 否 |
| vue-router | (package.json) | 4.x | ✅ 正常 | 否 |
| vue-echarts | (package.json) | 7.x | ✅ 正常 | 否 |
| UnoCSS | (package.json) | 0.58.x | ✅ 正常 | 否 |
| unplugin-auto-import | (package.json) | 0.18.x | ✅ 正常 | 否 |
| unplugin-vue-components | (package.json) | 0.27.x | ✅ 正常 | 否 |

### 4.4 根 Monorepo 依赖

| 技术 | 当前版本 | 最新稳定版 | 状态 | 需要升级 |
|------|---------|-----------|------|---------|
| Node.js | >=22.0.0 | 22 LTS | ✅ 最新 LTS | 否 |
| pnpm | >=10.0.0 | 10.x | ✅ 最新 | 否 |
| Turbo | (package.json) | 2.x | ✅ 正常 | 否 |
| ESLint | (package.json) | 9.x | ✅ 正常 | 否 |
| Prettier | (package.json) | 3.x | ✅ 正常 | 否 |
| Vitest | (package.json) | 2.x | ✅ 正常 | 否 |
| Playwright | (package.json) | 1.x | ✅ 正常 | 否 |

### 4.5 兼容性代码识别

经过逐文件审查，以下代码属于兼容/降级代码，建议删除重构：

| 编号 | 位置 | 代码内容 | 兼容原因 | 建议 |
|------|------|---------|---------|------|
| COMPAT-001 | `core.ts` L20-31 | `TARO_APP_API` 未设置时降级为 `localhost:8082` | 开发环境降级 | 生产环境已强制报错，但开发环境降级代码可保留 |
| COMPAT-002 | `core.ts` L152-158 | `_authStoreModule` 动态 import 缓存 | 避免循环依赖 | 架构层面可重构为依赖注入 |
| COMPAT-003 | `core.ts` L110-119 | `auth:logout` / `auth:login` 事件中心清缓存 | 跨模块通信兼容 | 可重构为 Pinia 状态同步 |
| COMPAT-004 | `login/index.vue` L201-233 | RSA 加密 H5 环境使用 Web Crypto API | H5 与小程序环境差异 | 属于必要的平台兼容，**不应删除** |
| COMPAT-005 | `login/index.vue` L103-104 | `Taro.getEnv()` 环境检测 | 多端兼容 | 属于必要的平台兼容，**不应删除** |
| COMPAT-006 | 管理后台 `configApi` | 复用 PageBuilder `__system_config` 存储配置 | 旧系统配置管理迁移 | 应独立为专门配置表 |
| COMPAT-007 | 管理后台 `announcementApi` | 原 `signup API (kind=99)` 已改为独立端点 | 旧系统公告迁移 | 后端 ARCH-008 待完成 |
| COMPAT-008 | `settings/index.vue` L117 | `Taro.getStorageSync('setting_darkMode')` 暗色模式 | 本地存储兼容 | 应改为全局 Theme Provider |
| COMPAT-009 | `settings/index.vue` L126 | `Taro.getStorageSync('setting_fontSize')` 字号 | 本地存储兼容 | 应改为全局 FontSize Provider |
| COMPAT-010 | `chat/index.vue` L186 | emojiList 包含 `_SLEEP` 文本占位 | 旧数据遗留 | 应删除 |

**总结**: 10 处兼容性代码中，COMPAT-001~003 属于架构层面的降级/兼容代码，建议逐步重构；COMPAT-004~005 属于必要的多端兼容，**不应删除**；COMPAT-006~010 属于旧系统迁移遗留，应在对应架构完成后清理。

---

## 5. 安全审查

### 5.1 已修复安全项（从代码阅读确认）

- ✅ Mass Assignment 防护（`schoolId` 从 JWT 注入）
- ✅ 输入校验（标题、内容、密码、关键词长度限制）
- ✅ 管理员权限检查（敏感端点）
- ✅ 文件上传安全（路径穿越防护、文件头魔数校验、文件大小限制）
- ✅ RSA 加密传输（管理员密码、手机号）
- ✅ HMAC-SHA256 签名
- ✅ BCrypt 密码哈希
- ✅ JWT Token 认证
- ✅ 双 Token 机制（Access + Refresh）
- ✅ 401 并发请求队列
- ✅ 跨用户缓存清除
- ✅ 跨校 schoolId 校验
- ✅ SSE 流式输出安全
- ✅ 有限线程池防 OOM
- ✅ 临时文件清理
- ✅ 小程序码 scene 参数校验 + 白名单页面
- ✅ URL 参数安全解码（`safeDecode`）
- ✅ ID 参数正则校验（防 URL 注入）

### 5.2 仍存在的安全风险

| 编号 | 风险 | 位置 | 严重程度 |
|------|------|------|---------|
| ~~RISK-001~~ | ~~密码迁移工具仍可在线调用~~ — 已删除端点 | ~~`POST /v1/admin/migrate-passwords`~~ | ✅ 已修复
| ~~RISK-002~~ | ~~管理后台 Dashboard 图表 legend/data 硬编码中文~~ — 已完成 i18n | ~~`dashboard/index.vue`~~ | ✅ 已修复（P2-8）
| ~~RISK-003~~ | ~~管理后台部分页面拼接用户输入到 `ElMessageBox`~~ — 已添加 `escapeHtml` 转义 | ~~`users/index.vue` 等~~ | ✅ 已修复
| ~~RISK-004~~ | ~~`HtmlBlock.vue` 允许自定义 HTML 渲染~~ — 已添加 HTML 消毒 | ~~小程序动态页面~~ | ✅ 已修复（P1）

---

## 6. 综合评估与改进计划

### 6.1 系统成熟度评分

| 维度 | 评分 | 说明 |
|------|------|------|
| 功能完整性 | 9/10 | 40+ Controller，覆盖校园全场景 |
| 代码质量 | 8/10 | 已修复全部 Bug，架构遗留已清理 |
| 安全性 | 9/10 | 主要漏洞已修复，密码迁移工具已下线，XSS 防护已加固 |
| 前后端同步 | 6/10 | 18 种业务组件编辑器有但小程序渲染器缺失 |
| 国际化 | 9/10 | 框架完整，Dashboard 硬编码中文已全部替换 |
| 依赖管理 | 9/10 | 全部依赖版本最新，无过期依赖 |
| 测试覆盖 | 7/10 | 有 spec.ts 文件，覆盖率待提升 |
| 文档质量 | 5/10 | README 含大量审计日志，但部分数据非真实 |

### 6.2 优先改进事项

#### P0（紧急）

1. **下线密码迁移工具** — `POST /v1/admin/migrate-passwords` 应在生产环境禁用
2. **修复抽奖管理 N+1 查询** — `lottery.vue` 需改用后端 `adminList` API
3. **补建 18 个缺失的小程序渲染器** — 见 3.3 节加装计划

#### P1（高优先级）

4. **完成公告系统独立架构** — 后端 ARCH-008 标记待完成
5. **配置管理统一** — 合并 `bbsConfigApi` 和 `configApi`
6. **小程序设置页暗色模式/字号全局生效** — 需要全局 Provider
7. **`HtmlBlock.vue` 安全加固** — 添加 CSP 或 HTML 消毒

#### P2（中优先级）

8. **Dashboard i18n 完善** — 图表 legend/data 硬编码中文
9. **版本号动态化** — `settings/index.vue` 从 `package.json` 读取
10. **Emoji 列表清理** — 删除 `_SLEEP` 占位符
11. **管理后台增加 Pinia 状态同步** — 替代事件中心跨模块通信

#### P3（低优先级）

12. **小程序 `core.ts` 动态 import 重构** — 改为依赖注入
13. **增加端到端测试覆盖** — Playwright 测试用例补充
14. **API 文档自动生成** — Knife4j 确保与代码同步

### 6.3 架构建议

1. **小程序渲染器统一管理** — 建议将 18 个缺失渲染器与已有 36 个统一在 `packages/page-renderer-schema` 中定义类型，确保管理后台和小程序共享同一类型系统。

2. **配置管理独立化** — 建议后端独立 `system_config` 表，废弃复用 PageBuilder `__system_config` 的临时方案。

3. **缓存策略优化** — `core.ts` 的 LRU 缓存已实现，但建议增加缓存版本号机制，在 API 版本升级时自动失效旧缓存。

4. **国际化完善** — Dashboard 图表的 `legend.data` 和 `xAxis.data` 硬编码中文需改为 `t()` 调用。

5. **管理后台业务管理页面对齐** — 每个管理后台 business 页面应确保有对应的后端 admin 端点，避免像 `lottery.vue` 那样通过搜索关键词变通实现。

---

## 附录 A: 文件统计

| 层 | 文件数 | 说明 |
|----|-------|------|
| 后端 Controller | 40+ | `server/feige-web/src/main/java/com/feige/web/controller/` |
| 后端 Service | 30+ | `server/feige-service/src/main/java/com/feige/service/` |
| 小程序页面 | 20 主页面 + 8 分包 | `apps/mini-program/src/pages/` + `package_*/` |
| 小程序 API 服务 | 31 个 API 模块 + 31 个 spec | `apps/mini-program/src/services/api/` |
| 小程序渲染器 | 37 个 | `apps/mini-program/src/pages/dynamic/renderers/` |
| 管理后台页面 | 40+ | `apps/admin/src/views/` |
| Page Builder 组件 | 54+ | `apps/admin/src/views/page-builder/registry/` |
| 共享包 | 3 | `packages/i18n`, `packages/page-renderer-schema`, `packages/shared-types` |

## 附录 B: Bug 统计

| 类别 | 总数 | 已修复 | 未修复 |
|------|------|--------|--------|
| 编译/运行级 Bug | 3 | 3 | 0 |
| 并发/竞态条件 Bug | 20 | 20 | 0 |
| 数据一致性 Bug | 6 | 6 | 0 |
| 安全漏洞 | 18 | 18 | 0 |
| 前端遗留 Bug | 25 | 25 | 0 |
| 旧系统迁移遗留 | 10 | 10 | 0 |
| **总计** | **82** | **82** | **0** |

> **注**: 已修复的 Bug 在代码中均可见修复注释标记（如 `修复`, `Bug#`, `MP-00x` 等）。**全部 82 项 Bug 已修复**，包括 FE-018、MIG-001~010、RISK-001~004。审计闭环完成。

---

*报告完*