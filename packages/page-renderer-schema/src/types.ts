/**
 * 页面编辑器 Block Schema 类型定义
 * 作为 Admin 端和小程序端的 Single Source of Truth
 */

/** 所有支持的组件类型 */
export type BlockType =
  | 'text'
  | 'title'
  | 'button'
  | 'rich-text'
  | 'image'
  | 'carousel'
  | 'video'
  | 'image-group'
  | 'grid'
  | 'divider'
  | 'spacer'
  | 'tabs'
  | 'card'
  | 'flex'
  | 'notice'
  | 'search-bar'
  | 'post-list'
  | 'product-card'
  | 'user-card'
  | 'countdown'
  | 'coupon'
  | 'ranking'
  | 'activity-card'
  | 'float-button'
  | 'html'
  | 'ad-banner'
  | 'step-guide'
  | 'data-stats'
  // utility 组件
  | 'weather'
  | 'progress-bar'
  | 'progress-ring'
  | 'stat-card'
  | 'icon-list'
  | 'contact-card'
  | 'tag-cloud'
  | 'gradient-header'
  | 'qrcode-display'
  // business 组件 — 补齐 19 个缺失业务组件
  | 'errand-list'
  | 'lottery-wheel'
  | 'clock-in-calendar'
  | 'rating-card'
  | 'reward-list'
  | 'exchange-grid'
  | 'wallet-card'
  | 'sign-calendar'
  | 'seven-day-entry'
  | 'vip-card'
  | 'invite-poster'
  | 'schedule-table'
  | 'plate-grid'
  | 'chat-entry'
  | 'ai-chat-entry'
  | 'rider-ranking'
  | 'secondhand-list'
  | 'party-list'
  | 'activity-signup-list'

/** 通用 Block 外层 wrapper props */
export interface WrapperProps {
  marginTop?: number
  marginBottom?: number
  marginLeft?: number
  marginRight?: number
  paddingTop?: number
  paddingBottom?: number
  borderRadius?: number
  bgColor?: string
  borderWidth?: number
  borderColor?: string
  _hidden?: boolean
}

/** 跳转动作配置 */
export interface ActionProps {
  actionType?: 'none' | 'navigate' | 'redirectTo' | 'switchTab' | 'webview' | 'call'
  actionUrl?: string
}

/** 文本组件 */
export interface TextBlockProps extends WrapperProps {
  content?: string
  fontSize?: number
  color?: string
  fontWeight?: string
  textAlign?: string
  lineHeight?: number
  letterSpacing?: number
}

/** 标题组件 */
export interface TitleBlockProps extends WrapperProps {
  content?: string
  fontSize?: number
  color?: string
  fontWeight?: string
  textAlign?: string
  subTitle?: string
  subColor?: string
  showDivider?: boolean
  dividerColor?: string
}

/** 按钮组件 */
export interface ButtonBlockProps extends WrapperProps, ActionProps {
  text?: string
  fullWidth?: boolean
  bgColor?: string
  textColor?: string
  round?: boolean
  fontSize?: number
  bold?: boolean
}

/** 富文本组件 */
export interface RichTextBlockProps extends WrapperProps {
  html?: string
  fontSize?: number
  color?: string
}

/** 图片组件 */
export interface ImageBlockProps extends WrapperProps, ActionProps {
  src?: string
  width?: string
  height?: number
  borderRadius?: number
  mode?: 'aspectFill' | 'aspectFit' | 'center' | 'scaleToFill'
}

/** 轮播图项 */
export interface CarouselItem {
  src: string
  url?: string
}

/** 轮播图组件 */
export interface CarouselBlockProps extends WrapperProps {
  images?: string | CarouselItem[]
  height?: number
  borderRadius?: number
  indicatorDots?: boolean
  autoplay?: boolean
  interval?: number
  circular?: boolean
}

/** 视频组件 */
export interface VideoBlockProps extends WrapperProps {
  src?: string
  poster?: string
  height?: number
  borderRadius?: number
  autoplay?: boolean
  loop?: boolean
  controls?: boolean
}

/** 图片组组件 */
export interface ImageGroupBlockProps extends WrapperProps {
  images?: string | CarouselItem[]
  layout?: 'grid' | 'scroll'
  columns?: number
  gap?: number
  height?: number
  borderRadius?: number
}

/** 宫格导航项 */
export interface GridItem {
  icon: string
  text: string
  url?: string
}

/** 宫格导航组件 */
export interface GridBlockProps extends WrapperProps {
  items?: string | GridItem[]
  columns?: number
  iconSize?: number
  textSize?: number
  textColor?: string
  bgColor?: string
}

/** 分割线组件 */
export interface DividerBlockProps extends WrapperProps {
  height?: number
  color?: string
  margin?: number
  dashed?: boolean
}

/** 间距组件 */
export interface SpacerBlockProps extends WrapperProps {
  height?: number
  bgColor?: string
}

/** 标签页组件 */
export interface TabsBlockProps extends WrapperProps {
  tabs?: string | Array<{ text: string; url?: string }>
  activeColor?: string
  inactiveColor?: string
  bgColor?: string
  type?: 'line' | 'card' | 'pill'
  fixed?: boolean
}

/** 卡片容器组件 */
export interface CardBlockProps extends WrapperProps {
  title?: string
  content?: string
  showTitle?: boolean
  titleColor?: string
  bodyPadding?: number
  shadow?: boolean
}

/** 弹性布局组件 */
export interface FlexBlockProps extends WrapperProps {
  direction?: 'row' | 'column'
  justify?: string
  align?: string
  gap?: number
  children?: string | Array<{ text: string; bgColor?: string }>
}

/** 公告栏组件 */
export interface NoticeBlockProps extends WrapperProps {
  text?: string
  icon?: string
  bgColor?: string
  textColor?: string
  scrollable?: boolean
  speed?: number
}

/** 搜索栏组件 */
export interface SearchBarBlockProps extends WrapperProps {
  placeholder?: string
  bgColor?: string
  textColor?: string
  shape?: 'round' | 'square'
}

/** 帖子列表组件 */
export interface PostListBlockProps extends WrapperProps {
  plateId?: string
  pageSize?: number
  showAuthor?: boolean
  showImage?: boolean
  showStats?: boolean
  bgColor?: string
  layout?: 'list' | 'card'
  sortType?: 'latest' | 'hot'
}

/** 商品卡片组件 */
export interface ProductCardBlockProps extends WrapperProps {
  products?: string | Array<{ title: string; image?: string; price?: number; tag?: string }>
  columns?: number
  showPrice?: boolean
  showTag?: boolean
}

/** 用户卡片组件 */
export interface UserCardBlockProps extends WrapperProps {
  showAvatar?: boolean
  avatarSize?: number
  showNickname?: boolean
  showScore?: boolean
  showLevel?: boolean
  level?: number
  bgColor?: string
}

/** 倒计时组件 */
export interface CountdownBlockProps extends WrapperProps {
  label?: string
  endTime?: string
  fontSize?: number
  bgColor?: string
  textColor?: string
  borderRadius?: number
  paddingTop?: number
}

/** 优惠券组件 */
export interface CouponBlockProps extends WrapperProps {
  amount?: number
  unit?: string
  title?: string
  desc?: string
  bgColor?: string
  textColor?: string
  borderRadius?: number
  expired?: boolean
}

/** 排行榜组件 */
export interface RankingBlockProps extends WrapperProps {
  title?: string
  limit?: number
  showAvatar?: boolean
  showScore?: boolean
  bgColor?: string
  borderRadius?: number
  type?: 'user' | 'post'
}

/** 活动卡片组件 */
export interface ActivityCardBlockProps extends WrapperProps {
  title?: string
  desc?: string
  image?: string
  startTime?: string
  location?: string
  joinCount?: number
  bgColor?: string
  borderRadius?: number
}

/** 悬浮按钮组件 */
export interface FloatButtonBlockProps extends WrapperProps, ActionProps {
  icon?: string
  text?: string
  size?: number
  bgColor?: string
  textColor?: string
  position?: 'bottom-right' | 'bottom-left' | 'top-right' | 'top-left'
  offsetBottom?: number
  offsetSide?: number
}

/** 自定义HTML组件 */
export interface HtmlBlockProps extends WrapperProps {
  html?: string
}

/** 广告位组件 */
export interface AdBannerBlockProps extends WrapperProps, ActionProps {
  src?: string
  height?: number
  borderRadius?: number
}

/** 步骤指引项 */
export interface StepItem {
  title: string
  desc?: string
  icon?: string
}

/** 步骤指引组件 */
export interface StepGuideBlockProps extends WrapperProps {
  steps?: string | StepItem[]
  activeColor?: string
  bgColor?: string
  borderRadius?: number
}

/** 数据统计项 */
export interface StatItem {
  icon: string
  value: string | number
  unit?: string
  label: string
}

/** 数据统计组件 */
export interface DataStatsBlockProps extends WrapperProps {
  stats?: string | StatItem[]
  columns?: number
  bgColor?: string
  borderRadius?: number
}

// ==================== Utility 组件 ====================

/** 天气组件 */
export interface WeatherBlockProps extends WrapperProps {
  city?: string
  temp?: string
  weatherIcon?: string
  weatherDesc?: string
  humidity?: string
  windSpeed?: string
  variant?: 'horizontal' | 'square' | 'compact' | 'glass' | 'detailed'
  tempColor?: string
  tempFontSize?: number
  iconSize?: number
  showHumidity?: boolean
  showWind?: boolean
  gradientFrom?: string
  gradientTo?: string
  glassEffect?: boolean
}

/** 进度条组件 */
export interface ProgressBarBlockProps extends WrapperProps {
  value?: number
  max?: number
  barColor?: string
  barColorTo?: string
  trackColor?: string
  height?: number
  striped?: boolean
  animated?: boolean
  showLabel?: boolean
  labelText?: string
  labelPosition?: 'right' | 'top' | 'inside'
  borderRadius?: number
}

/** 圆环进度组件 */
export interface ProgressRingBlockProps extends WrapperProps {
  value?: number
  max?: number
  size?: number
  strokeWidth?: number
  ringColor?: string
  ringColorTo?: string
  trackColor?: string
  showLabel?: boolean
  labelText?: string
  labelColor?: string
  labelFontSize?: number
}

/** 统计卡片组件 */
export interface StatCardBlockProps extends WrapperProps {
  icon?: string
  label?: string
  value?: string | number
  unit?: string
  trend?: string
  trendType?: 'up' | 'down' | 'none'
  gradientFrom?: string
  gradientTo?: string
  textColor?: string
  iconBg?: string
  layout?: 'horizontal' | 'vertical'
  paddingTop?: number
}

/** 图标列表项 */
export interface IconListItem {
  icon: string
  text: string
  desc?: string
  url?: string
}

/** 图标列表组件 */
export interface IconListBlockProps extends WrapperProps {
  items?: string | IconListItem[]
  showArrow?: boolean
  showDivider?: boolean
  iconBg?: string
  iconColor?: string
  textSize?: number
  descSize?: number
}

/** 联系人卡片组件 */
export interface ContactCardBlockProps extends WrapperProps {
  name?: string
  position?: string
  phone?: string
  email?: string
  address?: string
  avatar?: string
  showCallButton?: boolean
  showEmail?: boolean
  showAddress?: boolean
  gradientFrom?: string
  gradientTo?: string
}

/** 标签云项 */
export interface TagItem {
  text: string
  color?: string
  url?: string
}

/** 标签云组件 */
export interface TagCloudBlockProps extends WrapperProps {
  tags?: string | TagItem[]
  layout?: 'wrap' | 'scroll'
  gap?: number
  tagBg?: string
  tagBorder?: boolean
  tagRadius?: number
  textSize?: number
  paddingTop?: number
}

/** 渐变标题栏组件 */
export interface GradientHeaderBlockProps extends WrapperProps {
  title?: string
  subtitle?: string
  gradientFrom?: string
  gradientTo?: string
  textColor?: string
  titleSize?: number
  subtitleSize?: number
  textAlign?: 'left' | 'center' | 'right'
  height?: number
  showIcon?: boolean
  icon?: string
  iconSize?: number
}

/** 二维码展示组件 */
export interface QrcodeDisplayBlockProps extends WrapperProps {
  title?: string
  desc?: string
  qrContent?: string
  qrSize?: number
  showTitle?: boolean
  showDesc?: boolean
  paddingTop?: number
}

// ==================== Business 组件 Props（补齐 19 个） ====================

/** 跑腿订单列表组件 */
export interface ErrandListBlockProps extends WrapperProps {
  pageSize?: number
  orderKind?: string
  showCost?: boolean
  showPublisher?: boolean
  layout?: 'list' | 'card'
}

/** 抽奖转盘组件 */
export interface LotteryWheelBlockProps extends WrapperProps {
  title?: string
  contentId?: string
  mode?: 'grid' | 'wheel'
  participantCount?: number
  winnerCount?: number
  state?: number
}

/** 打卡日历组件 */
export interface ClockInCalendarBlockProps extends WrapperProps {
  activityId?: string
  continuousDays?: number
  monthView?: boolean
  accentColor?: string
}

/** 评分卡片组件 */
export interface RatingCardBlockProps extends WrapperProps {
  categoryId?: string
  pageSize?: number
  showScore?: boolean
  showCount?: boolean
  columns?: number
}

/** 悬赏任务列表组件 */
export interface RewardListBlockProps extends WrapperProps {
  pageSize?: number
  showAmount?: boolean
  showStatus?: boolean
  layout?: 'list' | 'card'
}

/** 积分兑换商品组件 */
export interface ExchangeGridBlockProps extends WrapperProps {
  pageSize?: number
  columns?: number
  showPrice?: boolean
  showStock?: boolean
}

/** 钱包余额卡片组件 */
export interface WalletCardBlockProps extends WrapperProps {
  showBalance?: boolean
  showIncome?: boolean
  showWithdraw?: boolean
  accentColor?: string
}

/** 签到日历组件 */
export interface SignCalendarBlockProps extends WrapperProps {
  continuousDays?: number
  totalDays?: number
  accentColor?: string
}

/** 七日情侣入口组件 */
export interface SevenDayEntryBlockProps extends WrapperProps {
  batchNum?: string
  title?: string
  desc?: string
  matchState?: number
  accentColor?: string
}

/** 会员卡片组件 */
export interface VipCardBlockProps extends WrapperProps {
  level?: number
  expireTime?: string
  showBenefits?: boolean
  accentColor?: string
}

/** 邀请海报组件 */
export interface InvitePosterBlockProps extends WrapperProps {
  inviteCode?: string
  showQrcode?: boolean
  showShare?: boolean
  accentColor?: string
}

/** 课程表展示组件 */
export interface ScheduleTableBlockProps extends WrapperProps {
  weekStart?: number
  showEmpty?: boolean
  accentColor?: string
}

/** 板块列表组件 */
export interface PlateGridBlockProps extends WrapperProps {
  columns?: number
  showPostNum?: boolean
  showJoinBtn?: boolean
}

/** 私信入口组件 */
export interface ChatEntryBlockProps extends WrapperProps {
  unreadCount?: number
  previewText?: string
  showAvatar?: boolean
}

/** AI聊天入口组件 */
export interface AiChatEntryBlockProps extends WrapperProps {
  title?: string
  desc?: string
  tokenBalance?: number
  accentColor?: string
}

/** 骑手收益排行组件 */
export interface RiderRankingBlockProps extends WrapperProps {
  title?: string
  limit?: number
  showAvatar?: boolean
  showIncome?: boolean
}

/** 二手动态列表组件 */
export interface SecondhandListBlockProps extends WrapperProps {
  pageSize?: number
  columns?: number
  showPrice?: boolean
  showSeller?: boolean
}

/** 组局列表组件 */
export interface PartyListBlockProps extends WrapperProps {
  pageSize?: number
  layout?: 'list' | 'card'
  showJoinNum?: boolean
  showPublisher?: boolean
}

/** 活动报名列表组件 */
export interface ActivitySignupListBlockProps extends WrapperProps {
  pageSize?: number
  layout?: 'card' | 'list'
  showState?: boolean
  showJoinBtn?: boolean
}

/** 通用 Block 数据结构 */
export interface BlockData {
  id: string
  type: BlockType
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  props: WrapperProps & ActionProps & Record<string, any>
}

/**
 * 页面级设置（E1 / P0-4）
 * 全部字段可选：旧 schema 无 settings 节时渲染端回退默认值，天然向后兼容。
 */
export interface PageSettings {
  /** 页面背景色（小程序 .dynamic-page 背景），缺省回退 '#f5f5f5' */
  bgColor?: string
  /** 自定义导航栏标题，缺省使用页面名 */
  navTitle?: string
  /** 页面主题色（V58 DIY）— 渲染端覆盖 --accent 变量，token 化渲染器全局跟随 */
  accentColor?: string
}

/** 页面 Schema 结构 */
export interface PageSchema {
  /** Schema contract version. This is independent from page revision/version. */
  schemaVersion?: number
  /** @deprecated Use schemaVersion for the schema contract version. */
  version?: number
  /** 页面级设置（背景色/导航标题），可选字段，缺省即旧行为 */
  settings?: PageSettings
  blocks: BlockData[]
}
