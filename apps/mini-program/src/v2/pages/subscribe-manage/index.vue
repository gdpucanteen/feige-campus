<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-sub-manage">
    <view class="v2-sub-manage__body">
      <!-- 说明文案：微信订阅消息是一次性授权，每 accept 一次只能下发一条 -->
      <view class="v2-sub-manage__intro">
        <text class="v2-sub-manage__intro-title">{{ t('mini.subscribe.introTitle') }}</text>
        <text class="v2-sub-manage__intro-body">{{ t('mini.subscribe.introBody') }}</text>
      </view>

      <!-- 各订阅类型：一行一条，右侧"重新授权"按钮 -->
      <view class="v2-sub-manage__card">
        <view
          v-for="row in rows"
          :key="row.kind"
          class="v2-sub-manage__row"
        >
          <view class="v2-sub-manage__row-main">
            <text class="v2-sub-manage__row-label">{{ row.label }}</text>
            <text class="v2-sub-manage__row-hint">{{ row.hint }}</text>
          </view>
          <button
            class="v2-sub-manage__btn feige-press"
            :disabled="busyKind === row.kind"
            @tap="reauthorize(row.kind)"
          >{{ busyKind === row.kind ? t('mini.subscribe.requesting') : t('mini.subscribe.reauthorize') }}</button>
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
 * 模板 ID 当前为本地占位（后端 admin 配置不暴露给用户端），未配置时 requestSubscribe
 * 静默跳过、不弹窗；本页 UI 如实展示各订阅类型，待后端补用户可读配置后自动生效。
 */
import { ref } from 'vue'
import Taro from '@tarojs/taro'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { requestSubscribe, type SubscribeKind } from '../../shared/subscribe'

const { t } = useMiniI18n()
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

async function reauthorize(kind: SubscribeKind): Promise<void> {
  if (busyKind.value) return
  busyKind.value = kind
  try {
    const result = await requestSubscribe([kind])
    // 一次性授权：不区分 accept/reject 弹不同文案（用户拒绝也不该被追问），统一提示已处理
    void Taro.showToast({
      title: result.accepted.length > 0 ? t('mini.subscribe.authorized') : t('mini.subscribe.requestedSilently'),
      icon: 'none',
    })
  } finally {
    busyKind.value = ''
  }
}
</script>

<style lang="scss">
.v2-sub-manage {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));

  &__body { padding: 24rpx 28rpx 0; display: flex; flex-direction: column; gap: 28rpx; }
  &__intro { display: flex; flex-direction: column; gap: 8rpx; padding: 8rpx 0; }
  &__intro-title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__intro-body { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__card {
    background: transparent; border: 0; border-radius: 0; box-shadow: none;
    padding: 8rpx 0; display: flex; flex-direction: column;
  }
  &__row {
    display: flex; align-items: center; gap: 16rpx;
    padding: 22rpx 0; border-bottom: 1rpx solid var(--feige-hairline);
    &:last-child { border-bottom: none; }
  }
  &__row-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__row-label { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__row-hint { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__btn {
    flex-shrink: 0;
    height: 64rpx; line-height: 64rpx; padding: 0 28rpx;
    border: 0; border-radius: var(--feige-radius-full);
    background: var(--feige-cta); color: #ffffff;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.5; }
  }
  &__footnote { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
}
</style>
