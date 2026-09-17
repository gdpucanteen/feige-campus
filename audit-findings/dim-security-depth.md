# 纵深防御维度安全审计报告（dim-security-depth）

- 审计日期：2026-09-10（HEAD `a6a8da1`，只读静态审计）
- 审计范围：第二轮防线系统性缺口——限流覆盖矩阵、新增端点归属、DTO 校验、上传链路、CORS/响应头、JWT 生命周期、敏感操作审计日志、IDOR 抽查
- 方法：全量提取 `controller/`（46 个用户端 + 23 个 admin + 4 个 internal）508 个 Mapping 的注解（含 `@com.feige.web.security.RateLimit` 全限定形态），对照 `SecurityConfig` permitAll/`@PublicApi`；git 近 13 个 commit（`0ca2815..HEAD`）新增 Mapping 与 docs/admin-api.md 第 3/4 节双源交叉；服务层逐方法核对归属/CAS/租户逻辑。

---

## A 表：限流缺口表

### A1 无鉴权公开端点（SecurityConfig permitAll + @PublicApi）× @RateLimit 对照（14 组）

| 端点 | 方法 | 限流现状 | 建议 | 风险 |
|---|---|---|---|---|
| /v1/auth/wx-login | POST | ip 10/60 | 维持 | — |
| /v1/auth/sms/send | POST | ip 5/60 | 维持；建议增加手机号维度限流（换 IP 绕过） | 中 |
| /v1/auth/phone-login | POST | ip 10/60 | 维持；同上建议手机号维度 | 中 |
| /v1/auth/refresh | POST | ip 5/60 | 维持 | — |
| /v1/auth/admin/login | POST | ip 5/60 | 维持 | — |
| /v1/auth/admin/2fa/verify | POST | ip 5/60 | 维持 | — |
| /v1/auth/public-key | GET | 无 | 可接受（静态公钥），建议 ip 30/60 兜底 | 低 |
| /v1/content/home | GET | ip 60/60 | 维持 | — |
| /v1/content/schools | GET | **无** | ip 30/60 | 低 |
| /v1/content/plates、/plates/{plateId} | GET | **无** | ip 30/60 | 低 |
| /v1/announcement/list | GET | **无** | ip 30/60 | 低 |
| /v1/sensitive-words/list | GET | **无** | 该端点全量下发敏感词过滤字典且无限流，可被脚本整库爬取后针对性绕过客户端过滤；建议 ip 10/60 并评估最小化下发 | 中 |
| /v1/payment/paySuccess 等 4 回调 | POST | 无 RL，但 PaymentCallbackIpFilter(IP 白名单)+微信验签双保险 | 维持 | — |
| /v1/wx/push GET/POST | GET/POST | **无**，有 verifyWxSignature 验签 | 可接受，建议 ip 30/60 兜底 | 低 |

### A2 已认证写端点抽核（30 个无 RL 端点，按危害排序；对照预设档位 STRICT=3/300、MODERATE=10/60、RELAXED=30/60）

**已确认有限流的资金类端点（正面）**：POST /v1/payment/create(5/60)、/v1/payment/refund(3/60)、/v1/wallet/withdraw(5/300)、PUT /v1/wallet/adjust(5/300)、二手发布/下单/改价/发货/确认/退款全链(5~20/60)、TaskOrder create/apply/finish/cancel(10/60) 均已覆盖。

| # | 端点 | 方法 | 业务性质 | 当前 | 建议 |
|---|---|---|---|---|---|
| 1 | /v1/reward/create | POST | 资金托管冻结 | 无 | user STRICT 3/300 |
| 2 | /v1/reward/{id}/claim | POST | 资金 | 无 | user 10/60 |
| 3 | /v1/reward/{id}/finish | POST | 资金结算触发 | 无 | user 10/60 |
| 4 | /v1/exchange/{itemId}/redeem | POST | 积分支出（服务端有库存/上限校验） | 无 | user 5/60 |
| 5 | /v1/user/vip/activate | POST | 资金 | 无 | user 3/300 |
| 6 | /v1/activity（创建活动） | POST | 押金活动创建 | 无 | user 3/300 |
| 7 | /v1/activity/owner/apply | POST | 主办方申请 | 无 | user 3/300 |
| 8 | /v1/activity/{id}/sign-up | POST | 报名（可涉押金） | 无 | user 10/60 |
| 9 | /v1/activity/{id}/sign-up | DELETE | 取消报名 | 无 | user 10/60 |
| 10 | /v1/social/invite-code/draw | POST | 抽奖消耗奖池 | 无 | user 3/60 |
| 11 | /v1/secondhand/{id}/bump | PUT | 擦亮（商业排序资源） | 无 | user 5/60 |
| 12 | /v1/secondhand/{id}/review | POST | 评价（应一次性） | 无 | user 5/60 + 服务端查重确认 |
| 13 | /v1/secondhand/{id}/delivery（创建发货单） | POST | 物流信息写入 | 无 | user 10/60 |
| 14 | /v1/secondhand/{id}/pickup-point | PUT | 自提点设置 | 无 | user 10/60 |
| 15 | /v1/secondhand/block/{targetId} | POST | 拉黑 | 无 | user 30/60 |
| 16 | /v1/clock-in/activity/create | POST | 活动创建 | 无 | user 3/300 |
| 17 | /v1/clock-in/activity/{id} | PUT/DELETE | 活动改删 | 无 | user 10/60 |
| 18 | /v1/plate/create | POST | 版块创建 | 无 | user 3/300 |
| 19 | /v1/plate/{plateId} | PUT/DELETE | 版块改删 | 无 | user 10/60 |
| 20 | /v1/content/plates/{plateId}/join | POST | 加入版块 | 无 | user 30/60 |
| 21 | /v1/comment/{commentId} | DELETE | 删评论 | 无 | user 10/60 |
| 22 | /v1/comment/{commentId}/like | POST | 评论点赞 | 无 | user 30/60 |
| 23 | /v1/content/{contentId} | DELETE | 删帖 | 无 | user 10/60 |
| 24 | /v1/user/profile | PUT | 资料修改 | 无 | user 5/300 |
| 25 | /v1/user/follow/{target} | POST/DELETE | 关注关系 | 无 | user 30/60 |
| 26 | /v1/user/account | DELETE | **不可逆注销** | 无 | user 1/3600 + 二次确认 |
| 27 | /v1/user/verification/offline | POST | 学籍材料提交 | 无 | user 3/300 |
| 28 | /v1/party/{id}/status | PUT | 组局状态变更 | 无 | user 10/60 |
| 29 | /v1/sign/daily、/v1/user/checkin | POST | 签到（服务端幂等） | 无 | user 5/60 |
| 30 | /v1/remind/batch 等 Remind 写操作 | POST/DELETE | 通知操作 | 无 | user 30/60 |

**管理端（/v1/admin/** 有 hasRole ADMIN 门槛）写端点无 RL 代表**（建议统一 30/60 兜底，高危项单独收紧）：

| 端点 | 业务 | 当前 | 建议 |
|---|---|---|---|
| PUT /v1/admin/secondhand/arbitration/{id}/release | **强制放款** | 无 | user 10/60 |
| PUT /v1/admin/secondhand/arbitration/{id}/refund | **强制退款** | 无 | user 10/60 |
| PUT /v1/admin/secondhand/{id}/status | 商品状态 | 无 | user 10/60 |
| POST /v1/admin/pay-config/wechat、/tianque、/test（PayConfigController，挂在 /v1/admin/pay-config） | **支付渠道配置/连通性测试** | 无（仅 uploadPrivateKey 有 3/300） | user 5/300 |
| POST /v1/admin/mini-app/upload、/release、/revert、/domain、/config | 小程序版本/域名校验变更 | 无 | user 5/300 |
| PUT /v1/admin/reward/{id}/settle | 悬赏结算 | 有 RL（e59da45 批次已补） | 维持 |
| AdminAdvertisement/Badge/Comment/Examine/SensitiveWord/Vip/Block 全部写端点；AdminController /content/review、/user/state | 内容/用户治理 | 无 | 30/60 统一兜底 |

正面样例：AdminErrandController arbitrate/cancel/delete(10/60)、AdminUserController state(10/60)、AdminTaskOrderController state、AdminMonitor dashboard 系(30/60)。

---

## B 表：新增端点归属审计（本轮 13 commit 新增 ~40 端点）

数据源：docs/admin-api.md 第 3 节（e59da45 管理端 8 项）+ 第 4 节（P1 批次用户端 17 项）+ git diff 提取（二手闲鱼化、AI 会话、组局、核销码）。服务层逐一核对归属/租户/CAS。

| 端点 | 归属校验 | 租户过滤 | RL | 结论 |
|---|---|---|---|---|
| PUT /v1/secondhand/{id}/price | publisherId==userId + orderState=0 CAS + 金额>0/scale≤2 | ✓ | ✓ | 通过 |
| PUT /v1/secondhand/{id}/delivery | 仅卖家 + CAS escrowState=0 + 幂等 + ≤64 字符 | ✓ | ✓ | 通过 |
| PUT /v1/secondhand/{id}/refund/request | 仅买家(applicantId) + CAS 0→3 + 凭证≤6 张/单张≤512 字符 | ✓ | ✓ | 通过 |
| PUT /v1/secondhand/{id}/refund/approve | 仅卖家 + escrowState=3 | ✓ | ✓ | 通过 |
| PUT /v1/secondhand/{id}/refund/reject | 同 approve 模式 | ✓ | ✓ | 通过 |
| PUT /v1/secondhand/{id}/refund/arbitrate | 交易双方 + CAS 3→4 | ✓ | ✓ | 通过 |
| GET /v1/secondhand/{id}/resell | 仅本人（`createResellCommand` 1406 行 FORBIDDEN） | ✓ | 读无 | 通过 |
| GET /v1/party/{id}/joined | 本人态 | ensureSameSchool | 读无 | 通过 |
| POST /v1/activity/{id}/check-in | 本人 + verifyCode CAS（防提前自签） | ensureActivitySchool | ✓ 10/60 | 通过 |
| GET /v1/activity/{id}/my-signup | 本人（核销码仅本人可见） | ✓ | 读无 | 通过 |
| POST /v1/activity/{id}/verify | owner 或 ADMIN | **缺 ensureActivitySchool 租户校验（与 participants 口径不一致，跨校管理员可核销他校活动，低危）** | ✓ 30/60 | 建议补齐 |
| POST /v1/errand/{id}/rate | publisherId + FINISHED + score 1-5 + Redis SETNX 幂等 | 无 school 校验（继承订单详情面） | ✓ 10/60 | 通过 |
| GET /v1/errand/{id}/ratings | 公开读（评价公开合理） | 无 school 校验 | 读无 | 可接受 |
| GET/POST /v1/ai/chat/sessions | userId 强制 | schoolId 取 JWT | ✓ | 通过 |
| GET /v1/ai/chat/sessions/{id}/messages、DELETE /{id}、chat/stream?sessionId | `getOwnedSession` 403/404 不泄露存在性；先鉴权后扣费 | ✓ | ✓ | 通过（本批最佳实践） |
| GET /v1/rating/object/{objectId}/my | 本人 | — | 读无 | 通过 |
| 二手 GET similar/history/favorite count/seller profile/items/reviews | 公开读（二手已打通跨校，属设计） | 无 school 过滤（设计如此） | 读无 | 可接受 |
| 管理端 e59da45 批次（invite-code participants / party close / score records / seven-day couples / task-order state / ai-token usage / reward settle / secondhand delete） | /v1/admin/** hasRole ADMIN | ai-token usage 标注租户范围 | 部分有 RL | 通过，个别补 RL（见 A2） |

**漏配表（本轮新增范围内）**：
1. POST /v1/activity/{id}/verify — 缺租户校验（低危）。
2. POST/DELETE /v1/activity/{id}/sign-up、POST /v1/secondhand/{id}/bump|review|delivery|block、PUT pickup-point — 新增但无 RL（见 A2）。
3. 未发现新增端点的越权（IDOR）漏配——本批归属校验整体质量高。

---

## C 表：DTO 校验缺失 Top 20（按危害排序）

前置说明：多数 DTO 走"服务端兜底校验"模式，本表列出**DTO 层缺失且服务层未确认有等价校验**的字段；标注(缓解)的表示服务端已有等价校验、风险降级。

| # | DTO.字段 | 缺失注解 | 危害 |
|---|---|---|---|
| 1 | SecondHandChatSendDTO.offerPrice (BigDecimal) | 无 @DecimalMin("0.01")/@Digits | 议价出价可传负数/0/超长小数；若接受出价链路引用该值则涉资 |
| 2 | TaskOrderCreateDTO.orderCost (BigDecimal) | 无 @DecimalMin/@Digits/@DecimalMax | 任务订单金额可 0/负/超大（结算口径） |
| 3 | ActivityCreateDTO.deposit (BigDecimal) | 无 @DecimalMin/@Digits | 活动押金可负/超高精度，影响报名支付口径 |
| 4 | RewardCreateDTO.rewardNumber (Integer) | 无 @Min(1)/@Max | 悬赏数量可负数/超大，影响积分悬赏池分配 |
| 5 | PartyCreateDTO.price (BigDecimal) | @DecimalMin("0.0") 允许 0、无 @Digits/上限 | 付费组局 0 元组局 + 无金额上限（支付服务端取价，需上限双保险） |
| 6 | PartyCreateDTO.num/manNum/womanNum (Integer) | 无 @Min/@Max、无 num=man+woman 一致性 | 名额组合异常，超卖/占位逻辑绕过 |
| 7 | CourseTableCreateDTO.weekDay/sectionStart/sectionEnd/startWeek/endWeek (Integer) | 无 @Range | 周几=999、节次负数，课表查询/渲染脏数据 |
| 8 | ContentPublishDTO.contentType/visibleRange/mediaType (Integer) | 无 @Range 白名单 | 枚举型 int 越界入库，越权可见性（visibleRange 越界值语义） |
| 9 | ContentPublishDTO.contentUrl/mediaUrls (String) | 无 @Size/@Pattern | 无长度上限可打爆 DB 列；任意协议 URL（javascript: 等）入库后由客户端渲染 |
| 10 | ErrandPublishDTO.orderContact/orderPayNumber/orderKind/orderStartPlace/orderEndPlace/orderImg/orderRemark | 无 @Size/@Pattern | 联系方式/支付凭证号无格式无上限（PII 质量与 DB 列风险） |
| 11 | ActivityCreateDTO.content/image/link + quota(int)/deadline | 无 @Size；quota 无 @Min；deadline 无 @Future | 超长字段打爆列；负名额；过去时间截止 |
| 12 | CommentPublishDTO.replyNickName/replyUserId/commentUrl + isReply/isMain | 无 @Size；无 @Range | 昵称伪造字段超长（社工面）；枚举越界 |
| 13 | SecondhandPublishDTO.price (**Double** 类型) + img/contact/location | Double 浮点金额、无 @Digits；字符串无 @Size | 金额用 Double（违反项目"金额 BigDecimal"约定，精度风险）；字段打爆列 |
| 14 | SecondhandController.ReviewDTO.role/rating/comment | role 无 @Pattern("buyer|seller")；rating 无 @Min/@Max(DTO 级)；comment 无 @Size | 角色伪造影响评价归属逻辑 |
| 15 | CourseTableCreateDTO.credits (Double)/courseName/courseCode/teacherName/location/remark | 无 @DecimalMin/@Digits；无 @Size | 数值异常 + 字符串打爆列 |
| 16 | RewardCreateDTO.rewardAllocation/contentId | 无 @Size；contentId 无格式 | 超长描述打爆列 |
| 17 | AIChatSessionCreateDTO.title | 无 @Size (缓解：normalizeTitle 服务端截断 60) | 低 |
| 18 | AnalyticsController @RequestBody Map<String,Object> (track/track/single) | 无字段白名单/无大小限制（仅 RL 30/60 user） | 任意 key 入库（需确认表结构），垃圾数据注入面 |
| 19 | AdminMonitorController updateAlertThresholds @RequestBody Map<String,Double> | 无 @Valid/范围校验 | 阈值可设 NaN/负/超大（ADMIN 门槛，低危） |
| 20 | AdminSchoolController create/update 直接绑定 School **实体**（@RequestBody School，非 DTO） | — | Mass Assignment 残留：可设置 School 实体任意持久化字段（ADMIN 门槛降级，仍违反项目"DTO 接收参数"规范） |

正面：SecondhandController.UpdatePriceRequest/DeliveryRequest 虽无注解但服务端有金额>0/scale≤2/≤64 字符等价校验(缓解)；ChatSendDTO/CommentPublishDTO 主字段 @NotBlank+@Size 完整；ErrandRateDTO score @Min(1)@Max(5)+@Size 完整。

---

## D 上传与传输安全

### 上传链路（总体评价：好，纵深到位）

- OssController（/v1/upload/image|video）：扩展名白名单 + Content-Type 前缀 + **Magic Number（只读 8 字节头防 OOM）** + 大小上限（20MB 图片 / 50MB 视频，与 spring multipart 50MB 对齐）+ folder 路径遍历校验（`..`、`/`、`\`）+ 原始文件名 ≤255 + UUID 重命名 + 失败不泄内网信息 + RL(user 10/60、5/60)。**未见明显可利用缺口**。
- PayConfigController uploadPrivateKey：100KB 限制 + PEM 内容校验 + RL 3/300。残留：商户私钥以 Base64 入 `pay_config` 表，需确认落库是否套 `SCHOOL_ENCRYPT_AES_KEY` 体系加密（本次未见加密调用）。
- 残留缺口（低危）：
  1. Magic Number 校验粒度粗：WebP 与 AVI 共享 RIFF 头、MOV 仅查 offset4 `ftyp`，白名单内"错位通过"可能（均为媒体格式，危害低）。
  2. putObject 未显式设置 Content-Type / Content-Disposition，若 OSS bucket 域与主站未隔离且支持渲染，存在存储型 XSS 面（依赖 OSS 域名隔离策略，建议强制 `Content-Disposition: attachment` 对非图片类）。
  3. ImageProcessingUtil（压缩/水印）**仅测试引用 = 生产死代码**：当前链路无服务端图片解码，无解码炸弹风险；但若未来接入，`ImageIO.read` 无尺寸上限防护（像素炸弹），接入前须加宽高上限。
  4. 无每用户日上传总量配额，RL 10/60 可持续打满 OSS 存储/流量成本。

### 传输安全

- 应用层（SecurityConfig headers）：X-Frame-Options DENY + nosniff + HSTS(includeSubDomains, 1y) ✓；已移除过时 X-XSS-Protection ✓。**应用层无 CSP**——CSP/CORP/COOP/Permissions-Policy 均由 Nginx 提供（docker/nginx/nginx.conf 与 nginx-blue-green.conf 两套均齐）。直连 8082 的场景（内网/K8s 探针外误暴露）缺 CSP，建议应用层补默认 CSP 或确认网络层强制走 Nginx。
- Nginx 层：HSTS preload + XFO DENY + CSP（default-src 'self' + nonce script）+ COOP/CORP ✓。残留：nginx.conf 104/190 行仍有 `X-XSS-Protection`（blue-green 版已删）——过时头，建议清理统一。
- CORS：`allowCredentials(true)` 与 `setAllowedOriginPatterns` **非通配符**组合（prod 仅 `https://*.feige-campus.com`），无 `*`+credentials 危险组合 ✓；allowedHeaders 已白名单化（SEC-CFG-01）✓；dev profile 额外放开 localhost 合理 ✓。R10-BUG-7 的 matchesProfiles("prod") 修复覆盖多 profile 组合 ✓。

---

## E JWT 生命周期与审计日志缺口

### E1 JWT 生命周期

| 项 | 现状 | 评价 |
|---|---|---|
| Refresh 轮换 | `UserServiceImpl.refreshToken` 每次签发新 refresh 并覆盖 Redis 单 key，旧 refresh 立即失效；刷新时校验用户 state（封禁/注销拒发并删 key） | ✓ 单设备轮换正确；无重放检测（被盗 token 二次使用不可感知，可接受） |
| 登出 | **全仓无 /v1/auth/logout 端点**；`JwtBlacklistService.blacklistToken`（单 token 黑名单）零调用 = 死代码 | **缺口（中高）**：用户侧无吊销手段——"退出登录"仅前端删 token，access token 剩余 ≤30min 内完全可用，refresh token 在 Redis 存活至 7 天。缓解：管理员封禁走 `blacklistUser`（按时间戳全量吊销）已覆盖封禁场景。建议补 logout 端点（access 入黑名单 + 删 refresh key） |
| 黑名单实现 | 单次 GET 防 TOCTOU（H5 修复）、TTL=剩余有效期、user 级 TTL=refresh-expire | ✓ |
| Secret 管理 | prod 下 `ProductionSecurityValidator` 阻断 dev 默认值（含多 profile 组合判定）✓；**但无最小长度校验**（建议 ≥32 字节并校验熵）；dev 默认值硬编码在仓库（仅 dev profile，可接受） | 基本到位，补长度校验 |
| 过期策略 | access 1800s / refresh 7d，比例合理 | ✓ |

### E2 敏感操作审计日志缺口（无统一审计表，仅散点 log）

全库无 operation_log/admin_audit 表与管理操作日志服务。按"操作者+目标+前后值"三要素核对：

| # | 操作 | 现状 | 缺口 |
|---|---|---|---|
| 1 | **AdminSecondhandController 强制放款/强制退款**（arbitration/{id}/release、refund） | service 方法签名**不接收 operatorId**，日志打印 `admin=system` | **资金级裁决无法定责（高）**——最应优先修 |
| 2 | **PayConfigController 支付渠道配置变更**（saveWechatConfig/saveTianqueConfig） | 无 operator/前后值记录 | 支付密钥/回调地址变更不可追溯（高） |
| 3 | AdminRewardController settle/cancel/audit | 部分 controller 签名无 request → 无 operatorId | 悬赏资金结算不可定责（中） |
| 4 | AdminUserController updateUserState（封禁） | 有 blacklistUser + RL，日志仅含目标 userId | 缺 operator/前后值（中） |
| 5 | AdminVipController / AdminBadgeController award/revoke / AdminSchoolController 增删 / MiniAppController release/revert/domain | 仅常规日志或无 | 配置与权益变更无审计（中低） |
| 6 | WalletController adjustBalance | operatorId 落 RiderBalanceRecord ✓ | 正面样例 |
| 7 | AdminErrandController arbitrate（operatorId+remark+log）| ✓ | 正面样例 |

建议：引入 `AdminAuditLog(actor, action, targetType, targetId, before, after, ip, createdAt)` + AOP 注解（@AdminAudited）统一落库；至少先给上表 #1/#2 补 operatorId 透传。

---

## F IDOR 抽查（15 个 GET /{id} 型端点）

| # | 端点 | 归属/租户校验 | 敏感数据 | 结论 |
|---|---|---|---|---|
| 1 | **GET /v1/errand/{id}** | **无归属、无 school 校验** | **返回原始 ErrandOrder 实体：orderContact（联系方式）+ orderPayNumber（支付凭证号）无脱敏** | **P1：任何登录用户可枚举读取他人订单联系方式；GET /v1/errand/list 大厅列表同样透出同两字段（跨用户 PII）。二手同类问题已在 H-1 修复（contact 仅交易双方可见），errand 未对齐——建议复用同一脱敏策略** |
| 2 | GET /v1/task-order/{orderId} | 无归属校验（大厅可见设计） | 返回原始 TaskOrder 实体含 applicantMajor/applicantQualification（学业信息），orderContent 自由文本可能含联系方式 | P2：建议 VO 白名单 + 报名后可见联系方式 |
| 3 | GET /v1/secondhand/{id} | — | contact 仅交易双方可见（H-1） | 通过 |
| 4 | GET /v1/ai/chat/sessions/{id}/messages | getOwnedSession 403/404 | — | 通过 |
| 5 | GET /v1/activity/{id}/my-signup | 本人 | 核销码仅本人可见 | 通过 |
| 6 | GET /v1/activity/{id}/participants | owner 或 ADMIN | 手机号脱敏 VO | 通过 |
| 7 | GET /v1/party/{id} | ensureSameSchool | — | 通过 |
| 8 | GET /v1/party/{id}/applicants | 创建者/管理员（checkCanViewApplicants） | — | 通过 |
| 9 | GET /v1/user/profile/{userId} | 公开主页设计 | 11 个敏感字段显式清空（phone/openId/password/idCardUrl/stuNum/lastIp 等） | 通过 |
| 10 | GET /v1/wallet/records | 本人；targetUserId 仅管理员 | — | 通过 |
| 11 | GET /v1/remind/page | userId 过滤 | — | 通过 |
| 12 | GET /v1/chat/messages | userId+chatterId 会话双方范围 | — | 通过 |
| 13 | GET /v1/secondhand/{id}/resell | 仅商品本人（FORBIDDEN） | — | 通过 |
| 14 | GET /v1/clock-in/all-records | requireAdmin + ensureActivitySchool | — | 通过 |
| 15 | GET /v1/rating/object/{objectId}/my | 本人 | 仅返回本人评分 | 通过 |

---

## 统计

| 类别 | 数量 |
|---|---|
| A1 公开端点限流缺口 | 7/14 组无 RL（其中 1 组涉敏感词字典下发；支付回调/wx push 有验签+IP 过滤兜底） |
| A2 已认证写端点无 RL | 抽核 30 个全部为缺口（含资金类 4 个：reward create/claim/finish、redeem、vip activate 中 5 个）；管理端高危无 RL 3 个（强制放款/强制退款/支付配置变更组） |
| B 新增端点（~40）归属漏配 | 0 个越权漏配；1 个租户口径不一致（activity/verify）；6 个新增写端点缺 RL |
| C DTO 校验缺失 | Top 20 列出（涉资字段 3 个：offerPrice/orderCost/deposit；Mass Assignment 残留 1 个：AdminSchoolController 实体绑定） |
| D 上传缺口 | 0 个高危（4 个低危残留）；传输层 CORS 无 `*`+credentials 组合 ✓，CSP 依赖 Nginx 层、应用层缺失 |
| E JWT 缺口 | 1 个结构性缺口（无 logout 端点 + blacklistToken 死代码）；secret 无最小长度校验 |
| E2 审计日志缺口 | 8 类敏感操作缺审计（2 高：资金仲裁无 operator、支付配置变更无审计） |
| F IDOR 抽查 | 15 个中 13 通过；1 个 P1（errand 详情/列表泄露 orderContact+orderPayNumber）、1 个 P2（task-order 原始实体含学业信息） |

**Top 修复优先级**：① GET /v1/errand/{id} 与 /v1/errand/list 联系方式+支付凭证号脱敏（P1，PII）；② adminForceRelease/adminForceRefund 补 operatorId 审计（P1，资金定责）；③ 补 /v1/auth/logout（P2）；④ 资金类写端点（reward/redeem/vip）补 RL（P2）；⑤ activity verify 租户校验 + AdminSchool DTO 化 + secret 最小长度（P3）。
