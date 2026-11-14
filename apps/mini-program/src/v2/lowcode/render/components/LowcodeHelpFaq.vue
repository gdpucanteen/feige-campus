/**
 * 低代码帮助 FAQ（2026-11-11）：检索 + 分类筛选 + 手风琴答案 + “就这个问题提问”。
 *
 * 数据来源与原生帮助页同源（`shared/help-faq.ts` 的 12 条 q/a 键），不是另抄一份文案；
 * 管理员也可以在模板里传 `items` 覆盖（用于运营增补），但默认不写任何中文
 * ——所有可见文字都走 `mini.help.*` 四语言词池。
 *
 * “提问”不直接写服务端：抛出带 `question/category` 的动作，由模板动作
 * 跳原生反馈页并预填，保持“低代码只读、写操作回原生”的边界。
 */
<template>
  <view class="lowcode-help-faq" :style="rootStyle" @tap.stop>
    <text v-if="titleText" class="lowcode-help-faq__title" :style="titleStyle">{{ titleText }}</text>

    <view v-if="showSearch" class="lowcode-help-faq__search-wrap">
      <input
        v-model="keyword"
        class="lowcode-help-faq__search"
        :style="searchStyle"
        :placeholder="searchPlaceholderText"
        confirm-type="search"
      />
      <text v-if="keyword.length === 0" class="lowcode-help-faq__search-hint" :style="searchHintStyle">
        {{ searchPlaceholderText }}
      </text>
    </view>

    <view v-if="showCategories" class="lowcode-help-faq__chips">
      <view
        v-for="chip in chips"
        :key="chip.value"
        class="lowcode-help-faq__chip"
        :style="chip.value === category ? activeChipStyle : chipStyle"
        @tap="category = chip.value"
      >
        <text>{{ chip.label }}</text>
      </view>
    </view>

    <view v-if="filtered.length === 0" class="lowcode-help-faq__empty" :style="metaStyle">
      <text>{{ emptyText || t('mini.help.empty') }}</text>
    </view>

    <view v-else class="lowcode-help-faq__list">
      <view
        v-for="item in filtered"
        :key="item.key"
        class="lowcode-help-faq__card"
        :style="cardStyle"
      >
        <view class="lowcode-help-faq__question" @tap="toggle(item.key)">
          <text class="lowcode-help-faq__q" :style="questionStyle">{{ item.question }}</text>
          <text class="lowcode-help-faq__chevron" :style="questionStyle">{{ expanded[item.key] ? '−' : '+' }}</text>
        </view>
        <view v-if="expanded[item.key]" class="lowcode-help-faq__answer">
          <text class="lowcode-help-faq__a" :style="answerStyle">{{ item.answer }}</text>
          <text
            v-if="showAsk"
            class="lowcode-help-faq__ask"
            :style="askStyle"
            @tap.stop="askAbout(item)"
          >{{ askLabel || t('mini.help.askThis') }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, reactive, ref, type CSSProperties } from 'vue'
import { useMiniI18n } from '../../../i18n'
import {
  feedbackCategoryOf,
  HELP_CATEGORY_CHIPS,
  HELP_FAQ_ENTRIES,
  type HelpFaqCategory,
} from '../../../shared/help-faq'

const { t } = useMiniI18n()

interface RawItem {
  id?: unknown
  category?: unknown
  question?: unknown
  answer?: unknown
  questionI18nKey?: unknown
  answerI18nKey?: unknown
}

interface ViewItem {
  key: string
  category: HelpFaqCategory | ''
  question: string
  answer: string
}

const props = withDefaults(
  defineProps<{
    items?: RawItem[]
    title?: string
    titleI18nKey?: string
    searchPlaceholder?: string
    searchPlaceholderI18nKey?: string
    emptyText?: string
    emptyTextI18nKey?: string
    askLabel?: string
    askLabelI18nKey?: string
    askActionId?: string
    showSearch?: boolean
    showCategories?: boolean
    showAsk?: boolean
    titleSize?: number | string
    titleColor?: string
    searchHeight?: number
    searchBackground?: string
    searchBorderWidth?: number
    searchBorderColor?: string
    searchRadius?: number
    searchSize?: number | string
    chipBackground?: string
    chipColor?: string
    chipActiveBackground?: string
    chipActiveColor?: string
    chipRadius?: number
    chipSize?: number | string
    questionSize?: number | string
    questionColor?: string
    answerSize?: number | string
    answerColor?: string
    cardBackground?: string
    cardBorderWidth?: number
    cardBorderColor?: string
    cardRadius?: number
    cardPadding?: number
    metaSize?: number | string
  }>(),
  { items: () => [], showSearch: true, showCategories: true, showAsk: true },
)

const emit = defineEmits<{ (event: 'action', payload: Record<string, unknown>): void }>()

const keyword = ref('')
const category = ref<string>('')
const expanded = reactive<Record<string, boolean>>({})

const textOf = (value: unknown): string => (typeof value === 'string' || typeof value === 'number' ? String(value) : '')

/** 键优先、直填次之；键翻译失败时退回直填值，避免整条变空。 */
function localized(key: unknown, direct: unknown): string {
  const slug = textOf(key)
  if (slug) {
    const translated = t(slug)
    if (translated !== slug) return translated
  }
  return textOf(direct)
}

const searchPlaceholderText = computed(() =>
  localized(props.searchPlaceholderI18nKey, props.searchPlaceholder) || t('mini.help.searchPlaceholder'),
)
const titleText = computed(() => localized(props.titleI18nKey, props.title))

const chips = computed(() => HELP_CATEGORY_CHIPS.map((chip) => ({ value: chip.value, label: t(chip.labelKey) })))

const sourceItems = computed<ViewItem[]>(() => {
  if (props.items.length === 0) {
    return HELP_FAQ_ENTRIES.map((entry) => ({
      key: entry.id,
      category: entry.category,
      question: t(entry.questionKey),
      answer: t(entry.answerKey),
    }))
  }
  return props.items.map((item, index) => ({
    key: textOf(item.id) || `item-${index}`,
    category: textOf(item.category) as HelpFaqCategory | '',
    question: localized(item.questionI18nKey, item.question),
    answer: localized(item.answerI18nKey, item.answer),
  }))
})

const filtered = computed<ViewItem[]>(() => {
  const needle = keyword.value.trim().toLowerCase()
  return sourceItems.value.filter((item) => {
    if (category.value && item.category !== category.value) return false
    if (!needle) return true
    return `${item.question} ${item.answer}`.toLowerCase().includes(needle)
  })
})

function toggle(key: string): void {
  expanded[key] = !expanded[key]
}

function askAbout(item: ViewItem): void {
  if (!props.askActionId) return
  emit('action', {
    actionId: props.askActionId,
    event: 'tap',
    item: { question: item.question, category: feedbackCategoryOf(item.category || 'ACCOUNT') },
  })
}

function fontCss(value: number | string | undefined): string | undefined {
  if (typeof value === 'number') {
    return Number.isFinite(value) && value > 0 ? `calc(${value}rpx * var(--feige-font-scale, 1))` : undefined
  }
  return value || undefined
}

const rootStyle = computed<CSSProperties>(() => ({}))
const titleStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.titleSize) ? { fontSize: fontCss(props.titleSize) } : {}),
  ...(props.titleColor ? { color: props.titleColor } : {}),
}))
const searchStyle = computed<CSSProperties>(() => ({
  ...(props.searchHeight !== undefined ? { height: `${props.searchHeight}rpx` } : {}),
  ...(props.searchBackground ? { background: props.searchBackground } : {}),
  ...(props.searchBorderWidth !== undefined
    ? { border: `${props.searchBorderWidth}rpx solid ${props.searchBorderColor || 'var(--feige-border)'}` }
    : {}),
  ...(props.searchRadius !== undefined ? { borderRadius: `${props.searchRadius}rpx` } : {}),
  ...(fontCss(props.searchSize) ? { fontSize: fontCss(props.searchSize) } : {}),
}))
const searchHintStyle = computed<CSSProperties>(() => ({
  ...(props.searchHeight !== undefined
    ? { lineHeight: `${Math.max(props.searchHeight - 20, 24)}rpx`, top: '10rpx' }
    : {}),
  ...(props.searchSize ? { fontSize: fontCss(props.searchSize) } : {}),
}))
const chipStyle = computed<CSSProperties>(() => ({
  ...(props.chipBackground ? { background: props.chipBackground } : {}),
  ...(props.chipColor ? { color: props.chipColor } : {}),
  ...(props.chipRadius !== undefined ? { borderRadius: `${props.chipRadius}rpx` } : {}),
  ...(fontCss(props.chipSize) ? { fontSize: fontCss(props.chipSize) } : {}),
}))
const activeChipStyle = computed<CSSProperties>(() => ({
  ...(props.chipActiveBackground ? { background: props.chipActiveBackground } : {}),
  ...(props.chipActiveColor ? { color: props.chipActiveColor } : {}),
  ...(props.chipRadius !== undefined ? { borderRadius: `${props.chipRadius}rpx` } : {}),
  ...(fontCss(props.chipSize) ? { fontSize: fontCss(props.chipSize) } : {}),
}))
const questionStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.questionSize) ? { fontSize: fontCss(props.questionSize) } : {}),
  ...(props.questionColor ? { color: props.questionColor } : {}),
}))
const answerStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.answerSize) ? { fontSize: fontCss(props.answerSize) } : {}),
  ...(props.answerColor ? { color: props.answerColor } : {}),
}))
const askStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}),
}))
const metaStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}),
}))
const cardStyle = computed<CSSProperties>(() => ({
  ...(props.cardBackground ? { background: props.cardBackground } : {}),
  ...(props.cardBorderWidth !== undefined
    ? { border: `${props.cardBorderWidth}rpx solid ${props.cardBorderColor || 'var(--feige-divider-color)'}` }
    : {}),
  ...(props.cardRadius !== undefined ? { borderRadius: `${props.cardRadius}rpx` } : {}),
  ...(props.cardPadding !== undefined ? { padding: `${props.cardPadding}rpx` } : {}),
}))
</script>

<style>
.lowcode-help-faq { display: flex; flex-direction: column; gap: 14rpx; }
.lowcode-help-faq__title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-help-faq__search-wrap { position: relative; }
.lowcode-help-faq__search {
  width: 100%; height: 84rpx; padding: 0 28rpx; box-sizing: border-box;
  border-radius: var(--feige-radius-full); background: var(--feige-field-bg);
  font-size: calc(28rpx * var(--feige-font-scale, 1));
  /* 可见占位只由 __search-hint 画，原生 placeholder 透明，免得聚焦后叠字 */
  &::placeholder { color: transparent; }
}
.lowcode-help-faq__search-hint {
  position: absolute; left: 28rpx; top: 20rpx; font-size: calc(28rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary); line-height: 44rpx; pointer-events: none;
}
.lowcode-help-faq__chips { display: flex; flex-wrap: wrap; gap: 12rpx; }
.lowcode-help-faq__chip {
  padding: 10rpx 24rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface);
  color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1));
}
.lowcode-help-faq__list { display: flex; flex-direction: column; gap: 12rpx; }
.lowcode-help-faq__card { border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.lowcode-help-faq__question { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: 20rpx 0; }
.lowcode-help-faq__q { flex: 1; font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.lowcode-help-faq__chevron { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.lowcode-help-faq__answer { display: flex; flex-direction: column; gap: 12rpx; padding: 0 0 20rpx; }
.lowcode-help-faq__a { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.65; white-space: pre-wrap; }
.lowcode-help-faq__ask { align-self: flex-start; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
.lowcode-help-faq__empty { padding: 40rpx; text-align: center; color: var(--feige-text-tertiary); }
</style>
