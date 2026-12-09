/**
 * 侧边栏分组菜单 —— 菜单展示层的唯一事实源。
 *
 * 路由表保持扁平（/v2/<page>，书签与既有 push 不受影响），分组只发生在展示层：
 * 按业务模块组织（论坛 / 跑腿 / 二手闲置 / 交易 / 用户 / 小程序运营 / 客服 / 监控 / 设置），
 * 运营概况是登录后的落地页。菜单文案优先取叶子 i18nKey（admin.menu.*，布局 t(i18nKey)），
 * 键缺译时回退中文 title；title 是历史默认语言与缺译兜底，不是直出文案。
 *
 * 新增页面 = 路由表登记一条 + 在这里挑一个组挂一条，两处都不需要动渲染逻辑；
 * 两者不一致会被 layout-menu.spec 的「菜单路径必须能落在真实路由上」拦住。
 *
 * V72 细粒度 RBAC：每个叶子挂 permission（AdminPermissionCatalog 目录键），
 * 布局按 GET /auth/permissions 的有效键集过滤显隐——展示层而已，真正的强制在服务端
 * AdminPermissionInterceptor（路径+方法 → 键注册表）。键与注册表的对应关系必须与
 * 服务端一致，改服务端注册表时同步改这里。
 */
export interface MenuLeaf {
  /** 与路由表一致的完整路径；el-menu router 模式下 index = 跳转目标 = 高亮判据 */
  readonly path: string
  /** 中文文案（i18nKey 缺译时的回退，也是菜单的历史默认语言） */
  readonly title: string
  readonly icon: string
  /** `admin.menu.*` 键；布局渲染用 t(i18nKey)，键缺译时回退 title */
  readonly i18nKey?: string
  /** V72：进入该页所需权限键（数组 = 任一命中即可）；undefined = 不受 RBAC 管（如纯自助页） */
  readonly permission?: string | readonly string[]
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
  { path: '/v2/overview', title: '运营概况', icon: 'Odometer', i18nKey: 'admin.menu.overview', permission: 'overview.read' },
]

export const MENU_GROUPS: readonly MenuGroup[] = [
  {
    key: 'forum',
    title: '论坛社区',
    i18nKey: 'admin.menu.group_forum',
    icon: 'ChatDotRound',
    children: [
      { path: '/v2/contents', title: '内容审核', icon: 'CircleCheck', i18nKey: 'admin.menu.contents', permission: 'forum.contents' },
      { path: '/v2/comments', title: '评论治理', icon: 'ChatLineSquare', i18nKey: 'admin.menu.comments', permission: 'forum.contents' },
      { path: '/v2/media-review', title: '媒体审核台', icon: 'Picture', i18nKey: 'admin.menu.mediaReview', permission: 'media.review' },
      { path: '/v2/reports', title: '举报裁决', icon: 'Warning', i18nKey: 'admin.menu.reports', permission: 'forum.reports' },
      { path: '/v2/appeals', title: '申诉裁决', icon: 'Finished', i18nKey: 'admin.menu.appeals', permission: 'forum.appeals' },
      { path: '/v2/topics', title: '话题管理', icon: 'Collection', i18nKey: 'admin.menu.topics', permission: 'forum.topics' },
      { path: '/v2/boards', title: '板块列表', icon: 'Grid', i18nKey: 'admin.menu.boards', permission: 'forum.boards' },
      { path: '/v2/forum-settings', title: '论坛设置中心', icon: 'Setting', i18nKey: 'admin.menu.forumSettings', permission: 'forum.settings' },
      { path: '/v2/sensitive-words', title: '敏感词库', icon: 'Document', i18nKey: 'admin.menu.sensitiveWords', permission: 'forum.sensitive-words' },
      // P2-01（D7 延后并隐藏）：广告位只有后台 CRUD、C 端读取/曝光未实现，入口先隐藏；
      // 页面与后端端点保留，恢复时连同权限键/路由一并恢复。
      // { path: '/v2/ad-slots', title: '广告位投放', icon: 'DataAnalysis', i18nKey: 'admin.menu.adSlots', permission: 'miniapp.ad-slots' },
    ],
  },
  {
    key: 'errand',
    title: '跑腿配送',
    i18nKey: 'admin.menu.group_errand',
    icon: 'Van',
    children: [
      { path: '/v2/riders', title: '骑手列表', icon: 'User', i18nKey: 'admin.menu.riders', permission: 'errand.riders' },
      // P2-03 收口：骑手收益明细端点（GET /admin/errand/riders/{id}/earnings）已落地并被页面调用，
      // 原隐藏理由（端点未落地）失效；入口恢复下发，与 router/index.ts 同步。
      { path: '/v2/riders/earnings', title: '骑手收益', icon: 'Money', i18nKey: 'admin.menu.ridersEarnings', permission: 'errand.riders' },
      { path: '/v2/errand', title: '跑腿工作台', icon: 'List', i18nKey: 'admin.menu.errand', permission: 'errand.orders' },
      // 2026-10-09 V4 第四/五批：SLA 救援任务与风险申诉同 errand.orders 权限域；区域挂在配置域（拦截器 zones** → errand.settings）
      { path: '/v2/errand/sla-tasks', title: '跑腿救援队列', icon: 'Warning', i18nKey: 'admin.menu.slaTasks', permission: 'errand.orders' },
      { path: '/v2/errand/risk-appeals', title: '跑腿风险申诉', icon: 'ChatDotRound', i18nKey: 'admin.menu.riskAppeals', permission: 'errand.orders' },
      { path: '/v2/errand/zones', title: '跑腿区域配置', icon: 'Grid', i18nKey: 'admin.menu.zones', permission: 'errand.settings' },
      { path: '/v2/errand-settings', title: '跑腿配置中心', icon: 'Setting', i18nKey: 'admin.menu.errandSettings', permission: 'errand.settings' },
    ],
  },
  {
    key: 'secondhand',
    title: '二手闲置',
    i18nKey: 'admin.menu.group_secondhand',
    icon: 'ShoppingCart',
    children: [
      { path: '/v2/secondhand-review', title: '商品审核', icon: 'Stamp', i18nKey: 'admin.menu.secondhandReview', permission: 'secondhand.review' },
      { path: '/v2/secondhand-channel-complaints', title: '渠道投诉', icon: 'Service', i18nKey: 'admin.menu.secondhandChannelComplaints', permission: 'secondhand.complaints' },
      { path: '/v2/secondhand-fee-snapshots', title: '佣金对账', icon: 'Money', i18nKey: 'admin.menu.secondhandFeeSnapshots', permission: 'secondhand.fees' },
      { path: '/v2/secondhand-legacy-republish-audit', title: '实名重发记录', icon: 'DocumentChecked', i18nKey: 'admin.menu.secondhandLegacyRepublishAudit', permission: 'secondhand.review' },
      { path: '/v2/secondhand-legacy-retention', title: '匿名保留审批与审计', icon: 'DocumentChecked', i18nKey: 'admin.menu.secondhandLegacyRetention', permission: ['secondhand.settings', 'secondhand.retention.approve', 'secondhand.retention.audit'] },
      // 仲裁裁决会改订单状态并触发退款：服务端按 trade.orders 强制，菜单也必须同键
      // （否则财务运营有裁决权却看不到入口，商品审核员看得到入口却吃 403）。
      { path: '/v2/secondhand-disputes', title: '仲裁队列', icon: 'ScaleToOriginal', i18nKey: 'admin.menu.secondhandDisputes', permission: 'trade.orders' },
      { path: '/v2/secondhand-catalog', title: '类目成色', icon: 'Collection', i18nKey: 'admin.menu.secondhandCatalog', permission: 'secondhand.settings' },
      { path: '/v2/secondhand-user-profile', title: '用户档案', icon: 'User', i18nKey: 'admin.menu.secondhandProfile', permission: 'secondhand.profile' },
      { path: '/v2/secondhand-settings', title: '交易设置', icon: 'Setting', i18nKey: 'admin.menu.secondhandSettings', permission: 'secondhand.settings' },
    ],
  },
  {
    key: 'trade',
    title: '交易与订单',
    i18nKey: 'admin.menu.group_trade',
    icon: 'Money',
    children: [
      { path: '/v2/orders', title: '订单管理', icon: 'ShoppingCart', i18nKey: 'admin.menu.orders', permission: 'trade.orders' },
      // V129 审批中心：申请/复核的就是订单强操作，权限与订单治理同键
      { path: '/v2/approvals', title: '审批中心', icon: 'Stamp', i18nKey: 'admin.menu.approvals', permission: 'trade.orders' },
      // 资金流水（本校入款出款全量分录，只读）：与提现同组不同权（finance.ledger）
      { path: '/v2/funds-ledger', title: '资金流水', icon: 'Wallet', i18nKey: 'admin.menu.fundsLedger', permission: 'finance.ledger' },
      // 补偿/差异工单：资金人工出口（列表/裁决/红冲/退款重试与释放），与资金流水同权
      { path: '/v2/compensation-cases', title: '资金补偿工单', icon: 'Warning', i18nKey: 'admin.menu.compensationCases', permission: 'finance.ledger' },
      { path: '/v2/merchant-statements', title: '商户账单日历', icon: 'Calendar', i18nKey: 'admin.v2.merchantStatements.title', permission: 'finance.ledger' },
      { path: '/v2/ratings', title: '评价申诉', icon: 'Star', i18nKey: 'admin.menu.ratings', permission: 'trade.ratings' },
      { path: '/v2/withdrawals', title: '提现队列', icon: 'Money', i18nKey: 'admin.menu.withdrawals', permission: 'finance.withdrawals' },
    ],
  },
  {
    key: 'users',
    title: '用户与认证',
    i18nKey: 'admin.menu.group_users',
    icon: 'UserFilled',
    children: [
      { path: '/v2/users', title: '用户管理', icon: 'UserFilled', i18nKey: 'admin.menu.users', permission: 'users.read' },
      { path: '/v2/sanction-appeals', title: '处分申诉', icon: 'ChatLineRound', i18nKey: 'admin.menu.sanctionAppeals', permission: 'users.sanctions.read' },
      { path: '/v2/roles', title: '角色与权限', icon: 'Avatar', i18nKey: 'admin.menu.roles', permission: 'roles.read' },
      { path: '/v2/verifications', title: '认证审核', icon: 'Medal', i18nKey: 'admin.menu.verifications', permission: 'verifications.review' },
      { path: '/v2/access-policy', title: '访问策略', icon: 'OfficeBuilding', i18nKey: 'admin.menu.accessPolicy', permission: 'access.policy' },
    ],
  },
  {
    key: 'miniapp',
    title: '小程序运营',
    i18nKey: 'admin.menu.group_miniapp',
    icon: 'Iphone',
    children: [
      { path: '/v2/editor-v3', title: '页面装修编辑器', icon: 'MagicStick', i18nKey: 'admin.menu.editor', permission: 'miniapp.editor' },
      // P1-06：发布动作（POST /admin/pages）与列表详情/revisions 同属 miniapp.editor（拦截器
      // /pages/** 规则）；菜单若挂 miniapp.pages 会出现"菜单可见但发布 403"。miniapp.pages 降为
      // 只读列表的 alt key（GET /admin/pages 任一键可读），不再代表可发布。
      { path: '/v2/pages', title: '页面发布', icon: 'Upload', i18nKey: 'admin.menu.pages', permission: 'miniapp.editor' },
      // V107 底部导航管控：全局底栏（items≤5 + 全局样式）；菜单挂在小程序运营组
      { path: '/v2/nav-config', title: '底部导航', icon: 'Operation', i18nKey: 'admin.menu.navConfig', permission: 'miniapp.nav' },
      // V159 原生页皮肤：50 个原生 Vue 页面的页面级令牌覆盖（与装修编辑器同岗）
      { path: '/v2/page-skin', title: '原生页皮肤', icon: 'Brush', i18nKey: 'admin.menu.pageSkin', permission: 'miniapp.editor' },
      { path: '/v2/announcements', title: '公告管理', icon: 'Notification', i18nKey: 'admin.menu.announcements', permission: 'miniapp.announcements' },
      { path: '/v2/activities', title: '活动管理', icon: 'Calendar', i18nKey: 'admin.menu.activities', permission: 'miniapp.activities' },
      { path: '/v2/courses', title: '课程管理', icon: 'Reading', i18nKey: 'admin.menu.courses', permission: 'miniapp.courses' },
    ],
  },
  {
    key: 'service',
    title: '客服与反馈',
    i18nKey: 'admin.menu.group_service',
    icon: 'Headset',
    children: [
      { path: '/v2/feedback', title: '反馈工单', icon: 'ChatLineRound', i18nKey: 'admin.menu.feedback', permission: 'feedback.manage' },
      // V137 平台客服联系方式：微信客服二维码 + 公告（GLOBAL 单行）；与服务端 contact.manage 键同名同序
      { path: '/v2/contact-config', title: '客服联系方式', icon: 'Headset', i18nKey: 'admin.menu.contactConfig', permission: 'contact.manage' },
    ],
  },
  {
    // 与服务端 AdminPermissionCatalog 的 growth 分组同名同序：菜单可见性 = 拦截器强制键。
    key: 'growth',
    title: '增长与积分',
    i18nKey: 'admin.menu.group_growth',
    icon: 'Coin',
    children: [
      // P1-08：目录（growth.rewards）与核销（growth.redemptions）为两把独立键；菜单任一命中即可进入，
      // tab 级显隐在页面内按各自键控制（与服务端 rewards/redemptions/fulfillments 规则同源）。
      { path: '/v2/rewards', title: '积分商城', icon: 'Present', i18nKey: 'admin.menu.rewards', permission: ['growth.rewards', 'growth.redemptions'] },
    ],
  },
  {
    key: 'ai',
    title: 'AI 能力',
    i18nKey: 'admin.menu.group_ai',
    icon: 'Cpu',
    children: [
      { path: '/v2/ai', title: 'AI 助手', icon: 'Service', i18nKey: 'admin.menu.ai', permission: 'ai.use' },
    ],
  },
  {
    key: 'monitor',
    title: '监控与审计',
    i18nKey: 'admin.menu.group_monitor',
    icon: 'TrendCharts',
    children: [
      { path: '/v2/dashboard', title: '数据看板', icon: 'DataAnalysis', i18nKey: 'admin.menu.dashboard', permission: 'overview.read' },
      // 运营报表（在途页面）：监控组、与数据看板同一权限域
      { path: '/v2/operational-reports', title: '运营报表', icon: 'TrendCharts', i18nKey: 'admin.menu.operationalReports', permission: 'overview.read' },
      // 跨校报表（W2-P-P1-001）：同一 stats 权限域；服务端另限平台管理员，校级点了会吃 403
      { path: '/v2/cross-tenant', title: '跨校报表', icon: 'Histogram', i18nKey: 'admin.menu.crossTenant', permission: 'overview.read' },
      { path: '/v2/audit-logs', title: '操作审计', icon: 'Tickets', i18nKey: 'admin.menu.auditLogs', permission: 'monitor.audit' },
      // V120 客户端错误上报：监控组，与登录日志同一权限域 monitor.audit
      { path: '/v2/monitoring/errors', title: '客户端错误', icon: 'Warning', i18nKey: 'admin.menu.clientErrors', permission: 'monitor.audit' },
      { path: '/v2/security/login-logs', title: '登录日志', icon: 'Tickets', i18nKey: 'admin.menu.loginLogs', permission: 'security.login-logs' },
      // 安全策略写的是平台级 GLOBAL 配置：服务端只授予平台管理员，菜单不能挂在 monitor.audit 上。
      // P1-07：安全策略页含两段独立权限（策略 / IP 白名单）。菜单按"任一命中"进入，
      // 段级显隐在页面内按各自键控制——只授 ip-whitelist 的角色也能从菜单进入且看不到策略表单。
      { path: '/v2/security/policy', title: '安全策略', icon: 'Key', i18nKey: 'admin.menu.securityPolicy', permission: ['security.policy', 'security.ip-whitelist'] },
      // 账号安全是自助能力（本人会话/改密/密保登记），不挂权限键——
      // 被限制的账号恰恰是最需要"自己改密、登记密保找回"的人群。
      { path: '/v2/security', title: '账号安全', icon: 'Lock', i18nKey: 'admin.menu.security' },
    ],
  },
  {
    key: 'settings',
    title: '系统设置',
    i18nKey: 'admin.menu.group_settings',
    icon: 'Setting',
    children: [
      { path: '/v2/settings/payment', title: '支付渠道配置', icon: 'Wallet', i18nKey: 'admin.menu.paymentSettings', permission: 'settings.payment' },
      { path: '/v2/campuses', title: '校区管理', icon: 'School', i18nKey: 'admin.menu.campuses', permission: 'access.policy' },
      // Feed 推荐设置：UI 骨架，与论坛设置同权限域（miniapp 运营配置）
      { path: '/v2/settings/feed', title: 'Feed 推荐设置', icon: 'MagicStick', i18nKey: 'admin.menu.feedSettings', permission: 'forum.settings' },
      // 功能开关总览：与论坛设置同权限域（forum.settings），11 个 0/1 开关接通用设置端点
      { path: '/v2/settings/switches', title: '功能开关', icon: 'Switch', i18nKey: 'admin.menu.switches', permission: 'forum.settings' },
      // V109 协议/政策文档：与服务端 `/admin/agreements** → miniapp.agreements` 同键。
      { path: '/v2/agreements', title: '协议政策管理', icon: 'Document', i18nKey: 'admin.menu.agreements', permission: 'miniapp.agreements' },
      // V111 通知渠道配置：与服务端 `/admin/notification-channels** → miniapp.notifications` 同键。
      { path: '/v2/notification-channels', title: '消息推送配置', icon: 'Bell', i18nKey: 'admin.menu.notificationChannels', permission: 'miniapp.notifications' },
      // V126 运营推送：与消息推送配置同一权限域 miniapp.notifications。
      { path: '/v2/push', title: '消息推送', icon: 'Promotion', i18nKey: 'admin.menu.push', permission: 'miniapp.notifications' },
      // 平台通知收件箱：读的是管理员本人账号的 notification_fact（安全告警/审批结论/回执）；
      // 与上面两条同键，这个键在这里只是显示闸门，真正的边界是服务端"收件人只能是自己"。
      { path: '/v2/notifications', title: '通知收件箱', icon: 'ChatDotRound', i18nKey: 'admin.menu.notifications', permission: 'miniapp.notifications' },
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
