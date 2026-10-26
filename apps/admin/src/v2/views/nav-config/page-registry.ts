/**
 * 底部导航可跳转页面注册表（V107）：管理端「目标页面」选择器的数据源。
 *
 * <p>以小程序 app.config.ts 的 pages + subPackages 为准（本表 = 该文件的可选子集），
 * 任何页面在两端（weapp/H5）都是可路由目标；tab 三页（feed/dm-list/profile）走
 * switchTab，其余 navigateTo/redirectTo（weapp 推入页不显示底栏，H5 原地换页）。
 * 排除项：auth（登录页）、school-switch（学校切换）、editor-preview-v3（编辑器预览宿主）
 * 不参与底栏入口；lowcode 无 pageKey 时渲染默认页，仍可选。
 */
export interface NavPageEntry {
  path: string
  label: string
  group: string
}

export const NAV_PAGE_REGISTRY: NavPageEntry[] = [
  { path: '/v2/pages/feed/index', label: '广场（首页）', group: '核心' },
  { path: '/v2/pages/dm-list/index', label: '消息', group: '核心' },
  { path: '/v2/pages/profile/index', label: '我的', group: '核心' },
  { path: '/v2/pages/publish/index', label: '发布', group: '内容' },
  { path: '/v2/pages/content-detail/index', label: '内容详情', group: '内容' },
  { path: '/v2/pages/topics/index', label: '话题广场', group: '内容' },
  { path: '/v2/pages/topic-feed/index', label: '话题内容流', group: '内容' },
  { path: '/v2/pages/chat/index', label: '私信聊天', group: '私信' },
  { path: '/v2/pages/user-profile/index', label: '用户主页', group: '私信' },
  { path: '/v2/pages/settings/index', label: '设置', group: '账号' },
  { path: '/v2/pages/notification-settings/index', label: '通知设置', group: '账号' },
  { path: '/v2/pages/feedback/index', label: '意见反馈', group: '账号' },
  { path: '/v2/pages/lowcode/index', label: '低代码页面（默认页）', group: '运营' },
  { path: '/v2/pages-trade/notifications/index', label: '通知中心', group: '交易' },
  { path: '/v2/pages-trade/campus/index', label: '校园公告·活动', group: '交易' },
  { path: '/v2/pages-trade/favorites/index', label: '我的收藏', group: '交易' },
  { path: '/v2/pages-trade/search/index', label: '搜索', group: '交易' },
  { path: '/v2/pages-trade/dm-new/index', label: '新建私信', group: '交易' },
  { path: '/v2/pages-trade/follows/index', label: '关注·粉丝', group: '交易' },
  { path: '/v2/pages-trade/security/index', label: '安全中心', group: '交易' },
  { path: '/v2/pages-trade/secondhand-order/index', label: '二手订单', group: '交易' },
  { path: '/v2/pages-trade/listing-publish/index', label: '发布闲置', group: '交易' },
  { path: '/v2/pages-trade/errand-order/index', label: '跑腿订单', group: '交易' },
  { path: '/v2/pages-trade/errand-publish/index', label: '发布跑腿', group: '交易' },
  { path: '/v2/pages-trade/rider-onboarding/index', label: '骑手入驻', group: '交易' },
  { path: '/v2/pages-trade/membership/index', label: '会员', group: '交易' },
  { path: '/v2/pages-trade/wallet/index', label: '钱包', group: '交易' },
  { path: '/v2/pages-trade/address-book/index', label: '地址簿', group: '交易' },
]

export function navPageLabel(path: string): string {
  return NAV_PAGE_REGISTRY.find((p) => p.path === path)?.label ?? path
}
