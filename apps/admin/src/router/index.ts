import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { hasV2SessionToken, V2_SESSION_PATH } from '@/v2/api/session'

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
  {
    path: '/v2',
    component: Layout,
    redirect: V2_SESSION_PATH,
    meta: { title: '管理功能(V2)', icon: 'Connection' },
    children: [
      {
        path: 'session',
        name: 'V2Session',
        component: () => import('@/v2/views/login/index.vue'),
        meta: { title: '会话/登录', icon: 'Key', i18nKey: 'admin.menu.session' },
      },
      {
        path: 'dashboard',
        name: 'V2Dashboard',
        component: () => import('@/v2/views/dashboard/index.vue'),
        meta: { title: '数据看板(V2)', icon: 'DataAnalysis', i18nKey: 'admin.menu.dashboard' },
      },
      {
        path: 'security',
        name: 'V2Security',
        component: () => import('@/v2/views/security/index.vue'),
        meta: { title: '账号安全(V2)', icon: 'Lock', i18nKey: 'admin.menu.security' },
      },
      {
        path: 'users',
        name: 'V2Users',
        component: () => import('@/v2/views/users/index.vue'),
        meta: { title: '用户管理(V2)', icon: 'UserFilled', i18nKey: 'admin.menu.users' },
      },
      {
        path: 'contents',
        name: 'V2Contents',
        component: () => import('@/v2/views/content-review/index.vue'),
        meta: { title: '内容审核(V2)', icon: 'CircleCheck', i18nKey: 'admin.menu.contentReview' },
      },
      {
        path: 'reports',
        name: 'V2Reports',
        component: () => import('@/v2/views/report-review/index.vue'),
        meta: { title: '举报裁决(V2)', icon: 'Warning', i18nKey: 'admin.menu.reports' },
      },
      {
        path: 'forum-settings',
        name: 'V2ForumSettings',
        component: () => import('@/v2/views/forum/settings.vue'),
        meta: { title: '论坛设置中心(V2)', icon: 'Setting', i18nKey: 'admin.menu.forumSettings' },
      },
      {
        path: 'topics',
        name: 'V2Topics',
        component: () => import('@/v2/views/topic/index.vue'),
        meta: { title: '话题管理(V2)', icon: 'Collection', i18nKey: 'admin.menu.topics' },
      },
      {
        path: 'orders',
        name: 'V2Orders',
        component: () => import('@/v2/views/orders/index.vue'),
        meta: { title: '订单管理(V2)', icon: 'ShoppingCart', i18nKey: 'admin.menu.orders' },
      },
      {
        path: 'errand',
        name: 'V2Errand',
        component: () => import('@/v2/views/errand/index.vue'),
        meta: { title: '跑腿工作台(V2)', icon: 'Van', i18nKey: 'admin.menu.errand' },
      },
      {
        path: 'errand-settings',
        name: 'V2ErrandSettings',
        component: () => import('@/v2/views/errand/settings.vue'),
        meta: { title: '跑腿配置中心(V2)', icon: 'Setting' },
      },
      {
        path: 'secondhand-settings',
        name: 'V2SecondhandSettings',
        component: () => import('@/v2/views/secondhand/settings.vue'),
        meta: { title: '二手闲置设置(V2)', icon: 'ShoppingCart' },
      },
      {
        path: 'secondhand-review',
        name: 'V2SecondhandReview',
        component: () => import('@/v2/views/secondhand/review.vue'),
        meta: { title: '二手商品审核(V2)', icon: 'Stamp' },
      },
      {
        path: 'secondhand-user-profile',
        name: 'V2SecondhandUserProfile',
        component: () => import('@/v2/views/secondhand/user-profile.vue'),
        meta: { title: '二手用户档案(V2)', icon: 'User' },
      },
      {
        path: 'verifications',
        name: 'V2Verifications',
        component: () => import('@/v2/views/verification-review/index.vue'),
        meta: { title: '认证审核(V2)', icon: 'Medal' },
      },
      {
        path: 'pages',
        name: 'V2Pages',
        component: () => import('@/v2/views/page-release/index.vue'),
        meta: { title: '页面发布(V2)', icon: 'Files' },
      },
      {
        path: 'editor-v3',
        name: 'V2PageEditorV3',
        component: () => import('@/v2/views/page-editor-v3/index.vue'),
        meta: { title: '低代码页面编辑器(V3)', icon: 'MagicStick' },
      },
      {
        path: 'ai',
        name: 'V2Ai',
        component: () => import('@/v2/views/ai/index.vue'),
        meta: { title: 'AI (V2)', icon: 'MagicStick' },
      },
      {
        path: 'announcements',
        name: 'V2Announcements',
        component: () => import('@/v2/views/announcements/index.vue'),
        meta: { title: '公告管理(V2)', icon: 'Notification' },
      },
      {
        path: 'feedback',
        name: 'V2Feedback',
        component: () => import('@/v2/views/feedback/index.vue'),
        meta: { title: '反馈工单(V2)', icon: 'ChatLineRound' },
      },
      {
        path: 'ratings',
        name: 'V2Ratings',
        component: () => import('@/v2/views/ratings/index.vue'),
        meta: { title: '评价申诉(V2)', icon: 'Star' },
      },
      {
        path: 'courses',
        name: 'V2Courses',
        component: () => import('@/v2/views/courses/index.vue'),
        meta: { title: '课程管理(V2)', icon: 'Reading' },
      },
      {
        path: 'boards',
        name: 'V2Boards',
        component: () => import('@/v2/views/boards/index.vue'),
        meta: { title: '板块列表(V2)', icon: 'Grid' },
      },
      {
        path: 'activities',
        name: 'V2Activities',
        component: () => import('@/v2/views/activities/index.vue'),
        meta: { title: '活动列表(V2)', icon: 'Calendar' },
      },
      {
        path: 'audit-logs',
        name: 'V2AuditLogs',
        component: () => import('@/v2/views/audit-logs/index.vue'),
        meta: { title: '操作审计(V2)', icon: 'Tickets' },
      },
      {
        path: 'access-policy',
        name: 'V2AccessPolicy',
        component: () => import('@/v2/views/access-policy/index.vue'),
        meta: { title: '访问策略(V2)', icon: 'OfficeBuilding' },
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
// 角色判定交给服务端（401/403）：这里只把"有没有 V2 会话"当门，
// RBAC/schoolId 的前端复判随 V1 登录态一起删除——留下第二套真相只会和令牌打架。
router.beforeEach((to, _from, next) => {
  if (to.path === V2_SESSION_PATH) {
    next()
    return
  }
  if (!hasV2SessionToken()) {
    next(V2_SESSION_PATH)
    return
  }
  next()
})

export default router
