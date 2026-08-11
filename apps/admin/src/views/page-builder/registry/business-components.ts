import type { ComponentConfig } from './types'
import { commonAdvancedProps } from './common-props'

export const businessComponents: ComponentConfig[] = [
  {
    type: 'notice', name: '公告栏', icon: 'Bell', category: 'business', description: '滚动公告 / 通知',
    defaultProps: { text: '欢迎使用肥哥校园！', bgColor: '#fff7e6', textColor: '#fa8c16', icon: '📢', scrollable: true, speed: 60, marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0, paddingTop: 8, paddingBottom: 8, borderRadius: 0, borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'icon', label: '图标', type: 'icon-picker', default: '📢', group: '内容' },
      { key: 'text', label: '公告内容', type: 'textarea', default: '公告内容', group: '内容' },
      { key: 'scrollable', label: '滚动播放', type: 'switch', default: true, group: '样式' },
      { key: 'speed', label: '滚动速度', type: 'slider', min: 20, max: 120, step: 5, default: 60, group: '样式', advanced: true },
      { key: 'textColor', label: '文字色', type: 'color', default: '#fa8c16', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'search-bar', name: '搜索栏', icon: 'Search', category: 'business', description: '搜索入口',
    defaultProps: { placeholder: '搜索帖子、商品...', bgColor: '#f5f5f5', textColor: '#999', shape: 'round', actionType: 'navigate', actionUrl: '/pages/search/index', marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12, paddingTop: 8, paddingBottom: 8, borderRadius: 0, borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'placeholder', label: '占位文字', type: 'text', default: '搜索...', group: '内容' },
      { key: 'shape', label: '形状', type: 'select', options: [{ label: '圆角', value: 'round' }, { label: '方形', value: 'square' }], default: 'round', group: '样式' },
      { key: 'actionType', label: '点击行为', type: 'select', options: [{ label: '跳转页面', value: 'navigate' }, { label: '无', value: 'none' }], default: 'navigate', group: '交互' },
      { key: 'actionUrl', label: '跳转路径', type: 'link-picker', default: '/pages/search/index', group: '交互' },
      { key: 'textColor', label: '文字色', type: 'color', default: '#999', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'post-list', name: '帖子列表', icon: 'Tickets', category: 'business', description: '实时帖子流',
    defaultProps: { plateId: '', pageSize: 10, layout: 'list', showAuthor: true, showStats: true, showImage: true, sortType: 'latest', marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0, paddingTop: 8, paddingBottom: 8, borderRadius: 0, bgColor: '#f5f5f5', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'plateId', label: '板块ID(空=全部)', type: 'text', default: '', group: '数据' },
      { key: 'sortType', label: '排序', type: 'select', options: [{ label: '最新', value: 'latest' }, { label: '热门', value: 'hot' }], default: 'latest', group: '数据' },
      { key: 'pageSize', label: '每页条数', type: 'slider', min: 5, max: 30, step: 1, default: 10, group: '数据' },
      { key: 'layout', label: '布局', type: 'select', options: [{ label: '列表', value: 'list' }, { label: '卡片', value: 'card' }], default: 'list', group: '样式' },
      { key: 'showAuthor', label: '显示作者', type: 'switch', default: true, group: '显示' },
      { key: 'showStats', label: '显示统计', type: 'switch', default: true, group: '显示' },
      { key: 'showImage', label: '显示图片', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'product-card', name: '商品卡片', icon: 'ShoppingBag', category: 'business', description: '二手 / 商品展示卡片',
    defaultProps: { products: [{ title: '商品名称', price: '99', image: '', tag: '二手', url: '' }], columns: 2, showPrice: true, showTag: true, marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 8, paddingBottom: 8, borderRadius: 12, bgColor: '#f5f5f5', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'products', label: '商品列表', type: 'list', default: [], group: '内容', itemFields: [
        { key: 'title', label: '标题', type: 'text' }, { key: 'price', label: '价格', type: 'text' }, { key: 'image', label: '图片', type: 'image' }, { key: 'tag', label: '标签', type: 'text' }, { key: 'url', label: '跳转链接', type: 'link-picker' },
      ]},
      { key: 'columns', label: '列数', type: 'slider', min: 1, max: 3, step: 1, default: 2, group: '样式' },
      { key: 'showPrice', label: '显示价格', type: 'switch', default: true, group: '显示' },
      { key: 'showTag', label: '显示标签', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'user-card', name: '用户卡片', icon: 'User', category: 'business', description: '用户信息展示',
    defaultProps: { showAvatar: true, showNickname: true, showScore: true, showLevel: false, avatarSize: 48, level: 1, actionType: 'navigate', actionUrl: '/pages/user/index', marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12, paddingTop: 16, paddingBottom: 16, borderRadius: 0, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'showAvatar', label: '显示头像', type: 'switch', default: true, group: '显示' },
      { key: 'showNickname', label: '显示昵称', type: 'switch', default: true, group: '显示' },
      { key: 'showScore', label: '显示积分', type: 'switch', default: true, group: '显示' },
      { key: 'showLevel', label: '显示等级', type: 'switch', default: false, group: '显示' },
      { key: 'avatarSize', label: '头像大小', type: 'slider', min: 32, max: 96, step: 4, default: 48, group: '样式' },
      { key: 'actionType', label: '点击行为', type: 'select', options: [{ label: '跳转页面', value: 'navigate' }, { label: '无', value: 'none' }], default: 'navigate', group: '交互' },
      { key: 'actionUrl', label: '跳转路径', type: 'link-picker', default: '/pages/user/index', group: '交互' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'countdown', name: '倒计时', icon: 'Timer', category: 'business', description: '活动倒计时',
    defaultProps: { endTime: '', label: '距活动结束', bgColor: '#4f46e5', textColor: '#fff', fontSize: 16, marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12, paddingTop: 12, paddingBottom: 12, borderRadius: 8, borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'label', label: '标签文字', type: 'text', default: '距活动结束', group: '内容' },
      { key: 'endTime', label: '结束时间', type: 'text', default: '', group: '内容' },
      { key: 'fontSize', label: '字号', type: 'slider', min: 10, max: 32, step: 1, default: 16, group: '样式' },
      { key: 'textColor', label: '文字色', type: 'color', default: '#fff', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'coupon', name: '优惠券', icon: 'Ticket', category: 'business', description: '优惠券展示',
    defaultProps: { title: '新人立减10元', amount: '10', unit: '元', desc: '满50可用', bgColor: '#ff4d4f', textColor: '#fff', expired: false, marginTop: 0, marginBottom: 0, marginLeft: 12, marginRight: 12, paddingTop: 16, paddingBottom: 16, borderRadius: 8, borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'title', label: '优惠券名称', type: 'text', default: '新人立减', group: '内容' },
      { key: 'amount', label: '面额', type: 'text', default: '10', group: '内容' },
      { key: 'unit', label: '单位', type: 'text', default: '元', group: '内容' },
      { key: 'desc', label: '使用条件', type: 'text', default: '满50可用', group: '内容' },
      { key: 'expired', label: '已过期', type: 'switch', default: false, group: '状态' },
      { key: 'textColor', label: '文字色', type: 'color', default: '#fff', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'ranking', name: '排行榜', icon: 'TrendCharts', category: 'business', description: '用户/帖子排行',
    defaultProps: { title: '热门排行', type: 'user', limit: 10, showAvatar: true, showScore: true, marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 12, paddingBottom: 12, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'title', label: '标题', type: 'text', default: '热门排行', group: '内容' },
      { key: 'type', label: '排行类型', type: 'select', options: [{ label: '用户', value: 'user' }, { label: '帖子', value: 'post' }], default: 'user', group: '数据' },
      { key: 'limit', label: '显示数量', type: 'slider', min: 3, max: 20, step: 1, default: 10, group: '数据' },
      { key: 'showAvatar', label: '显示头像', type: 'switch', default: true, group: '显示' },
      { key: 'showScore', label: '显示积分', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'activity-card', name: '活动卡片', icon: 'Flag', category: 'business', description: '活动报名卡片',
    defaultProps: { title: '校园活动', desc: '活动描述', image: '', startTime: '', location: '', joinCount: 0, marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 0, paddingBottom: 0, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'title', label: '活动标题', type: 'text', default: '校园活动', group: '内容' },
      { key: 'desc', label: '活动描述', type: 'textarea', default: '活动描述', group: '内容' },
      { key: 'image', label: '活动图片', type: 'image', default: '', group: '内容' },
      { key: 'startTime', label: '开始时间', type: 'text', default: '', group: '内容' },
      { key: 'location', label: '活动地点', type: 'text', default: '', group: '内容' },
      { key: 'joinCount', label: '已报名人数', type: 'number', default: 0, group: '内容' },
      ...commonAdvancedProps,
    ],
  },

  // ============ PageBuilder 补齐: 20 个缺失业务组件 ============
  // 第一批（高优先级 — 核心业务直接展示）
  {
    type: 'errand-list', name: '跑腿订单列表', icon: 'Van', category: 'business', description: '动态拉取跑腿大厅订单',
    defaultProps: { pageSize: 10, orderKind: '', showCost: true, showPublisher: true, layout: 'list', marginTop: 8, marginBottom: 8, marginLeft: 0, marginRight: 0, paddingTop: 8, paddingBottom: 8, borderRadius: 0, bgColor: '#f5f5f5', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'orderKind', label: '订单类型(空=全部)', type: 'text', default: '', group: '数据' },
      { key: 'pageSize', label: '每页条数', type: 'slider', min: 5, max: 30, step: 1, default: 10, group: '数据' },
      { key: 'layout', label: '布局', type: 'select', options: [{ label: '列表', value: 'list' }, { label: '卡片', value: 'card' }], default: 'list', group: '样式' },
      { key: 'showCost', label: '显示金额', type: 'switch', default: true, group: '显示' },
      { key: 'showPublisher', label: '显示发布者', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'lottery-wheel', name: '抽奖转盘', icon: 'Trophy', category: 'business', description: '九宫格/转盘式抽奖组件',
    defaultProps: { title: '幸运抽奖', contentId: '', mode: 'grid', participantCount: 0, winnerCount: 0, state: 0, bgColor: '#fff7e6', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 16, paddingBottom: 16, borderRadius: 12, borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'title', label: '抽奖标题', type: 'text', default: '幸运抽奖', group: '内容' },
      { key: 'contentId', label: '关联帖子ID', type: 'text', default: '', group: '数据' },
      { key: 'mode', label: '抽奖模式', type: 'select', options: [{ label: '九宫格', value: 'grid' }, { label: '转盘', value: 'wheel' }], default: 'grid', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'clock-in-calendar', name: '打卡日历', icon: 'Calendar', category: 'business', description: '月历视图，标记已打卡日期',
    defaultProps: { activityId: '', continuousDays: 0, monthView: true, accentColor: '#4f46e5', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 16, paddingBottom: 16, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'activityId', label: '活动ID', type: 'text', default: '', group: '数据' },
      { key: 'monthView', label: '月历视图', type: 'switch', default: true, group: '样式' },
      { key: 'accentColor', label: '强调色', type: 'color', default: '#4f46e5', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'rating-card', name: '评分卡片', icon: 'Star', category: 'business', description: '课程/教师评分卡片',
    defaultProps: { categoryId: '', pageSize: 10, showScore: true, showCount: true, columns: 1, marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 8, paddingBottom: 8, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'categoryId', label: '分类ID', type: 'text', default: '', group: '数据' },
      { key: 'pageSize', label: '显示数量', type: 'slider', min: 3, max: 20, step: 1, default: 10, group: '数据' },
      { key: 'columns', label: '列数', type: 'slider', min: 1, max: 2, step: 1, default: 1, group: '样式' },
      { key: 'showScore', label: '显示评分', type: 'switch', default: true, group: '显示' },
      { key: 'showCount', label: '显示评价数', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'reward-list', name: '悬赏任务列表', icon: 'GoldMedal', category: 'business', description: '悬赏任务卡片列表',
    defaultProps: { pageSize: 10, showAmount: true, showStatus: true, layout: 'list', marginTop: 8, marginBottom: 8, marginLeft: 0, marginRight: 0, paddingTop: 8, paddingBottom: 8, borderRadius: 0, bgColor: '#f5f5f5', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'pageSize', label: '每页条数', type: 'slider', min: 5, max: 30, step: 1, default: 10, group: '数据' },
      { key: 'layout', label: '布局', type: 'select', options: [{ label: '列表', value: 'list' }, { label: '卡片', value: 'card' }], default: 'list', group: '样式' },
      { key: 'showAmount', label: '显示金额', type: 'switch', default: true, group: '显示' },
      { key: 'showStatus', label: '显示状态', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'exchange-grid', name: '积分兑换商品', icon: 'Goods', category: 'business', description: '商品宫格，展示积分价格/库存',
    defaultProps: { pageSize: 8, columns: 2, showPrice: true, showStock: true, marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 8, paddingBottom: 8, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'pageSize', label: '显示数量', type: 'slider', min: 4, max: 20, step: 2, default: 8, group: '数据' },
      { key: 'columns', label: '列数', type: 'slider', min: 1, max: 3, step: 1, default: 2, group: '样式' },
      { key: 'showPrice', label: '显示积分价', type: 'switch', default: true, group: '显示' },
      { key: 'showStock', label: '显示库存', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'wallet-card', name: '钱包余额卡片', icon: 'Wallet', category: 'business', description: '余额/收益/提现入口组合卡片',
    defaultProps: { showBalance: true, showIncome: true, showWithdraw: true, accentColor: '#4f46e5', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 20, paddingBottom: 20, borderRadius: 12, bgColor: '#4f46e5', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'showBalance', label: '显示余额', type: 'switch', default: true, group: '显示' },
      { key: 'showIncome', label: '显示收益', type: 'switch', default: true, group: '显示' },
      { key: 'showWithdraw', label: '显示提现入口', type: 'switch', default: true, group: '显示' },
      { key: 'accentColor', label: '主色调', type: 'color', default: '#4f46e5', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'sign-calendar', name: '签到日历', icon: 'Checked', category: 'business', description: '连续签到日历，展示奖励节点',
    defaultProps: { continuousDays: 0, totalDays: 7, accentColor: '#10b981', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 16, paddingBottom: 16, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'totalDays', label: '签到周期(天)', type: 'slider', min: 3, max: 30, step: 1, default: 7, group: '数据' },
      { key: 'accentColor', label: '强调色', type: 'color', default: '#10b981', group: '样式' },
      ...commonAdvancedProps,
    ],
  },

  // 第二批（中优先级 — 增强用户体验）
  {
    type: 'blind-box-entry', name: '盲盒入口卡片', icon: 'Box', category: 'business', description: '盲盒社交入口',
    defaultProps: { title: '神秘盲盒', desc: '开启一段缘分', remainingCount: 3, matchState: 0, accentColor: '#8b5cf6', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 20, paddingBottom: 20, borderRadius: 12, bgColor: '#f3f0ff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'title', label: '标题', type: 'text', default: '神秘盲盒', group: '内容' },
      { key: 'desc', label: '描述', type: 'textarea', default: '开启一段缘分', group: '内容' },
      { key: 'remainingCount', label: '剩余次数', type: 'number', default: 3, group: '内容' },
      { key: 'accentColor', label: '主色调', type: 'color', default: '#8b5cf6', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'seven-day-entry', name: '七日情侣入口', icon: 'MagicStick', category: 'business', description: '配对状态展示+心动广场入口',
    defaultProps: { title: '七日情侣', desc: '匹配你的专属缘分', matchState: 0, accentColor: '#ec4899', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 20, paddingBottom: 20, borderRadius: 12, bgColor: '#fdf2f8', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'title', label: '标题', type: 'text', default: '七日情侣', group: '内容' },
      { key: 'desc', label: '描述', type: 'textarea', default: '匹配你的专属缘分', group: '内容' },
      { key: 'accentColor', label: '主色调', type: 'color', default: '#ec4899', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'vip-card', name: '会员卡片', icon: 'Medal', category: 'business', description: '会员等级/到期时间/权益展示',
    defaultProps: { level: 1, expireTime: '', showBenefits: true, accentColor: '#f59e0b', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 20, paddingBottom: 20, borderRadius: 12, bgColor: '#1a1a2e', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'level', label: '会员等级', type: 'number', default: 1, group: '内容' },
      { key: 'expireTime', label: '到期时间', type: 'text', default: '', group: '内容' },
      { key: 'showBenefits', label: '显示权益', type: 'switch', default: true, group: '显示' },
      { key: 'accentColor', label: '主色调', type: 'color', default: '#f59e0b', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'invite-poster', name: '邀请海报', icon: 'Share', category: 'business', description: '邀请码+二维码+分享按钮组合',
    defaultProps: { inviteCode: '', showQrcode: true, showShare: true, accentColor: '#4f46e5', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 20, paddingBottom: 20, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'inviteCode', label: '邀请码', type: 'text', default: '', group: '内容' },
      { key: 'showQrcode', label: '显示二维码', type: 'switch', default: true, group: '显示' },
      { key: 'showShare', label: '显示分享按钮', type: 'switch', default: true, group: '显示' },
      { key: 'accentColor', label: '主色调', type: 'color', default: '#4f46e5', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'schedule-table', name: '课程表展示', icon: 'Reading', category: 'business', description: '周课表网格视图',
    defaultProps: { weekStart: 1, showEmpty: false, accentColor: '#4f46e5', marginTop: 8, marginBottom: 8, marginLeft: 0, marginRight: 0, paddingTop: 8, paddingBottom: 8, borderRadius: 0, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'weekStart', label: '起始日', type: 'select', options: [{ label: '周一', value: 1 }, { label: '周日', value: 0 }], default: 1, group: '数据' },
      { key: 'showEmpty', label: '显示空节次', type: 'switch', default: false, group: '显示' },
      { key: 'accentColor', label: '主色调', type: 'color', default: '#4f46e5', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'plate-grid', name: '板块列表', icon: 'Grid', category: 'business', description: '板块宫格，带帖子数/关注状态',
    defaultProps: { columns: 3, showPostNum: true, showJoinBtn: true, marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 12, paddingBottom: 12, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'columns', label: '列数', type: 'slider', min: 2, max: 5, step: 1, default: 3, group: '样式' },
      { key: 'showPostNum', label: '显示帖子数', type: 'switch', default: true, group: '显示' },
      { key: 'showJoinBtn', label: '显示关注按钮', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'chat-entry', name: '私信入口', icon: 'ChatDotRound', category: 'business', description: '未读消息数+最近会话预览',
    defaultProps: { unreadCount: 0, previewText: '', showAvatar: true, marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 12, paddingBottom: 12, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'previewText', label: '预览文本', type: 'text', default: '', group: '内容' },
      { key: 'showAvatar', label: '显示头像', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },

  // 第三批（低优先级 — 辅助功能）
  {
    type: 'ai-chat-entry', name: 'AI聊天入口', icon: 'Cpu', category: 'business', description: 'AI 积分余额+聊天入口按钮',
    defaultProps: { title: 'AI助手', desc: '智能问答，随时为你服务', tokenBalance: 0, accentColor: '#6366f1', marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 20, paddingBottom: 20, borderRadius: 12, bgColor: '#eef2ff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'title', label: '标题', type: 'text', default: 'AI助手', group: '内容' },
      { key: 'desc', label: '描述', type: 'textarea', default: '智能问答，随时为你服务', group: '内容' },
      { key: 'accentColor', label: '主色调', type: 'color', default: '#6366f1', group: '样式' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'rider-ranking', name: '骑手收益排行', icon: 'TrophyBase', category: 'business', description: '骑手收益排行榜展示',
    defaultProps: { title: '骑手排行榜', limit: 10, showAvatar: true, showIncome: true, marginTop: 8, marginBottom: 8, marginLeft: 12, marginRight: 12, paddingTop: 12, paddingBottom: 12, borderRadius: 12, bgColor: '#fff', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'title', label: '标题', type: 'text', default: '骑手排行榜', group: '内容' },
      { key: 'limit', label: '显示数量', type: 'slider', min: 3, max: 20, step: 1, default: 10, group: '数据' },
      { key: 'showAvatar', label: '显示头像', type: 'switch', default: true, group: '显示' },
      { key: 'showIncome', label: '显示收益', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'secondhand-list', name: '二手动态列表', icon: 'ShoppingBag', category: 'business', description: '动态拉取二手商品列表',
    defaultProps: { pageSize: 10, columns: 2, showPrice: true, showSeller: true, marginTop: 8, marginBottom: 8, marginLeft: 0, marginRight: 0, paddingTop: 8, paddingBottom: 8, borderRadius: 0, bgColor: '#f5f5f5', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'pageSize', label: '每页条数', type: 'slider', min: 5, max: 30, step: 1, default: 10, group: '数据' },
      { key: 'columns', label: '列数', type: 'slider', min: 1, max: 3, step: 1, default: 2, group: '样式' },
      { key: 'showPrice', label: '显示价格', type: 'switch', default: true, group: '显示' },
      { key: 'showSeller', label: '显示卖家', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'party-list', name: '组局列表', icon: 'Flag', category: 'business', description: '动态拉取组局活动列表',
    defaultProps: { pageSize: 10, layout: 'list', showJoinNum: true, showPublisher: true, marginTop: 8, marginBottom: 8, marginLeft: 0, marginRight: 0, paddingTop: 8, paddingBottom: 8, borderRadius: 0, bgColor: '#f5f5f5', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'pageSize', label: '每页条数', type: 'slider', min: 5, max: 30, step: 1, default: 10, group: '数据' },
      { key: 'layout', label: '布局', type: 'select', options: [{ label: '列表', value: 'list' }, { label: '卡片', value: 'card' }], default: 'list', group: '样式' },
      { key: 'showJoinNum', label: '显示参与人数', type: 'switch', default: true, group: '显示' },
      { key: 'showPublisher', label: '显示发起人', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
  {
    type: 'activity-signup-list', name: '活动报名列表', icon: 'Calendar', category: 'business', description: '活动列表+报名状态展示',
    defaultProps: { pageSize: 10, layout: 'card', showState: true, showJoinBtn: true, marginTop: 8, marginBottom: 8, marginLeft: 0, marginRight: 0, paddingTop: 8, paddingBottom: 8, borderRadius: 0, bgColor: '#f5f5f5', borderColor: 'transparent', borderWidth: 0 },
    propsConfig: [
      { key: 'pageSize', label: '每页条数', type: 'slider', min: 5, max: 30, step: 1, default: 10, group: '数据' },
      { key: 'layout', label: '布局', type: 'select', options: [{ label: '卡片', value: 'card' }, { label: '列表', value: 'list' }], default: 'card', group: '样式' },
      { key: 'showState', label: '显示报名状态', type: 'switch', default: true, group: '显示' },
      { key: 'showJoinBtn', label: '显示报名按钮', type: 'switch', default: true, group: '显示' },
      ...commonAdvancedProps,
    ],
  },
]
