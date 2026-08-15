/**
 * 渲染器组件映射表
 *
 * F-1: 将原 951 行 v-if/v-else-if 链重构为组件映射表模式
 * 每个组件独立文件，使用 defineAsyncComponent 按需加载
 *
 * F-9/M13: 共 36 种 BlockType + 1 个 UnknownBlock = 37 个渲染器组件
 * （47 组件 = 36 BlockType 渲染器 + Weather 4 变体 + Ranking 2 变体 + ProgressBar 3 labelPosition + ProgressRing 内外环 + StatCard 2 layout + 其他子变体）
 */
import { defineAsyncComponent, type Component } from 'vue'
import type { BlockType } from '@feige/page-renderer-schema'

const rendererMap: Partial<Record<BlockType, Component>> = {
  'text': defineAsyncComponent(() => import('./TextBlock.vue')),
  'title': defineAsyncComponent(() => import('./TitleBlock.vue')),
  'button': defineAsyncComponent(() => import('./ButtonBlock.vue')),
  'rich-text': defineAsyncComponent(() => import('./RichTextBlock.vue')),
  'image': defineAsyncComponent(() => import('./ImageBlock.vue')),
  'carousel': defineAsyncComponent(() => import('./CarouselBlock.vue')),
  'video': defineAsyncComponent(() => import('./VideoBlock.vue')),
  'image-group': defineAsyncComponent(() => import('./ImageGroupBlock.vue')),
  'grid': defineAsyncComponent(() => import('./GridBlock.vue')),
  'divider': defineAsyncComponent(() => import('./DividerBlock.vue')),
  'spacer': defineAsyncComponent(() => import('./SpacerBlock.vue')),
  'tabs': defineAsyncComponent(() => import('./TabsBlock.vue')),
  'card': defineAsyncComponent(() => import('./CardBlock.vue')),
  'flex': defineAsyncComponent(() => import('./FlexBlock.vue')),
  'notice': defineAsyncComponent(() => import('./NoticeBlock.vue')),
  'search-bar': defineAsyncComponent(() => import('./SearchBarBlock.vue')),
  'post-list': defineAsyncComponent(() => import('./PostListBlock.vue')),
  'product-card': defineAsyncComponent(() => import('./ProductCardBlock.vue')),
  'user-card': defineAsyncComponent(() => import('./UserCardBlock.vue')),
  'countdown': defineAsyncComponent(() => import('./CountdownBlock.vue')),
  'coupon': defineAsyncComponent(() => import('./CouponBlock.vue')),
  'ranking': defineAsyncComponent(() => import('./RankingBlock.vue')),
  'activity-card': defineAsyncComponent(() => import('./ActivityCardBlock.vue')),
  'float-button': defineAsyncComponent(() => import('./FloatButtonBlock.vue')),
  'html': defineAsyncComponent(() => import('./HtmlBlock.vue')),
  'ad-banner': defineAsyncComponent(() => import('./AdBannerBlock.vue')),
  'step-guide': defineAsyncComponent(() => import('./StepGuideBlock.vue')),
  'data-stats': defineAsyncComponent(() => import('./DataStatsBlock.vue')),
  'weather': defineAsyncComponent(() => import('./WeatherBlock.vue')),
  'progress-bar': defineAsyncComponent(() => import('./ProgressBarBlock.vue')),
  'progress-ring': defineAsyncComponent(() => import('./ProgressRingBlock.vue')),
  'stat-card': defineAsyncComponent(() => import('./StatCardBlock.vue')),
  'icon-list': defineAsyncComponent(() => import('./IconListBlock.vue')),
  'contact-card': defineAsyncComponent(() => import('./ContactCardBlock.vue')),
  'tag-cloud': defineAsyncComponent(() => import('./TagCloudBlock.vue')),
  'gradient-header': defineAsyncComponent(() => import('./GradientHeaderBlock.vue')),
  'qrcode-display': defineAsyncComponent(() => import('./QrcodeDisplayBlock.vue')),
  // P0-3: 补齐 19 个缺失业务渲染器
  'errand-list': defineAsyncComponent(() => import('./ErrandListBlock.vue')),
  'lottery-wheel': defineAsyncComponent(() => import('./LotteryWheelBlock.vue')),
  'clock-in-calendar': defineAsyncComponent(() => import('./ClockInCalendarBlock.vue')),
  'rating-card': defineAsyncComponent(() => import('./RatingCardBlock.vue')),
  'reward-list': defineAsyncComponent(() => import('./RewardListBlock.vue')),
  'exchange-grid': defineAsyncComponent(() => import('./ExchangeGridBlock.vue')),
  'wallet-card': defineAsyncComponent(() => import('./WalletCardBlock.vue')),
  'sign-calendar': defineAsyncComponent(() => import('./SignCalendarBlock.vue')),
  'seven-day-entry': defineAsyncComponent(() => import('./SevenDayEntryBlock.vue')),
  'vip-card': defineAsyncComponent(() => import('./VipCardBlock.vue')),
  'invite-poster': defineAsyncComponent(() => import('./InvitePosterBlock.vue')),
  'schedule-table': defineAsyncComponent(() => import('./ScheduleTableBlock.vue')),
  'plate-grid': defineAsyncComponent(() => import('./PlateGridBlock.vue')),
  'chat-entry': defineAsyncComponent(() => import('./ChatEntryBlock.vue')),
  'ai-chat-entry': defineAsyncComponent(() => import('./AiChatEntryBlock.vue')),
  'rider-ranking': defineAsyncComponent(() => import('./RiderRankingBlock.vue')),
  'secondhand-list': defineAsyncComponent(() => import('./SecondhandListBlock.vue')),
  'party-list': defineAsyncComponent(() => import('./PartyListBlock.vue')),
  'activity-signup-list': defineAsyncComponent(() => import('./ActivitySignupListBlock.vue')),
}

/** 未知组件 fallback 渲染器 */
const UnknownBlock = defineAsyncComponent(() => import('./UnknownBlock.vue'))

/**
 * 根据 block.type 获取对应的渲染器组件
 */
export function getRenderer(type: string): Component {
  return rendererMap[type as BlockType] || UnknownBlock
}

/**
 * 获取所有已注册的渲染器类型
 */
export function getRegisteredTypes(): string[] {
  return Object.keys(rendererMap)
}

export default rendererMap
