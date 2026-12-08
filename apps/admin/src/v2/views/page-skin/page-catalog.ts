/**
 * 原生页皮肤的可配置页面目录（与 apps/mini-program/src/app.config.ts 一一对应）。
 *
 * pageKey 口径 = 页面目录名（`/v2/pages/feed/index` → `feed`），分包同规则；
 * 低代码宿主 `/v2/pages/lowcode/index` 取 query.pageKey（见 shared/page-skin.ts 的
 * pageKeyForRoute）。新增页面时必须同步此表，否则运营看不到该页的皮肤入口。
 */
export interface SkinPageEntry {
  key: string
  label: string
  group: string
  route: string
  /** 低代码宿主页的 pageKey 由 query 决定，皮肤按模板 pageKey 配置。 */
  lowcode?: boolean
}

export const SKIN_PAGE_GROUPS = ['广场与内容', '消息与社交', '交易与履约', '校园服务', '账号与设置'] as const

export const SKIN_PAGES: SkinPageEntry[] = [
  { key: 'feed', label: '校园广场（信息流）', group: '广场与内容', route: '/v2/pages/feed/index' },
  { key: 'content-detail', label: '帖子详情', group: '广场与内容', route: '/v2/pages/content-detail/index' },
  { key: 'publish', label: '发布内容', group: '广场与内容', route: '/v2/pages/publish/index' },
  { key: 'topics', label: '话题广场', group: '广场与内容', route: '/v2/pages/topics/index' },
  { key: 'topic-feed', label: '话题内容流', group: '广场与内容', route: '/v2/pages/topic-feed/index' },
  { key: 'search', label: '搜索', group: '广场与内容', route: '/v2/pages-trade/search/index' },
  { key: 'favorites', label: '我的收藏', group: '广场与内容', route: '/v2/pages-trade/favorites/index' },
  { key: 'browse-history', label: '浏览足迹', group: '广场与内容', route: '/v2/pages-trade/browse-history/index' },
  { key: 'my-posts', label: '我的帖子', group: '广场与内容', route: '/v2/pages/my-posts/index' },
  { key: 'lowcode', label: '低代码页面（按模板配置）', group: '广场与内容', route: '/v2/pages/lowcode/index', lowcode: true },

  { key: 'dm-list', label: '消息列表', group: '消息与社交', route: '/v2/pages/dm-list/index' },
  { key: 'chat', label: '聊天会话', group: '消息与社交', route: '/v2/pages/chat/index' },
  { key: 'dm-new', label: '新建私信', group: '消息与社交', route: '/v2/pages-trade/dm-new/index' },
  { key: 'notifications', label: '通知中心', group: '消息与社交', route: '/v2/pages-trade/notifications/index' },
  { key: 'user-profile', label: '用户主页', group: '消息与社交', route: '/v2/pages/user-profile/index' },
  { key: 'follows', label: '关注与粉丝', group: '消息与社交', route: '/v2/pages-trade/follows/index' },
  { key: 'followed-sellers', label: '关注的卖家', group: '消息与社交', route: '/v2/pages-trade/followed-sellers/index' },

  { key: 'membership', label: '会员中心', group: '交易与履约', route: '/v2/pages-trade/membership/index' },
  { key: 'wallet', label: '钱包', group: '交易与履约', route: '/v2/pages-trade/wallet/index' },
  { key: 'wallet-withdraw', label: '申请提现', group: '交易与履约', route: '/v2/pages-trade/wallet-withdraw/index' },
  { key: 'withdrawals', label: '提现记录', group: '交易与履约', route: '/v2/pages-trade/withdrawals/index' },
  { key: 'payments', label: '支付记录', group: '交易与履约', route: '/v2/pages-trade/payments/index' },
  { key: 'payments-detail', label: '支付退款详情', group: '交易与履约', route: '/v2/pages-trade/payments-detail/index' },
  { key: 'secondhand-order', label: '二手订单', group: '交易与履约', route: '/v2/pages-trade/secondhand-order/index' },
  { key: 'secondhand-campaign', label: '二手专题', group: '交易与履约', route: '/v2/pages-trade/secondhand-campaign/index' },
  { key: 'legacy-comments', label: '历史留言管理', group: '交易与履约', route: '/v2/pages-trade/legacy-comments/index' },
  { key: 'legacy-forum-comments', label: '历史论坛评论管理', group: '交易与履约', route: '/v2/pages-trade/legacy-forum-comments/index' },
  { key: 'offers', label: '二手议价', group: '交易与履约', route: '/v2/pages-trade/offers/index' },
  { key: 'listing-publish', label: '发布闲置', group: '交易与履约', route: '/v2/pages-trade/listing-publish/index' },
  { key: 'errand-order', label: '跑腿订单', group: '交易与履约', route: '/v2/pages-trade/errand-order/index' },
  { key: 'errand-publish', label: '发布跑腿', group: '交易与履约', route: '/v2/pages-trade/errand-publish/index' },
  { key: 'rider-onboarding', label: '骑手入驻', group: '交易与履约', route: '/v2/pages-trade/rider-onboarding/index' },
  { key: 'rider-earnings', label: '骑手收益', group: '交易与履约', route: '/v2/pages-trade/rider-earnings/index' },
  // V175 定向邀约待办（2026-11-12 并行线新增页面）：后台点名请某位骑手接单，骑手在此"去接单 / 这次不接"。
  { key: 'rider-invites', label: '定向邀约待办', group: '交易与履约', route: '/v2/pages-trade/rider-invites/index' },
  { key: 'address-book', label: '地址簿', group: '交易与履约', route: '/v2/pages-trade/address-book/index' },
  { key: 'admin-orders', label: '订单处置（管理）', group: '交易与履约', route: '/v2/pages-trade/admin-orders/index' },
  { key: 'admin-listings', label: '商品排序（管理）', group: '交易与履约', route: '/v2/pages-trade/admin-listings/index' },

  { key: 'campus', label: '校园公告与活动', group: '校园服务', route: '/v2/pages-trade/campus/index' },
  { key: 'board', label: '板块内容流', group: '校园服务', route: '/v2/pages-trade/board/index' },
  { key: 'course', label: '课程详情', group: '校园服务', route: '/v2/pages-trade/course/index' },
  { key: 'growth', label: '成长中心', group: '校园服务', route: '/v2/pages/growth/index' },
  { key: 'tasks', label: '每日任务', group: '校园服务', route: '/v2/pages/tasks/index' },
  { key: 'rewards', label: '积分商城', group: '校园服务', route: '/v2/pages/rewards/index' },
  { key: 'invite', label: '邀请同学', group: '校园服务', route: '/v2/pages-trade/invite/index' },
  { key: 'feedback', label: '意见反馈', group: '校园服务', route: '/v2/pages/feedback/index' },
  { key: 'help', label: '帮助与客服', group: '校园服务', route: '/v2/pages/help/index' },
  { key: 'reports', label: '我的举报', group: '校园服务', route: '/v2/pages/reports/index' },
  { key: 'appeal', label: '账号申诉', group: '校园服务', route: '/v2/pages/appeal/index' },
  { key: 'sanctions', label: '处罚与违规记录', group: '校园服务', route: '/v2/pages/sanctions/index' },
  { key: 'agreement', label: '协议与政策', group: '校园服务', route: '/v2/pages/agreement/index' },

  { key: 'profile', label: '我的（个人中心）', group: '账号与设置', route: '/v2/pages/profile/index' },
  { key: 'settings', label: '设置', group: '账号与设置', route: '/v2/pages/settings/index' },
  { key: 'security', label: '安全中心', group: '账号与设置', route: '/v2/pages-trade/security/index' },
  { key: 'verification', label: '学生认证中心', group: '账号与设置', route: '/v2/pages-trade/verification/index' },
  { key: 'notification-settings', label: '通知设置', group: '账号与设置', route: '/v2/pages/notification-settings/index' },
  { key: 'subscribe-manage', label: '订阅消息管理', group: '账号与设置', route: '/v2/pages/subscribe-manage/index' },
  { key: 'school-switch', label: '切换校区', group: '账号与设置', route: '/v2/pages/school-switch/index' },
  { key: 'auth', label: '登录', group: '账号与设置', route: '/v2/pages/auth/index' },
  { key: 'editor-preview-v3', label: '编辑器预览宿主', group: '账号与设置', route: '/v2/pages/editor-preview-v3/index' },
]

export function pageLabel(key: string): string {
  return SKIN_PAGES.find((p) => p.key === key)?.label ?? key
}
