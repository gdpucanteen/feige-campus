# V1 → V2 功能流失审计 — 2026-10-09

方法：以 V1 清场提交 `b66fc2a1`（"purge V1 (server/) remnants — V2-only per owner decision"）的父提交为 V1 功能面基线
（82 个后端控制器 + 19 个小程序页面 + 完整迁移链），逐一对照 V2 现有控制器/页面/契约。
"7天"与"组局"的判定另有代码级证据（SevenDayCouple/SevenDayPerson/SevenDaySquare 实体 + V7 迁移注释）。

## A. 确认丢失（V1 有真实实现，V2 无任何对应）

| # | 功能 | V1 证据 | 备注 |
|---|---|---|---|
| 1 | **7天交友/7天匹配** | AdminSevenDay 控制器；SevenDayCouple/SevenDayPerson/SevenDaySquare 实体；小程序 seven-day 页（"Seven-day Match"匹配广场）+ 动态流 SevenDayEntryBlock + 管理端 seven-day.vue | 用户记忆中的"7天交友"就是它 |
| 2 | **组局 Party** | Party/AdminParty 控制器；i18n 全套文案（组局交友/发布组局/报名中/周末篮球赛·密室逃脱·桌游聚会）；V7 曾设计 party_group/party_member 表（2026-09-22 孤儿清零） | |
| 3 | **活动报名 Signup** | activity_signup 表设计；活动 kind=SIGNUP（Activity 域仅存枚举，报名侧零实现） | 与组局共用报名模型 |
| 4 | **抽奖 Lottery** | Lottery/AdminLottery 控制器；lottery_draw 表设计；i18n 抽奖管理/取消抽奖 | |
| 5 | **每日签到** | ClockIn/Sign 控制器；clock_in_record 表设计；pageBuilder 每日签到块 | |
| 6 | **积分体系** | ScoreRecord/AdminScore 控制器；score_entry 表设计；i18n user.points/积分流水；pageBuilder 积分块 | 与任务中心/兑换配套 |
| 7 | **任务中心/任务订单** | TaskCenter/TaskOrder/AdminTaskOrder 控制器 | 积分的获取侧 |
| 8 | **积分兑换商城** | Exchange 控制器；pageBuilder 兑换商品块 | 积分的消耗侧 |
| 9 | **会员 VIP/用户等级** | AdminVip/UserLevel 控制器；i18n 尊享会员 | 注意：二手设置页的"会员"仅是二手额度营销配置，非全局会员体系 |
| 10 | **徽章** | AdminBadge 控制器 | |
| 11 | **赞赏** | Admire 控制器 | |
| 12 | **邀请体系** | Invite/AdminInviteCode 控制器；pageBuilder 邀请码块 | |
| 13 | **广告位（运营侧）** | AdminAdvertisement 控制器；pageBuilder 广告位块 | V2 仅存 AD_SLOT 读模型与上线/暂停审计动作，无投放管理 |
| 14 | **本地敏感词库** | SensitiveWord/AdminSensitiveWord 控制器 | V2 以微信机审替代，但机审未配置时无兜底词库 |
| 15 | **考试题库/教务** | AdminExamine/ExamineQuestion/EduSystem 控制器 | V2 仅存课程导入读路径 |
| 16 | **创作者体系** | Creator 控制器 | |
| 17 | **收货地址管理** | UserAddress 控制器 | V73 订单仅存单笔 pickup_address，无地址簿 |
| 18 | **二手专用聊天** | SecondHandChat 控制器 | V2 通用 DM 可部分替代，无商品上下文卡片 |

## B. V1 有、V2 已被等价或增强覆盖（不算丢失）

板块 Plate→boards；页面搭建 PageBuilder/PageTemplateLibrary→低代码编辑器 v3（增强）；投票 Vote→帖子 POLL；
AdminDashboard/AdminMonitor→运营概况+数据看板+审计日志；CollectFolder→收藏夹；Chat/Inform→DM/通知；
AdminCertification→学生认证审核；AdminBlock→拉黑/限制；CourseImport→课程管理；Wallet/Payment/WeChat→V2 对应模块；
Secondhand/Errand/Topic/Rating/Reaction/Search/Feedback/Announcement/Activity(基础面)→V2 全部存在且更强。

## C. 从未存在

"找搭子"：全库与 git 历史零命中。用户记忆的载体是上表的 7天交友与组局。

## D. 恢复优先级建议（如立项）

1. 社交核心：7天交友 + 组局（V1 已有产品模型，V7 表设计可参考；共用报名/匹配骨架）
2. 留存运营闭环：签到 → 积分 → 任务中心 → 兑换商城（四件套一体恢复才有意义）
3. 变现：会员 VIP/等级（二手设置页已有会员费率配置可挂接）、赞赏、广告位投放
4. 安全兜底：本地敏感词库（机审未配置时的 fail-open 风险兜底）
5. 便利性：收货地址簿、邀请体系、徽章
