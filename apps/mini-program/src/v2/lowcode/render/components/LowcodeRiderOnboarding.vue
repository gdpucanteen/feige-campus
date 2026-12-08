/**
 * 低代码骑手入驻卡片（2026-11-11，第 30 套整页）。
 *
 * 只读展示真实骑手事实：资格评估（可接单/待审核/驳回原因/材料清单/评估时刻）、
 * 我的骑手档案（状态/服务区域/在线/已完成/更新时间）、今日·近 7 天·近 30 天收益。
 * 数据来自 `ds-rider-profile` / `ds-rider-eligibility` / `ds-rider-earnings`
 * 三个 GET 端点，不是端上假数据。
 *
 * 边界：材料上传、规则培训考试、条款勾选、档案编辑全部回原生页——低代码没有这些写动作；
 * 卡片只抛一个“去原生入驻页处理”的动作，不复制第二套入驻状态机，也不伪造不可用的按钮。
 */
<template>
  <view class="lowcode-rider-onboarding" @tap.stop>
    <text v-if="showTitle && titleText" class="lowcode-rider-onboarding__title" :style="titleStyle">{{ titleText }}</text>

    <view v-if="!hasAnyData" class="lowcode-rider-onboarding__empty-card">
      <text class="lowcode-rider-onboarding__empty" :style="metaStyle">
        {{ emptyText || t('mini.riderOnboarding.noProfile') }}
      </text>
    </view>

    <view v-else class="lowcode-rider-onboarding__card" :style="cardStyle" @tap.stop="open">
      <template v-if="showEligibility && hasEligibility">
        <text class="lowcode-rider-onboarding__section" :style="metaStyle">
          {{ t('mini.riderOnboarding.sectionQualification') }}
        </text>
        <text class="lowcode-rider-onboarding__state" :style="metaStyle">{{ qualificationText }}</text>
        <text v-if="deniedReasonText" class="lowcode-rider-onboarding__meta" :style="metaStyle">
          {{ t('mini.riderOnboarding.deniedReasonPrefix') }}{{ deniedReasonText }}
        </text>
        <text v-if="deniedReasonText" class="lowcode-rider-onboarding__meta" :style="metaStyle">
          {{ t('mini.riderOnboarding.deniedHint') }}
        </text>
        <text
          v-for="reason in reasonTexts"
          :key="reason"
          class="lowcode-rider-onboarding__meta"
          :style="metaStyle"
        >{{ reason }}</text>
        <text v-if="showDocuments && requiredText" class="lowcode-rider-onboarding__meta" :style="metaStyle">
          {{ t('mini.riderOnboarding.requiredDocsPrefix') }}{{ requiredText }}
        </text>
        <text v-if="showDocuments && submittedText" class="lowcode-rider-onboarding__meta" :style="metaStyle">
          {{ t('mini.riderOnboarding.submittedDocsPrefix') }}{{ submittedText }}
        </text>
        <text v-if="showTimes && evaluatedText" class="lowcode-rider-onboarding__meta" :style="metaStyle">
          {{ t('mini.riderOnboarding.evaluatedAtPrefix') }}{{ evaluatedText }}
        </text>
      </template>

      <template v-if="showProfile && hasProfile">
        <text class="lowcode-rider-onboarding__section" :style="metaStyle">
          {{ t('mini.tpl.my-rider-profile') }}
        </text>
        <text class="lowcode-rider-onboarding__state" :style="metaStyle">{{ stateText }}</text>
        <text class="lowcode-rider-onboarding__meta" :style="metaStyle">
          {{ t('mini.tpl.service-areas') }}{{ serviceAreasText || t('mini.common.notSet') }}
        </text>
        <text class="lowcode-rider-onboarding__meta" :style="metaStyle">
          {{ t('mini.tpl.online-status') }}{{ onlineText }}
        </text>
        <text v-if="completedText" class="lowcode-rider-onboarding__meta" :style="metaStyle">
          {{ t('mini.tpl.completed') }}{{ completedText }} {{ t('mini.tpl.orders') }}
        </text>
        <text v-if="showTimes && updatedText" class="lowcode-rider-onboarding__meta" :style="metaStyle">
          {{ t('mini.tpl.updated') }}{{ updatedText }}
        </text>
      </template>

      <template v-if="showEarnings && hasEarnings">
        <text class="lowcode-rider-onboarding__section" :style="metaStyle">{{ t('mini.errandEarnings.title') }}</text>
        <text v-if="todayText" class="lowcode-rider-onboarding__meta" :style="metaStyle">{{ todayText }}</text>
        <text v-if="weekText" class="lowcode-rider-onboarding__meta" :style="metaStyle">{{ weekText }}</text>
        <text v-if="monthText" class="lowcode-rider-onboarding__meta" :style="metaStyle">{{ monthText }}</text>
      </template>

      <view v-if="actionId" class="lowcode-rider-onboarding__open-row" @tap.stop="open">
        <text class="lowcode-rider-onboarding__open">{{ openLabelText }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, type CSSProperties } from 'vue'
import { useMiniI18n } from '../../../i18n'
import { RIDER_DOCUMENT_KEYS, RIDER_STATE_KEYS, riderLabelOf } from '../../../shared/rider-onboarding'

const { t } = useMiniI18n()

interface EarningsBucket {
  completedCount?: unknown
  incomeMinor?: unknown
  currency?: unknown
}

const props = withDefaults(
  defineProps<{
    state?: string
    online?: boolean | null
    serviceAreas?: string[]
    completedCount?: number
    updatedAt?: string
    eligible?: boolean | null
    reasons?: string[]
    requiredDocuments?: string[]
    submittedDocuments?: string[]
    deniedReason?: string
    evaluatedAt?: string
    today?: EarningsBucket
    week?: EarningsBucket
    month?: EarningsBucket
    title?: string
    titleI18nKey?: string
    emptyText?: string
    emptyTextI18nKey?: string
    actionId?: string
    openLabel?: string
    openLabelI18nKey?: string
    showTitle?: boolean
    showEligibility?: boolean
    showProfile?: boolean
    showEarnings?: boolean
    showDocuments?: boolean
    showTimes?: boolean
    titleSize?: number | string
    titleColor?: string
    cardBackground?: string
    cardBorderWidth?: number
    cardBorderColor?: string
    cardRadius?: number
    cardPadding?: number
    metaSize?: number | string
    metaColor?: string
  }>(),
  {
    serviceAreas: () => [],
    reasons: () => [],
    requiredDocuments: () => [],
    submittedDocuments: () => [],
    online: null,
    eligible: null,
    showTitle: true,
    showEligibility: true,
    showProfile: true,
    showEarnings: true,
    showDocuments: true,
    showTimes: true,
  },
)

const emit = defineEmits<{ (event: 'action', payload: Record<string, unknown>): void }>()

const textOf = (value: unknown): string => (typeof value === 'string' || typeof value === 'number' ? String(value) : '')

/** 后端驳回原因可能带 `RIDER_INACTIVE：` 这类内部枚举前缀；界面只留人话，枚举仍留在遥测。 */
const REASON_CODE_PREFIX = /^[A-Z][A-Z0-9_]{2,}\s*[：:]\s*/
function readableReason(value: unknown): string {
  return textOf(value).replace(REASON_CODE_PREFIX, '').trim()
}

function localized(key: unknown, direct: unknown): string {
  const slug = textOf(key)
  if (slug) {
    const translated = t(slug)
    if (translated !== slug) return translated
  }
  return textOf(direct)
}

const titleText = computed(() => localized(props.titleI18nKey, props.title))
const emptyText = computed(() => localized(props.emptyTextI18nKey, props.emptyText))
const openLabelText = computed(
  () => localized(props.openLabelI18nKey, props.openLabel) || t('mini.riderOnboarding.openEntry'),
)

/** 最小单位 → 展示串；非数字（字段缺失/脏值）返回空，不凭空补 0。 */
function moneyText(minor: unknown, currency: unknown): string {
  if (typeof minor !== 'number' || !Number.isFinite(minor)) return ''
  const code = typeof currency === 'string' && currency ? currency : 'CNY'
  const symbol = code === 'CNY' ? '¥' : `${code} `
  return `${symbol}${(minor / 100).toFixed(2)}`
}

/** ISO 时间 → 月-日 时:分；解析失败原样返回，不显示“Invalid Date”。 */
function timeText(value: unknown): string {
  const raw = textOf(value)
  if (!raw) return ''
  const date = new Date(raw)
  if (Number.isNaN(date.getTime())) return raw
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

function listText(values: unknown): string {
  if (!Array.isArray(values)) return ''
  return values.map((value) => textOf(value)).filter(Boolean).join('、')
}

function docText(values: unknown): string {
  if (!Array.isArray(values)) return ''
  return values
    .map((value) => {
      const code = textOf(value)
      return code ? riderLabelOf(RIDER_DOCUMENT_KEYS, code, t) || code : ''
    })
    .filter(Boolean)
    .join('、')
}

const denialTitle = computed(() => t('mini.riderOnboarding.deniedTitle'))
const eligibleText = computed(() => t('mini.riderOnboarding.eligible'))
const notEligibleText = computed(() => t('mini.riderOnboarding.notEligible'))
const noEvaluationText = computed(() => t('mini.riderOnboarding.noEvaluation'))

const deniedReasonText = computed(() => readableReason(props.deniedReason))
const reasonTexts = computed(() => props.reasons.map((reason) => readableReason(reason)).filter(Boolean))
const requiredText = computed(() => docText(props.requiredDocuments))
const submittedText = computed(() => docText(props.submittedDocuments))
const evaluatedText = computed(() => timeText(props.evaluatedAt))

const qualificationText = computed(() => {
  if (deniedReasonText.value) return denialTitle.value
  if (typeof props.eligible === 'boolean') return props.eligible ? eligibleText.value : notEligibleText.value
  return noEvaluationText.value
})

const hasProfile = computed(() =>
  Boolean(
    textOf(props.state) ||
      textOf(props.updatedAt) ||
      typeof props.online === 'boolean' ||
      typeof props.completedCount === 'number' ||
      (Array.isArray(props.serviceAreas) && props.serviceAreas.length > 0),
  ),
)

const hasEligibility = computed(() =>
  Boolean(
    typeof props.eligible === 'boolean' ||
      textOf(props.deniedReason) ||
      textOf(props.evaluatedAt) ||
      props.reasons.length > 0 ||
      props.requiredDocuments.length > 0 ||
      props.submittedDocuments.length > 0,
  ),
)

const stateText = computed(() => {
  const state = textOf(props.state)
  return riderLabelOf(RIDER_STATE_KEYS, state, t) || state
})

const serviceAreasText = computed(() => listText(props.serviceAreas))
const onlineText = computed(() =>
  typeof props.online === 'boolean'
    ? props.online ? t('mini.tpl.online') : t('mini.tpl.offline')
    : t('mini.common.notSet'),
)
const completedText = computed(() =>
  typeof props.completedCount === 'number' && Number.isFinite(props.completedCount)
    ? String(props.completedCount)
    : '',
)
const updatedText = computed(() => timeText(props.updatedAt))

function bucketText(bucket: EarningsBucket | undefined, key: string): string {
  if (!bucket || typeof bucket !== 'object') return ''
  const count = typeof bucket.completedCount === 'number' ? bucket.completedCount : 0
  const income = moneyText(bucket.incomeMinor, bucket.currency)
  if (!income && count === 0) return ''
  return t(key, { count, yuan: income.replace(/^[¥]/, '') || '0.00' })
}

const todayText = computed(() => bucketText(props.today, 'mini.errandEarnings.today'))
const weekText = computed(() => bucketText(props.week, 'mini.errandEarnings.week'))
const monthText = computed(() => bucketText(props.month, 'mini.errandEarnings.month'))
const hasEarnings = computed(() => Boolean(todayText.value || weekText.value || monthText.value))

/** 三段数据全缺席时只显示空态，不摆一张“资格未通过 + 0 单”的假卡。 */
const hasAnyData = computed(() => hasProfile.value || hasEligibility.value || hasEarnings.value)

function open(): void {
  if (!props.actionId) return
  emit('action', {
    actionId: props.actionId,
    event: 'tap',
    item: { state: textOf(props.state), eligible: props.eligible === true },
  })
}

function fontCss(value: number | string | undefined): string | undefined {
  if (typeof value === 'number') {
    return Number.isFinite(value) && value > 0 ? `calc(${rpxLength(value)} * var(--feige-font-scale, 1))` : undefined
  }
  return value || undefined
}

const titleStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.titleSize) ? { fontSize: fontCss(props.titleSize) } : {}),
  ...(props.titleColor ? { color: props.titleColor } : {}),
}))
const cardStyle = computed<CSSProperties>(() => ({
  ...(props.cardBackground ? { background: props.cardBackground } : {}),
  ...(props.cardBorderWidth !== undefined
    ? { border: `${rpxLength(props.cardBorderWidth)} solid ${props.cardBorderColor || 'var(--feige-divider-color)'}` }
    : {}),
  ...(props.cardRadius !== undefined ? { borderRadius: `${rpxLength(props.cardRadius)}` } : {}),
  ...(props.cardPadding !== undefined ? { padding: `${rpxLength(props.cardPadding)}` } : {}),
}))
const metaStyle = computed<CSSProperties>(() => ({
  ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}),
  ...(props.metaColor ? { color: props.metaColor } : {}),
}))
</script>

<style>
.lowcode-rider-onboarding { display: flex; flex-direction: column; gap: 14rpx; }
.lowcode-rider-onboarding__title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-rider-onboarding__card {
  display: flex; flex-direction: column; gap: 10rpx;
  border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
}
.lowcode-rider-onboarding__section {
  font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text);
}
.lowcode-rider-onboarding__state {
  font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text);
}
.lowcode-rider-onboarding__meta {
  font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.55;
}
.lowcode-rider-onboarding__empty-card {
  padding: 40rpx; text-align: center;
  border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
}
.lowcode-rider-onboarding__empty {
  font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
}
.lowcode-rider-onboarding__open-row { display: flex; justify-content: flex-end; padding-top: 6rpx; }
.lowcode-rider-onboarding__open { color: var(--feige-primary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
</style>
