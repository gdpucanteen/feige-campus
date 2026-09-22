export default defineAppConfig({
  pages: [
    'pages/index/index',
    'pages/content-detail/index',
    'pages/publish/index',
    'pages/choose-plate/index',
    'pages/message/index',
    'pages/login/index',
    'pages/mine/index',
    'pages/dynamic/index',
    'pages/vote/index',
    // ↓ P0-1: 用户体系 ↓
    'pages/user-home/index',
    'pages/edit-profile/index',
    'pages/my-posts/index',
    'pages/my-fans/index',
    'pages/my-follow/index',
    'pages/settings/index',
    // ↓ P0-2: 私信聊天 ↓
    'pages/chat/index',
    'pages/chat-list/index',
    // ↓ P1: 搜索与通知 ↓
    'pages/search/index',
    'pages/notification/index',
  ],
  subPackages: [
    // ↓ V2 平行实现分包：页面与 V1 完全隔离，注册后可独立构建预览（不进 V1 主包路由） ↓
    {
      root: 'v2',
      pages: [
        'pages/auth/index',
        'pages/school-switch/index',
        'pages/content-detail/index',
        'pages/publish/index',
        'pages/chat/index',
        'pages/secondhand-order/index',
        'pages/errand-order/index',
        // W6: 首页瀑布流/私信会话列表/个人中心/搜索（V2 平行分包）
        'pages/feed/index',
        'pages/dm-list/index',
        'pages/profile/index',
        'pages/search/index',
        'pages/settings/index',
        'pages/security/index',
      ],
    },
    {
      root: 'package_errand',
      pages: [
        'pages/errand-list/index',
        'pages/errand-detail/index',
        'pages/errand-publish/index',
        'pages/my-orders/index',
        'pages/my-center/index',
        'pages/rider-apply/index',
        // P1-1: 订单评价页（发布者评已完成订单的骑手）
        'pages/errand-rate/index',
      ],
    },
    {
      root: 'package_trade',
      pages: [
        'pages/secondhand/index',
        'pages/secondhand/detail',
        'pages/secondhand/publish',
        'pages/secondhand/my-center',
        'pages/secondhand/my-orders',
        'pages/secondhand/finance-detail',
        'pages/secondhand/payment',
        'pages/secondhand/seller',
        'pages/party-list/index',
        'pages/party-detail/index',
        'pages/party/publish/index',
        'pages/party/manage/index',
        'pages/party/my-joins/index',
        'pages/party/my-posts/index',
        'pages/party/search/index',
      ],
    },
    {
      root: 'package_ai',
      pages: [
        'pages/ai-chat/index',
      ],
    },
    // ↓ P2: 扩展分包 ↓
    {
      root: 'package_schedule',
      pages: [
        'pages/schedule/index',
        'pages/add/index',
        'pages/settings/index',
        'pages/edu-system/index',
        'pages/time-schedule/index',
        'pages/reviews/index',
        'pages/review-detail/index',
        'pages/review-add/index',
      ],
    },
    {
      root: 'package_rating',
      pages: [
        'pages/category-list/index',
        'pages/object-list/index',
        'pages/object-detail/index',
        'pages/share-poster/index',
      ],
    },
    {
      root: 'package_cross',
      pages: [
        'pages/square/index',
        'pages/school-list/index',
        'pages/publish/index',
        'pages/detail/index',
        'pages/comments/index',
      ],
    },
    {
      root: 'package_misc',
      pages: [
        'pages/lottery/index',
        'pages/reward/index',
        'pages/admire/index',
        'pages/report/index',
        'pages/about/index',
        'pages/recharge/index',
        'pages/verify/index',
        'pages/answer-verify/index',
        'pages/hot-posts/index',
        'pages/adv-detail/index',
        'pages/multi-adv/index',
        'pages/webview/index',
        'pages/change-school/index',
        'pages/group-code/index',
        'pages/welfare/index',
        'pages/rules/index',
        'pages/maintenance/index',
        // ↓ 第7章遗漏模块补齐 ↓
        'pages/plate-list/index',
        'pages/plate-detail/index',
        'pages/topic-detail/index',
        'pages/task-center/index',
        'pages/collect-folders/index',
        'pages/creator-center/index',
        'pages/invite/index',
        'pages/address/index',
        'pages/clock-in/index',
        'pages/clock-in-records/index',
        'pages/exchange-center/index',
        'pages/exchange-records/index',
        'pages/activity-list/index',
        'pages/sign-up/index',
        'pages/activity-verify/index',
        'pages/feedback/index',
        'pages/seven-day/index',
      ],
    },
  ],
  window: {
    backgroundTextStyle: 'dark',
    navigationBarBackgroundColor: '#ffffff',
    navigationBarTitleText: '肥哥校园',
    navigationBarTextStyle: 'black',
    backgroundColor: '#f4f4f7',
    navigationStyle: 'custom',
    enablePullDownRefresh: true,
    onReachBottomDistance: 100,
  },
  darkmode: true,
  themeLocation: 'theme.json',
  tabBar: {
    color: '#8e8e93',
    selectedColor: '#4f46e5',
    backgroundColor: '#ffffff',
    borderStyle: 'white',
    list: [
      { pagePath: 'pages/index/index', text: '首页', iconPath: 'assets/tab/home.png', selectedIconPath: 'assets/tab/home-active.png' },
      { pagePath: 'pages/message/index', text: '消息', iconPath: 'assets/tab/message.png', selectedIconPath: 'assets/tab/message-active.png' },
      { pagePath: 'pages/mine/index', text: '我的', iconPath: 'assets/tab/mine.png', selectedIconPath: 'assets/tab/mine-active.png' },
    ],
  },
  // skyline 已回退: 55/93 页未做 scroll-view 迁移(webview 渲染下依赖页面级全局滚动),
  // web-view 页与 4 页分享钩子在 skyline 下不可用——迁移完成前禁止重新开启, 详见 audit-findings/final-full-review-2026-09-18.md 第十三节
  // renderer: 'skyline',
  // componentFramework: 'glass-easel',
  lazyCodeLoading: 'requiredComponents',
  // F6优化: 分包预加载策略优化
  // 原则: 首页只预加载最核心的分包(all网络)，其他页面按需预加载(wifi)
  // 避免一次性预加载过多分包导致流量浪费和启动卡顿
  preloadRule: {
    // 首页: 核心功能跑腿+交易分包用 all 网络预加载
    'pages/index/index': {
      network: 'all',
      packages: ['package_errand', 'package_trade'],
    },
    // 消息页: AI 聊天分包按 wifi 预加载
    'pages/message/index': {
      network: 'wifi',
      packages: ['package_ai'],
    },
    // 我的页: 只预加载常用杂项+课表分包，避免一次性下载4个分包导致卡顿
    'pages/mine/index': {
      network: 'wifi',
      packages: ['package_misc', 'package_schedule', 'package_rating', 'package_cross'],
    },
  },
  permission: {
    'scope.userLocation': { desc: '你的位置信息将用于跑腿等功能' },
  },
  requiredPrivateInfos: ['getLocation', 'chooseLocation'],
})
