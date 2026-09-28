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
  PageSettings,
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
  // Utility 组件
  WeatherBlockProps,
  ProgressBarBlockProps,
  ProgressRingBlockProps,
  StatCardBlockProps,
  IconListItem,
  IconListBlockProps,
  ContactCardBlockProps,
  TagItem,
  TagCloudBlockProps,
  GradientHeaderBlockProps,
  QrcodeDisplayBlockProps,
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

// Runtime schema validation and one-time legacy normalization
export {
  CURRENT_SCHEMA_VERSION,
  MAX_SCHEMA_BYTES,
  MAX_BLOCKS,
  MAX_NESTING_DEPTH,
  normalizeLegacySchema,
  parsePageSchema,
  validateActionUrl,
} from './validation'
export type { SchemaIssue, SchemaParseResult } from './validation'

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
  computeTabsContainerStyle,
  computeTabItemStyle,
  // Utility 组件样式
  computeWeatherStyle,
  computeProgressBarStyle,
  computeProgressRingStyle,
  computeProgressRingInnerStyle,
  computeStatCardStyle,
  computeTagStyle,
  computeFloatButtonStyle,
} from './styles'
export type { StyleObject } from './styles'


export {
  PREVIEW_CHANNEL_NAME,
  canUsePreviewChannel,
  createPreviewChannel,
  isPreviewDocumentMessage,
} from './preview-channel'
export type { PreviewDocumentMessage, PreviewTheme } from './preview-channel'
