<template>
  <view v-if="items.length > 0" class="lowcode-data-list">
    <view
      v-for="(item, index) in items"
      :key="String(item.id ?? index)"
      class="lowcode-data-list__item"
      :class="{ 'lowcode-data-list__item--card': itemLayout === 'card', 'lowcode-data-list__item--divider': showDivider && index < items.length - 1, 'lowcode-data-list__item--tappable': clickable }"
      :style="cardItemStyle"
      :aria-role="clickable ? 'button' : undefined"
      @tap.stop="onRowTap(item)"
    >
      <text v-if="titleOf(item)" class="lowcode-data-list__title" :style="titleStyle">{{ titleOf(item) }}</text>
      <text v-if="descriptionOf(item)" class="lowcode-data-list__description" :style="descriptionStyle">{{ descriptionOf(item) }}</text>
      <!-- 价格行：优先契约分字段 priceAmountMinor，其次 priceAmount/price（元）；成色/状态行紧随价格，均按条目逐条计算 -->
      <text v-if="priceOf(item)" class="lowcode-data-list__price" :style="priceStyle">{{ priceOf(item) }}</text>
      <text v-if="statusOf(item)" class="lowcode-data-list__status" :style="statusStyle">{{ statusOf(item) }}</text>
    </view>
  </view>
  <view v-else class="lowcode-data-list__empty" :style="emptyStyle"><text>{{ props.emptyText || t('mini.lowcode.emptyData') }}</text></view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, type CSSProperties } from 'vue'
import { useMiniI18n } from '../../../i18n'
import { formatPrice } from '../format-amount'

const { t } = useMiniI18n()
type Item = Record<string, unknown>

const props = withDefaults(
  defineProps<{
    itemLayout?: 'plain' | 'card'
    showDivider?: boolean
    items?: Item[]
    /** 节点级样式（编辑器写入 node.style 或 props，行内 > class，保证运行时真实生效） */
    titleSize?: number | string
    titleColor?: string
    titleWeight?: number | string
    descriptionSize?: number | string
    descriptionColor?: string
    priceSize?: number | string
    priceColor?: string
    priceWeight?: number | string
    statusSize?: number | string
    statusColor?: string
    cardRadius?: number
    cardPadding?: number
    cardBackground?: string
    /** 节点 style 的边框落到真实卡面（卡片布局时）。 */
    cardBorderWidth?: number
    cardBorderColor?: string
    /** 无数据空态文案；未设置走 i18n 默认文案（搜索页可配成“输入关键词开始搜索”）。 */
    emptyText?: string
    /** 节点配置了 tap 动作时为 true：整行可点击，点击上抛该行原始数据（供 item 参数解析）。 */
    clickable?: boolean
  }>(),
  { itemLayout: 'plain', showDivider: false, items: () => [], clickable: false },
)

const emit = defineEmits<{
  (e: 'item-tap', item: Item): void
}>()

function onRowTap(item: Item): void {
  if (!props.clickable) return
  emit('item-tap', item)
}

const CONDITION_LABEL_KEYS: Record<string, string> = {
  NEW: 'mini.lowcode.conditionNew',
  LIKE_NEW: 'mini.lowcode.conditionLikeNew',
  GOOD: 'mini.lowcode.conditionGood',
  FAIR: 'mini.lowcode.conditionFair',
  BROKEN: 'mini.lowcode.conditionBroken',
}

/** 字号归一化：数字按 schema 约定换算 calc(rpx × 字体缩放)；字符串（calc()）原样透传。 */
function fontCss(value: number | string | undefined): string | undefined {
  if (typeof value === 'number') return Number.isFinite(value) && value > 0 ? `calc(${rpxLength(value)} * var(--feige-font-scale, 1))` : undefined
  return value || undefined
}
/** 字重归一化：数字直接转字符串；字符串原样透传。 */
function weightCss(value: number | string | undefined): string | undefined {
  if (typeof value === 'number') return String(value)
  return value || undefined
}

function textOf(item: Item, key: string): string {
  const value = item[key]
  return typeof value === 'string' || typeof value === 'number' ? String(value) : ''
}
function titleOf(item: Item): string {
  return textOf(item, 'title')
    || textOf(item, 'name')
    || textOf(item, 'pointName')
    || textOf(item, 'peerHandle')
    || textOf(item, 'handle')
    || textOf(item, 'body')
    || t('mini.lowcode.projectFallback', { index: 1 })
}
function descriptionOf(item: Item): string {
  return textOf(item, 'description')
    || textOf(item, 'content')
    || textOf(item, 'lastMessagePreview')
    || textOf(item, 'excerpt')
    || textOf(item, 'snippet')
    || textOf(item, 'doorDetail')
    || textOf(item, 'phoneMasked')
}
/** 价格渲染（逐条）：契约分字段 / 元字段 / 编辑器示例数字字段，统一 ¥x.xx；无有效值返回空串。 */
function priceOf(item: Item): string {
  return formatPrice(item.priceAmountMinor, item.priceAmount ?? item.price)
}
/** 成色/状态文案（逐条）：conditionLevel 枚举走 i18n，其他状态原样显示。 */
function statusOf(item: Item): string {
  const raw = textOf(item, 'conditionLevel') || textOf(item, 'status')
  if (!raw) return ''
  const key = CONDITION_LABEL_KEYS[raw.toUpperCase()] ?? null
  return key ? t(key) : raw
}
const cardItemStyle = computed<CSSProperties>(() => {
  if (props.itemLayout !== 'card') return {}
  const style: CSSProperties = {}
  if (props.cardRadius !== undefined) style.borderRadius = `${rpxLength(props.cardRadius)}`
  if (props.cardPadding !== undefined) style.padding = `${rpxLength(props.cardPadding)}`
  if (props.cardBackground) style.background = props.cardBackground
  if (props.cardBorderWidth !== undefined && props.cardBorderWidth > 0) {
    style.border = `${rpxLength(props.cardBorderWidth)} solid ${props.cardBorderColor || 'var(--feige-border)'}`
  }
  return style
})
const titleStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.titleSize) ? { fontSize: fontCss(props.titleSize) } : {}),
  ...(props.titleColor ? { color: props.titleColor } : {}),
  ...(weightCss(props.titleWeight) ? { fontWeight: weightCss(props.titleWeight) } : {}),
}))
const descriptionStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.descriptionSize) ? { fontSize: fontCss(props.descriptionSize) } : {}),
  ...(props.descriptionColor ? { color: props.descriptionColor } : {}),
}))
const priceStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.priceSize) ? { fontSize: fontCss(props.priceSize) } : {}),
  ...(props.priceColor ? { color: props.priceColor } : {}),
  ...(weightCss(props.priceWeight) ? { fontWeight: weightCss(props.priceWeight) } : {}),
}))
const statusStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.statusSize) ? { fontSize: fontCss(props.statusSize) } : {}),
  ...(props.statusColor ? { color: props.statusColor } : {}),
}))
const emptyStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.descriptionSize) ? { fontSize: fontCss(props.descriptionSize) } : {}),
  ...(props.descriptionColor ? { color: props.descriptionColor } : {}),
}))
</script>

<style>
.lowcode-data-list { display: flex; flex-direction: column; gap: 16rpx; }
.lowcode-data-list__item { display: flex; flex-direction: column; gap: 6rpx; padding: 12rpx 0; }
.lowcode-data-list__item--card { padding: var(--feige-card-pad); border-radius: var(--feige-radius-md); background: var(--feige-surface); box-shadow: var(--feige-shadow-soft); }
.lowcode-data-list__item--divider { border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.lowcode-data-list__item--tappable { cursor: pointer; }
.lowcode-data-list__title {
  font-size: calc(32rpx * var(--feige-font-scale, 1));
  font-weight: 700;
  color: var(--feige-text);
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  word-break: break-word;
}
.lowcode-data-list__description {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-secondary);
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  word-break: break-word;
}
.lowcode-data-list__price { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-danger-text); font-variant-numeric: tabular-nums; }
.lowcode-data-list__status { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
.lowcode-data-list__empty { padding: 32rpx; text-align: center; color: var(--feige-text-tertiary); }
</style>
