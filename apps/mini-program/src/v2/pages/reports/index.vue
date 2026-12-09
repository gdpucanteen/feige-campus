<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-reports feige-page">
    <!-- 公共页头（FeigeTopbar）：全站二级页统一 88rpx 高 / 32rpx 居中标题 -->
    <FeigeTopbar :title="t('mini.reports.pageTitle')" />
    <view class="v2-reports__head">
      <text class="v2-reports__subtitle">{{ t('mini.reports.subtitle') }}</text>
    </view>

    <scroll-view class="v2-reports__chips" scroll-x :show-scrollbar="false">
      <view class="v2-reports__chip-row">
        <view
          v-for="chip in STATUS_CHIPS"
          :key="chip.value"
          class="v2-reports__chip feige-press"
          :class="{ 'v2-reports__chip--on': statusFilter === chip.value }"
          @tap="switchStatus(chip.value)"
        >
          <text>{{ chip.label }}</text>
        </view>
      </view>
    </scroll-view>

    <FeigeSkeleton v-if="state === 'loading'" />
    <FeigeErrorPhase v-else-if="state === 'error'" :text="errorText" @retry="load" />
    <FeigeEmpty
      v-else-if="filtered.length === 0"
      icon="feige-i-flag-red"
      :title="t('mini.reports.empty')"
      :copy="t('mini.reports.emptyHint')"
    />

    <view v-else class="v2-reports__list">
      <view v-for="item in filtered" :key="item.id" class="v2-reports__card">
        <view class="v2-reports__card-head">
          <text class="v2-reports__target">{{ targetLabel(item.targetType) }}</text>
          <text class="v2-reports__status" :class="statusClass(item.status)">{{ statusLabel(item.status) }}</text>
        </view>
        <text class="v2-reports__reason">{{ t('mini.reports.reasonLabel') }}{{ reasonLabel(item.reason) }}</text>
        <text v-if="item.detail" class="v2-reports__detail">{{ item.detail }}</text>
        <text class="v2-reports__time">{{ t('mini.reports.submittedAt') }}{{ formatDateTime(item.createdAt) }}</text>
        <view v-if="item.decisionReason" class="v2-reports__decision">
          <text class="v2-reports__decision-label">{{ t('mini.reports.decisionLabel') }}</text>
          <text class="v2-reports__decision-text">{{ item.decisionReason }}</text>
          <text v-if="item.decidedAt" class="v2-reports__time">{{ t('mini.reports.decidedAt') }}{{ formatDateTime(item.decidedAt) }}</text>
        </view>
        <view v-if="item.targetType === 'DIRECT_MESSAGE'" class="v2-reports__support">
          <button v-if="supportTickets[item.id]" class="v2-reports__support-result" disabled>
            {{ t('mini.reports.supportTicketCreated', { id: supportTickets[item.id] }) }}
          </button>
          <button v-else class="v2-reports__link feige-press" :loading="supportingReportId === item.id"
            :disabled="supportingReportId !== ''" @tap="requestSupport(item)">
            {{ supportingReportId === item.id ? t('mini.reports.supportTicketSubmitting') : t('mini.reports.createSupportTicket') }}
          </button>
        </view>
        <button v-if="targetPathOf(item)" class="v2-reports__link feige-press" @tap="openTarget(item)">
          {{ t('mini.reports.viewTarget') }}
        </button>
      </view>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="hasMore" class="feige-more feige-press" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
      <view v-else class="feige-more feige-more--end">{{ t('mini.reports.noMore') }}</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 我的举报结果页（M2 残余）：举报提交后能查状态与裁决理由，不再只有一条"已处理"通知。
 *
 * 契约事实（GET /api/v2/reports/mine）：
 *  - 只返回签名账号自己的举报；租户/账号来自令牌，查询参数不能指定他人。
 *  - 状态是用户词汇 RECEIVED/IN_REVIEW/RESOLVED/DISMISSED（与举报回执同一套）。
 *  - decisionReason 只有人工裁决（成立/驳回）才有；自动折叠不写理由。
 *  - 目标可跳转的只有 CONTENT/USER/LISTING；COMMENT 缺 contentId、COURSE 无页面，不摆假入口。
 */
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import type { components } from '@api-schema'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { createReportFeedbackTicket, listMyReports } from '../../services/api/content'
import { errorTextOf, formatDateTime, type PagePhase } from '../shared/page-utils'
import { contentDetailPath } from '../shared/content-status'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeSkeleton from '../shared/FeigeSkeleton.vue'
import FeigeTopbar from '../shared/FeigeTopbar.vue'

type MyReport = components['schemas']['MyReport']
type StatusFilter = '' | MyReport['status']

const { t } = useMiniI18n()
usePageTitle('mini.reports.pageTitle')
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const PAGE_SIZE = 20
const state = ref<PagePhase>('loading')
const errorText = ref('')
const items = ref<MyReport[]>([])
const nextCursor = ref<string | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const moreError = ref('')
const statusFilter = ref<StatusFilter>('')
const supportingReportId = ref('')
const supportTickets = ref<Record<string, string>>({})

const STATUS_CHIPS = computed<Array<{ value: StatusFilter; label: string }>>(() => [
  { value: '', label: t('mini.reports.statusAll') },
  { value: 'RECEIVED', label: t('mini.reports.statusReceived') },
  { value: 'IN_REVIEW', label: t('mini.reports.statusInReview') },
  { value: 'RESOLVED', label: t('mini.reports.statusResolved') },
  { value: 'DISMISSED', label: t('mini.reports.statusDismissed') },
])

const filtered = computed(() => statusFilter.value === ''
  ? items.value
  : items.value.filter((item) => item.status === statusFilter.value))

function statusLabel(status: MyReport['status']): string {
  switch (status) {
    case 'RECEIVED': return t('mini.reports.statusReceived')
    case 'IN_REVIEW': return t('mini.reports.statusInReview')
    case 'RESOLVED': return t('mini.reports.statusResolved')
    case 'DISMISSED': return t('mini.reports.statusDismissed')
  }
}

function statusClass(status: MyReport['status']): string {
  if (status === 'RESOLVED') return 'v2-reports__status--ok'
  if (status === 'DISMISSED') return 'v2-reports__status--muted'
  if (status === 'IN_REVIEW') return 'v2-reports__status--warn'
  return 'v2-reports__status--info'
}

function reasonLabel(reason: MyReport['reason']): string {
  switch (reason) {
    case 'SPAM': return t('mini.reports.reasonSpam')
    case 'HARASSMENT': return t('mini.reports.reasonHarassment')
    case 'FRAUD': return t('mini.reports.reasonFraud')
    case 'PRIVACY_LEAK': return t('mini.reports.reasonPrivacy')
    case 'ILLEGAL': return t('mini.reports.reasonIllegal')
    case 'OTHER': return t('mini.reports.reasonOther')
  }
}

function targetLabel(type: MyReport['targetType']): string {
  switch (type) {
    case 'CONTENT': return t('mini.reports.targetContent')
    case 'COMMENT': return t('mini.reports.targetComment')
    case 'LISTING': return t('mini.reports.targetListing')
    case 'COURSE': return t('mini.reports.targetCourse')
    case 'USER': return t('mini.reports.targetUser')
    case 'DIRECT_MESSAGE': return t('mini.reports.targetDirectMessage')
  }
}

/** 只有能落到真实页面的目标才给入口；COMMENT/COURSE 不摆假链接。 */
function targetPathOf(item: MyReport): string {
  switch (item.targetType) {
    case 'CONTENT': return contentDetailPath(item.targetId)
    case 'USER': return `/v2/pages/user-profile/index?userId=${encodeURIComponent(item.targetId)}`
    case 'LISTING': return `/v2/pages-trade/secondhand-order/index?listingId=${encodeURIComponent(item.targetId)}`
    default: return ''
  }
}

function openTarget(item: MyReport): void {
  const url = targetPathOf(item)
  if (!url) return
  void Taro.navigateTo({ url }).catch(() => {
    feigeToast(t('mini.misc.pageOpenFailed'))
  })
}

async function requestSupport(item: MyReport): Promise<void> {
  if (item.targetType !== 'DIRECT_MESSAGE' || supportingReportId.value) return
  supportingReportId.value = item.id
  try {
    const ticket = await createReportFeedbackTicket(item.id)
    supportTickets.value = { ...supportTickets.value, [item.id]: ticket.feedbackId }
    feigeToast(t('mini.reports.supportTicketCreatedToast'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.reports.supportTicketFailed')))
  } finally {
    supportingReportId.value = ''
  }
}

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  moreError.value = ''
  nextCursor.value = null
  hasMore.value = false
  try {
    const page = await listMyReports({ limit: PAGE_SIZE })
    items.value = page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    state.value = page.items.length > 0 ? 'success' : 'empty'
  } catch (cause) {
    errorText.value = errorTextOf(cause, t('mini.reports.loadFailed'))
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (loadingMore.value || !hasMore.value || nextCursor.value === null) return
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await listMyReports({ cursor: nextCursor.value, limit: PAGE_SIZE })
    const known = new Set(items.value.map((item) => item.id))
    items.value = [...items.value, ...page.items.filter((item) => !known.has(item.id))]
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    moreError.value = errorTextOf(cause, t('mini.reports.loadFailed'))
  } finally {
    loadingMore.value = false
  }
}

function switchStatus(value: StatusFilter): void {
  statusFilter.value = value
}

onMounted(() => {
  void load()
})

defineExpose({
  state,
  errorText,
  items,
  filtered,
  statusFilter,
  hasMore,
  loadingMore,
  STATUS_CHIPS,
  switchStatus,
  load,
  loadMore,
  statusLabel,
  statusClass,
  reasonLabel,
  targetLabel,
  targetPathOf,
  openTarget,
  supportingReportId,
  supportTickets,
  requestSupport,
})
</script>

<style lang="scss">
.v2-reports {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 0 28rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__head { display: flex; flex-direction: column; gap: 8rpx; padding: 8rpx 0 18rpx; }
  &__subtitle { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__chips {
    display: block;
    width: 100%;
    overflow-x: auto;
    overflow-y: hidden;
    -webkit-overflow-scrolling: touch;
    scrollbar-width: none;
    white-space: nowrap;
    margin-bottom: 16rpx;
  }
  &__chip-row { display: inline-flex; gap: 14rpx; padding: 4rpx 2rpx 8rpx; }
  &__chip {
    display: flex; align-items: center; height: 60rpx; padding: 0 26rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted);
    text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
    &--on { background: var(--feige-text); text { color: var(--feige-bg); font-weight: 600; } }
  }
  /* loading / error / empty 改走全局 .feige-phase / FeigeErrorPhase / .feige-empty */
  &__list { display: flex; flex-direction: column; gap: 18rpx; }
  &__card {
    background: var(--feige-surface); border-radius: var(--feige-radius-lg);
    padding: 24rpx; display: flex; flex-direction: column; gap: 10rpx;
  }
  &__card-head { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
  &__target { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; }
  &__status {
    flex-shrink: 0; padding: 4rpx 16rpx; border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &--info { background: var(--feige-primary-soft); color: var(--feige-primary); }
    &--warn { background: var(--feige-warning-bg); color: var(--feige-warning); }
    &--ok { background: var(--feige-success-bg); color: var(--feige-success-text); }
    &--muted { background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  }
  &__reason, &__detail, &__time {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6;
  }
  &__detail { color: var(--feige-text); }
  &__decision {
    margin-top: 4rpx; padding: 16rpx 18rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted); display: flex; flex-direction: column; gap: 6rpx;
  }
  &__decision-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__decision-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__link {
    align-self: flex-start; margin-top: 4rpx; padding: 0 24rpx; height: 60rpx; line-height: 60rpx;
    border-radius: var(--feige-radius-full); background: transparent; color: var(--feige-primary);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 1PX solid var(--feige-primary); border-radius: var(--feige-radius-full); }
  }
  &__ghost {
    height: 68rpx; line-height: 68rpx; padding: 0 30rpx; border-radius: var(--feige-radius-full);
    background: transparent; color: var(--feige-text-secondary);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    &::after { border: 1PX solid var(--feige-border); border-radius: var(--feige-radius-full); }
  }
}
</style>
