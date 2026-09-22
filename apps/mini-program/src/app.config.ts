/**
 * V2-only 应用配置。
 *
 * V1 页面（主包 pages 与各业务分包）及其后端已整体下线，本文件只注册
 * src/v2 平行实现的 13 个页面。v2/ 目录不再作为分包注册 —— 全部页面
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
    // ↓ 认证与学校上下文 ↓
    'v2/pages/auth/index',
    'v2/pages/school-switch/index',
    // ↓ 内容 ↓
    'v2/pages/content-detail/index',
    'v2/pages/publish/index',
    'v2/pages/search/index',
    // ↓ 私信 ↓
    'v2/pages/chat/index',
    // ↓ 订单 ↓
    'v2/pages/secondhand-order/index',
    'v2/pages/errand-order/index',
    // ↓ 账号 ↓
    'v2/pages/settings/index',
    'v2/pages/security/index',
  ],
  window: {
    navigationBarBackgroundColor: '#ffffff',
    navigationBarTitleText: '肥哥校园',
    navigationBarTextStyle: 'black',
    backgroundColor: '#f4f4f7',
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
      { pagePath: 'v2/pages/feed/index', text: '广场', iconPath: 'assets/tab/home.png', selectedIconPath: 'assets/tab/home-active.png' },
      { pagePath: 'v2/pages/dm-list/index', text: '消息', iconPath: 'assets/tab/message.png', selectedIconPath: 'assets/tab/message-active.png' },
      { pagePath: 'v2/pages/profile/index', text: '我的', iconPath: 'assets/tab/mine.png', selectedIconPath: 'assets/tab/mine-active.png' },
    ],
  },
  lazyCodeLoading: 'requiredComponents',
})
