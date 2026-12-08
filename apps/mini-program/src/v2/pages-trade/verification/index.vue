<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-vfy feige-page">
    <FeigeTopbar :title="t('mini.verification.title')" />

    <feige-loading v-if="state === 'loading'" :text="t('mini.verification.loading')" />
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <template v-else>
      <view class="v2-vfy__hero">
        <view class="v2-vfy__hero-icon" :class="`v2-vfy__hero-icon--${tone}`">
          <text class="v2-vfy__hero-glyph">{{ glyph }}</text>
        </view>
        <text class="v2-vfy__hero-title">{{ statusLabel }}</text>
        <text class="v2-vfy__hero-note">{{ statusNote }}</text>
        <view v-if="current" class="v2-vfy__hero-meta">
          <text v-if="current.studentNumberMasked" class="v2-vfy__hero-meta-item">{{ current.studentNumberMasked }}</text>
          <text class="v2-vfy__hero-meta-item">{{ t('mini.verification.submittedAt', { time: formatDateTime(current.submittedAt) }) }}</text>
          <text v-if="current.reviewDeadlineAt && current.status === 'PENDING'" class="v2-vfy__hero-meta-item">
            {{ t('mini.verification.reviewDeadline', { time: formatDateTime(current.reviewDeadlineAt) }) }}
          </text>
        </view>
        <view v-if="intake !== true" class="v2-vfy__hero-note">
          <text>{{ intake === false ? t('mini.verification.intakeClosed') : t('mini.verification.intakeUnknown') }}</text>
          <view v-if="intake === null" class="v2-vfy__hero-action feige-press" @tap="load">{{ t('mini.common.retry') }}</view>
          <view data-testid="verification-help" class="v2-vfy__hero-action feige-press" @tap="goHelp">{{ t('mini.verification.schoolHelp') }}</view>
        </view>
        <view v-if="canSubmit" class="v2-vfy__hero-action feige-press" @tap="goAuth">
          {{ current?.status === 'PENDING' ? t('mini.verification.replaceMaterial') : current ? t('mini.verification.resubmit') : t('mini.verification.submit') }}
        </view>
      </view>

      <view class="v2-vfy__section">
        <text class="v2-vfy__section-title">{{ t('mini.verification.historyTitle') }}</text>
        <text class="v2-vfy__section-note">{{ t('mini.verification.historyNote') }}</text>
      </view>

      <FeigeEmpty
        v-if="!history.length"
        compact
        icon="feige-i-user-gray"
        :title="t('mini.verification.empty')"
        :copy="t('mini.verification.emptyNote')"
      />

      <view v-for="item in history" :key="item.id" class="v2-vfy__card">
        <view class="v2-vfy__card-head">
          <text class="v2-vfy__card-type">{{ typeLabel(item.verificationType) }}</text>
          <text class="v2-vfy__card-status" :class="`v2-vfy__card-status--${statusTone(item.status)}`">
            {{ statusText(item.status) }}
          </text>
        </view>
        <text class="v2-vfy__card-line">{{ t('mini.verification.submittedAt', { time: formatDateTime(item.submittedAt) }) }}</text>
        <text v-if="item.reviewedAt" class="v2-vfy__card-line">{{ t('mini.verification.reviewedAt', { time: formatDateTime(item.reviewedAt) }) }}</text>
        <text v-if="item.studentNumberMasked" class="v2-vfy__card-line">{{ item.studentNumberMasked }}</text>
        <view v-if="item.rejectReason" class="v2-vfy__reason">
          <text class="v2-vfy__reason-label">{{ t('mini.verification.rejectReason') }}</text>
          <text class="v2-vfy__reason-text">{{ item.rejectReason }}</text>
        </view>
        <view v-if="item.revokeReason" class="v2-vfy__reason">
          <text class="v2-vfy__reason-label">{{ t('mini.verification.revokeReason') }}</text>
          <text class="v2-vfy__reason-text">{{ item.revokeReason }}</text>
        </view>
      </view>

      <view v-if="loadingMore" class="feige-more">{{ t('mini.verification.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · {{ t('mini.verification.retrySuffix') }}</view>
      <view v-else-if="exhausted && history.length" class="feige-more feige-more--end">{{ t('mini.verification.exhausted') }}</view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { forumDraftScope, forumWriteOptions } from '../../stores/forum-draft-owner'
import Taro, { useDidShow, useReachBottom } from '@tarojs/taro'
import { useFontScale } from '../../shared/theme'
import { listMyVerifications, myEffectiveActions, myVerification, type StudentVerification } from '../../services/api/identity'
import { V2ApiError } from '../../services/api/client'
import { errorTextOf, formatDateTime, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

/**
 * 学生认证中心（2026-11-09）：当前认证状态 + 历史记录（含驳回/撤销原因）。
 *
 * <p>此前认证只在 auth 页有一段"提交入口 / 当前状态"，`listMyVerifications` 的游标历史
 * 从未被任何页面消费——被拒/被撤销的用户看不到原因，也不知道自己提交过几次。本页把
 * 状态与历史分开：顶部只回答"我现在是什么状态"，下面按时间列出每次提交与审核结论。
 */
const { t } = useMiniI18n()
usePageTitle('mini.verification.title')
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type VerificationStatus = StudentVerification['status']

const state = ref<PagePhase>('loading')
const intake = ref<boolean | null>(null)
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const current = ref<StudentVerification | null>(null)
const history = ref<StudentVerification[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const exhausted = ref(true)
let cursor: string | undefined

const TONES: Record<string, string> = {
  UNVERIFIED: 'neutral',
  PENDING: 'waiting',
  VERIFIED: 'ok',
  REJECTED: 'bad',
  EXPIRED: 'bad',
  REVOKED: 'bad',
}

const tone = computed(() => TONES[current.value?.status ?? 'UNVERIFIED'] ?? 'neutral')
const glyph = computed(() => ({ ok: '✓', waiting: '⏳', bad: '!', neutral: '·' })[tone.value] ?? '·')
const statusLabel = computed(() => current.value?.status === 'PENDING' && current.value.evidenceProgress !== 'READY'
  ? t('mini.verification.materialMissing') : statusText(current.value?.status ?? 'UNVERIFIED'))

const statusNote = computed(() => {
  switch (current.value?.status) {
    case 'PENDING': return current.value?.evidenceProgress === 'READY' ? t('mini.verification.notePending') : t('mini.verification.materialMissing')
    case 'VERIFIED': return t('mini.verification.noteVerified')
    case 'REJECTED': return t('mini.verification.noteRejected')
    case 'EXPIRED': return t('mini.verification.noteExpired')
    case 'REVOKED': return t('mini.verification.noteRevoked')
    default: return t('mini.verification.noteUnverified')
  }
})

const canSubmit = computed(() => {
  const status = current.value?.status
  if (status !== 'PENDING' && intake.value !== true) return false
  return !status || status === 'UNVERIFIED' || status === 'REJECTED' || status === 'EXPIRED' || status === 'REVOKED' || status === 'PENDING'
})

function statusText(status: VerificationStatus | undefined): string {
  return t(`mini.verification.status.${status ?? 'UNVERIFIED'}`)
}

function statusTone(status: VerificationStatus | undefined): string {
  return TONES[status ?? 'UNVERIFIED'] ?? 'neutral'
}

function typeLabel(type: StudentVerification['verificationType']): string {
  return type ? t(`mini.verification.type.${type}`) : t('mini.verification.typeUnknown')
}

let epoch = 0
function guardRead() {
  const session = forumDraftScope().session
  const captured = epoch
  return () => captured === epoch && session === forumDraftScope().session
}
onBeforeUnmount(() => { epoch++ })

async function load(): Promise<void> {
  epoch++
  const currentRead = guardRead()
  current.value = null
  history.value = []
  loadingMore.value = false
  state.value = 'loading'
  moreError.value = ''
  cursor = undefined
  exhausted.value = true

  intake.value = null
  const intakeTask = myEffectiveActions({ ...forumWriteOptions(currentRead) }).then(result => result.studentVerificationEnabled, () => null)
  const currentTask = myVerification({ skipCache: true, ...forumWriteOptions(currentRead) }).then(
    (value) => ({ ok: true as const, value }),
    (cause: unknown) => ({ ok: false as const, cause }),
  )
  const historyTask = listMyVerifications({ limit: 20 }, { skipCache: true, ...forumWriteOptions(currentRead) }).then(
    (value) => ({ ok: true as const, value }),
    (cause: unknown) => ({ ok: false as const, cause }),
  )
  const [currentResult, historyResult, intakeResult] = await Promise.all([currentTask, historyTask, intakeTask])

  if (!currentRead()) return
  // 两个查询都是"查一下我有没有"，404 在两边语义相同：没有那条记录。
  // 原来 current 404 当空态、history 404 当整页错误，同一个状态两种解释，用户能看到
  // "没认证过"与"加载失败 + 重试键"同时存在——而那个重试键对 404 永远失败。
  // 统一成：404 归空集合，非 404 的失败才如实报错（不能把接口挂了伪装成"你没认证过"）。
  const is404 = (r: { ok: true } | { ok: false; cause: unknown }): boolean =>
    !r.ok && r.cause instanceof V2ApiError && r.cause.httpStatus === 404

  if (!historyResult.ok && !is404(historyResult)) {
    state.value = 'error'
    errorKind.value = 'error'
    errorText.value = errorTextOf(historyResult.cause, t('mini.verification.loadFailed'))
    return
  }

  if (!currentResult.ok && !is404(currentResult)) {
    state.value = 'error'
    errorKind.value = 'error'
    errorText.value = errorTextOf(currentResult.cause, t('mini.verification.loadFailed'))
    return
  }
  intake.value = intakeResult
  current.value = currentResult.ok ? currentResult.value : null
  history.value = historyResult.ok ? historyResult.value.items : []
  cursor = historyResult.ok ? historyResult.value.nextCursor ?? undefined : undefined
  exhausted.value = !cursor
  state.value = 'success'
}

async function loadMore(): Promise<void> {
  if (!cursor || loadingMore.value) return
  const currentRead = guardRead()
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await listMyVerifications({ cursor, limit: 20 }, { skipCache: true, ...forumWriteOptions(currentRead) })
    if (!currentRead()) return
    history.value = [...history.value, ...page.items]
    cursor = page.nextCursor ?? undefined
    exhausted.value = !cursor
  } catch (cause) {
    if (!currentRead()) return
    moreError.value = errorTextOf(cause, t('mini.verification.loadMoreFailed'))
  } finally {
    if (currentRead()) loadingMore.value = false
  }
}

useReachBottom(() => { void loadMore() })

function goHelp(): void {
  Taro.navigateTo({ url: '/v2/pages/help/index' }).catch(() => undefined)
}

function goAuth(): void {
  Taro.navigateTo({ url: '/v2/pages/auth/index' }).catch(() => undefined)
}

useDidShow(() => { void load() })
</script>

<style lang="scss">
/* 页头统一走 FeigeTopbar；页面留白对齐 28rpx（此前 24rpx，全站实测 28rpx = 361 宽） */
.v2-vfy {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 0 28rpx 80rpx;
  box-sizing: border-box;
}

.v2-vfy__hero {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 14rpx;
  padding: 48rpx 32rpx 36rpx;
  border: var(--feige-card-border-width) solid var(--feige-card-border-color);
  border-radius: var(--feige-card-radius);
  background: var(--feige-card-bg);
}
.v2-vfy__hero-icon {
  width: 104rpx;
  height: 104rpx;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--feige-surface-muted);
  color: var(--feige-text-secondary);
  font-size: calc(44rpx * var(--feige-font-scale, 1));
  font-weight: 700;
}
.v2-vfy__hero-icon--ok { background: var(--feige-success-bg); color: var(--feige-success-text); }
.v2-vfy__hero-icon--waiting { background: var(--feige-warning-bg); color: var(--feige-warning); }
.v2-vfy__hero-icon--bad { background: var(--feige-danger-bg); color: var(--feige-danger-text); }
.v2-vfy__hero-title { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-vfy__hero-note { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.55; }
.v2-vfy__hero-meta { display: flex; flex-direction: column; gap: 6rpx; margin-top: 8rpx; }
.v2-vfy__hero-meta-item { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-vfy__hero-action {
  margin-top: 18rpx;
  padding: 0 40rpx;
  height: 72rpx;
  line-height: 72rpx;
  border-radius: var(--feige-btn-radius);
  border: var(--feige-btn-border-width) solid var(--feige-btn-border-color);
  background: var(--feige-btn-bg);
  color: var(--feige-btn-text);
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  font-weight: 600;
}

.v2-vfy__section { margin: 40rpx 4rpx 18rpx; display: flex; flex-direction: column; gap: 6rpx; }
.v2-vfy__section-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.v2-vfy__section-note { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

.v2-vfy__card {
  margin-bottom: 18rpx;
  padding: var(--feige-card-pad);
  border: var(--feige-card-border-width) solid var(--feige-card-border-color);
  border-radius: var(--feige-card-radius);
  background: var(--feige-card-bg);
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}
.v2-vfy__card-head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.v2-vfy__card-type { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; }
.v2-vfy__card-status {
  padding: 4rpx 14rpx;
  border-radius: var(--feige-radius-full);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  background: var(--feige-surface-muted);
  color: var(--feige-text-secondary);
}
.v2-vfy__card-status--ok { background: var(--feige-success-bg); color: var(--feige-success-text); }
.v2-vfy__card-status--waiting { background: var(--feige-warning-bg); color: var(--feige-warning); }
.v2-vfy__card-status--bad { background: var(--feige-danger-bg); color: var(--feige-danger-text); }
.v2-vfy__card-line { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

.v2-vfy__reason {
  margin-top: 8rpx;
  padding-top: 12rpx;
  border-top: var(--feige-divider-width) solid var(--feige-divider-color);
  display: flex;
  flex-direction: column;
  gap: 4rpx;
}
.v2-vfy__reason-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-vfy__reason-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); line-height: 1.5; }
</style>
