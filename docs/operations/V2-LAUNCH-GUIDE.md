# V2 真上线部署指引（小程序 + H5 + 微信后台逐项配置）

> 版本：2026-10-28　适用：feige-campus V2（server-v2 / apps/mini-program / apps/admin）
> 本文只讲"从 staging 到真上线要在微信后台、管理后台、部署侧做哪些动作、每项怎么验证"。
> 资金链路（微信支付/天阙）的开通步骤见 [`V2-PAYMENT-GO-LIVE.md`](V2-PAYMENT-GO-LIVE.md)，
> 发布窗口与停写闸门见 [`V2-RELEASE-CHECKLIST.md`](V2-RELEASE-CHECKLIST.md)，本文不重复。
>
> **核心纪律：本系统所有外部能力都是 fail-closed。** 没配 = 功能显式报错（503/403）或自动降级站内信，
> 绝不会"假装成功"。所以"不填会怎样"不是风险提示，是设计行为——照本文逐项打勾即可。

---

## 0. 速查表：不填会怎样（先看这张表）

| 配置项 | 不填 / 填错的实际行为（代码已验证） | 影响面 |
|---|---|---|
| 小程序 AppID/Secret（`FEIGE_V2_IDENTITY_WECHAT_APP_ID/SECRET`） | 微信登录、手机号授权、小程序码、订阅消息 access_token **全部 503 CAPABILITY_NOT_CONFIGURED**；H5 账密登录不受影响；内容机审不可用 → 内容全部走人工审核队列 | 微信侧全挂，H5 可用 |
| 订阅消息模板 ID（管理后台"消息推送配置"） | 该 kind 投递时适配器抛非重试异常，**自动降级仅站内信**，不阻塞启动、不报错给用户 | 用户收不到微信推送，站内信照达 |
| `WECHAT_SUBSCRIBE_ENABLED=true` | 后端**根本不装配**订阅消息真适配器（默认 false），后台填了模板 ID 也不会发 | 同上 |
| 小程序端订阅授权模板 ID（`apps/mini-program/src/v2/shared/subscribe.ts`） | 当前 4 个模板 ID 全是空串 → **`requestSubscribeMessage` 授权弹窗永远不弹** → 用户从未授权一次性订阅 | ⚠ 见 §7 已知缺口 1，这是最大坑 |
| wxacode 小程序码凭据（同上 AppID/Secret） | `GET /api/v2/mini-program/wxacode` 返回 503，**不下发假 PNG**；海报二维码降级为 H5 落地链接码并如实提示 | 海报/分享码不可用 |
| 提现（`POST /api/v2/withdrawals`） | **恒 503**（出款轨道未接），且不冻结余额；骑手提现引导联系管理员，后台人工裁决队列已就位 | 上线初期只能人工提现 |
| 支付商户配置（`WECHAT_PAY_ENABLED` 等） | 充值/下单 503；见 V2-PAYMENT-GO-LIVE.md | 交易不可用 |
| OSS 对象存储（`OSS_ENABLED`） | 图片/视频上传、认证证据上传一律 503 | 发帖配图、实名上传不可用 |
| 回调 IP 白名单（`PAYMENT_CALLBACK_IPS` + nginx `callback-ip.inc`） | **空 = `/api/v2/callbacks/**` 全部 403**；当前 nginx 侧还是 `deny all` 占位 | 支付回调进不来 |
| 管理后台 IP 白名单（prod profile） | 空表**拒绝启动**（AdminIpWhitelistStartupCheck） | 后端起不来 |
| 正式协议文本（管理后台"协议政策管理"） | 三份协议均为 DRAFT 占位（正文带"待正式审定后发布"）；C 端公开接口只回 PUBLISHED，**DRAFT 对 C 端 404** | 用户协议/隐私政策页打不开 |
| `TARO_APP_H5_ORIGIN`（H5 域名） | weapp 端"复制链接/海报二维码"构造返回 null → 显式提示暂不可分享，**不产出死链**；H5 端自身不受影响 | 分享链接不可用 |

---

## 1. 微信公众平台：小程序提审准备

### 1.1 主体与类目

- **主体必须是企业（或个体工商户）**：本系统含微信支付（商户号）、手机号快速验证、微信登录，个人主体无法开通。以 `广东肥哥餐饮管理服务有限公司` 或对应个体户资质注册小程序。
- **类目方向**（以公众平台最新类目表为准，提审前先对照）：
  - 校园综合服务主体：建议挂「教育 / 校园服务」或「工具」类；
  - 论坛/评论（内容社区）：涉及社区互动，审核会看内容审核机制说明——本系统已有内容审核队列（content-review / media-review 管理端），提审被问到时照实说明；
  - 二手交易（C2C 闲置）：属于平台撮合，需要平台类资质；
  - 跑腿代办：本地生活服务方向。
- **支付资质**：小程序后台「微信支付」需绑定已开通的商户号（见 V2-PAYMENT-GO-LIVE.md），未绑定时提审版本里交易功能不可用。

### 1.2 隐私保护指引（《用户隐私保护指引》）填写清单

以下权限/接口是**从代码里逐个盘点出来的实际调用点**，申报时按此填写，不要多报：

| 实际调用（代码位置） | 隐私接口类目 | 用途说明（写给审核看） |
|---|---|---|
| `Taro.chooseMedia({mediaType:['image']})`（发帖 `pages/publish`、评论 `content-detail`、二手商品 `pages-trade/listing-publish`、实名证件 `pages/auth`） | 选中的图片/视频（相册、摄像头） | 发布内容配图、二手商品图、学生身份认证上传证件照 |
| `Taro.getLocation({type:'wgs84'})`（`pages/auth`） | 位置信息 | 授权定位所属校区、跑腿取送地址 |
| `getuserphonenumber`（`WxOfficialWechatGateway`） | 手机号信息 | 微信一键登录时绑定手机号、账号注册 |
| `requestSubscribeMessage`（`shared/subscribe.ts`，当前模板空占位） | 订阅消息 | 订单状态、评论回复、接单等通知授权 |

**不需要申报**的（代码里未使用，勿勾选）：通讯录、剪贴板、蓝牙、NFC、后台持续定位、麦克风、保存图片到相册（`saveImageToPhotosAlbum`）、扫码（`scanCode`）。

> ⚠ 地理位置接口在小程序后台「开发管理 → 接口设置」中需单独申请开通（类目限制）；未开通时 `getLocation` 会直接失败——代码里 auth 页已捕获失败，不阻塞注册，但定位选校功能不可用。

### 1.3 服务器域名（开发 → 开发管理 → 开发设置 → 服务器域名）

| 域名类型 | 填什么 | 说明 |
|---|---|---|
| request 合法域名 | `https://<API 域名>`（staging 现为 `https://v2-api.feige-campus.com`，生产以 DNS 实际指向为准） | 所有 `/api/v2/**` 请求走这里；必须 HTTPS |
| uploadFile 合法域名 | 同上 API 域名（H5 同源上传走 nginx `/api/v2/media/.../bytes`）；OSS 预签名直传时再加 OSS 域名 | 见 §4.4 |
| downloadFile 合法域名 | OSS 公网域名（对象存储接通后） | 图片/附件加载 |
| 业务域名（web-view） | **当前代码无 web-view 组件，可以不填** | 若二期在小程序内嵌 H5 页面再配 |

验证：微信开发者工具中**关闭"不校验合法域名"**，真机预览时请求不被拦截（真机右上角"..."→ 调试，看有没有 "domain not in list" 报错）。

---

## 2. 微信公众平台：订阅消息模板 ×6 申请

路径：小程序后台 → 功能 → 订阅消息 → 我的模板 → 从公共模板库选用。

后端 `notification_channel_config` 表（V111 迁移）播种了 6 个通知 kind，每个 kind 需要**单独申请一个订阅消息模板**：

| # | kind（后端键） | 场景 | 建议选什么模板 | 默认开关 |
|---|---|---|---|---|
| 1 | `TRADE_ORDER` | 二手订单状态变化 | 订单状态通知类模板（含"订单状态/时间"等字段） | subscribe=开 |
| 2 | `ERRAND_ACCEPTED` | 跑腿骑手接单提醒 | 接单成功/新订单提醒类模板 | subscribe=开 |
| 3 | `SOCIAL_COMMENT` | 收到评论/回复 | 评论回复提醒类模板 | subscribe=开 |
| 4 | `SOCIAL_REPORT` | 举报处理结果 | 投诉处理结果通知类模板 | subscribe=开 |
| 5 | `SYSTEM_ANNOUNCEMENT` | 平台系统公告 | 公告通知类模板 | subscribe=**关**（默认仅站内信） |
| 6 | `SECURITY_ALERT` | 账号安全提醒（新登录） | 账号安全提醒类模板 | subscribe=**关**（默认仅站内信） |

**选模板时的字段约束（重要）**：后端组装 data 的形状由 `field_mapping` 决定，默认 `{"title":"thing1","body":"thing2"}`——即**第 1 个 thing 字段放标题，第 2 个 thing 字段放正文摘要（自动截断 20 字符）**。挑模板时必须确认：该模板含至少 2 个 `thing` 类型字段，且顺序与你的文案对应；申请到后把模板 ID 填进管理后台（§3.2），字段名不一致就改"高级设置"里的字段映射。

> 服务号模板消息（`official_template_id` 列）当前建议**保持开关关闭**：代码里服务号渠道复用小程序 AppID/Secret 取 access_token（见 §7 缺口 2），微信小程序凭据不能直接发服务号模板消息。先把"订阅消息 + 站内信"两路跑通。

---

## 3. 管理后台配置（上线前逐项做）

管理后台菜单路径（代码实测，菜单权限键见括号）：

### 3.1 协议政策管理（菜单 `/v2/agreements`，权限 `miniapp.agreements`）

现状：系统播种了 3 份 **DRAFT 占位协议**（`USER_AGREEMENT` / `PRIVACY_POLICY` / `RIDER_AGREEMENT`，版本 v0.1，正文开头带"（本协议为通用模板，待正式审定后发布）"）。

操作步骤：
1. 打开「协议政策管理」→ 选中 `USER_AGREEMENT` → 点**编辑**（DRAFT 态可改；PUBLISHED 后字段冻结，编辑按钮禁用）。
2. 在富文本编辑器里替换为法务审定的正式全文；版本号改为 `v1.0`；**变更理由必填**（≥2 字，落 operation_audit 审计）。
3. 保存 → 点**发布**（DRAFT → PUBLISHED）。
4. 对 `PRIVACY_POLICY`（隐私政策——提审必过项）、`RIDER_AGREEMENT`（骑手协议）重复以上动作。
5. 以后修订：DRAFT/OFFLINE 态才能编辑；发布后如需下线，点"下线"（PUBLISHED → OFFLINE）。

验证：
```bash
# 匿名访问公开接口（免登录，只回 PUBLISHED），应返回 v1.0 正文
curl https://<API域名>/api/v2/agreements/PRIVACY_POLICY
# 未发布的 docKey 返回 404——这是正确行为，说明占位没漏出去
```

### 3.2 消息推送配置（菜单 `/v2/notification-channels`，权限 `miniapp.notifications`）

现状：6 个 kind 的行已存在，模板 ID 列全部为空（灰色"未指定"），开关默认 subscribe=开（前 4 个）。

操作步骤：
1. 对 §2 里申请到模板的 4 个 kind（`TRADE_ORDER` / `ERRAND_ACCEPTED` / `SOCIAL_COMMENT` / `SOCIAL_REPORT`）逐行点**编辑**：
   - **小程序订阅模板 ID**：粘贴微信后台申请到的模板 ID；
   - **小程序订阅消息开关**：保持开启；
   - **服务号模板 ID / 服务号开关**：留空、保持关闭（§2 说明）；
   - **跳转路由**：用默认播种值（已指向对应小程序页面，如 `/pages/secondhand/order-detail/index?id={id}`），不要改；
   - **高级设置**：字段映射保持 `thing1`=标题、`thing2`=正文，除非你申请的模板字段名不同。
2. 保存后刷新列表，模板 ID 列应显示真实 ID（不再是灰色"未指定"）。

验证方法：
- 列表里 4 行模板 ID 非空、开关标签为绿色"小程序订阅"；
- 端到端：用两个小号走通一次"下单 → 骑手接单"，收件人手机收到订阅消息（前提是用户点过授权弹窗——见 §7 缺口 1）；
- 降级行为自查：故意把某行模板 ID 清空保存，触发一次对应通知，用户应只收到站内信、后台无报错红屏。

### 3.3 支付渠道配置（菜单 `/v2/settings/payment`）

按 `V2-PAYMENT-GO-LIVE.md` 操作，本文不重复。上线前至少确认：充值/下单不再 503。

---

## 4. 部署侧配置（docker-v2 / 环境变量 / H5）

### 4.1 必填环境变量（`docker-v2/.env`，由 `.env.example` 复制后填写）

| 变量 | 填什么 | 不填的行为 |
|---|---|---|
| `FEIGE_V2_IDENTITY_WECHAT_APP_ID` | 小程序 AppID（wx 开头） | 微信登录/小程序码/订阅消息 access_token 全 503 |
| `FEIGE_V2_IDENTITY_WECHAT_APP_SECRET` | 小程序 AppSecret（公众平台→开发管理→开发设置） | 同上 |
| `FEIGE_V2_IDENTITY_WECHAT_DEFAULT_SCHOOL_ID` | 新客微信授权手机号后无感建号的落点学校 ID（必须真实存在） | 默认 1，填错新客建号 404 |
| `JWT_ACCESS_SECRET` / `JWT_REFRESH_SECRET` / `PHONE_HMAC_SECRET` / `SCHOOL_ENCRYPT_AES_KEY` | `openssl rand -base64 48` 生成，≥32 字节 | compose `:?` 直接拒绝启动 |
| `PAYMENT_CALLBACK_URL` / `PAYMENT_CALLBACK_REFUND_URL` | `https://<API域名>/api/v2/callbacks/wechat/pay`（和 `/refund`） | 支付回调无处可投 |
| `PAYMENT_CALLBACK_IPS` | 微信支付回调出口网段（官方公告 IP/CIDR，逗号分隔） | **空 = 回调全 403** |
| `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED` | 生产必须 `true`，且**先在管理端把白名单行播种进库**再置 true | prod 默认 true，空表拒绝启动 |

### 4.2 订阅消息渠道：compose 已透传，待填模板值

后端装配订阅消息真适配器的条件是 `feige.v2.notification.wechat.enabled=true`，对应环境变量 `WECHAT_SUBSCRIBE_ENABLED`。
**核对结果（2026-10-29 已修复透传缺口）**：`docker-v2/docker-compose.yml` 与 `docker-v2/.env.example` 现已透传
`WECHAT_SUBSCRIBE_ENABLED` / `WECHAT_SUBSCRIBE_DEFAULT_PAGE` / `WECHAT_SUBSCRIBE_CONNECT_TIMEOUT` /
`WECHAT_SUBSCRIBE_READ_TIMEOUT` / `WECHAT_TEMPLATE_TRADE` / `WECHAT_TEMPLATE_SOCIAL`。照模板部署即默认 `false`
（注册拒绝式桩：该渠道投递 503、显式降级站内信）。

上线动作：
1. 微信公众平台「订阅消息」类目申请交易/社交两个模板，拿到模板 ID；
2. 在 `docker-v2/.env` 设 `WECHAT_SUBSCRIBE_ENABLED=true`，并填 `WECHAT_TEMPLATE_TRADE` / `WECHAT_TEMPLATE_SOCIAL`；
3. access_token 复用 `FEIGE_V2_IDENTITY_WECHAT_APP_ID`/`FEIGE_V2_IDENTITY_WECHAT_APP_SECRET`（身份侧已配）。

> fail-closed：开了总开关但某个 kind 没配模板 ID，该 kind 投递时显式降级站内信（不假装送达）。
> 验证：后端启动日志出现"微信订阅消息渠道启用：已配置模板 N 个"；未配模板的 kind 仍能在应用内收到站内通知，后台渠道状态如实记为 dropped。

### 4.2.1 提现真实出款：尚未接商户/银行渠道（外部依赖）

提现当前只做内部账本过账（冻结→出账），**不会**真钱打款到学生零钱/银行卡。未接渠道时 `PayoutGateway` 是拒绝式实现：
任何提现出款请求一律 `CAPABILITY_NOT_CONFIGURED`(HTTP 503)，冻结资金保持冻结、不假装已打款。
接入步骤见 [`V2-PAYOUT-INTEGRATION.md`](V2-PAYOUT-INTEGRATION.md)（开通微信商家转账到零钱/银行代发 → 实现 `PayoutGateway` → `@Primary` 替换 Bean → 配 transfer 回调验签）。上线前不得宣称"提现秒到账"。

### 4.3 回调边缘白名单：`docker-v2/nginx/includes/callback-ip.inc`

该文件是**手写的、不读环境变量**，当前内容是 `deny all` 占位（`.env.example` 注释明确说明）。接支付前必须把它改成 allow 微信支付/天阙官方网段、最后 deny all，并与 `PAYMENT_CALLBACK_IPS` 逐条一致。不改 = 所有回调在 nginx 层 403。

### 4.4 H5 部署：域名 + HTTPS + 环境注入

**构建**（仓库根目录）：
```bash
pnpm install --frozen-lockfile
pnpm --filter @feige/mini-program build:h5
```
产物落在 `apps/mini-program/dist/`（weapp 产物在 `dist-weapp/`）。⚠ **最后一次构建必须是 h5**：nginx 挂载的是 `dist/`，若最后一次跑了 weapp 构建，H5 站点会整站 403（历史事故，配置注释有记录）。CI 门禁已断言 `dist/index.html` 存在。

**构建期环境变量**（决定分享链接和 API 指向，改了要重新打包）：

| 变量 | 作用 | 上线值示例 |
|---|---|---|
| `TARO_APP_H5_ORIGIN` | weapp 端"复制链接/海报二维码"拼接的 H5 公网域名（H5 自身运行时取 `location.origin`，不读它） | `https://h5.feige-campus.com` |
| `TARO_APP_API` | weapp 端 API 基址；**生产默认写的是 `https://api.feige-campus.com`，与 nginx 实际 server_name `v2-api.feige-campus.com` 不一致** | `https://v2-api.feige-campus.com`（按真实 DNS） |
| `TARO_APP_BUILD` | 纯数字构建号，拼客户端版本闸门（`X-Client-Version`） | 流水线 run number |

注入方式：打包前在 shell 里 export 后再 build（Taro 在 config/index.ts 构建期 `defineConstants` 注入），例如：
```powershell
$env:TARO_APP_H5_ORIGIN="https://h5.feige-campus.com"
$env:TARO_APP_API="https://v2-api.feige-campus.com"
$env:TARO_APP_BUILD="$(date +%Y%m%d%H)"
pnpm --filter @feige/mini-program build:h5
```

**Nginx 现状核对**（`docker-v2/nginx/`）：
- API 入口：`nginx.conf` 443 端口，`server_name v2-api.feige-campus.com`，证书挂载 `./ssl/fullchain.pem` + `privkey.pem`——上线前替换为正式证书（当前目录里的证书文件要换成签发的）；
- H5 站点：`conf.d/mini-h5.conf` listen **8080（HTTP，无 SSL server 块）**，root `/usr/share/nginx/html/mini`（compose 挂载 `apps/mini-program/dist`），`/api/v2/` 回环到 443 API 入口复用限流与停写闸门，WS `/api/v2/ws/` 已透传 Upgrade，媒体上传放行 200MB；
- ⚠ **生产缺口**：8080 没有 HTTPS server 块、k8s 侧 H5 镜像构建管线未建立（mini-h5.conf 头部注释）。真上线时需要新增一个 443 server 块（H5 域名 + 正式证书 + root 同样指向 dist），或把 H5 域名并进现有 443 server。当前 staging 形态是 HTTP:8080。

验证：
```bash
# H5 首页与同源 API
curl -I https://<H5域名>/                      # 200，SPA 入口
curl https://<H5域名>/api/v2/health/ready      # 200（回环到 API 入口，带 DB/Redis/Rabbit 探针）
# weapp 分享链接：打包后搜产物里的 H5 域名已注入，且能在微信内打开
```

---

## 5. 小程序提审与发布

1. `apps/mini-program/src/project.config.json` 里 `appid` 当前是占位 `"touristappid"`——上传前在微信开发者工具里把项目 AppID 换成真实 AppID。
2. 按 §4.4 产物表重新打 weapp 包（`dist-weapp/`），开发者工具打开 `dist-weapp`，确认主包体积（历史曾超 2048KB，已开 `optimizeMainPackage` 自动下沉分包）。
3. 提审前过一遍"审核注意点"：
   - **账号体系**：微信登录 + H5 账密双通道；未配 AppID 时微信登录 503——提审版本必须已配好 §4.1 的微信凭据，否则审核员登录直接报错；
   - **校园实名**：auth 页有证件照上传（chooseMedia）+ 定位（getLocation）——确认 §1.2 隐私指引已申报；
   - **支付**：提审版本若支付未接，充值/下单按钮会返回 503 报错页——审核可能驳回，建议首版要么接通支付，要么提交说明"交易功能灰度中"；
   - **协议弹窗**：`USER_AGREEMENT` 和 `PRIVACY_POLICY` 必须先 PUBLISHED（§3.1），否则注册流程里协议页 404 必被驳回。
4. 审核通过后点"发布"，再确认线上版用到的所有页面路径（§3.2 路由模板里那 6 条）都在已发布版本里——wxacode 的 path 参数校验会查已发布页面。

---

## 6. 上线当日检查清单（逐项打勾）

| # | 检查项 | 通过标准 | 怎么验 |
|---|---|---|---|
| 1 | 后端启动无拒绝 | `/actuator/health/readiness` 200，db/redis/rabbit 探针 UP | `curl https://<API>/api/v2/health/ready` |
| 2 | 微信登录可用 | 不再 503，小号能微信一键登录 | 真机走一遍注册；后端日志无 CAPABILITY_NOT_CONFIGURED |
| 3 | 隐私协议 C 端可读 | 匿名 GET 返回 PUBLISHED 正文 v1.0 | `curl https://<API>/api/v2/agreements/PRIVACY_POLICY` |
| 4 | 订阅消息链路 | 启动日志"订阅消息渠道启用"；后台 4 行模板 ID 非空 | §3.2 + §4.2 |
| 5 | H5 站点 | HTTPS 200，同源 `/api/v2` 200，WS 可连 | §4.4 验证命令 |
| 6 | 分享链接 | weapp 端"复制链接"拼出的 H5 链接可打开（TARO_APP_H5_ORIGIN 已注入） | 真机点一次复制链接 |
| 7 | wxacode | 登录态请求返回 PNG 图片而非 503 | `curl -H "Authorization: <token>" "https://<API>/api/v2/mini-program/wxacode?path=pages/index/index&scene=test"` |
| 8 | 提现提示 | 提现申请返回 503 且**余额未冻结**，文案指引联系管理员 | 小号提一笔测试金额 |
| 9 | 回调白名单 | nginx callback-ip.inc 已改 allow 清单（不再 deny all） | 文件检查；接支付后真回调进 inbox |
| 10 | 管理后台 | 仅白名单 IP 可访问；非白名单 403 | 换网络环境试 |
| 11 | 停写闸门 | `/etc/nginx/gate/write-enabled` 存在（开写态）；不存在时写请求 503 | 发布流程 `verify-deploy.ps1` |
| 12 | 备份 | 首轮备份成功；`OBJECT_STORAGE_URI` 已配则读回比对通过 | 看 backup 容器日志 / manifest |

---

## 7. 已知缺口与待办（本文只记录，未改代码）

1. **⚠ 小程序端订阅授权模板 ID 是空占位**（`apps/mini-program/src/v2/shared/subscribe.ts` 的 `SUBSCRIBE_TEMPLATE_IDS` 4 个键全为空串）。后果：`requestSubscribeMessage` 弹窗永远不弹，用户从未授权一次性订阅，后端即使配好模板 ID 也发不出去（无订阅配额）。代码 TODO 写明"等后端补用户可读的公开配置端点后改为运行时拉取"。**上线动作：在打包 weapp 前，把 §2 申请到的模板 ID 填入该文件对应 kind（SOCIAL_COMMENT / TRADE_ORDER / ERRAND_ACCEPTED；SOCIAL_INTERACTION 为订阅管理页手动授权项）。** 不改代码的前提下无法自动化。
2. **服务号模板消息复用小程序凭据**：`WechatOfficialTemplateChannelAdapter` 注入的是同一个 `WxOfficialWechatGateway`（小程序 AppID/Secret）。微信小程序 client_credential token 不能发服务号模板消息（`cgi-bin/message/template/send`）。当前建议 official 开关保持 false；若确需服务号触达，需代码侧为服务号单独装配 appid/secret（目前无对应环境变量）。
3. **提现恒 503**：`POST /api/v2/withdrawals` 任何时候都拒绝出款（出款轨道未接，且刻意不冻结余额）。管理端 `/api/v2/admin/withdrawals` 人工裁决队列可用。上线初期走"用户申请 → 人工转账 → 后台登记"流程。
4. **H5 生产部署形态未闭环**：`mini-h5.conf` 是 HTTP:8080，无 HTTPS server 块；k8s H5 镜像构建管线未建立。生产需补 443 server 块 + 正式证书。
5. **`V2-PAYMENT-GO-LIVE.md` 局部过时**：文中 `WECHAT_APP_SECRET`、`WECHAT_CERT_PATH`/`WECHAT_PRIVATE_KEY_PATH` 键名在 V2 已撤下（证书走内联 PEM），以 `docker-v2/.env.example` 当前键名为准。
