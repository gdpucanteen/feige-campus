<template>
  <view class="lowcode-feedback-thread" :style="listStyle">
    <text v-if="title" class="lowcode-feedback-thread__title" :style="titleStyle">{{ title }}</text>
    <view v-if="items.length === 0" class="lowcode-feedback-thread__empty" :style="metaStyle">
      <text>{{ emptyText || t('mini.feedback.historyEmpty') }}</text>
    </view>
    <view v-else class="lowcode-feedback-thread__items">
      <view v-for="(item, index) in items" :key="String(item.id ?? index)" class="lowcode-feedback-thread__row">
        <view class="lowcode-feedback-thread__head">
          <text v-if="categoryOf(item)" class="lowcode-feedback-thread__category" :style="categoryStyle">{{ categoryOf(item) }}</text>
          <text class="lowcode-feedback-thread__state" :style="stateStyle">{{ stateOf(item) }}</text>
        </view>
        <text class="lowcode-feedback-thread__content" :style="contentStyle">{{ textOf(item, 'content') }}</text>
        <text class="lowcode-feedback-thread__when" :style="metaStyle">{{ whenOf(item, 'createdAt') }}</text>
        <view v-if="textOf(item, 'reply')" class="lowcode-feedback-thread__reply" :style="replyBoxStyle">
          <text class="lowcode-feedback-thread__reply-label" :style="metaStyle">{{ replyLabel || t('mini.feedback.replyLabel') }}</text>
          <text class="lowcode-feedback-thread__reply-text" :style="contentStyle">{{ textOf(item, 'reply') }}</text>
          <text v-if="textOf(item, 'repliedAt')" class="lowcode-feedback-thread__when" :style="metaStyle">{{ whenOf(item, 'repliedAt') }}</text>
        </view>
        <text v-else class="lowcode-feedback-thread__when" :style="metaStyle">{{ noReplyText || t('mini.feedback.noReply') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, type CSSProperties } from 'vue'
import { useMiniI18n } from '../../../i18n'

const { t } = useMiniI18n()
type Item = Record<string, unknown>

const props = withDefaults(
  defineProps<{
    items?: Item[]
    title?: string
    emptyText?: string
    replyLabel?: string
    noReplyText?: string
    titleSize?: number | string
    titleColor?: string
    metaSize?: number | string
    contentSize?: number | string
    contentColor?: string
    cardRadius?: number
    cardPadding?: number
    cardBackground?: string
    replyBackground?: string
  }>(),
  { items: () => [] },
)

const textOf = (item: Item, key: string): string => {
  const value = item[key]
  return typeof value === 'string' || typeof value === 'number' ? String(value) : ''
}

/** 分类枚举与原生反馈页同源；不认识的枚举保留原值，不静默变空。 */
function categoryOf(item: Item): string {
  const category = textOf(item, 'category')
  if (!category) return ''
  const keys: Record<string, string> = {
    BUG: 'mini.enums.data.bug',
    SUGGESTION: 'mini.tpl.suggestion',
    ABUSE: 'mini.tpl.violation-report',
    PAYMENT: 'mini.enums.data.payment-issue',
    OTHER: 'mini.enums.data.other',
  }
  const key = keys[category]
  if (!key) return category
  const translated = t(key)
  return translated === key ? category : translated
}

/** 状态机三态与原生反馈页一致；未知状态原样露出。 */
function stateOf(item: Item): string {
  const state = textOf(item, 'state')
  const keys: Record<string, string> = {
    OPEN: 'mini.enums.data.accepted',
    HANDLING: 'mini.enums.data.processing',
    CLOSED: 'mini.enums.data.closed',
  }
  const key = keys[state]
  if (!key) return state
  const translated = t(key)
  return translated === key ? state : translated
}

/** 非法/缺失时间不伪造“刚刚”，有值才格式化；无值返回空串。 */
function whenOf(item: Item, key: string): string {
  const raw = textOf(item, key)
  if (!raw) return ''
  const parsed = new Date(raw)
  if (Number.isNaN(parsed.getTime())) return raw
  const pad = (value: number): string => String(value).padStart(2, '0')
  return `${parsed.getFullYear()}-${pad(parsed.getMonth() + 1)}-${pad(parsed.getDate())} ${pad(parsed.getHours())}:${pad(parsed.getMinutes())}`
}

function fontCss(value: number | string | undefined): string | undefined {
  if (typeof value === 'number') return Number.isFinite(value) && value > 0 ? `calc(${rpxLength(value)} * var(--feige-font-scale, 1))` : undefined
  return value || undefined
}

const listStyle = computed<CSSProperties>(() => {
  const style: CSSProperties = {}
  if (props.cardRadius !== undefined) style.borderRadius = `${rpxLength(props.cardRadius)}`
  if (props.cardPadding !== undefined) style.padding = `${rpxLength(props.cardPadding)}`
  if (props.cardBackground) style.background = props.cardBackground
  return style
})
const titleStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.titleSize) ? { fontSize: fontCss(props.titleSize) } : {}),
  ...(props.titleColor ? { color: props.titleColor } : {}),
}))
const categoryStyle = computed<CSSProperties>(() => ({ ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}) }))
const stateStyle = computed<CSSProperties>(() => ({ ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}) }))
const contentStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.contentSize) ? { fontSize: fontCss(props.contentSize) } : {}),
  ...(props.contentColor ? { color: props.contentColor } : {}),
}))
const metaStyle = computed<CSSProperties>(() => ({ ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}) }))
const replyBoxStyle = computed<CSSProperties>(() => (props.replyBackground ? { background: props.replyBackground } : {}))
</script>

<style>
.lowcode-feedback-thread { display: flex; flex-direction: column; gap: 12rpx; }
.lowcode-feedback-thread__title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-feedback-thread__items { display: flex; flex-direction: column; }
.lowcode-feedback-thread__row { display: flex; flex-direction: column; gap: 10rpx; padding: 18rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.lowcode-feedback-thread__row:last-child { border-bottom: 0; }
.lowcode-feedback-thread__head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.lowcode-feedback-thread__category { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.lowcode-feedback-thread__state { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-warning); }
.lowcode-feedback-thread__content { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); white-space: pre-wrap; word-break: break-word; }
.lowcode-feedback-thread__when { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.lowcode-feedback-thread__reply { display: flex; flex-direction: column; gap: 6rpx; padding: 16rpx; border-radius: var(--feige-radius-sm); background: var(--feige-surface); }
.lowcode-feedback-thread__reply-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
.lowcode-feedback-thread__reply-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); white-space: pre-wrap; word-break: break-word; }
.lowcode-feedback-thread__empty { padding: 32rpx; text-align: center; color: var(--feige-text-tertiary); }
</style>
