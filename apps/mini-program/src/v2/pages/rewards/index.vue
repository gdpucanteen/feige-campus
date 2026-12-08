<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-rewards">
    <!-- 公共页头（FeigeTopbar）：全站二级页统一 88rpx 高 / 32rpx 居中标题 -->
    <FeigeTopbar :title="t('mini.rewards.title')" />
    <view class="v2-rewards__hero">
      <text class="v2-rewards__intro">{{ t('mini.rewards.intro') }}</text>
      <view class="v2-rewards__balance">
        <text class="v2-rewards__balance-label">{{ t('mini.rewards.myPoints') }}</text>
        <text class="v2-rewards__balance-num feige-num">{{ availablePoints }}</text>
      </view>
    </view>

    <FeigeSkeleton v-if="phase === 'loading'" />
    <feige-error-phase v-else-if="phase === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-rewards__body">
      <FeigeEmpty
        v-if="catalog.length === 0"
        compact
        icon="feige-i-star-gold"
        :title="t('mini.rewards.emptyCatalog')"
      />
      <view v-else class="v2-rewards__list">
        <view v-for="item in catalog" :key="item.code" class="v2-rewards__card">
          <view class="v2-rewards__card-main">
            <text class="v2-rewards__name">{{ item.name }}</text>
            <text v-if="item.description" class="v2-rewards__desc">{{ item.description }}</text>
            <text class="v2-rewards__cost">
              {{ t('mini.rewards.cost', { points: item.costPoints }) }} · {{ stockText(item) }}
            </text>
            <text class="v2-rewards__limit">{{ limitText(item) }}</text>
            <text v-if="windowText(item)" class="v2-rewards__window">{{ windowText(item) }}</text>
          </view>
          <view class="v2-rewards__card-side">
            <button
              class="v2-rewards__btn"
              :class="{
                'v2-rewards__btn--primary': canRedeem(item),
                'v2-rewards__btn--hint': !canRedeem(item) && !soldOut(item) && !limitReached(item),
                'v2-rewards__btn--off': !canRedeem(item) && (soldOut(item) || limitReached(item)),
              }"
              :disabled="!canRedeem(item)"
              @tap="redeem(item)"
            >{{ ctaLabel(item) }}</button>
          </view>
        </view>
      </view>

      <view class="v2-rewards__section">
        <text class="v2-rewards__section-title">{{ t('mini.rewards.mineTitle') }}</text>
        <FeigeEmpty
          v-if="redemptions.length === 0"
          compact
          icon="feige-i-receipt-gray"
          :title="t('mini.rewards.emptyMine')"
        />
        <view v-else class="v2-rewards__tickets">
          <view v-for="row in redemptions" :key="row.id" class="v2-rewards__ticket">
            <view class="v2-rewards__ticket-main">
              <text class="v2-rewards__ticket-name">{{ row.rewardName }}</text>
              <text class="v2-rewards__ticket-meta">
                {{ t('mini.rewards.redeemedAt', { date: formatDate(row.createdAt) }) }}
              </text>
              <text v-if="row.fulfilledAt" class="v2-rewards__ticket-meta">
                {{ t('mini.rewards.fulfilledAt', { date: formatDate(row.fulfilledAt) }) }}
              </text>
            </view>
            <view class="v2-rewards__ticket-side">
              <text class="v2-rewards__claim feige-num">{{ row.claimCode }}</text>
              <text class="v2-rewards__state" :class="stateClass(row.state)">{{ stateLabel(row.state) }}</text>
            </view>
          </view>
          <view v-if="hasMore" class="feige-more feige-press" @tap="loadMore">{{ loadingMore ? t('mini.common.loading') : t('mini.rewards.loadMore') }}</view>
          <view v-else class="feige-more feige-more--end">{{ t('mini.rewards.end') }}</view>
        </view>
      </view>

      <text class="v2-rewards__note">{{ t('mini.rewards.note') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
/**
 * 积分兑换商城（V135）：GET /api/v2/rewards、GET /rewards/mine、POST /rewards/{code}/redeem。
 *
 * 页面不自造裁决：可兑与否全部来自服务端下发的 affordable / stockRemaining / usedByMe，
 * 本地按钮态只是少打一次必然失败的请求；真正的库存、限兑、余额判定在事务里。
 * "不限量"在契约里是 stockRemaining 字段缺席，这里必须显示"不限库存"而不是"剩 0 件"。
 */
import { onMounted, ref } from 'vue'
import Taro, { usePullDownRefresh } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import {
  getMyRewardRedemptions, getRewardCatalog, redeemReward,
  type RewardCatalogEntry, type RewardRedemptionEntry, type RewardRedemptionState,
} from '../../services/api/growth'
import { describePageError, errorTextOf, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeSkeleton from '../shared/FeigeSkeleton.vue'
import FeigeTopbar from '../shared/FeigeTopbar.vue'

const { t } = useMiniI18n()
usePageTitle('mini.rewards.title')

const phase = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')

const catalog = ref<RewardCatalogEntry[]>([])
const availablePoints = ref(0)
const redemptions = ref<RewardRedemptionEntry[]>([])
const hasMore = ref(false)
const nextCursor = ref<string | undefined>(undefined)
const loadingMore = ref(false)
/** 正在兑换的奖励编码：非空即整页按钮按住，连点不会二次扣分。 */
const busy = ref('')

function soldOut(item: RewardCatalogEntry): boolean {
  return item.stockRemaining !== undefined && item.stockRemaining <= 0
}

function limitReached(item: RewardCatalogEntry): boolean {
  return item.usedByMe >= item.perAccountLimit
}

function canRedeem(item: RewardCatalogEntry): boolean {
  return busy.value === '' && !soldOut(item) && !limitReached(item) && item.affordable
}

/** 库存三态：不限量（字段缺席）/ 剩 N 件 / 已兑完。 */
function stockText(item: RewardCatalogEntry): string {
  if (item.stockRemaining === undefined) return t('mini.rewards.unlimited')
  if (item.stockRemaining <= 0) return t('mini.rewards.soldOut')
  return t('mini.rewards.remaining', { n: item.stockRemaining })
}

function limitText(item: RewardCatalogEntry): string {
  return t('mini.rewards.limit', { value: item.perAccountLimit, used: item.usedByMe })
}

function windowText(item: RewardCatalogEntry): string {
  if (item.startsAt) return t('mini.rewards.startsAt', { date: formatDate(item.startsAt) })
  if (item.expiresAt) return t('mini.rewards.expiresAt', { date: formatDate(item.expiresAt) })
  return ''
}

function ctaLabel(item: RewardCatalogEntry): string {
  if (soldOut(item)) return t('mini.rewards.soldOut')
  if (limitReached(item)) return t('mini.rewards.limitReached')
  if (!item.affordable) return t('mini.rewards.notEnough')
  return t('mini.rewards.redeemCta')
}

const STATE_LABEL_KEYS: Record<RewardRedemptionState, string> = {
  REDEEMED: 'mini.rewards.state.REDEEMED',
  FULFILLED: 'mini.rewards.state.FULFILLED',
  CANCELLED: 'mini.rewards.state.CANCELLED',
}

function stateLabel(state: RewardRedemptionState): string {
  return t(STATE_LABEL_KEYS[state] ?? 'mini.rewards.state.REDEEMED')
}

function stateClass(state: RewardRedemptionState): string {
  if (state === 'FULFILLED') return 'v2-rewards__state--done'
  if (state === 'CANCELLED') return 'v2-rewards__state--off'
  return 'v2-rewards__state--wait'
}

function formatDate(iso?: string): string {
  return iso ? iso.slice(0, 10) : ''
}

async function loadCatalog(): Promise<void> {
  const view = await getRewardCatalog()
  catalog.value = view.rewards
  availablePoints.value = view.availablePoints
}

async function loadMine(reset = true): Promise<void> {
  const page = await getMyRewardRedemptions({ cursor: reset ? undefined : nextCursor.value, limit: 20 })
  redemptions.value = reset ? page.items : [...redemptions.value, ...page.items]
  hasMore.value = page.hasMore
  nextCursor.value = page.nextCursor ?? undefined
}

async function load(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  try {
    await Promise.all([loadCatalog(), loadMine(true)])
    phase.value = 'success'
  } catch (cause) {
    const info = describePageError(cause, t('mini.common.loadFailed'))
    errorText.value = info.text
    errorKind.value = info.kind
    phase.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  loadingMore.value = true
  try {
    await loadMine(false)
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.loadMoreFailed')))
  } finally {
    loadingMore.value = false
  }
}

/** 动作成功之后的补拉：失败只留旧数据，绝不能把"已成功"报成"失败"。 */
async function reloadQuietly(refresh: () => Promise<void>): Promise<void> {
  try {
    await refresh()
  } catch {
    // 下拉刷新/重新进页会再拉一次
  }
}

async function redeem(item: RewardCatalogEntry): Promise<void> {
  if (!canRedeem(item)) return
  // busy 先置位再 await：两次连点只发一次兑换
  busy.value = item.code
  try {
    const result = await redeemReward(item.code)
    availablePoints.value = result.remainingPoints
    if (result.replayed) {
      // 幂等重放：服务端返回的是首次那张凭证。不自己拼行，以重拉为准，避免列表里出现两行。
      feigeToast(t('mini.rewards.replayed'))
      await reloadQuietly(() => loadMine(true))
    } else {
      redemptions.value = [result.redemption, ...redemptions.value]
      // 核销码是用户唯一能取到东西的东西：弹窗把它留在屏幕上，而不是闪一条 toast
      await Taro.showModal({
        title: t('mini.rewards.redeemDone'),
        content: `${t('mini.rewards.claimCodeLabel')} ${result.redemption.claimCode}\n`
          + `${t('mini.rewards.cost', { points: result.redemption.costPoints })}`
          + ` · ${t('mini.rewards.left', { points: result.remainingPoints })}`,
        showCancel: false,
        confirmText: t('mini.common.confirm'),
      })
    }
    // 库存/我已兑次数/余额都回到服务端重读：本地推算会把"刚被别人兑完"显示成还有。
    // 重读失败不改写兑换结果——积分已经扣、凭证已经落，报"兑换失败"才是假话。
    await reloadQuietly(loadCatalog)
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.rewards.redeemFailed')))
  } finally {
    busy.value = ''
  }
}

onMounted(() => { void load() })

// 下拉必须自己收尾：不调 stopPullDownRefresh 的话微信顶部转圈永远停不下来。
usePullDownRefresh(() => {
  void load().finally(() => { void Taro.stopPullDownRefresh() })
})

defineExpose({
  phase, errorText, errorKind, catalog, availablePoints, redemptions, hasMore, nextCursor,
  loadingMore, busy, soldOut, limitReached, canRedeem, stockText, limitText, windowText,
  ctaLabel, stateLabel, stateClass, formatDate, load, loadMore, loadCatalog, loadMine, redeem,
})
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
</script>

<style scoped>
.v2-rewards { min-height: 100vh; min-height: 100dvh; padding: 0 28rpx calc(48rpx + env(safe-area-inset-bottom)); background: var(--feige-bg); box-sizing: border-box; }
.v2-rewards__hero { padding: 8rpx 4rpx 20rpx; display: flex; flex-direction: column; gap: 8rpx; }
.v2-rewards__intro { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5; }
.v2-rewards__balance { display: flex; align-items: baseline; gap: 12rpx; }
.v2-rewards__balance-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-rewards__balance-num { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-primary); }
.v2-rewards__body { display: flex; flex-direction: column; gap: 20rpx; }
.v2-rewards__list { display: flex; flex-direction: column; gap: 16rpx; }
.v2-rewards__card { padding: var(--feige-card-pad); border: 1PX solid var(--feige-border-strong); border-radius: var(--feige-radius-md); background: var(--feige-surface); display: flex; align-items: center; gap: 20rpx; }
.v2-rewards__card-main { flex: 1; display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
.v2-rewards__card-side { display: flex; flex-direction: column; align-items: flex-end; }
.v2-rewards__name { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-rewards__desc { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5; }
.v2-rewards__cost { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
.v2-rewards__limit { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-rewards__window { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-warning); }
.v2-rewards__btn { font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 60rpx; padding: 0 24rpx; border-radius: var(--feige-radius-full); text-align: center; }
.v2-rewards__btn--primary { color: var(--feige-primary-contrast); background: var(--feige-primary); }
.v2-rewards__btn--off { color: var(--feige-text-tertiary); background: var(--feige-surface-muted); }
/* 「积分不足」不是终点，攒够就能换；「已兑完/已达上限」才是彻底不可换。
   两者此前共用一档灰胶囊，用户分不出哪个还有救（7.补.81）。 */
.v2-rewards__btn--hint { color: var(--feige-warning); background: var(--feige-warning-bg); }
.v2-rewards__section { padding: var(--feige-card-pad); border: 1PX solid var(--feige-border-strong); border-radius: var(--feige-radius-md); background: var(--feige-surface); display: flex; flex-direction: column; gap: 12rpx; }
.v2-rewards__section-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.v2-rewards__tickets { display: flex; flex-direction: column; }
.v2-rewards__ticket { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: 18rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.v2-rewards__ticket-main { display: flex; flex-direction: column; gap: 6rpx; min-width: 0; }
.v2-rewards__ticket-side { display: flex; flex-direction: column; align-items: flex-end; gap: 6rpx; }
.v2-rewards__ticket-name { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-rewards__ticket-meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-rewards__claim { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; letter-spacing: 2rpx; color: var(--feige-text); }
.v2-rewards__state { font-size: calc(24rpx * var(--feige-font-scale, 1)); }
.v2-rewards__state--wait { color: var(--feige-warning); }
.v2-rewards__state--done { color: var(--feige-success-text); }
.v2-rewards__state--off { color: var(--feige-text-tertiary); }
.v2-rewards__note { display: block; margin-top: 8rpx; text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
</style>
