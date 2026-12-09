import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { hasV2SessionToken, V2_SESSION_PATH } from '@/v2/api/session'
import { allMenuLeaves } from '../layout/menu'

/** 登录后的落地页（menu.ts 的根入口；无权直连页面的重定向目标）。 */
const OVERVIEW_PATH = '/v2/overview'

const Layout = () => import('@/layout/index.vue')

/**
 * V2-only 路由表（V1 前端清除后的唯一权威路由）。
 *
 * 全部业务页面都在 /v2 家族：走 /api/v2 客户端与 V2 独立会话（accessToken 在 sessionStorage）。
 * 刻意不带 i18nKey：菜单文案用 meta.title 回退（历史决定，见 git blame 交接 §24 W7）。
 */
export const routes: RouteRecordRaw[] = [
  // 旧书签/旧入口的兼容跳转：V1 登录页已删，一律落到 V2 会话页（登录流调 /api/v2）。
  {
    path: '/login',
    redirect: V2_SESSION_PATH,
    meta: { title: '管理员登录', hidden: true },
  },
  // 根路径进 V2 家族；匿名会被守卫弹到会话页，已登录则落到会话页（账号/会话管理即首页）。
  {
    path: '/',
    redirect: '/v2',
    meta: { hidden: true },
  },
  // 独立全屏登录页（不在后台壳内）：匿名守卫的落点，登录成功直接进运营概况。
  {
    path: V2_SESSION_PATH,
    name: 'V2Session',
    component: () => import('@/v2/views/login/index.vue'),
    meta: { title: '管理员登录', hidden: true },
  },
  {
    path: '/v2',
    component: Layout,
    // 落地页 = 运营概况；匿名访问由守卫弹到会话页，已登录直接进第一屏
    redirect: '/v2/overview',
    meta: { title: '管理功能', icon: 'Connection' },
    children: [
      {
        path: 'overview',
        name: 'V2Overview',
        component: () => import('@/v2/views/overview/index.vue'),
        meta: { title: '运营概况', icon: 'Odometer' },
      },
      {
        path: 'dashboard',
        name: 'V2Dashboard',
        component: () => import('@/v2/views/dashboard/index.vue'),
        meta: { title: '数据看板', icon: 'DataAnalysis', i18nKey: 'admin.menu.dashboard' },
      },
      {
        path: 'operational-reports',
        name: 'V2OperationalReports',
        component: () => import('@/v2/views/operational-reports/index.vue'),
        meta: { title: '运营报表', icon: 'TrendCharts', i18nKey: 'admin.menu.operationalReports' },
      },
      {
        // W2-P-P1-001：跨校报表（读派生读模型 + 显式重算）。服务端只认平台管理员，
        // 菜单键沿用 stats 域的 overview.read（AdminPermissionInterceptor 对 /admin/stats/** 的登记），
        // 校级管理员即便点到也会被服务端 403——页面把这句话如实上屏。
        path: 'cross-tenant',
        name: 'V2CrossTenant',
        component: () => import('@/v2/views/cross-tenant/index.vue'),
        meta: { title: '跨校报表', icon: 'Histogram', i18nKey: 'admin.menu.crossTenant', permission: 'overview.read' },
      },
      {
        path: 'security',
        name: 'V2Security',
        component: () => import('@/v2/views/security/index.vue'),
        meta: { title: '账号安全', icon: 'Lock', i18nKey: 'admin.menu.security' },
      },
      {
        path: 'security/login-logs',
        name: 'V2SecurityLoginLogs',
        component: () => import('@/v2/views/security/login-logs/index.vue'),
        meta: { title: '登录日志', icon: 'Tickets' },
      },
      {
        path: 'security/policy',
        name: 'V2SecurityPolicy',
        component: () => import('@/v2/views/security/policy/index.vue'),
        meta: { title: '安全策略', icon: 'Key' },
      },
      {
        path: 'users',
        name: 'V2Users',
        component: () => import('@/v2/views/users/index.vue'),
        meta: { title: '用户管理', icon: 'UserFilled', i18nKey: 'admin.menu.users' },
      },
      {
        path: 'sanction-appeals',
        name: 'V2SanctionAppeals',
        component: () => import('@/v2/views/sanction-appeals/index.vue'),
        meta: { title: '处分申诉', icon: 'ChatLineRound', i18nKey: 'admin.menu.sanctionAppeals' },
      },
      {
        path: 'roles',
        name: 'V2Roles',
        component: () => import('@/v2/views/roles/index.vue'),
        meta: { title: '角色与权限', icon: 'Avatar' },
      },
      {
        path: 'contents',
        name: 'V2Contents',
        component: () => import('@/v2/views/content-review/index.vue'),
        meta: { title: '内容审核', icon: 'CircleCheck', i18nKey: 'admin.menu.contentReview' },
      },
      {
        path: 'media-review',
        name: 'V2MediaReview',
        component: () => import('@/v2/views/media-review/index.vue'),
        meta: { title: '媒体审核台', icon: 'Picture' },
      },
      {
        // 评论治理台：评论没有"待审"状态机，入口是"按内容/按作者检索 → 隐藏"，
        // 与内容审核（按帖子审）分开，避免运营在内容审核页里翻楼层。
        path: 'comments',
        name: 'V2Comments',
        component: () => import('@/v2/views/comments/index.vue'),
        meta: { title: '评论治理', icon: 'ChatLineSquare', i18nKey: 'admin.menu.comments' },
      },
      {
        path: 'reports',
        name: 'V2Reports',
        component: () => import('@/v2/views/report-review/index.vue'),
        meta: { title: '举报裁决', icon: 'Warning', i18nKey: 'admin.menu.reports' },
      },
      {
        path: 'appeals',
        name: 'V2Appeals',
        component: () => import('@/v2/views/appeals/index.vue'),
        meta: { title: '申诉裁决', icon: 'Finished', i18nKey: 'admin.menu.appeals' },
      },
      {
        path: 'forum-settings',
        name: 'V2ForumSettings',
        component: () => import('@/v2/views/forum/settings.vue'),
        meta: { title: '论坛设置中心', icon: 'Setting', i18nKey: 'admin.menu.forumSettings' },
      },
      {
        path: 'sensitive-words',
        name: 'V2SensitiveWords',
        component: () => import('@/v2/views/forum/sensitive-words.vue'),
        meta: { title: '敏感词库', icon: 'Document', permission: 'forum.sensitive-words' },
      },
      // P2-01（D7 延后并隐藏）：C 端无消费端，后台入口不下发路由（页面保留待恢复）。
      // {
      //   path: 'ad-slots',
      //   name: 'V2AdSlots',
      //   component: () => import('@/v2/views/operation/ad-slots.vue'),
      //   meta: { title: '广告位投放', icon: 'DataAnalysis' },
      // },
      {
        path: 'topics',
        name: 'V2Topics',
        component: () => import('@/v2/views/topic/index.vue'),
        meta: { title: '话题管理', icon: 'Collection', i18nKey: 'admin.menu.topics' },
      },
      {
        path: 'orders',
        name: 'V2Orders',
        component: () => import('@/v2/views/orders/index.vue'),
        meta: { title: '订单管理', icon: 'ShoppingCart', i18nKey: 'admin.menu.orders' },
      },
      {
        // V129 审批中心：订单强操作的二次确认单（申请→复核→执行），与订单治理同权
        path: 'approvals',
        name: 'V2Approvals',
        component: () => import('@/v2/views/approvals/index.vue'),
        meta: { title: '审批中心', icon: 'Stamp', i18nKey: 'admin.menu.approvals' },
      },
      {
        path: 'funds-ledger',
        name: 'V2FundsLedger',
        component: () => import('@/v2/views/trade/funds-ledger.vue'),
        meta: { title: '资金流水', icon: 'Wallet' },
      },
      {
        path: 'merchant-statements',
        name: 'V2MerchantStatements',
        component: () => import('@/v2/views/trade/merchant-statements.vue'),
        meta: { title: '商户账单日历', icon: 'Calendar', i18nKey: 'admin.v2.merchantStatements.title' },
      },
      {
        path: 'compensation-cases',
        name: 'V2CompensationCases',
        component: () => import('@/v2/views/trade/compensation-cases.vue'),
        meta: { title: '资金补偿工单', icon: 'Warning', i18nKey: 'admin.menu.compensationCases' },
      },
      {
        path: 'errand',
        name: 'V2Errand',
        component: () => import('@/v2/views/errand/index.vue'),
        meta: { title: '跑腿工作台', icon: 'Van', i18nKey: 'admin.menu.errand' },
      },
      {
        path: 'errand/sla-tasks',
        name: 'V2ErrandSlaTasks',
        component: () => import('@/v2/views/errand/sla-tasks.vue'),
        meta: { title: '跑腿救援队列', icon: 'Warning' },
      },
      {
        path: 'errand/risk-appeals',
        name: 'V2ErrandRiskAppeals',
        component: () => import('@/v2/views/errand/risk-appeals.vue'),
        meta: { title: '跑腿风险申诉', icon: 'ChatDotRound' },
      },
      {
        path: 'errand/zones',
        name: 'V2ErrandZones',
        component: () => import('@/v2/views/errand/zones.vue'),
        meta: { title: '跑腿区域配置', icon: 'Grid' },
      },
      {
        path: 'riders',
        name: 'V2Riders',
        component: () => import('@/v2/views/riders/index.vue'),
        meta: { title: '骑手列表', icon: 'User', i18nKey: 'admin.menu.riders' },
      },
      {
        // P2-03 收口：骑手收益明细端点（GET /admin/errand/riders/{id}/earnings）已落地并被页面调用，
        // 原隐藏理由失效；入口恢复下发（菜单在 menu.ts 同步恢复）。
        path: 'riders/earnings',
        name: 'V2RiderEarnings',
        component: () => import('@/v2/views/riders/earnings.vue'),
        meta: { title: '骑手收益', icon: 'Money', permission: 'errand.riders' },
      },
      {
        // 平台通知收件箱：管理员**本人账号**收到的平台事实（安全告警/审批结论/交易与审核回执）。
        // 消费的是既有用户侧收件箱端点，没有管理端专用读路径——同一份 notification_fact 只留一个口径。
        path: 'notifications',
        name: 'V2PlatformNotifications',
        component: () => import('@/v2/views/notifications/index.vue'),
        meta: { title: '通知收件箱', icon: 'ChatDotRound', permission: 'miniapp.notifications' },
      },
      {
        path: 'errand-settings',
        name: 'V2ErrandSettings',
        component: () => import('@/v2/views/errand/settings.vue'),
        meta: { title: '跑腿配置中心', icon: 'Setting' },
      },
      {
        path: 'secondhand-settings',
        name: 'V2SecondhandSettings',
        component: () => import('@/v2/views/secondhand/settings.vue'),
        meta: { title: '二手闲置设置', icon: 'ShoppingCart' },
      },
      {
        path: 'secondhand-review',
        name: 'V2SecondhandReview',
        component: () => import('@/v2/views/secondhand/review.vue'),
        meta: { title: '二手商品审核', icon: 'Stamp' },
      },
      {
        path: 'secondhand-channel-complaints',
        name: 'V2SecondhandChannelComplaints',
        component: () => import('@/v2/views/secondhand/channel-complaints.vue'),
        meta: { title: '渠道投诉', icon: 'Service', permission: 'secondhand.complaints' },
      },
      {
        path: 'secondhand-fee-snapshots',
        name: 'V2SecondhandFeeSnapshots',
        component: () => import('@/v2/views/secondhand/fee-snapshots.vue'),
        meta: { title: '二手佣金对账', icon: 'Money' },
      },
      {
        path: 'secondhand-legacy-republish-audit',
        name: 'V2SecondhandLegacyRepublishAudit',
        component: () => import('@/v2/views/secondhand/legacy-republish-audit.vue'),
        meta: { title: '匿名商品实名重发记录', icon: 'DocumentChecked', permission: 'secondhand.review' },
      },
      {
        path: 'secondhand-legacy-retention',
        name: 'V2SecondhandLegacyRetention',
        component: () => import('@/v2/views/secondhand/legacy-retention.vue'),
        meta: { title: '匿名内容保留审批与审计', icon: 'DocumentChecked' },
      },
      {
        path: 'secondhand-user-profile',
        name: 'V2SecondhandUserProfile',
        component: () => import('@/v2/views/secondhand/user-profile.vue'),
        meta: { title: '二手用户档案', icon: 'User' },
      },
      {
        // P2-5：类目/成色字典维护（V118）
        path: 'secondhand-catalog',
        name: 'V2SecondhandCatalog',
        component: () => import('@/v2/views/secondhand/catalog.vue'),
        meta: { title: '二手类目成色', icon: 'Collection' },
      },
      {
        // P2-7：开放仲裁队列（V117）
        path: 'secondhand-disputes',
        name: 'V2SecondhandDisputes',
        component: () => import('@/v2/views/secondhand/disputes.vue'),
        meta: { title: '二手仲裁队列', icon: 'ScaleToOriginal' },
      },
      {
        path: 'verifications',
        name: 'V2Verifications',
        component: () => import('@/v2/views/verification-review/index.vue'),
        meta: { title: '认证审核', icon: 'Medal' },
      },
      {
        path: 'pages',
        name: 'V2Pages',
        component: () => import('@/v2/views/page-release/index.vue'),
        meta: { title: '页面发布', icon: 'Files' },
      },
      {
        path: 'editor-v3',
        name: 'V2PageEditorV3',
        component: () => import('@/v2/views/page-editor-v3/index.vue'),
        meta: { title: '低代码页面编辑器', icon: 'MagicStick' },
      },
      {
        path: 'ai',
        name: 'V2Ai',
        component: () => import('@/v2/views/ai/index.vue'),
        meta: { title: 'AI 助手', icon: 'Service' },
      },
      {
        path: 'announcements',
        name: 'V2Announcements',
        component: () => import('@/v2/views/announcements/index.vue'),
        meta: { title: '公告管理', icon: 'Notification' },
      },
      {
        // V107 底部导航管控：全局底栏（items≤5 + 全局样式）管理端读写
        path: 'nav-config',
        name: 'V2NavConfig',
        component: () => import('@/v2/views/nav-config/index.vue'),
        meta: { title: '底部导航', icon: 'Operation', permission: 'miniapp.nav' },
      },
      {
        // V159 原生页皮肤：pageKey → 页面级 CSS 令牌覆盖（保存即生效）
        path: 'page-skin',
        name: 'V2PageSkin',
        component: () => import('@/v2/views/page-skin/index.vue'),
        meta: { title: '原生页皮肤', icon: 'Brush', permission: 'miniapp.editor' },
      },
      {
        // V137 平台客服联系方式：微信客服二维码（媒体对象）+ 客服公告，GLOBAL 单行读写
        path: 'contact-config',
        name: 'V2ContactConfig',
        component: () => import('@/v2/views/contact-config/index.vue'),
        meta: { title: '客服联系方式', icon: 'Headset', permission: 'contact.manage' },
      },
      {
        path: 'feedback',
        name: 'V2Feedback',
        component: () => import('@/v2/views/feedback/index.vue'),
        meta: { title: '反馈工单', icon: 'ChatLineRound' },
      },
      {
        path: 'ratings',
        name: 'V2Ratings',
        component: () => import('@/v2/views/ratings/index.vue'),
        meta: { title: '评价申诉', icon: 'Star' },
      },
      {
        // V135 积分兑换商城：目录配置 + 到店核销/撤销（服务端 growth.* 两把键）
        path: 'rewards',
        name: 'V2Rewards',
        component: () => import('@/v2/views/rewards/index.vue'),
        // 与 layout/menu.ts:166 的 any-of 数组保持同形（任一命中即可见）；守卫实际读 menu.ts，
        // 这里的 meta 只作文档级对齐，写单键会误导读者以为目录键是唯一入口钥匙。
        meta: { title: '积分商城', icon: 'Coin', permission: ['growth.rewards', 'growth.redemptions'] },
      },
      {
        path: 'withdrawals',
        name: 'V2Withdrawals',
        component: () => import('@/v2/views/settings/withdrawals.vue'),
        meta: { title: '提现队列', icon: 'Money' },
      },
      {
        path: 'courses',
        name: 'V2Courses',
        component: () => import('@/v2/views/courses/index.vue'),
        meta: { title: '课程管理', icon: 'Reading' },
      },
      {
        path: 'boards',
        name: 'V2Boards',
        component: () => import('@/v2/views/boards/index.vue'),
        meta: { title: '板块列表', icon: 'Grid' },
      },
      {
        path: 'activities',
        name: 'V2Activities',
        component: () => import('@/v2/views/activities/index.vue'),
        meta: { title: '活动列表', icon: 'Calendar' },
      },
      {
        path: 'audit-logs',
        name: 'V2AuditLogs',
        component: () => import('@/v2/views/audit-logs/index.vue'),
        meta: { title: '操作审计', icon: 'Tickets' },
      },
      {
        // V120 客户端错误上报查看（监控组；与登录日志同一权限域 monitor.audit）
        path: 'monitoring/errors',
        name: 'V2MonitoringErrors',
        component: () => import('@/v2/views/monitoring/errors/index.vue'),
        meta: { title: '客户端错误', icon: 'Warning', permission: 'monitor.audit' },
      },
      {
        path: 'access-policy',
        name: 'V2AccessPolicy',
        component: () => import('@/v2/views/access-policy/index.vue'),
        meta: { title: '访问策略', icon: 'OfficeBuilding' },
      },
      {
        path: 'settings/payment',
        name: 'V2PaymentSettings',
        component: () => import('@/v2/views/settings/payment.vue'),
        meta: { title: '支付渠道配置', icon: 'Wallet' },
      },
      {
        path: 'campuses',
        name: 'V2Campuses',
        component: () => import('@/v2/views/settings/campuses.vue'),
        meta: { title: '校区管理', icon: 'School' },
      },
      {
        // Feed 推荐设置：UI 骨架，等 admin 侧 feed 推荐端点落地后接线
        path: 'settings/feed',
        name: 'V2FeedSettings',
        component: () => import('@/v2/views/settings/feed.vue'),
        meta: { title: 'Feed 推荐设置', icon: 'MagicStick' },
      },
      {
        // 功能开关总览：11 个 forum_setting 0/1 开关，接通用设置端点，热生效
        path: 'settings/switches',
        name: 'V2FeatureSwitches',
        component: () => import('@/v2/views/settings/switches.vue'),
        meta: { title: '功能开关', icon: 'Switch' },
      },
      {
        // V109 协议/政策文档管理：富文本编辑 + 发布/下线，挂在系统设置组下
        path: 'agreements',
        name: 'V2Agreements',
        component: () => import('@/v2/views/agreements/index.vue'),
        meta: { title: '协议政策管理', icon: 'Document', i18nKey: 'admin.menu.agreements' },
      },
      {
        // V111 通知渠道配置：按 kind 配置微信订阅/服务号模板 ID、路由模板与三路开关
        path: 'notification-channels',
        name: 'V2NotificationChannels',
        component: () => import('@/v2/views/notification-channels/index.vue'),
        meta: { title: '消息推送配置', icon: 'Bell', i18nKey: 'admin.menu.notificationChannels' },
      },
      {
        // V126 运营推送：新建推送（内容+目标范围）+ 历史列表 + 送达统计
        path: 'push',
        name: 'V2PushTasks',
        component: () => import('@/v2/views/push/index.vue'),
        meta: { title: '消息推送', icon: 'Promotion', permission: 'miniapp.notifications' },
      },
    ],
  },
  // 404 兜底路由 — 访问不存在的路径时显示 404 页面而非空白
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/v2/views/error/404.vue'),
    meta: { title: '页面不存在', hidden: true },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

// 路由守卫 — V2 会话门（V2-only 收敛后的唯一守卫）。
// 角色判定交给服务端（401/403）：这里把"有没有 V2 会话"当门；
// V72 起补上菜单可见性的前端复判——直连 URL 的无权页面被引到概况落地页，
// 而不是渲染一个每个接口都会 403 的空壳；概况本身也无权时改引到该账号第一个
// 有权限的菜单叶子（绝不引向自己，那在 prod 下是无人熔断的死循环）。
// 真正的强制始终在服务端拦截器。
router.beforeEach(async (to) => {
  if (to.path === V2_SESSION_PATH) {
    return true
  }
  if (!hasV2SessionToken()) {
    return { path: V2_SESSION_PATH }
  }
  // 权限守卫：会话有效才拉权限；未命中菜单权限键的页面重定向到概况。
  // 刻意动态 import：router 模块图不背 api/client→session 的静态依赖（会话门在
  // 未登录时就要跑起来）。加载/拉取失败一律放行——与权限 store 的 fail-open 同一口径：
  // 前端藏不起菜单只是体验损失，服务端拦截器才是裁决者，403 由错误页兜底。
  try {
    const { reloadPermissions, usePermissions } = await import('@/v2/shared/permissions')
    await reloadPermissions()
    const permissions = usePermissions()
    const permission = allMenuLeaves().find(item => item.path === to.path)?.permission
    if (permission !== undefined && !permissions.has(permission)) {
      if (to.path !== OVERVIEW_PATH) {
        return { path: OVERVIEW_PATH }
      }
      // 落地页自己也在 RBAC 管辖内（menu.ts 给 /v2/overview 挂了 overview.read，内置角色
      // MODERATOR 恰好不含它，而登录页固定 push('/v2/overview')）。此时再重定向到 OVERVIEW_PATH
      // 就是 /v2/overview → /v2/overview 的自指向重定向：vue-router 4 的 30 次熔断只在 dev 计数
      // （prod 分支被 NODE_ENV 条件排除），prod 下该账号登录后彻底卡死。改落该账号真持有
      // 权限的那一格——取第一个有权限的菜单叶子（叶子必然过得了这道守卫，因此不会成环）。
      const fallback = allMenuLeaves().find(
        item => item.path !== OVERVIEW_PATH && item.permission !== undefined && permissions.has(item.permission),
      )
      // 一枚有权限的叶子都没有：放行概况。服务端拦截器才是裁决者，
      // 前端宁可多渲染一页再由 403 兜底，也不能把人锁在守卫里（与本文件既有 fail-open 同一口径）。
      if (fallback === undefined) {
        return true
      }
      return { path: fallback.path }
    }
  } catch {
    // fail-open：见上。
  }
  return true
})

export default router
