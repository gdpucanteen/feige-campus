/**
 * V2-only 应用配置。
 *
 * V1 页面（主包 pages 与各业务分包）及其后端已整体下线，本文件只注册
 * src/v2 平行实现的全部页面。
 *
 * 2026-12-01 主包瘦身（第二次）：`dist-weapp` 实测主包 2490KB，超微信 2048KB 单包上限，
 * 上传会被拦。本次把"低频二级页"按**单页分包**（root = `v2/pages/<page>`，pages = `index`）
 * 下沉，路由路径完全不变（仍是 `/v2/pages/<page>/index`），所以全仓跳转、H5 别名、
 * 低代码 route-registry 都不用改；小程序按需下载，配合 preloadRule 预取主要落点。
 *
 * 主包只留：tab 三页（微信硬约束：tabBar 页必须在主包）、登录入口 auth、
 * 低代码宿主 lowcode / editor-preview-v3（customRoutes 与 H5 画布耦合）、公开协议页 agreement。
 * 注：`pages` 必须是**字面量数组**——构建门禁（`config-build-manifest.spec.ts`、
 * `route-entry-matrix.spec.ts`）按静态文本解析注册表，抽成常量会让它们读不到。
 */
export default defineAppConfig({
  pages: [
    // tab 三页：微信要求 tabBar 页必须在主包
    'v2/pages/feed/index',
    'v2/pages/dm-list/index',
    'v2/pages/profile/index',
    // 登录/认证入口：冷启动可能直接落这里，不能等分包下载
    'v2/pages/auth/index',
    // 低代码运行时（阶段六）：?pageKey=home 等按 pageKey 渲染当前 PUBLISHED 版本
    'v2/pages/lowcode/index',
    // 低代码编辑器画布/预览宿主（V3）：admin 编辑器 iframe/弹窗按 customRoutes 的
    //   /editor-preview-v3 别名进入；不注册进 pages 的话 Taro 匹配不到路由会回落首页。
    'v2/pages/editor-preview-v3/index',
    // V109 协议/政策文档展示页（公开读，免登录）：settings 法律卡片与骑手入驻共用
    'v2/pages/agreement/index',
  ],
  // T-D1 分包：交易四页（低频高价值路径）独立分包。
  // 路由前缀 /v2/pages-trade/**，跳转方已全部同步。
  // 2026-09-30 二手闲置 V2 批次：+membership（会员购买与信用分展示）。
  // 2026-10-09 主包瘦身：+notifications/campus/favorites/address-book（主包 2177KB 超 2048 上限）。
  // 2026-12-01 主包瘦身（第二次）：其余低频二级页各自单页分包，见下方 subPackages 末段。
  // 单页分包逐条写开（不用 map 生成）——构建门禁按静态文本解析注册表，生成式写法会让它读不到。
  subPackages: [
    {
      root: 'v2/pages-trade',
      pages: [
        'secondhand-order/index',
        'secondhand-campaign/index',
        'legacy-comments/index',
        'legacy-forum-comments/index',
        // 二手议价（V131）：我的还价 / 收到的还价
        'offers/index',
        // 邀请同学（V133）：我的邀请码 / 兑换码 / 邀请成绩
        'invite/index',
        'errand-order/index',
        // 发布跑腿单（POST /errand/orders，2026-10-05 契约新增创建端点后接入）
        'errand-publish/index',
        'listing-publish/index',
        'rider-onboarding/index',
        // 骑手收益（2026-10-28）：可提现余额 + 今日/7天/30天桶 + 配送明细 + 提现记录
        'rider-earnings/index',
        // 定向邀约待办（V175）：后台点名请我接的单，去接单 / 这次不接
        'rider-invites/index',
        'membership/index',
        // 钱包页（2026-10-06）：余额 + 充值 + 账单流水
        'wallet/index',
        // 提现申请（2026-10-28）：余额卡入口；当前出款轨道未接通，服务端 fail-closed 503
        'wallet-withdraw/index',
        // 提现记录（2026-10-28）：我的提现单游标列表 + 状态/驳回原因
        'withdrawals/index',
        // 支付记录 / 支付退款详情（2026-11-09）：getPayment · refundPayment · getRefund 的页面出口
        'payments/index',
        'payments-detail/index',
        // 地址簿（2026-10-09，V70）：跑腿取送/二手自取共用的常用地址管理页
        'address-book/index',
        // 2026-10-09 主包瘦身移入：通知中心 / 校园公告·活动 / 我的收藏（均非 tab 页）
        'notifications/index',
        'campus/index',
        // 板块内容流（2026-11-09）：校园页板块卡片点进去的帖子列表（GET /contents?boardId=）
        'board/index',
        // 2026-10-30 课程域学生侧：详情 + 评分聚合 + 评课
        'course/index',
        'favorites/index',
        // 同批移入（主包 2177KB 超 2048 上限）：搜索 / 新建私信 / 关注·粉丝 / 安全中心
        'search/index',
        'dm-new/index',
        'follows/index',
        // 二手 V2 P2-1/P2-2：我的关注卖家列表 / 浏览足迹
        'followed-sellers/index',
        'browse-history/index',
        'security/index',
        // 学生认证中心（2026-11-09）：当前状态 + 历次提交/审核结论与驳回原因
        'verification/index',
        // 管理员订单处置（2026-11-01）：二手/跑腿订单的移动端基本强操作
        // （取消/退款/完成/结束，审批单+理由必填；仅管理角色可见，入口在"我的"）
        'admin-orders/index',
        // 二手商品人工排序（2026-11-07 P2-3）：拖拽调整在售商品的展示次序
        // （入口在管理员订单页的"商品排序"，同样按 secondhand.review 能力出现）
        'admin-listings/index',
      ],
    },
    // 单页分包（2026-12-01 主包瘦身第二次）：产物仍是 `<root>/index.*`，路由不变。
    { root: 'v2/pages/content-detail', pages: ['index'] },
    { root: 'v2/pages/publish', pages: ['index'] },
    { root: 'v2/pages/chat', pages: ['index'] },
    { root: 'v2/pages/user-profile', pages: ['index'] },
    { root: 'v2/pages/settings', pages: ['index'] },
    { root: 'v2/pages/my-posts', pages: ['index'] },
    { root: 'v2/pages/topics', pages: ['index'] },
    { root: 'v2/pages/topic-feed', pages: ['index'] },
    { root: 'v2/pages/notification-settings', pages: ['index'] },
    { root: 'v2/pages/feedback', pages: ['index'] },
    { root: 'v2/pages/help', pages: ['index'] },
    { root: 'v2/pages/reports', pages: ['index'] },
    { root: 'v2/pages/rewards', pages: ['index'] },
    { root: 'v2/pages/growth', pages: ['index'] },
    { root: 'v2/pages/tasks', pages: ['index'] },
    { root: 'v2/pages/school-switch', pages: ['index'] },
    { root: 'v2/pages/sanctions', pages: ['index'] },
    { root: 'v2/pages/appeal', pages: ['index'] },
    { root: 'v2/pages/subscribe-manage', pages: ['index'] },
  ],
  // 预取：进入落点页时后台把最可能去的分包拉下来，避免点进详情/设置时的白屏等待。
  // 网络 all = Wi-Fi 与流量都预取；这些包都在百 KB 级，不影响启动首屏。
  preloadRule: {
    'v2/pages/feed/index': { network: 'all', packages: ['v2/pages/content-detail', 'v2/pages/publish'] },
    'v2/pages/profile/index': { network: 'all', packages: ['v2/pages/settings', 'v2/pages/my-posts'] },
    'v2/pages/dm-list/index': { network: 'all', packages: ['v2/pages/chat'] },
  },
  // 原生 chrome（导航栏/窗口/tabBar）走 theme.json 变量：darkmode 开启后系统深色
  // 会自动切换到 dark 组。页面内容配色暂为浅色（见执行文档 T3.5 的拍板记录）。
  window: {
    navigationBarBackgroundColor: '@navBgColor',
    navigationBarTitleText: '肥哥校园',
    navigationBarTextStyle: '@navTxtStyle',
    backgroundColor: '@bgColor',
    backgroundColorTop: '@bgColor',
    backgroundColorBottom: '@bgColor',
    onReachBottomDistance: 100,
  },
  // 微信隐私接口声明：getLocation 在 auth 就近校区与跑腿接单/心跳中使用。
  requiredPrivateInfos: ['getLocation'],
  // 微信小程序隐私合规：开启后调用隐私接口时需用户同意隐私保护指引。
  // 弹窗与授权逻辑在 app.ts 的 weapp 分支处理（getPrivacySetting + onNeedPrivacyAuthorization）。
  __usePrivacyCheck__: true,
  permission: {
    'scope.userLocation': {
      desc: '用于就近选择校区、跑腿接单与履约期位置共享',
    },
  },
  darkmode: true,
  // 切页动画改由 app.scss 在 CSS 层压到 0.001s（保留 router 的 animationend 提交时序，
  // 只让视觉瞬时）——此前 animation:false 会让部分切页点击无效（提交时序被破坏），已回退。
  themeLocation: 'theme.json',
  tabBar: {
    // 自定义 tabBar（Threads 式五槽、配置驱动）：原生组件在 src/custom-tab-bar（经 copy 落到
    // dist 根目录），槽位读 feige_nav_config_v1（与 H5 底栏同一配置契约）。五槽默认
    // 广场/消息/发布/通知/我的（F1 任务 1），其中前者的 feed、dm-list、profile 三个是 tab 页，
    // 必须在主包且登记进 list（微信约束）；发布与通知两槽非 tab 页，由组件内
    // navigateTo/redirectTo 承接——推入页不显示底栏正是 Threads 口径。
    custom: true,
    color: '@tabFontColor',
    selectedColor: '@tabSelectedFontColor',
    backgroundColor: '@tabBgColor',
    // 微信运行时支持 borderStyle 引用 theme 变量（@tabBorderStyle），但 Taro 的类型定义
    // 只建模了 'white' | 'black' 字面量——这里按运行时真实能力收窄。
    borderStyle: '@tabBorderStyle' as unknown as 'white',
    list: [
      { pagePath: 'v2/pages/feed/index', text: '首页' },
      { pagePath: 'v2/pages/dm-list/index', text: '消息' },
      { pagePath: 'v2/pages/profile/index', text: '我的' },
    ],
  },
  // 注意：copy（custom-tab-bar 四件套拷贝）属于编译配置，见 config/index.ts 的 weapp 分支。
  lazyCodeLoading: 'requiredComponents',
})
