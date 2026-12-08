<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-sub-manage">
    <!-- 配置表加载相位：加载中 / 失败（可重试）/ 成功三态；失败绝不伪装成"暂未开通" -->
    <feige-loading v-if="state === 'loading'" class="v2-sub-manage__phase" :text="t('mini.tpl.loading-2')" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-sub-manage__body">
      <!-- 说明文案：微信订阅消息是一次性授权，每 accept 一次只能下发一条 -->
      <view class="v2-sub-manage__intro">
        <text class="v2-sub-manage__intro-title">{{ t('mini.subscribe.introTitle') }}</text>
        <text class="v2-sub-manage__intro-body">{{ t('mini.subscribe.introBody') }}</text>
      </view>

      <!-- 各订阅类型：一行一条；weapp 行尾是"重新授权"按钮，H5 没有该 API，行尾换如实说明 -->
      <view class="v2-sub-manage__card">
        <view
          v-for="row in rows"
          :key="row.kind"
          class="v2-sub-manage__row"
        >
          <view class="v2-sub-manage__row-main">
            <text class="v2-sub-manage__row-label">{{ row.label }}</text>
            <text class="v2-sub-manage__row-hint">{{ configured[row.kind] ? row.hint : t('mini.subscribe.notConfigured') }}</text>
          </view>
          <!-- H5 没有 requestSubscribeMessage（shared/subscribe.ts 只能把全部 kind 归入 rejected），
               继续渲染按钮就是假按钮：换成平台事实说明 -->
          <button
            v-if="feigeWeappRuntime"
            class="v2-sub-manage__btn feige-press"
            :disabled="busyKind === row.kind || !configured[row.kind]"
            @tap="reauthorize(row.kind)"
          >{{ busyKind === row.kind ? t('mini.subscribe.requesting') : t('mini.subscribe.reauthorize') }}</button>
          <text v-else class="v2-sub-manage__row-h5hint">{{ t('mini.subscribe.h5UnavailableHint') }}</text>
        </view>
      </view>

      <text class="v2-sub-manage__footnote">{{ t('mini.subscribe.footnote') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 微信订阅消息管理页（V111 渠道配置客户端配套）。
 *
 * 与 /v2/pages/notification-settings（站内通知开关 + 免打扰）不同：本页管的是
 * **微信一次性订阅消息**——用户在微信里收到的那条服务通知。微信订阅消息每授权一次
 * 只能下发一条，所以这里不做"常开"开关，而是提供"重新授权"入口；关键动作成功后
 * 也会由 shared/subscribe.ts 静默触发一次授权。
 *
 * 模板 ID 由服务端渠道配置下发（GET /notification-subscriptions，M2-2）：未配置的 kind
 * 在本页显示"暂未开通"并禁用授权按钮，不再假装能授权。配置表加载有独立相位
 * （loading / error 可重试 / success）——shared/subscribe.ts 的 subscribeTemplateIds()
 * 会把失败吞成空表（那是给"静默触发"用的容错口径），管理页必须能区分"加载失败"与
 * "确实未配置"，所以这里直连 listNotificationSubscriptions 自取（过滤规则与其保持一致）。
 *
 * H5 端没有 Taro.requestSubscribeMessage（shared/subscribe.ts 只能把全部 kind 归入 rejected），
 * 行内不渲染授权按钮，改为如实说明：微信订阅消息仅微信小程序端可用，H5 使用站内通知。
 */
import { onMounted, ref } from 'vue'
import { feigeToast } from '../../shared/toast'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { requestSubscribe, type SubscribeKind } from '../../shared/subscribe'
import { listNotificationSubscriptions } from '../../services/api/content'
import { describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeLoading from '../shared/FeigeLoading.vue'

const { t } = useMiniI18n()
usePageTitle('mini.subscribe.entryTitle')
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

interface SubscribeRow {
  kind: SubscribeKind
  get label(): string
  get hint(): string
}

const rows: SubscribeRow[] = [
  {
    kind: 'SOCIAL_COMMENT',
    get label() { return t('mini.subscribe.socialCommentLabel') },
    get hint() { return t('mini.subscribe.socialCommentHint') },
  },
  {
    kind: 'TRADE_ORDER',
    get label() { return t('mini.subscribe.tradeOrderLabel') },
    get hint() { return t('mini.subscribe.tradeOrderHint') },
  },
  {
    kind: 'ERRAND_ACCEPTED',
    get label() { return t('mini.subscribe.errandLabel') },
    get hint() { return t('mini.subscribe.errandHint') },
  },
  {
    kind: 'SOCIAL_INTERACTION',
    get label() { return t('mini.subscribe.interactionLabel') },
    get hint() { return t('mini.subscribe.interactionHint') },
  },
]

const busyKind = ref<SubscribeKind | ''>('')
/** 服务端已配置的模板表（kind → 模板 ID）；未配置的 kind 禁用授权按钮。 */
const configured = ref<Record<string, string>>({})
const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    const response = await listNotificationSubscriptions()
    // 与 shared/subscribe.ts 同一条过滤规则：kind 与模板 ID 都非空才算"已配置"
    const table: Record<string, string> = {}
    for (const item of response.items ?? []) {
      if (item.kind && item.subscribeTemplateId) table[item.kind] = item.subscribeTemplateId
    }
    configured.value = table
    state.value = 'success'
  } catch (cause) {
    // 失败进入可重试的错误态（通用失败文案），绝不落回"每行暂未开通"的假象
    const info = describePageError(cause)
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function reauthorize(kind: SubscribeKind): Promise<void> {
  if (busyKind.value) return
  busyKind.value = kind
  try {
    const result = await requestSubscribe([kind])
    // 一次性授权：不区分 accept/reject 弹不同文案（用户拒绝也不该被追问），统一提示已处理
    feigeToast(result.accepted.length > 0 ? t('mini.subscribe.authorized') : t('mini.subscribe.requestedSilently'))
  } finally {
    busyKind.value = ''
  }
}

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-sub-manage {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));

  &__body { padding: 24rpx 28rpx 0; display: flex; flex-direction: column; gap: 28rpx; }
  &__intro { display: flex; flex-direction: column; gap: 8rpx; padding: 8rpx 0; }
  &__intro-title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__intro-body { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__card {
    background: transparent; border: 0; border-radius: 0; box-shadow: none;
    padding: 8rpx 0; display: flex; flex-direction: column;
  }
  &__row {
    display: flex; align-items: center; gap: 16rpx;
    padding: 22rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: none; }
  }
  &__row-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__row-label { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__row-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  // H5 行尾的平台说明（替代假按钮）：右对齐、弱化色，说明"仅微信小程序端可用"
  &__row-h5hint {
    flex-shrink: 0;
    max-width: 280rpx;
    text-align: right;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
  }
  &__btn {
    flex-shrink: 0;
    height: 64rpx; line-height: 64rpx; padding: 0 28rpx;
    border: 0; border-radius: var(--feige-radius-full);
    background: var(--feige-cta); color: var(--feige-on-cta);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.5; }
  }
  &__footnote { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
}
</style>
