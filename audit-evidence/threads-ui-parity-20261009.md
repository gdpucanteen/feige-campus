# Threads UI 对标实测证据（2026-10-09）

本轮 UI 对标的测量值、已落地改动与契约缺口清单。所有 threads.com 数值均为
2026-10-09 当日 logged-out 实测 DOM 读数（Chrome 390×844 视口，深色）；staging E2E
在本地 compose 栈（127.0.0.1:8080，nginx + backend 容器）执行。

## 1. 实测值（来源 threads.com logged-out DOM）

### 图标（fill 实心 path，viewBox 24，官方形状已搬入 icons.scss / app.ts / custom-tab-bar）
- 动作行：heart（19px）、comment（18px）、repost（18px）、send（18px），均 fill=currentColor
- 帖子 ⋯：三圆点单 path（20px）
- 底栏五槽：home / DM 纸飞机 / plus / heart（栏内变体）/ person，24px
- 置顶标记 pin（主页「已置顶」行，16px）——客户端 Content 模型暂无 pinned 字段，未接

### 帖子流分隔
- 每帖 `border-top: 0.666667px solid rgba(243,245,247,0.15)`（深色实测；浅色取同构
  rgba(0,0,0,0.1)）；首帖无线 → 令牌 `--feige-hairline`，feed/dm-list/feige-cell 已统一

### 多图媒体
- 非 IG 网格：横向轮播 `overflow-x: auto`，每张 213×280px（3:4，≈56% 视口宽），
  下一张露边；搜索结果首图带 `1/2` 计数胶囊

### 转发交互
- 点 ↻ 弹菜单「转发 / 引用」两项；选「转发」立即执行、无二次确认
- 主帖 ⋯ 菜单：复制链接 / 获取嵌入代码 / 收藏 / 没兴趣 / 不看 / 限制 / 拉黑 / 举报

### 串页（thread 详情）
- 主帖动作行内联在正文下（图标+计数）；底栏只有回复胶囊（头像+占位+配图钮）
- 回复列表：无竖向连接线，嵌套靠缩进；行间发丝线；回复头像 36px
- 排序行「↑↓ 热门 ∨」+ 右侧入口

### 用户主页
- 名字块（大 handle+认证+计数）居左、大头像居右；等宽双钮行（关注反色 + 私信灰底）+ ⋯ 圆钮；
  tab 行串文/回复/影音内容/转发（回复 tab 需用户评论端点，契约缺口）

### 文案与格式
- 相对时间：`N分钟`/`N小时`（不带「前」），跨天一律 `YYYY-M-D`（无「N天」档）
- 计数：万以内千分位（`1,161`），过万一位小数「N万」（`121.1万`）
- 认证章为 Meta 蓝 `#0095f6`（= 本项目 --feige-cta / --feige-unread）

## 2. 已落地（apps/mini-program，本工作树未提交）

- icons.scss：12 个官方 path（heart/comment/repost/send/more/pin 等 + 色变体）；
  修复 repost 图标三页引用但从未定义的空框 bug、smile 图标缺失 bug
- feed/detail/user-profile/chat：内联动作行、纯回复胶囊底栏、作者行 ⋯、发丝线、
  楼中楼去脊柱线、多图轮播、双击点赞爆裂、时间/计数格式
- page-utils：relativeTimeCn 收敛为 Threads 口径 + 新增 formatCount；
  detail/topic-feed 的两份本地时间副本已删除（真实 E2E 抓到的漂移）
- 底栏：app.ts（H5）与 custom-tab-bar（weapp）官方五槽 path，fill 渲染
- 单测 720/720 通过（apps/mini-program，2026-10-09）

## 3. staging E2E（compose 栈，127.0.0.1:8080）

- 只读链路：feed 种子数据 + 详情（串文链/内联动作行/回复胶囊）+ 新时间口径，实测通过
- 写入链路（既有会话令牌）：点赞 0→1（红心+弹跳）✓；评论/楼中楼回复经产品 API 落库
  （201）并完成渲染验证；验证后按契约软删（204，读者侧「[评论已删除]」占位）
- 注册链路：新账号注册成功（「注册成功，请登录」自动切回）
- 登录链路：**已打通**——后端镜像重建（含验证码代码与 V69-V76 迁移）后在途批次实时修复了
  contentSecurityScanPort 的 HttpTransport 接线（内联 JdkHttpTransport + 缺绑定降级端口），
  视觉读码登录 E2E 同学成功进入已登录态；未认证身份发帖：发布成功（SCHOOL_ONLY 可见），
  空正文被「正文不能为空」正确拦截
- 私信链路：从帖子详情「私信」钮创建真实会话 → 聊天页名片卡/请求闸门条（剩余名额
  3→1 随发送精确递减）→ 文本消息发送气泡渲染（含时间分割线与「已读」回执）→
  红心快捷键发送 ❤️ 真实消息，全部实测通过
- 转发链路（重要发现）：运行后端要求转发**必须携带附言**（「转发必须填写附言」，
  契约 comment 本为可选——服务端比契约严格）。前端已改为 Threads 引用式转发口径：
  ↻ → 附言面板（必填拦截）→ 确认转发带 comment 提交。API 实测：带附言转发 201
  （kind=REPOST，state=PENDING_REVIEW——新机审管线未配置微信凭据时按显式降级进人工队列）
- 环境注意：宿主机 8080 有 IPv4/IPv6 双监听（[::1]:8080 为遗留服务返回 403），
  E2E 固定用 `127.0.0.1:8080`

## 4. 契约缺口（后端补齐后前端按已验证模式快速跟进）

1. 客户端 `Content` 读模型无 `pinned`（主页「已置顶」标记被阻塞；治理台 ContentRow 已有）
2. `searchContents` 无 sort（热门/近期）与 type（主页）维度（搜索三 tab 被阻塞）
3. 无「某用户评论列表」端点（主页「回复」tab 被阻塞）
4. 无独立「引用」转发操作（转发菜单第二项被阻塞；现有 repostContent 即引用式转发）
5. 无消息表情回应 / 贴纸端点（聊天双击回应、贴纸面板被阻塞）
6. **媒体直传/下载 URL 用容器内网主机**（`http://minio:9000/...`）：浏览器不可达——上传 PUT
   已验证可用（容器网内 curl 201→SCANNING），治理批准后 createContent 201、轮播结构渲染 ✓，
   但图片字节下载需配置 MinIO 外部端点（staging compose 的 minio 已映射 9000 端口，属部署配置项）
7. 媒体审核流转：complete 后 state=SCANNING（quarantine=1），需治理台批准
   （moderation_state=APPROVED + quarantine=0 + review 五字段非空聚合）才 AVAILABLE——
   人工审核闸门为设计行为，但治理台未搭建前 staging 无法自助走完

## 5. 验证边界声明（如实）

- 本批全部目视验证在 **H5 深色模式**（127.0.0.1:8080，Chrome 390×844）完成；
  浅色模式走同一令牌体系（hairline/图标灰阶/文字对比均经 --feige-* 令牌），
  建议真机微信做一次浅色抽检
- weapp 真机渲染无法自动化目检（无开发者工具自动化通道），
  WXSS 已编译验证、页面配置无 disableScroll、WXML 结构与 H5 同源
- SPA 哈希路由在本自动化环境下偶发不触发（goto 后停留原页），
  以硬加载（reload）规避；截图管线存在陈旧帧伪影，以 DOM 探针为权威

## 6. 遗留欠账（属工作区另一批在途改动，非本批引入）

- Flyway 迁移号冲突：V69 曾存在两个文件，已在工作树中整理（auth 迁移改 V71，另新增
  V72–V76）；staging 库已随新镜像迁到 schema 76
- 后端新镜像启动失败（已在途代码未完 wired）：`V2ContentConfiguration
  .contentSecurityScanPort` 依赖的 `com.feige.v2.infrastructure.http.HttpTransport` bean
  不存在（其余适配器均为私建 JdkHttpTransport 实例，无共享 bean 定义）→
  **staging backend 已回滚至 `staging-20261005` 镜像恢复服务**（ready=200；旧代码对新
  表只读不写，运行正常）。在途批次补上共享 HttpTransport bean 定义后重建即可再部署
- 登录链路在回滚镜像上仍不可用（旧 AuthLoginRequest additionalProperties=false 会拒绝
  新登录页携带的 captcha 字段）——完整登录 E2E 需在途批次完成后重新部署新镜像
- `check-contract-sync` 红：AdminRoleView.status 未登记出参
- mini 端 type-check 红：LowcodeNode.spec ×3（Document→Element）、auth 学生认证材料
  类型 ×1
- 覆盖率棘轮红（statements 78% / lines 80.5%）
- 宿主机 8080 端口 IPv6 侧存在遗留监听（返回 403 的旧 nginx），建议清理；
  E2E 固定使用 `127.0.0.1:8080`
