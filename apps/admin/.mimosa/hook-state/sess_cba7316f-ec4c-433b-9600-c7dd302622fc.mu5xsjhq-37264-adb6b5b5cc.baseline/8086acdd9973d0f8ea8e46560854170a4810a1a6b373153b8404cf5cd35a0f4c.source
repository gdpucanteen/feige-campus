/**
 * Admin 画布渲染器注册表（P0-8 渲染树收敛）
 * 与小程序端 renderers/rendererMap.ts 一一对应；样式计算统一走
 * @feige/page-renderer-schema 的 compute*Style(props, 'admin')。
 */
import type { Component } from 'vue'
import TextBlock from './TextBlock.vue'
import TitleBlock from './TitleBlock.vue'
import ButtonBlock from './ButtonBlock.vue'
import RichTextBlock from './RichTextBlock.vue'
import ImageBlock from './ImageBlock.vue'
import CarouselBlock from './CarouselBlock.vue'
import VideoBlock from './VideoBlock.vue'
import ImageGroupBlock from './ImageGroupBlock.vue'
import GridBlock from './GridBlock.vue'
import DividerBlock from './DividerBlock.vue'
import SpacerBlock from './SpacerBlock.vue'
import TabsBlock from './TabsBlock.vue'
import CardBlock from './CardBlock.vue'
import FlexBlock from './FlexBlock.vue'
import NoticeBlock from './NoticeBlock.vue'
import SearchBarBlock from './SearchBarBlock.vue'
import PostListBlock from './PostListBlock.vue'
import ProductCardBlock from './ProductCardBlock.vue'
import UserCardBlock from './UserCardBlock.vue'
import CountdownBlock from './CountdownBlock.vue'
import CouponBlock from './CouponBlock.vue'
import RankingBlock from './RankingBlock.vue'
import ActivityCardBlock from './ActivityCardBlock.vue'
import FloatButtonBlock from './FloatButtonBlock.vue'
import HtmlBlock from './HtmlBlock.vue'
import AdBannerBlock from './AdBannerBlock.vue'
import StepGuideBlock from './StepGuideBlock.vue'
import DataStatsBlock from './DataStatsBlock.vue'
import WeatherBlock from './WeatherBlock.vue'
import ProgressBarBlock from './ProgressBarBlock.vue'
import ProgressRingBlock from './ProgressRingBlock.vue'
import StatCardBlock from './StatCardBlock.vue'
import IconListBlock from './IconListBlock.vue'
import ContactCardBlock from './ContactCardBlock.vue'
import TagCloudBlock from './TagCloudBlock.vue'
import GradientHeaderBlock from './GradientHeaderBlock.vue'
import QrcodeDisplayBlock from './QrcodeDisplayBlock.vue'
import ErrandListBlock from './ErrandListBlock.vue'
import LotteryWheelBlock from './LotteryWheelBlock.vue'
import ClockInCalendarBlock from './ClockInCalendarBlock.vue'
import RatingCardBlock from './RatingCardBlock.vue'
import RewardListBlock from './RewardListBlock.vue'
import ExchangeGridBlock from './ExchangeGridBlock.vue'
import WalletCardBlock from './WalletCardBlock.vue'
import SignCalendarBlock from './SignCalendarBlock.vue'
import SevenDayEntryBlock from './SevenDayEntryBlock.vue'
import VipCardBlock from './VipCardBlock.vue'
import InvitePosterBlock from './InvitePosterBlock.vue'
import ScheduleTableBlock from './ScheduleTableBlock.vue'
import PlateGridBlock from './PlateGridBlock.vue'
import ChatEntryBlock from './ChatEntryBlock.vue'
import AiChatEntryBlock from './AiChatEntryBlock.vue'
import RiderRankingBlock from './RiderRankingBlock.vue'
import SecondhandListBlock from './SecondhandListBlock.vue'
import PartyListBlock from './PartyListBlock.vue'
import ActivitySignupListBlock from './ActivitySignupListBlock.vue'

export const blockRendererMap: Record<string, Component> = {
  text: TextBlock,
  title: TitleBlock,
  button: ButtonBlock,
  'rich-text': RichTextBlock,
  image: ImageBlock,
  carousel: CarouselBlock,
  video: VideoBlock,
  'image-group': ImageGroupBlock,
  grid: GridBlock,
  divider: DividerBlock,
  spacer: SpacerBlock,
  tabs: TabsBlock,
  card: CardBlock,
  flex: FlexBlock,
  notice: NoticeBlock,
  'search-bar': SearchBarBlock,
  'post-list': PostListBlock,
  'product-card': ProductCardBlock,
  'user-card': UserCardBlock,
  countdown: CountdownBlock,
  coupon: CouponBlock,
  ranking: RankingBlock,
  'activity-card': ActivityCardBlock,
  'float-button': FloatButtonBlock,
  html: HtmlBlock,
  'ad-banner': AdBannerBlock,
  'step-guide': StepGuideBlock,
  'data-stats': DataStatsBlock,
  weather: WeatherBlock,
  'progress-bar': ProgressBarBlock,
  'progress-ring': ProgressRingBlock,
  'stat-card': StatCardBlock,
  'icon-list': IconListBlock,
  'contact-card': ContactCardBlock,
  'tag-cloud': TagCloudBlock,
  'gradient-header': GradientHeaderBlock,
  'qrcode-display': QrcodeDisplayBlock,
  'errand-list': ErrandListBlock,
  'lottery-wheel': LotteryWheelBlock,
  'clock-in-calendar': ClockInCalendarBlock,
  'rating-card': RatingCardBlock,
  'reward-list': RewardListBlock,
  'exchange-grid': ExchangeGridBlock,
  'wallet-card': WalletCardBlock,
  'sign-calendar': SignCalendarBlock,
  'seven-day-entry': SevenDayEntryBlock,
  'vip-card': VipCardBlock,
  'invite-poster': InvitePosterBlock,
  'schedule-table': ScheduleTableBlock,
  'plate-grid': PlateGridBlock,
  'chat-entry': ChatEntryBlock,
  'ai-chat-entry': AiChatEntryBlock,
  'rider-ranking': RiderRankingBlock,
  'secondhand-list': SecondhandListBlock,
  'party-list': PartyListBlock,
  'activity-signup-list': ActivitySignupListBlock,
}

export const getBlockRenderer = (type: string): Component | undefined => blockRendererMap[type]
