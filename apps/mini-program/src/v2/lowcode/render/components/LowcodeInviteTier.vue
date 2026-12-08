<template>
  <view class="lowcode-invite-tier" :style="listStyle">
    <text v-if="title" class="lowcode-invite-tier__title" :style="titleStyle">{{ title }}</text>
    <view v-if="!hasSummary" class="lowcode-invite-tier__empty" :style="metaStyle">
      <text>{{ emptyText || t('mini.invite.loadFailed') }}</text>
    </view>
    <template v-else>
      <view v-if="showCode" class="lowcode-invite-tier__code">
        <text class="lowcode-invite-tier__label" :style="metaStyle">{{ t('mini.invite.myCode') }}</text>
        <text v-if="codeValue" class="lowcode-invite-tier__code-value" :style="codeStyle">{{ codeValue }}</text>
        <text v-else class="lowcode-invite-tier__hint" :style="metaStyle">{{ t('mini.invite.noCode') }}</text>
      </view>
      <view v-if="showStats" class="lowcode-invite-tier__stats">
        <view class="lowcode-invite-tier__stat">
          <text class="lowcode-invite-tier__stat-value" :style="codeStyle">{{ invitedCount }}</text>
          <text class="lowcode-invite-tier__label" :style="metaStyle">{{ t('mini.invite.statsInvited') }}</text>
        </view>
        <view class="lowcode-invite-tier__stat">
          <text class="lowcode-invite-tier__stat-value" :style="codeStyle">{{ pointsEarned }}</text>
          <text class="lowcode-invite-tier__label" :style="metaStyle">{{ t('mini.invite.statsPoints') }}</text>
        </view>
      </view>
      <view v-if="showTiers" class="lowcode-invite-tier__tiers">
        <text class="lowcode-invite-tier__label" :style="metaStyle">{{ t('mini.invite.tierTitle') }}</text>
        <view v-for="(tier, index) in tiers" :key="String(tier.tier ?? index)" class="lowcode-invite-tier__tier">
          <view class="lowcode-invite-tier__tier-head">
            <text class="lowcode-invite-tier__tier-name" :style="contentStyle">
              {{ t('mini.invite.tierName', { threshold: thresholdOf(tier) }) }}
            </text>
            <text class="lowcode-invite-tier__tier-bonus" :style="bonusStyle">
              {{ t('mini.invite.tierBonus', { points: bonusOf(tier) }) }}
            </text>
          </view>
          <text class="lowcode-invite-tier__tier-state" :class="achievedOf(tier) ? 'lowcode-invite-tier__tier-state--done' : ''" :style="metaStyle">
            {{ tierStateOf(tier) }}
          </text>
        </view>
        <text v-if="tiers.length === 0" class="lowcode-invite-tier__hint" :style="metaStyle">{{ t('mini.invite.tierAllDone') }}</text>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, type CSSProperties } from 'vue'
import { useMiniI18n } from '../../../i18n'

const { t } = useMiniI18n()
type Summary = Record<string, unknown>
type Tier = Record<string, unknown>

const props = withDefaults(
  defineProps<{
    summary?: Summary | null
    code?: Record<string, unknown> | string | null
    invitedCount?: number
    pointsEarned?: number
    tiers?: Tier[]
    title?: string
    emptyText?: string
    showCode?: boolean
    showStats?: boolean
    showTiers?: boolean
    titleSize?: number | string
    titleColor?: string
    metaSize?: number | string
    contentSize?: number | string
    codeSize?: number | string
    cardRadius?: number
    cardPadding?: number
    cardBackground?: string
  }>(),
  { summary: null, showCode: true, showStats: true, showTiers: true },
)

const textOf = (item: Record<string, unknown>, key: string): string => {
  const value = item[key]
  return typeof value === 'string' || typeof value === 'number' ? String(value) : ''
}
const numberOf = (item: Record<string, unknown>, key: string): number => {
  const value = item[key]
  return typeof value === 'number' && Number.isFinite(value) ? value : 0
}

const hasSummary = computed(() => Boolean(
  (props.summary && typeof props.summary === 'object')
  || props.code !== undefined
  || props.invitedCount !== undefined
  || props.pointsEarned !== undefined
  || props.tiers !== undefined,
))
const codeValue = computed(() => {
  const source = props.summary && typeof props.summary === 'object' ? props.summary.code : props.code
  if (typeof source === 'string') return source
  if (source && typeof source === 'object' && !Array.isArray(source)) return textOf(source as Record<string, unknown>, 'code')
  return ''
})
const invitedCount = computed(() => (
  props.summary && typeof props.summary === 'object' ? numberOf(props.summary, 'invitedCount') : props.invitedCount ?? 0
))
const pointsEarned = computed(() => (
  props.summary && typeof props.summary === 'object' ? numberOf(props.summary, 'pointsEarned') : props.pointsEarned ?? 0
))
const tiers = computed<Tier[]>(() => {
  const raw = props.summary && typeof props.summary === 'object' ? props.summary.tiers : props.tiers
  return Array.isArray(raw) ? raw.filter((item): item is Tier => Boolean(item && typeof item === 'object' && !Array.isArray(item))) : []
})

const thresholdOf = (tier: Tier): number => numberOf(tier, 'threshold')
const bonusOf = (tier: Tier): number => numberOf(tier, 'bonusPoints')
const achievedOf = (tier: Tier): boolean => tier.achieved === true

/** 阶梯状态优先用服务端 achieved；未达成时按当前邀请人数算差多少，不把“已达成”硬编码。 */
function tierStateOf(tier: Tier): string {
  if (achievedOf(tier)) return t('mini.invite.tierAchieved')
  const left = Math.max(thresholdOf(tier) - invitedCount.value, 0)
  return left === 0 ? t('mini.invite.tierAchieved') : t('mini.invite.tierPending', { left })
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
const metaStyle = computed<CSSProperties>(() => ({ ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}) }))
const contentStyle = computed<CSSProperties>(() => ({ ...(fontCss(props.contentSize) ? { fontSize: fontCss(props.contentSize) } : {}) }))
const codeStyle = computed<CSSProperties>(() => ({ ...(fontCss(props.codeSize) ? { fontSize: fontCss(props.codeSize) } : {}) }))
const bonusStyle = computed<CSSProperties>(() => ({ ...(fontCss(props.metaSize) ? { fontSize: fontCss(props.metaSize) } : {}) }))
</script>

<style>
.lowcode-invite-tier { display: flex; flex-direction: column; gap: 16rpx; }
.lowcode-invite-tier__title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-invite-tier__code { display: flex; flex-direction: column; gap: 6rpx; }
.lowcode-invite-tier__label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.lowcode-invite-tier__code-value { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; letter-spacing: 4rpx; color: var(--feige-text); }
.lowcode-invite-tier__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.lowcode-invite-tier__stats { display: flex; gap: 32rpx; }
.lowcode-invite-tier__stat { display: flex; flex-direction: column; gap: 4rpx; }
.lowcode-invite-tier__stat-value { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-invite-tier__tiers { display: flex; flex-direction: column; gap: 12rpx; padding-top: 12rpx; border-top: var(--feige-divider-width) solid var(--feige-divider-color); }
.lowcode-invite-tier__tier { display: flex; flex-direction: column; gap: 6rpx; padding: 14rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.lowcode-invite-tier__tier:last-child { border-bottom: 0; }
.lowcode-invite-tier__tier-head { display: flex; align-items: baseline; justify-content: space-between; gap: 16rpx; }
.lowcode-invite-tier__tier-name { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.lowcode-invite-tier__tier-bonus { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-warning); }
.lowcode-invite-tier__tier-state { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.lowcode-invite-tier__tier-state--done { color: var(--feige-success-text); }
.lowcode-invite-tier__empty { padding: 32rpx; text-align: center; color: var(--feige-text-tertiary); }
</style>
