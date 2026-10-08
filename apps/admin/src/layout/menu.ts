/**
 * 侧边栏分组菜单 —— 菜单展示层的唯一事实源。
 *
 * 路由表保持扁平（/v2/<page>，书签与既有 push 不受影响），分组只发生在展示层：
 * 按业务模块组织（论坛 / 跑腿 / 二手闲置 / 交易 / 用户 / 小程序运营 / 客服 / 监控 / 设置），
 * 运营概况是登录后的落地页。菜单文案跟路由 meta 同一历史决定：直接用中文 title，
 * 不接 i18nKey（见 router/index.ts 顶部注释）。
 *
 * 新增页面 = 路由表登记一条 + 在这里挑一个组挂一条，两处都不需要动渲染逻辑；
 * 两者不一致会被 layout-menu.spec 的「菜单路径必须能落在真实路由上」拦住。
 */
export interface MenuLeaf {
  /** 与路由表一致的完整路径；el-menu router 模式下 index = 跳转目标 = 高亮判据 */
  readonly path: string
  /** 中文文案（i18nKey 缺译时的回退，也是菜单的历史默认语言） */
  readonly title: string
  readonly icon: string
  /** `admin.menu.*` 键；布局渲染用 t(i18nKey)，键缺译时回退 title */
  readonly i18nKey?: string
}

export interface MenuGroup {
  /** 组内唯一键，同时作为 el-sub-menu 的 index 与折叠记忆的键 */
  readonly key: string
  readonly title: string
  readonly icon: string
  readonly i18nKey?: string
  readonly children: readonly MenuLeaf[]
}

/** 不分组的一级入口（渲染成普通菜单项，排在所有分组之前）。 */
export const MENU_ROOT_ITEMS: readonly MenuLeaf[] = [
  { path: '/v2/overview', title: '运营概况', icon: 'Odometer', i18nKey: 'admin.menu.overview' },
]

export const MENU_GROUPS: readonly MenuGroup[] = [
  {
    key: 'forum',
    title: '论坛社区',
    i18nKey: 'admin.menu.group_forum',
    icon: 'ChatDotRound',
    children: [
      { path: '/v2/contents', title: '内容审核', icon: 'CircleCheck', i18nKey: 'admin.menu.contents' },
      { path: '/v2/reports', title: '举报裁决', icon: 'Warning', i18nKey: 'admin.menu.reports' },
      { path: '/v2/topics', title: '话题管理', icon: 'Collection', i18nKey: 'admin.menu.topics' },
      { path: '/v2/boards', title: '板块列表', icon: 'Grid', i18nKey: 'admin.menu.boards' },
      { path: '/v2/forum-settings', title: '论坛设置中心', icon: 'Setting', i18nKey: 'admin.menu.forumSettings' },
    ],
  },
  {
    key: 'errand',
    title: '跑腿配送',
    i18nKey: 'admin.menu.group_errand',
    icon: 'Van',
    children: [
      { path: '/v2/riders', title: '骑手列表', icon: 'User', i18nKey: 'admin.menu.riders' },
      { path: '/v2/errand', title: '跑腿工作台', icon: 'List', i18nKey: 'admin.menu.errand' },
      { path: '/v2/errand-settings', title: '跑腿配置中心', icon: 'Setting', i18nKey: 'admin.menu.errandSettings' },
    ],
  },
  {
    key: 'secondhand',
    title: '二手闲置',
    i18nKey: 'admin.menu.group_secondhand',
    icon: 'ShoppingCart',
    children: [
      { path: '/v2/secondhand-review', title: '商品审核', icon: 'Stamp', i18nKey: 'admin.menu.secondhandReview' },
      { path: '/v2/secondhand-user-profile', title: '用户档案', icon: 'User', i18nKey: 'admin.menu.secondhandProfile' },
      { path: '/v2/secondhand-settings', title: '交易设置', icon: 'Setting', i18nKey: 'admin.menu.secondhandSettings' },
    ],
  },
  {
    key: 'trade',
    title: '交易与订单',
    i18nKey: 'admin.menu.group_trade',
    icon: 'Money',
    children: [
      { path: '/v2/orders', title: '订单管理', icon: 'ShoppingCart', i18nKey: 'admin.menu.orders' },
      { path: '/v2/ratings', title: '评价申诉', icon: 'Star', i18nKey: 'admin.menu.ratings' },
    ],
  },
  {
    key: 'users',
    title: '用户与认证',
    i18nKey: 'admin.menu.group_users',
    icon: 'UserFilled',
    children: [
      { path: '/v2/users', title: '用户管理', icon: 'UserFilled', i18nKey: 'admin.menu.users' },
      { path: '/v2/roles', title: '角色与权限', icon: 'Avatar', i18nKey: 'admin.menu.roles' },
      { path: '/v2/verifications', title: '认证审核', icon: 'Medal', i18nKey: 'admin.menu.verifications' },
      { path: '/v2/access-policy', title: '访问策略', icon: 'OfficeBuilding', i18nKey: 'admin.menu.accessPolicy' },
    ],
  },
  {
    key: 'miniapp',
    title: '小程序运营',
    i18nKey: 'admin.menu.group_miniapp',
    icon: 'Iphone',
    children: [
      { path: '/v2/editor-v3', title: '页面装修编辑器', icon: 'MagicStick', i18nKey: 'admin.menu.editor' },
      { path: '/v2/pages', title: '页面发布', icon: 'Upload', i18nKey: 'admin.menu.pages' },
      { path: '/v2/announcements', title: '公告管理', icon: 'Notification', i18nKey: 'admin.menu.announcements' },
      { path: '/v2/activities', title: '活动管理', icon: 'Calendar', i18nKey: 'admin.menu.activities' },
      { path: '/v2/courses', title: '课程管理', icon: 'Reading', i18nKey: 'admin.menu.courses' },
    ],
  },
  {
    key: 'service',
    title: '客服与反馈',
    i18nKey: 'admin.menu.group_service',
    icon: 'Headset',
    children: [
      { path: '/v2/feedback', title: '反馈工单', icon: 'ChatLineRound', i18nKey: 'admin.menu.feedback' },
    ],
  },
  {
    key: 'ai',
    title: 'AI 能力',
    i18nKey: 'admin.menu.group_ai',
    icon: 'Cpu',
    children: [
      { path: '/v2/ai', title: 'AI 助手', icon: 'Service', i18nKey: 'admin.menu.ai' },
    ],
  },
  {
    key: 'monitor',
    title: '监控与审计',
    i18nKey: 'admin.menu.group_monitor',
    icon: 'TrendCharts',
    children: [
      { path: '/v2/dashboard', title: '数据看板', icon: 'DataAnalysis', i18nKey: 'admin.menu.dashboard' },
      { path: '/v2/audit-logs', title: '操作审计', icon: 'Tickets', i18nKey: 'admin.menu.auditLogs' },
      { path: '/v2/security', title: '账号安全', icon: 'Lock', i18nKey: 'admin.menu.security' },
    ],
  },
  {
    key: 'settings',
    title: '系统设置',
    i18nKey: 'admin.menu.group_settings',
    icon: 'Setting',
    children: [
      { path: '/v2/settings/payment', title: '支付渠道配置', icon: 'Wallet', i18nKey: 'admin.menu.paymentSettings' },
      // 会话/登录是独立的顶层全屏路由（/v2/session，不在后台壳内），因此不进分组菜单；
      // 已登录的管理员从右上角头像菜单进入该页做身份查看与退出。
    ],
  },
]

/** 全部叶子项（根入口 + 组内项），供菜单-路由一致性校验使用。 */
export function allMenuLeaves(): readonly MenuLeaf[] {
  return [
    ...MENU_ROOT_ITEMS,
    ...MENU_GROUPS.flatMap(group => group.children),
  ]
}

/** 当前路径所属分组的 key；不在任何组内（如概况）返回 undefined。 */
export function groupKeyOf(path: string): string | undefined {
  return MENU_GROUPS.find(group => group.children.some(leaf => leaf.path === path))?.key
}
