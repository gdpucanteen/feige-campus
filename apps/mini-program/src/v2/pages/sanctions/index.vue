<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-sanctions feige-page">
    <FeigeTopbar :title="t('mini.sanctions.title')" />
    <view v-if="loading" class="v2-sanctions__state">{{ t('mini.common.loading') }}</view>
    <view v-else-if="error" class="v2-sanctions__state v2-sanctions__state--error">
      <text>{{ error }}</text><text class="v2-sanctions__retry" @tap="load">{{ t('mini.common.retry') }}</text>
    </view>
    <view v-else-if="items.length === 0" class="v2-sanctions__state">{{ t('mini.sanctions.empty') }}</view>
    <view v-for="item in items" :key="item.sanctionId" class="v2-sanctions__card">
      <view class="v2-sanctions__heading">
        <text>{{ item.active ? t('mini.sanctions.active') : t('mini.sanctions.history') }}</text>
        <text>{{ item.actionLabels.length ? item.actionLabels.map(action => action.label).join('、') : t('mini.sanctions.other') }}</text>
      </view>
      <text class="v2-sanctions__reason">{{ item.publicReason }}</text>
      <text class="v2-sanctions__meta">{{ t('mini.sanctions.starts', { time: format(item.startsAt) }) }}</text>
      <text class="v2-sanctions__meta">{{ t('mini.sanctions.ends', { time: item.endsAt ? format(item.endsAt) : t('mini.sanctions.noEnd') }) }}</text>
      <text v-if="item.revokedAt" class="v2-sanctions__meta">{{ t('mini.sanctions.revoked') }} · {{ format(item.revokedAt) }}</text>
      <view v-if="item.appealStatus" class="v2-sanctions__appeal-result" data-test="appeal-result">
        <text class="v2-sanctions__meta">{{ appealStatusLabel(item.appealStatus) }}</text>
        <text v-if="item.appealSubmittedAt" class="v2-sanctions__meta">
          {{ t('mini.sanctions.appealSubmittedAt', { time: format(item.appealSubmittedAt) }) }}
        </text>
        <text v-if="item.appealReviewedAt" class="v2-sanctions__meta">
          {{ t('mini.sanctions.appealReviewedAt', { time: format(item.appealReviewedAt) }) }}
        </text>
        <text v-if="item.appealReviewReason" class="v2-sanctions__reason">
          {{ t('mini.sanctions.appealReviewReason') }}{{ item.appealReviewReason }}
        </text>
      </view>
      <view v-if="item.fulfillmentPaths.length" class="v2-sanctions__paths">
        <text v-for="path in item.fulfillmentPaths" :key="path" class="v2-sanctions__link" @tap="openPath(path)">{{ pathLabel(path) }}</text>
      </view>
      <view v-if="item.active && item.appealStatus !== 'OPEN'" class="v2-sanctions__appeal">
        <textarea v-if="appealing === item.sanctionId" v-model="reason" :maxlength="2000" :placeholder="t('mini.sanctions.reason')"
          placeholder-class="feige-ph" cursor-spacing="20" />
        <text v-if="appealing === item.sanctionId && appealError" class="v2-sanctions__inline-error">{{ appealError }}</text>
        <button v-if="appealing !== item.sanctionId" class="feige-btn" data-test="appeal-open" @tap="openAppeal(item.sanctionId)">{{ t('mini.sanctions.appeal') }}</button>
        <button v-else class="feige-btn" data-test="appeal-submit" :disabled="submitting || !reason.trim()" @tap="submitAppeal(item.sanctionId)">{{ t('mini.sanctions.submit') }}</button>
      </view>
    </view>
    <text v-if="pageError" data-test="page-error" class="v2-sanctions__inline-error">{{ pageError }}</text>
    <button v-if="hasMore" class="feige-btn feige-btn--ghost" data-test="load-more" :disabled="loadingMore" @tap="loadMore">{{ t('mini.sanctions.more') }}</button>
    <view v-if="success" class="v2-sanctions__success">{{ success }}</view>
  </view>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { useMiniI18n } from '../../i18n'
import FeigeTopbar from '../shared/FeigeTopbar.vue'
import { useFontScale } from '../../shared/theme'
import { generateIdempotencyKey } from '../../services/api/client'
import { appealMySchoolSanction, listMySchoolSanctions, type SelfSchoolUserSanction } from '../../services/api/identity'

const { t } = useMiniI18n()
// 皮肤/字号都靠 page-meta 的 page-style 注入：本页此前漏挂，整套皮肤令牌在这页不生效（2026-12-01 补）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const items = ref<SelfSchoolUserSanction[]>([])
const cursor = ref<string | null>(null)
const hasMore = ref(false)
const loading = ref(true)
const loadingMore = ref(false)
const submitting = ref(false)
const error = ref('')
const pageError = ref('')
const appealError = ref('')
const success = ref('')
const appealing = ref('')
const reason = ref('')
const appealAttempt = ref<{ sanctionId: string; reason: string; key: string } | null>(null)

async function fetchPage(next = false): Promise<void> {
  const page = await listMySchoolSanctions({
    ...(next && cursor.value ? { cursor: cursor.value } : {}), limit: 20,
  })
  items.value = next ? [...items.value, ...page.items] : page.items
  cursor.value = page.nextCursor
  hasMore.value = page.hasMore
}

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  pageError.value = ''
  try { await fetchPage() } catch { error.value = t('mini.sanctions.loadFailed') }
  finally { loading.value = false }
}

async function loadMore(): Promise<void> {
  if (!hasMore.value || loadingMore.value) return
  loadingMore.value = true
  pageError.value = ''
  try { await fetchPage(true) } catch { pageError.value = t('mini.sanctions.loadFailed') }
  finally { loadingMore.value = false }
}

function openAppeal(id: string): void {
  appealing.value = id
  reason.value = ''
  success.value = ''
  appealError.value = ''
  appealAttempt.value = null
}

async function submitAppeal(id: string): Promise<void> {
  const text = reason.value.trim()
  if (!text || submitting.value) return
  if (appealAttempt.value?.sanctionId !== id || appealAttempt.value.reason !== text) {
    appealAttempt.value = { sanctionId: id, reason: text, key: generateIdempotencyKey() }
  }
  submitting.value = true
  appealError.value = ''
  try {
    await appealMySchoolSanction(id, { reason: text },
      { idempotencyKey: appealAttempt.value.key, skipRetry: true })
    appealing.value = ''
    appealAttempt.value = null
    success.value = t('mini.sanctions.appealSubmitted')
  } catch { appealError.value = t('mini.sanctions.appealFailed') }
  finally { submitting.value = false }
}

function format(value: string): string { return new Date(value).toLocaleString() }
function appealStatusLabel(status: SelfSchoolUserSanction['appealStatus']): string {
  switch (status) {
    case 'OPEN': return t('mini.sanctions.status.OPEN')
    case 'UPHELD': return t('mini.sanctions.status.UPHELD')
    case 'REJECTED': return t('mini.sanctions.status.REJECTED')
    default: return ''
  }
}
function pathLabel(path: string): string {
  if (path === '/v2/pages-trade/secondhand-order/index?tab=BUYER') return t('mini.sanctions.buyerOrders')
  if (path === '/v2/pages-trade/secondhand-order/index?tab=SELLER') return t('mini.sanctions.sellerOrders')
  if (path === '/v2/pages-trade/errand-order/index?role=PUBLISHER') return t('mini.sanctions.publisherOrders')
  if (path === '/v2/pages-trade/errand-order/index?role=RIDER') return t('mini.sanctions.riderOrders')
  return t('mini.sanctions.other')
}
function openPath(path: string): void { Taro.navigateTo({ url: path }) }
onMounted(load)
</script>

<style scoped lang="scss">
.v2-sanctions { padding: 24rpx; }
.v2-sanctions__state { margin: 20rpx 0; padding: 28rpx; border-radius: 8rpx; background: var(--feige-surface); }
.v2-sanctions__card { margin: 20rpx 0; padding: var(--feige-card-pad); border-radius: 8rpx; background: var(--feige-surface); }
.v2-sanctions__state { text-align: center; color: var(--feige-text-secondary); }
.v2-sanctions__state--error { color: var(--feige-danger); }
.v2-sanctions__retry, .v2-sanctions__link { display: block; margin-top: 16rpx; color: var(--feige-primary); }
.v2-sanctions__heading, .v2-sanctions__meta, .v2-sanctions__reason { display: block; margin-bottom: 16rpx; }
.v2-sanctions__appeal-result { margin: 20rpx 0; padding: 16rpx; border-radius: 8rpx; background: var(--feige-surface-muted); }
.v2-sanctions__heading { font-weight: 700; }
.v2-sanctions__meta { color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
.v2-sanctions__reason { line-height: 1.6; }
.v2-sanctions__inline-error { display: block; margin: 12rpx 0; color: var(--feige-danger); }
.v2-sanctions__paths { margin: 20rpx 0; }
.v2-sanctions__appeal textarea {
  box-sizing: border-box;
  width: 100%;
  min-height: 180rpx;
  margin: 16rpx 0;
  padding: 16rpx;
  color: var(--feige-text);
  background: var(--feige-input-bg);
  border: var(--feige-input-border-width) solid var(--feige-input-border-color);
  border-radius: var(--feige-input-radius);
}
.v2-sanctions__success { color: var(--feige-success-text); text-align: center; }
</style>
