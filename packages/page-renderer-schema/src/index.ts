/**
 * @feige/page-renderer-schema
 *
 * 页面编辑器共享渲染规范包
 * 作为 Admin 端和小程序端的 Single Source of Truth
 *
 * 使用方式:
 *   import { computeWrapperStyle, toAdminPx, toMiniRpx, BLOCK_DEFAULTS } from '@feige/page-renderer-schema'
 */

// 类型定义
export type {
  BlockType,
  BlockData,
  PageSchema,
  WrapperProps,
  ActionProps,
  TextBlockProps,
  TitleBlockProps,
  ButtonBlockProps,
  RichTextBlockProps,
  ImageBlockProps,
  CarouselItem,
  CarouselBlockProps,
  VideoBlockProps,
  ImageGroupBlockProps,
  GridItem,
  GridBlockProps,
  DividerBlockProps,
  SpacerBlockProps,
  TabsBlockProps,
  CardBlockProps,
  FlexBlockProps,
  NoticeBlockProps,
  SearchBarBlockProps,
  PostListBlockProps,
  ProductCardBlockProps,
  UserCardBlockProps,
  CountdownBlockProps,
  CouponBlockProps,
  RankingBlockProps,
  ActivityCardBlockProps,
  FloatButtonBlockProps,
  HtmlBlockProps,
  AdBannerBlockProps,
  StepItem,
  StepGuideBlockProps,
  StatItem,
  DataStatsBlockProps,
} from './types'

// 默认值
export { BLOCK_DEFAULTS, getBlockDefaults, getProp } from './defaults'

// 单位转换
export {
  ADMIN_SCALE,
  MINI_SCALE,
  toAdminPx,
  toMiniRpx,
  adminNum,
  miniNum,
  verifyConsistency,
  toUnit,
  toNum,
} from './units'
export type { Platform } from './units'

// 样式计算
export {
  computeWrapperStyle,
  computeTextStyle,
  computeImageStyle,
  computeButtonStyle,
  computeDividerStyle,
  computeSpacerStyle,
  computeCardBodyPadding,
  computeNoticeStyle,
  computeSearchBarStyle,
  computeGridStyle,
  computeImageGroupGridStyle,
} from './styles'
export type { StyleObject } from './styles'
