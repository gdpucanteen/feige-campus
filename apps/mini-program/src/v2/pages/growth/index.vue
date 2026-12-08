<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-growth feige-page">
    <feige-loading v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-growth__body">
      <!-- 积分 + 等级卡 -->
      <view class="feige-card v2-growth__card">
        <view class="v2-growth__points-row">
          <view>
            <text class="v2-growth__points-label">{{ t('mini.growth.points') }}</text>
            <text class="v2-growth__points-num feige-num">{{ points?.totalPoints ?? 0 }}</text>
          </view>
          <text class="v2-growth__level-badge">{{ points?.levelLabel ?? 'Lv.1' }}</text>
        </view>
        <view class="v2-growth__progress">
          <view class="v2-growth__progress-bar">
            <view class="v2-growth__progress-fill" :style="{ width: progressPercent + '%' }" />
          </view>
          <text class="v2-growth__progress-hint">
            {{ t('mini.growth.toNext', { n: points?.pointsToNext ?? 0 }) }}
          </text>
        </view>
      </view>

      <!-- 每日任务入口（V134）：进度与领取在独立页，避免把签到卡挤变形 -->
      <view class="feige-card v2-growth__card v2-growth__tasks-entry" @tap="openTasks">
        <view class="v2-growth__tasks-row">
          <text class="v2-growth__sub-title">{{ t('mini.growth.tasksTitle') }}</text>
          <text class="v2-growth__tasks-link">{{ t('mini.growth.tasksCta') }}</text>
        </view>
        <text class="v2-growth__tasks-hint">{{ t('mini.growth.tasksHint') }}</text>
      </view>

      <!-- 积分商城入口（V135）：目录与核销凭证都在独立页，签到卡不背这个复杂度 -->
      <view class="feige-card v2-growth__card v2-growth__tasks-entry" @tap="openRewards">
        <view class="v2-growth__tasks-row">
          <text class="v2-growth__sub-title">{{ t('mini.growth.rewardsTitle') }}</text>
          <text class="v2-growth__tasks-link">{{ t('mini.growth.rewardsCta') }}</text>
        </view>
        <text class="v2-growth__tasks-hint">{{ t('mini.growth.rewardsHint') }}</text>
      </view>

      <!-- 签到 + 好评率双列 -->
      <view class="v2-growth__duo">
        <view class="feige-card v2-growth__card">
          <text class="v2-growth__sub-title">{{ t('mini.growth.signIn') }}</text>
          <text class="v2-growth__streak">{{ t('mini.growth.streak', { n: signedStreak }) }}</text>
          <button
            class="v2-growth__sign-btn feige-press"
            :class="{ 'v2-growth__sign-btn--done': signedToday }"
            :disabled="signing || signedToday"
            @tap="doSignIn"
          >
            {{ signButtonText }}
          </button>
        </view>
        <view class="feige-card v2-growth__card">
          <text class="v2-growth__sub-title">{{ t('mini.growth.ratingTitle') }}</text>
          <text v-if="hasRating" class="v2-growth__rating-num feige-num">{{ ratingText }}</text>
          <text v-else class="v2-growth__rating-empty">{{ t('mini.growth.noRating') }}</text>
        </view>
      </view>

      <!-- 积分流水 -->
      <view class="feige-card v2-growth__card">
        <text class="v2-growth__sub-title">{{ t('mini.growth.history') }}</text>
        <view v-if="log.length === 0" class="feige-empty feige-empty--compact">
          <text class="feige-empty__copy">{{ t('mini.growth.noHistory') }}</text>
        </view>
        <view v-else class="v2-growth__log">
          <!-- 7.补.80：流水行原先只有「原因 + 日期」，把契约里已有的 delta 丢掉了——
               用户看不出这一条是加分还是扣分。左列改成原因在上、日期在下，右侧给增减值（带符号 + success/danger 文本档）。 -->
          <view v-for="item in log" :key="item.id" class="v2-growth__log-row">
            <view class="v2-growth__log-main">
              <text class="v2-growth__log-reason">{{ reasonLabel(item.reason) }}</text>
              <text class="v2-growth__log-time">{{ formatTime(item.createdAt) }}</text>
            </view>
            <text
              class="v2-growth__log-delta feige-num"
              :class="item.delta < 0 ? 'v2-growth__log-delta--minus' : 'v2-growth__log-delta--plus'"
            >{{ deltaText(item.delta) }}</text>
          </view>
          <view v-if="!hasMore" class="feige-more feige-more--end">{{ t('mini.growth.end') }}</view>
          <view v-else class="feige-more feige-press" @tap="loadMore">{{ t('mini.growth.loadMore') }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
/**
 * 用户成长页（GET /api/v2/me/points、/points/log、POST /me/sign-in、GET /me/rating）。
 * 一页聚合：积分+等级、连续签到、好评率、积分流水。签到 409 视为"今日已签"。
 * 信用分体系已下线，好评率 = 收到的好评数 / 评价总数；无评价显示"暂无评价"而非 0%。
 */
import { computed, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import {
  getMyPoints, getMyPointsLog, signInToday, getMyRating,
  type MyGrowthPoints, type PointsLogEntry, type UserRatingSummary,
} from '../../services/api/growth'
import { V2ApiError } from '../../services/api/client'
import { describePageError, errorTextOf, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeLoading from '../shared/FeigeLoading.vue'

const { t } = useMiniI18n()
usePageTitle('mini.growth.title')

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')

const points = ref<MyGrowthPoints | null>(null)
const rating = ref<UserRatingSummary | null>(null)
const log = ref<PointsLogEntry[]>([])
const hasMore = ref(false)
const loadingMore = ref(false)
const cursor = ref<string | undefined>(undefined)

const signing = ref(false)
const signedToday = ref(false)
const signedStreak = ref(0)

/**
 * 等级进度：服务端按等级门槛算好 0~100 的百分比（满级 100），页面不再硬编码假进度。
 * 旧响应缺该格时退回 0 而不是画一个看起来有进展的假条。
 */
const progressPercent = computed(() => points.value?.levelProgressPercent ?? 0)

/** 有评价（totalCount>0）才展示百分比；无评价一律"暂无评价"，不把 0% 当事实。 */
const hasRating = computed(() => (rating.value?.totalCount ?? 0) > 0)
const ratingText = computed(() => {
  const r = rating.value
  if (!r || r.totalCount <= 0) return ''
  return t('mini.growth.ratingValue', { rate: Math.round(r.rate), n: r.totalCount })
})

const signButtonText = computed(() => {
  if (signing.value) return t('mini.common.loading')
  if (signedToday.value) return t('mini.growth.signedToday')
  return t('mini.growth.signInCta')
})

const REASON_LABELS: Record<string, string> = {
  POST: 'mini.growth.reason.POST',
  COMMENT: 'mini.growth.reason.COMMENT',
  LIKE_GIVEN: 'mini.growth.reason.LIKE_GIVEN',
  LIKE_RECEIVED: 'mini.growth.reason.LIKE_RECEIVED',
  ERRAND_COMPLETE: 'mini.growth.reason.ERRAND_COMPLETE',
  SECONDHAND_DEAL: 'mini.growth.reason.SECONDHAND_DEAL',
  SIGN_IN: 'mini.growth.reason.SIGN_IN',
  INVITE_INVITER: 'mini.growth.reason.INVITE_INVITER',
  INVITE_INVITEE: 'mini.growth.reason.INVITE_INVITEE',
  // V134/V136 的额外分：分值由任务与档位定义给出，reason 是这两条流水的唯一口径
  TASK_REWARD: 'mini.growth.reason.TASK_REWARD',
  INVITE_TIER_BONUS: 'mini.growth.reason.INVITE_TIER_BONUS',
  REDEEM: 'mini.growth.reason.REDEEM',
  REDEEM_REFUND: 'mini.growth.reason.REDEEM_REFUND',
  ADMIN_ADJUST: 'mini.growth.reason.ADMIN_ADJUST',
}

function reasonLabel(reason: string): string {
  const key = REASON_LABELS[reason]
  // 未登记原因原样展示，不兜底成"平台调整"等固定业务标签，避免未来扩枚举时误标
  return key ? t(key) : reason
}

function formatTime(iso?: string): string {
  if (!iso) return ''
  return iso.slice(0, 10)
}

/**
 * 积分流水的增减值文案。
 *
 * 契约 PointsLogEntry.delta 是有符号整数（正=入账，负=扣除），这里统一成「显式符号 + 绝对值」：
 * 正数 `+120`、负数 `−120`（U+2212 真减号，和数字字重/基线更贴），零 `0`。
 * 不做千分位：积分都是整数，小屏上多一个分隔符只会更挤。
 */
function deltaText(delta: number): string {
  if (!delta) return '0'
  return delta > 0 ? `+${delta}` : `\u2212${Math.abs(delta)}`
}

function openTasks(): void {
  void Taro.navigateTo({ url: '/v2/pages/tasks/index' })
}

function openRewards(): void {
  void Taro.navigateTo({ url: '/v2/pages/rewards/index' })
}

async function loadLog(reset = true): Promise<void> {
  const page = await getMyPointsLog({ cursor: reset ? undefined : cursor.value, limit: 20 })
  // 7.补.80：这里直接吃 page.rows。信封键名一旦不是 rows（老服务端回 items），
  // 就是 undefined 灌进模板的 `log.length` → TypeError → 整页 RENDER_ERROR。
  // 实测复现过：一条数据形状不对，用户看到的是「页面出了点小问题」而不是空流水。
  const rows = page.rows ?? []
  if (reset) log.value = rows
  else log.value = [...log.value, ...rows]
  hasMore.value = page.hasMore
  cursor.value = page.nextCursor ?? undefined
}

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    const [p, r] = await Promise.all([getMyPoints(), getMyRating()])
    points.value = p
    rating.value = r
    await loadLog(true)
    state.value = 'success'
  } catch (cause) {
    const info = describePageError(cause, t('mini.common.loadFailed'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  loadingMore.value = true
  try {
    await loadLog(false)
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.loadMoreFailed')))
  } finally {
    loadingMore.value = false
  }
}

async function doSignIn(): Promise<void> {
  signing.value = true
  try {
    const result = await signInToday()
    signedToday.value = true
    signedStreak.value = result.streakDays
    feigeToast(t('mini.growth.signInDone', { n: result.pointsEarned }))
    // 签到加分后刷新积分与流水。
    points.value = await getMyPoints()
    await loadLog(true)
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      signedToday.value = true
    } else {
      feigeToast(errorTextOf(cause, t('mini.common.operationFailed')))
    }
  } finally {
    signing.value = false
  }
}

load()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
</script>

<style lang="scss">
.v2-growth {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  &__body { padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom)); display: flex; flex-direction: column; gap: 20rpx; }
  &__card { padding: 24rpx; display: flex; flex-direction: column; gap: 14rpx; }
  &__points-row { display: flex; align-items: center; justify-content: space-between; }
  &__points-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__points-num { font-size: calc(48rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-text); }
  &__level-badge { padding: 6rpx 18rpx; border-radius: var(--feige-radius-full); background: var(--feige-warning-bg); color: var(--feige-warning); font-weight: 700; font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  &__progress { display: flex; flex-direction: column; gap: 8rpx; }
  &__progress-bar { height: 12rpx; border-radius: var(--feige-radius-full); background: var(--feige-border); overflow: hidden; }
  &__progress-fill { height: 100%; background: var(--feige-cta); }
  &__progress-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__duo { display: flex; gap: 20rpx; }
  &__tasks-entry { gap: 8rpx; }
  &__tasks-row { display: flex; align-items: baseline; justify-content: space-between; }
  &__tasks-link { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
  &__tasks-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__duo > * { flex: 1; }
  &__sub-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__streak { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__sign-btn { height: 64rpx; line-height: 64rpx; text-align: center; border-radius: var(--feige-radius-sm); background: var(--feige-cta); color: var(--feige-on-cta); font-weight: 700; &--done { background: var(--feige-border); color: var(--feige-text-tertiary); } }
  &__rating-num { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-text); }
  &__rating-empty { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__end { text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); padding: 20rpx 0; }
  &__log-row { display: flex; align-items: center; gap: 16rpx; justify-content: space-between; padding: 18rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); &:last-child { border-bottom: 0; } }
  &__log-main { display: flex; flex-direction: column; gap: 4rpx; min-width: 0; }
  &__log-reason { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__log-time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 增减值：符号 + 数字，右列对齐；加/扣各用一档文本色（--feige-success-text 5.52 / --feige-danger-text 5.58，见令牌注释） */
  &__log-delta { flex: none; font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; }
  &__log-delta--plus { color: var(--feige-success-text); }
  &__log-delta--minus { color: var(--feige-danger-text); }
  &__more { margin-top: 10rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
}
</style>
