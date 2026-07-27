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
  tabs?: string | Array<{ text: string }>
  activeColor?: string
  inactiveColor?: string
  bgColor?: string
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
  targetTime?: string
  fontSize?: number
  bgColor?: string
  textColor?: string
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
  position?: string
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

/** 通用 Block 数据结构 */
export interface BlockData {
  id: string
  type: BlockType
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  props: WrapperProps & ActionProps & Record<string, any>
}

/** 页面 Schema 结构 */
export interface PageSchema {
  version?: number
  blocks: BlockData[]
}
