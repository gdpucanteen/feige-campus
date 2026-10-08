/**
 * V2-only 应用配置。
 *
 * V1 页面（主包 pages 与各业务分包）及其后端已整体下线，本文件只注册
 * src/v2 平行实现的全部页面。v2/ 目录不再作为分包注册 —— 全部页面
 * 都在主包（路径前缀 v2/pages/**），因此 tabBar 三个入口
 * （feed 广场 / dm-list 消息 / profile 我的）均为主包页面，满足
 * 微信小程序 tabBar 页面必须位于主包的约束；页面内 `/v2/pages/...`
 * 的绝对路由不受影响。
 */
export default defineAppConfig({
  pages: [
    'v2/pages/feed/index',
    'v2/pages/dm-list/index',
    'v2/pages/profile/index',
    // → 认证与学校上下文 →
    'v2/pages/auth/index',
    'v2/pages/school-switch/index',
    // → 内容 →
    'v2/pages/content-detail/index',
    'v2/pages/publish/index',
    'v2/pages/search/index',
    // 话题系统 v1（2026-10-06）：话题广场 + 话题内容流（GET /topics、GET /topics/{id}/contents）
    'v2/pages/topics/index',
    'v2/pages/topic-feed/index',
    // → 私信 →
    'v2/pages/chat/index',
    'v2/pages/dm-new/index',
    // → 社区与校园 →
    'v2/pages/campus/index',
    'v2/pages/notifications/index',
    'v2/pages/user-profile/index',
    // 关注/粉丝列表（Threads 式关系页，user-profile 的计数行进入）
    'v2/pages/follows/index',
    'v2/pages/favorites/index',
    // → 低代码运行时（阶段六）：?pageKey=home 等按 pageKey 渲染当前 PUBLISHED 版本 →
    'v2/pages/lowcode/index',
    // → 低代码编辑器画布/预览宿主（V3）：admin 编辑器 iframe/弹窗按 customRoutes 的
    //   /editor-preview-v3 别名进入；不注册进 pages 的话 Taro 匹配不到路由会回落首页，
    //   画布就永远渲染不出草稿（只看到信息流）。
    'v2/pages/editor-preview-v3/index',
    // → 账号 →
    'v2/pages/settings/index',
    'v2/pages/security/index',
    'v2/pages/feedback/index',
  ],
  // T-D1 分包：交易四页（低频高价值路径）独立分包，主包留给高频 tab 与内容页。
  // 路由前缀 /v2/pages-trade/**，跳转方已全部同步；tab 三页必须留在主包（微信约束）。
  // 2026-09-30 二手闲置 V2 批次：+membership（会员购买与信用分展示）。
  subPackages: [
    {
      root: 'v2/pages-trade',
      pages: [
        'secondhand-order/index',
        'errand-order/index',
        // 发布跑腿单（POST /errand/orders，2026-10-05 契约新增创建端点后接入）
        'errand-publish/index',
        'listing-publish/index',
        'rider-onboarding/index',
        'membership/index',
        // 钱包页（2026-10-06）：余额 + 充值 + 账单流水
        'wallet/index',
      ],
    },
  ],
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
  darkmode: true,
  // 切页动画改由 app.scss 在 CSS 层压到 0.001s（保留 router 的 animationend 提交时序，
  // 只让视觉瞬时）——此前 animation:false 会让部分切页点击无效（提交时序被破坏），已回退。
  themeLocation: 'theme.json',
  tabBar: {
    // 自定义 tabBar（Threads 式五槽、配置驱动）：原生组件在 src/custom-tab-bar（经 copy 落到
    // dist 根目录），槽位读 feige_nav_config_v1（与 H5 底栏同一配置契约）。list 仍需登记
    // 主包 tab 页（微信约束：tab 页必须在主包）；分包页（校园跑腿）与发布页由组件内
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
