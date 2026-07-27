import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores'

const Layout = () => import('@/layout/index.vue')

export const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/login/index.vue'),
    meta: { title: '管理员登录', hidden: true },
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
        meta: { title: '数据看板', icon: 'Odometer' },
      },
    ],
  },
  {
    path: '/content',
    component: Layout,
    redirect: '/content/list',
    meta: { title: '内容管理', icon: 'Document' },
    children: [
      {
        path: 'list',
        name: 'ContentList',
        component: () => import('@/views/content/index.vue'),
        meta: { title: '帖子列表', icon: 'Tickets' },
      },
      {
        path: 'review',
        name: 'ContentReview',
        component: () => import('@/views/content/review.vue'),
        meta: { title: '内容审核', icon: 'CircleCheck' },
      },
      {
        path: 'plates',
        name: 'PlateManage',
        component: () => import('@/views/content/plates.vue'),
        meta: { title: '板块管理', icon: 'Grid' },
      },
      {
        path: 'reports',
        name: 'ReportManage',
        component: () => import('@/views/content/reports.vue'),
        meta: { title: '举报管理', icon: 'Warning' },
      },
    ],
  },
  {
    path: '/users',
    component: Layout,
    redirect: '/users/list',
    meta: { title: '用户管理', icon: 'User' },
    children: [
      {
        path: 'list',
        name: 'UserList',
        component: () => import('@/views/users/index.vue'),
        meta: { title: '用户列表', icon: 'UserFilled' },
      },
      {
        path: 'roles',
        name: 'RoleManage',
        component: () => import('@/views/users/roles.vue'),
        meta: { title: '角色管理', icon: 'UserFilled' },
      },
    ],
  },
  {
    path: '/business',
    component: Layout,
    redirect: '/business/errand',
    meta: { title: '业务管理', icon: 'ShoppingCart' },
    children: [
      {
        path: 'errand',
        name: 'ErrandManage',
        component: () => import('@/views/business/errand.vue'),
        meta: { title: '跑腿管理', icon: 'Van' },
      },
      {
        path: 'secondhand',
        name: 'SecondhandManage',
        component: () => import('@/views/business/secondhand.vue'),
        meta: { title: '二手交易', icon: 'ShoppingBag' },
      },
      {
        path: 'party',
        name: 'PartyManage',
        component: () => import('@/views/business/party.vue'),
        meta: { title: '组局管理', icon: 'Flag' },
      },
      {
        path: 'lottery',
        name: 'LotteryManage',
        component: () => import('@/views/business/lottery.vue'),
        meta: { title: '抽奖管理', icon: 'Trophy' },
      },
      {
        path: 'rating',
        name: 'RatingManage',
        component: () => import('@/views/business/rating.vue'),
        meta: { title: '评分管理', icon: 'Star' },
      },
      {
        path: 'reward',
        name: 'RewardManage',
        component: () => import('@/views/business/reward.vue'),
        meta: { title: '悬赏管理', icon: 'GoldMedal' },
      },
      {
        path: 'task-order',
        name: 'TaskOrderManage',
        component: () => import('@/views/business/task-order.vue'),
        meta: { title: '任务订单', icon: 'List' },
      },
      {
        path: 'payment',
        name: 'PaymentManage',
        component: () => import('@/views/business/payment.vue'),
        meta: { title: '支付/财务', icon: 'Money' },
      },
      {
        path: 'signup',
        name: 'SignupManage',
        component: () => import('@/views/business/signup.vue'),
        meta: { title: '报名活动', icon: 'Calendar' },
      },
      {
        path: 'rider',
        name: 'RiderManage',
        component: () => import('@/views/business/rider.vue'),
        meta: { title: '骑手管理', icon: 'Van' },
      },
    ],
  },
  {
    path: '/page-builder',
    component: Layout,
    redirect: '/page-builder/list',
    meta: { title: 'PC端装修', icon: 'SetUp' },
    children: [
      {
        path: 'list',
        name: 'PageBuilderList',
        component: () => import('@/views/page-builder/list.vue'),
        meta: { title: '页面列表', icon: 'Files' },
      },
      {
        path: 'create',
        name: 'PageBuilderCreate',
        component: () => import('@/views/page-builder/editor.vue'),
        meta: { title: '新建页面', icon: 'EditPen' },
      },
      {
        path: 'editor/:id?',
        name: 'PageBuilderEditor',
        component: () => import('@/views/page-builder/editor.vue'),
        meta: { title: '编辑页面', icon: 'Edit', hidden: true },
      },
    ],
  },
  {
    path: '/mini-program',
    component: Layout,
    redirect: '/mini-program/settings',
    meta: { title: '小程序管理', icon: 'Iphone' },
    children: [
      {
        path: 'settings',
        name: 'MiniAppSettings',
        component: () => import('@/views/mini-program/settings.vue'),
        meta: { title: '小程序设置', icon: 'Setting' },
      },
      {
        path: 'decoration',
        name: 'MiniAppDecoration',
        component: () => import('@/views/mini-program/decoration.vue'),
        meta: { title: '前端装修', icon: 'Brush' },
      },
      {
        path: 'pay-config',
        name: 'PayConfig',
        component: () => import('@/views/mini-program/pay-config.vue'),
        meta: { title: '支付配置', icon: 'Wallet', roles: ['admin', 'super_admin'] },
      },
    ],
  },
  {
    path: '/settings',
    component: Layout,
    redirect: '/settings/config',
    meta: { title: '系统设置', icon: 'Setting' },
    children: [
      {
        path: 'config',
        name: 'SystemConfig',
        component: () => import('@/views/settings/config.vue'),
        meta: { title: '系统配置', icon: 'Tools', roles: ['admin', 'super_admin'] },
      },
      {
        path: 'schools',
        name: 'SchoolManage',
        component: () => import('@/views/settings/schools.vue'),
        meta: { title: '学校管理', icon: 'School', roles: ['admin', 'super_admin'] },
      },
      {
        path: 'announcements',
        name: 'AnnouncementManage',
        component: () => import('@/views/settings/announcements.vue'),
        meta: { title: '公告管理', icon: 'Bell' },
      },
      {
        path: 'logs',
        name: 'LogManage',
        component: () => import('@/views/settings/logs.vue'),
        meta: { title: '操作日志', icon: 'Notebook' },
      },
    ],
  },
  {
    path: '/data',
    component: Layout,
    redirect: '/data/analysis',
    meta: { title: '数据分析', icon: 'DataAnalysis' },
    children: [
      {
        path: 'analysis',
        name: 'DataAnalysis',
        component: () => import('@/views/data/analysis.vue'),
        meta: { title: '数据报表', icon: 'TrendCharts' },
      },
      {
        path: 'monitor',
        name: 'SystemMonitor',
        component: () => import('@/views/data/monitor.vue'),
        meta: { title: '系统监控', icon: 'Monitor' },
      },
    ],
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

// 路由守卫 — RBAC 权限校验
router.beforeEach((to, _from, next) => {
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
  const requiredRoles = to.meta?.roles as string[] | undefined
  if (requiredRoles && requiredRoles.length > 0) {
    if (!requiredRoles.includes(authStore.role)) {
      // 权限不足，跳转到仪表盘
      next('/dashboard')
      return
    }
  }

  next()
})

export default router
