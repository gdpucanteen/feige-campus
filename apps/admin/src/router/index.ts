import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores'
import { hasV2SessionToken } from '@/v2/api/session'

const Layout = () => import('@/layout/index.vue')

/** V2 页面族自己的登录/会话页；守卫在没有 V2 会话时回这里（不是 V1 的 /login）。 */
export const V2_SESSION_PATH = '/v2/session'

export const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/login/index.vue'),
    meta: { title: '管理员登录', i18nKey: 'admin.login.title', hidden: true },
  },
  {
    path: '/',
    component: Layout,
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'Dashboard',
        component: () => import('@/views/dashboard/index.vue'),
        meta: { title: '数据看板', i18nKey: 'admin.menu.dashboard', icon: 'Odometer' },
      },
    ],
  },
  {
    path: '/content',
    component: Layout,
    redirect: '/content/list',
    meta: { title: '内容管理', i18nKey: 'admin.menu.content', icon: 'Document' },
    children: [
      {
        path: 'list',
        name: 'ContentList',
        component: () => import('@/views/content/index.vue'),
        meta: { title: '帖子列表', i18nKey: 'admin.menu.contentList', icon: 'Tickets' },
      },
      {
        path: 'review',
        name: 'ContentReview',
        component: () => import('@/views/content/review.vue'),
        meta: { title: '内容审核', i18nKey: 'admin.menu.contentReview', icon: 'CircleCheck' },
      },
      {
        path: 'hot-posts',
        name: 'HotPostLibrary',
        component: () => import('@/views/content/hot-posts.vue'),
        meta: { title: '热帖库', i18nKey: 'admin.menu.hotPosts', icon: 'Flame' },
      },
      {
        path: 'topics',
        name: 'TopicManage',
        component: () => import('@/views/content/topics.vue'),
        meta: { title: '话题管理', i18nKey: 'admin.menu.topics', icon: 'CollectionTag' },
      },
      {
        path: 'plates',
        name: 'PlateManage',
        component: () => import('@/views/content/plates.vue'),
        meta: { title: '板块管理', i18nKey: 'admin.menu.plates', icon: 'Grid' },
      },
      {
        path: 'reports',
        name: 'ReportManage',
        component: () => import('@/views/content/reports.vue'),
        meta: { title: '举报管理', i18nKey: 'admin.menu.reports', icon: 'Warning' },
      },
      {
        path: 'comments',
        name: 'CommentManage',
        component: () => import('@/views/content/comments.vue'),
        meta: { title: '评论管理', i18nKey: 'admin.menu.commentManage', icon: 'ChatLineRound' },
      },
      {
        path: 'sensitive-words',
        name: 'SensitiveWordManage',
        component: () => import('@/views/content/sensitive-words.vue'),
        meta: { title: '敏感词管理', i18nKey: 'admin.menu.sensitiveWords', icon: 'WarningFilled' },
      },
    ],
  },
  {
    path: '/users',
    component: Layout,
    redirect: '/users/list',
    meta: { title: '用户管理', i18nKey: 'admin.menu.users', icon: 'User' },
    children: [
      {
        path: 'list',
        name: 'UserList',
        component: () => import('@/views/users/index.vue'),
        meta: { title: '用户列表', i18nKey: 'admin.menu.userList', icon: 'UserFilled' },
      },
      {
        path: 'roles',
        name: 'RoleManage',
        component: () => import('@/views/users/roles.vue'),
        meta: { title: '角色管理', i18nKey: 'admin.menu.roles', icon: 'UserFilled' },
      },
      {
        path: 'verification-review',
        name: 'VerificationReview',
        component: () => import('@/views/users/verification-review.vue'),
        meta: { title: '认证审核', i18nKey: 'admin.menu.verificationReview', icon: 'CircleCheck', roles: ['admin'] },
      },
      {
        path: 'badges',
        name: 'BadgeManage',
        component: () => import('@/views/user/badges.vue'),
        meta: { title: '勋章管理', i18nKey: 'admin.menu.badges', icon: 'Medal' },
      },
    ],
  },
  {
    path: '/business',
    component: Layout,
    redirect: '/business/errand',
    meta: { title: '业务管理', i18nKey: 'admin.menu.business', icon: 'ShoppingCart' },
    children: [
      {
        path: 'errand',
        name: 'ErrandManage',
        component: () => import('@/views/business/errand.vue'),
        meta: { title: '跑腿管理', i18nKey: 'admin.menu.errand', icon: 'Van' },
      },
      {
        path: 'secondhand',
        name: 'SecondhandManage',
        component: () => import('@/views/business/secondhand.vue'),
        meta: { title: '二手交易', i18nKey: 'admin.menu.secondhand', icon: 'ShoppingBag' },
      },
      {
        path: 'party',
        name: 'PartyManage',
        component: () => import('@/views/business/party.vue'),
        meta: { title: '组局管理', i18nKey: 'admin.menu.party', icon: 'Flag' },
      },
      {
        path: 'lottery',
        name: 'LotteryManage',
        component: () => import('@/views/business/lottery.vue'),
        meta: { title: '抽奖管理', i18nKey: 'admin.menu.lottery', icon: 'Trophy' },
      },
      {
        path: 'rating',
        name: 'RatingManage',
        component: () => import('@/views/business/rating.vue'),
        meta: { title: '评分管理', i18nKey: 'admin.menu.rating', icon: 'Star' },
      },
      {
        path: 'reward',
        name: 'RewardManage',
        component: () => import('@/views/business/reward.vue'),
        meta: { title: '悬赏管理', i18nKey: 'admin.menu.reward', icon: 'GoldMedal' },
      },
      {
        path: 'task-order',
        name: 'TaskOrderManage',
        component: () => import('@/views/business/task-order.vue'),
        meta: { title: '任务订单', i18nKey: 'admin.menu.taskOrder', icon: 'List' },
      },
      {
        path: 'payment',
        name: 'PaymentManage',
        component: () => import('@/views/business/payment.vue'),
        meta: { title: '支付/财务', i18nKey: 'admin.menu.payment', icon: 'Money' },
      },
      {
        path: 'signup',
        name: 'SignupManage',
        component: () => import('@/views/business/signup.vue'),
        meta: { title: '报名活动', i18nKey: 'admin.menu.signup', icon: 'Calendar' },
      },
      {
        path: 'rider',
        name: 'RiderManage',
        component: () => import('@/views/business/rider.vue'),
        meta: { title: '骑手管理', i18nKey: 'admin.menu.rider', icon: 'Van' },
      },
      // FE-005/Admin路由: 补建缺失的管理页面路由
      {
        path: 'clock-in',
        name: 'ClockInManage',
        component: () => import('@/views/business/clock-in.vue'),
        meta: { title: '打卡管理', i18nKey: 'admin.menu.clockIn', icon: 'Calendar' },
      },
      {
        path: 'seven-day',
        name: 'SevenDayManage',
        component: () => import('@/views/business/seven-day.vue'),
        meta: { title: '七日情侣', i18nKey: 'admin.menu.sevenDay', icon: 'MagicStick' },
      },
      {
        path: 'ai',
        name: 'AIManage',
        component: () => import('@/views/business/ai.vue'),
        meta: { title: 'AI管理', i18nKey: 'admin.menu.aiManage', icon: 'Cpu' },
      },
      {
        path: 'course',
        name: 'CourseManage',
        component: () => import('@/views/business/course.vue'),
        meta: { title: '课程管理', i18nKey: 'admin.menu.course', icon: 'Reading' },
      },
      {
        path: 'score',
        name: 'ScoreManage',
        component: () => import('@/views/business/score.vue'),
        meta: { title: '积分管理', i18nKey: 'admin.menu.score', icon: 'Coin' },
      },
      {
        path: 'wallet',
        name: 'WalletManage',
        component: () => import('@/views/business/wallet.vue'),
        meta: { title: '钱包管理', i18nKey: 'admin.menu.wallet', icon: 'Wallet', roles: ['admin'] },
      },
      // E-1~E-7: 新增7个管理页面
      {
        path: 'activity',
        name: 'ActivityManage',
        component: () => import('@/views/business/activity.vue'),
        meta: { title: '活动管理', i18nKey: 'admin.menu.activity', icon: 'Calendar' },
      },
      {
        path: 'invite-lottery',
        name: 'InviteLotteryManage',
        component: () => import('@/views/business/invite-lottery.vue'),
        meta: { title: '邀请码抽奖', i18nKey: 'admin.menu.inviteLottery', icon: 'Trophy' },
      },
      {
        path: 'ad-manage',
        name: 'AdManage',
        component: () => import('@/views/business/ad-manage.vue'),
        meta: { title: '广告管理', i18nKey: 'admin.menu.adManage', icon: 'Advertisement' },
      },
      {
        path: 'exam',
        name: 'ExamManage',
        component: () => import('@/views/business/exam.vue'),
        meta: { title: '题库管理', i18nKey: 'admin.menu.exam', icon: 'Reading' },
      },
      {
        path: 'block',
        name: 'BlockManage',
        component: () => import('@/views/business/block.vue'),
        meta: { title: '拉黑管理', i18nKey: 'admin.menu.block', icon: 'CircleClose' },
      },
      {
        path: 'vip',
        name: 'VipManage',
        component: () => import('@/views/business/vip.vue'),
        meta: { title: 'VIP管理', i18nKey: 'admin.menu.vip', icon: 'Medal' },
      },
      {
        path: 'infocard',
        name: 'InfoCardManage',
        component: () => import('@/views/business/infocard.vue'),
        meta: { title: '信息卡片', i18nKey: 'admin.menu.infocard', icon: 'Postcard' },
      },
    ],
  },
  {
    path: '/page-builder',
    component: Layout,
    redirect: '/page-builder/list',
    meta: { title: 'PC端装修', i18nKey: 'admin.menu.pageBuilder', icon: 'SetUp' },
    children: [
      {
        path: 'list',
        name: 'PageBuilderList',
        component: () => import('@/views/page-builder/list.vue'),
        meta: { title: '页面列表', i18nKey: 'admin.menu.pageList', icon: 'Files' },
      },
      {
        path: 'create',
        name: 'PageBuilderCreate',
        component: () => import('@/views/page-builder/editor.vue'),
        meta: { title: '新建页面', i18nKey: 'admin.menu.createPage', icon: 'EditPen' },
      },
      {
        path: 'editor/:id?',
        name: 'PageBuilderEditor',
        component: () => import('@/views/page-builder/editor.vue'),
        meta: { title: '编辑页面', i18nKey: 'admin.menu.createPage', icon: 'Edit', hidden: true },
      },
      {
        // V58 工程三: PC 端渲染消费者 — 全屏渲染已发布装修页（与小程序动态页同源 schema）
        path: 'preview/:id',
        name: 'PageBuilderPreview',
        component: () => import('@/views/page-builder/preview.vue'),
        meta: { title: 'PC 全屏预览', hidden: true },
      },
    ],
  },
  {
    path: '/mini-program',
    component: Layout,
    redirect: '/mini-program/settings',
    meta: { title: '小程序管理', i18nKey: 'admin.menu.miniProgram', icon: 'Iphone' },
    children: [
      {
        path: 'settings',
        name: 'MiniAppSettings',
        component: () => import('@/views/mini-program/settings.vue'),
        meta: { title: '小程序设置', i18nKey: 'admin.menu.miniSettings', icon: 'Setting' },
      },
      {
        path: 'decoration',
        name: 'MiniAppDecoration',
        component: () => import('@/views/mini-program/decoration.vue'),
        meta: { title: '前端装修', i18nKey: 'admin.menu.miniDecoration', icon: 'Brush' },
      },
      {
        path: 'pay-config',
        name: 'PayConfig',
        component: () => import('@/views/mini-program/pay-config.vue'),
        meta: { title: '支付配置', i18nKey: 'admin.menu.payConfig', icon: 'Wallet', roles: ['admin'] },
      },
    ],
  },
  {
    path: '/settings',
    component: Layout,
    redirect: '/settings/config',
    meta: { title: '系统设置', i18nKey: 'admin.menu.systemSettings', icon: 'Setting' },
    children: [
      {
        path: 'config',
        name: 'SystemConfig',
        component: () => import('@/views/settings/config.vue'),
        meta: { title: '系统配置', i18nKey: 'admin.menu.systemConfig', icon: 'Tools', roles: ['admin'] },
      },
      {
        path: 'operation-config',
        name: 'OperationConfig',
        component: () => import('@/views/settings/operation-config.vue'),
        meta: { title: '运营配置', i18nKey: 'admin.menu.operationConfig', icon: 'Operation', roles: ['admin'] },
      },
      {
        path: 'schools',
        name: 'SchoolManage',
        component: () => import('@/views/settings/schools.vue'),
        meta: { title: '学校管理', i18nKey: 'admin.menu.schools', icon: 'School', roles: ['admin'] },
      },
      {
        path: 'announcements',
        name: 'AnnouncementManage',
        component: () => import('@/views/settings/announcements.vue'),
        meta: { title: '公告管理', i18nKey: 'admin.menu.announcements', icon: 'Bell' },
      },
      {
        path: 'logs',
        name: 'LogManage',
        component: () => import('@/views/settings/logs.vue'),
        meta: { title: '操作日志', i18nKey: 'admin.menu.logs', icon: 'Notebook' },
      },
      {
        path: 'feedback',
        name: 'FeedbackManage',
        component: () => import('@/views/settings/feedback.vue'),
        meta: { title: '用户反馈', i18nKey: 'admin.menu.feedback', icon: 'ChatLineRound', roles: ['admin'] },
      },
    ],
  },
  {
    path: '/data',
    component: Layout,
    redirect: '/data/analysis',
    meta: { title: '数据分析', i18nKey: 'admin.menu.dataAnalysis', icon: 'DataAnalysis' },
    children: [
      {
        path: 'analysis',
        name: 'DataAnalysis',
        component: () => import('@/views/data/analysis.vue'),
        meta: { title: '数据报表', i18nKey: 'admin.menu.dataReport', icon: 'TrendCharts' },
      },
      {
        path: 'monitor',
        name: 'SystemMonitor',
        component: () => import('@/views/data/monitor.vue'),
        meta: { title: '系统监控', i18nKey: 'admin.menu.systemMonitor', icon: 'Monitor' },
      },
    ],
  },
  // T7.5: 分享配置中心 — P7 白名单新目录
  {
    path: '/share-config',
    component: Layout,
    redirect: '/share-config/index',
    meta: { title: '分享配置', i18nKey: 'admin.menu.shareConfig', icon: 'Share' },
    children: [
      {
        path: 'index',
        name: 'ShareConfig',
        component: () => import('@/views/share-config/index.vue'),
        meta: { title: '分享配置中心', i18nKey: 'admin.menu.shareConfigCenter', icon: 'Share' },
      },
    ],
  },
  // V2 平行页面族（交接 §24 W7）：走 /api/v2 客户端与 V2 独立会话，与上面的 V1 页面族互不接管。
  // 刻意不带 i18nKey：菜单文案用 meta.title 回退，等 V2 收口替换 V1 菜单时再一次性进语言包。
  {
    path: '/v2',
    component: Layout,
    redirect: V2_SESSION_PATH,
    meta: { title: 'V2 平行页面', icon: 'Connection', roles: ['admin'] },
    children: [
      {
        path: 'session',
        name: 'V2Session',
        component: () => import('@/v2/views/login/index.vue'),
        meta: { title: 'V2 会话', icon: 'Key', roles: ['admin'] },
      },
      {
        path: 'users',
        name: 'V2Users',
        component: () => import('@/v2/views/users/index.vue'),
        meta: { title: '用户管理(V2)', icon: 'UserFilled', roles: ['admin'] },
      },
      {
        path: 'contents',
        name: 'V2Contents',
        component: () => import('@/v2/views/content-review/index.vue'),
        meta: { title: '内容审核(V2)', icon: 'CircleCheck', roles: ['admin'] },
      },
      {
        path: 'orders',
        name: 'V2Orders',
        component: () => import('@/v2/views/orders/index.vue'),
        meta: { title: '订单管理(V2)', icon: 'ShoppingCart', roles: ['admin'] },
      },
      {
        path: 'verifications',
        name: 'V2Verifications',
        component: () => import('@/v2/views/verification-review/index.vue'),
        meta: { title: '认证审核(V2)', icon: 'Medal', roles: ['admin'] },
      },
      {
        path: 'pages',
        name: 'V2Pages',
        component: () => import('@/v2/views/page-release/index.vue'),
        meta: { title: '页面发布(V2)', icon: 'Files', roles: ['admin'] },
      },
      {
        path: 'announcements',
        name: 'V2Announcements',
        component: () => import('@/v2/views/announcements/index.vue'),
        meta: { title: '公告管理(V2)', icon: 'Notification', roles: ['admin'] },
      },
      {
        path: 'feedback',
        name: 'V2Feedback',
        component: () => import('@/v2/views/feedback/index.vue'),
        meta: { title: '反馈工单(V2)', icon: 'ChatLineRound', roles: ['admin'] },
      },
      {
        path: 'ratings',
        name: 'V2Ratings',
        component: () => import('@/v2/views/ratings/index.vue'),
        meta: { title: '评价申诉(V2)', icon: 'Star', roles: ['admin'] },
      },
      {
        path: 'courses',
        name: 'V2Courses',
        component: () => import('@/v2/views/courses/index.vue'),
        meta: { title: '课程管理(V2)', icon: 'Reading', roles: ['admin'] },
      },
      {
        path: 'boards',
        name: 'V2Boards',
        component: () => import('@/v2/views/boards/index.vue'),
        meta: { title: '板块列表(V2)', icon: 'Grid', roles: ['admin'] },
      },
      {
        path: 'activities',
        name: 'V2Activities',
        component: () => import('@/v2/views/activities/index.vue'),
        meta: { title: '活动列表(V2)', icon: 'Calendar', roles: ['admin'] },
      },
      {
        path: 'audit-logs',
        name: 'V2AuditLogs',
        component: () => import('@/v2/views/audit-logs/index.vue'),
        meta: { title: '操作审计(V2)', icon: 'Tickets', roles: ['admin'] },
      },
    ],
  },
  // FE-001修复: 404 兜底路由 — 访问不存在的路径时显示 404 页面而非空白
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/views/error/404.vue'),
    meta: { title: '页面不存在', hidden: true },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

// 路由守卫 — RBAC 权限校验
router.beforeEach((to, _from, next) => {
  // V2 平行页面族是**另一个会话域**（accessToken 在 sessionStorage 的 v2_access_token），
  // 不能拿 V1 的登录态当门：那样连 /v2/session 自己都进不去（实测会被弹到 V1 /login），
  // 12 个 V2 页面在浏览器里根本打不开。角色判定交给服务端（401/403），这里只把"有没有 V2 会话"。
  if (to.path === '/v2' || to.path.startsWith('/v2/')) {
    if (to.path === '/v2/session' || hasV2SessionToken()) {
      next()
    } else {
      next(V2_SESSION_PATH)
    }
    return
  }

  const authStore = useAuthStore()

  // 登录页直接放行
  if (to.path === '/login') {
    next()
    return
  }

  // 未登录跳转登录页
  if (!authStore.isLoggedIn) {
    next('/login')
    return
  }

  // RBAC: 检查路由所需角色
  // A6修复: 处理 authStore.role 为 undefined/null 的情况，避免因角色未加载而误判
  const requiredRoles = to.meta?.roles as string[] | undefined
  if (requiredRoles && requiredRoles.length > 0) {
    const currentRole = authStore.role
    if (!currentRole || !requiredRoles.includes(currentRole)) {
      // 权限不足或角色未定义，跳转到仪表盘
      console.warn(`[Router] 权限不足: 路由要求 ${requiredRoles.join(',')}, 当前角色 ${currentRole ?? 'undefined'}`)
      next('/dashboard')
      return
    }
  }

  // FE-002修复: schoolId 校验 — 防止跨校越权访问
  // 从路由 meta 或 query 中读取期望的 schoolId，与当前管理员 schoolId 比对
  const routeSchoolId = to.meta?.schoolId as number | undefined
  if (routeSchoolId !== undefined && routeSchoolId > 0 && routeSchoolId !== authStore.schoolId) {
    // schoolId 不匹配，拒绝跨校访问
    console.warn(`[Router] schoolId 不匹配: 路由要求 ${routeSchoolId}, 当前 ${authStore.schoolId}`)
    next('/dashboard')
    return
  }

  next()
})

export default router
