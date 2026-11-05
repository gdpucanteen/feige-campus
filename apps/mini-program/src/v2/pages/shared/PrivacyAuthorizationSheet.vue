<template>
  <!--
    微信隐私授权全局半屏弹层（V-21）：由 privacy-authorize.ts 的事件总线驱动。
    同意按钮必须是 open-type="agreePrivacyAuthorization"——微信据此记录用户同意，
    tap 事件里再 resolve({event:'agree'})，这是官方骨架；普通按钮/showModal 不构成授权。
  -->
  <view v-if="visible" class="privacy-sheet__mask">
    <view class="privacy-sheet__panel">
      <text class="privacy-sheet__title">{{ t('mini.privacy.sheetTitle') }}</text>
      <text class="privacy-sheet__body">{{ t('mini.privacy.sheetBody') }}</text>
      <text
        class="privacy-sheet__link"
        @tap="openContract"
      >{{ t('mini.privacy.viewContract') }}</text>
      <button
        class="privacy-sheet__agree"
        open-type="agreePrivacyAuthorization"
        @agreeprivacyauthorization="onAgree"
      >{{ t('mini.privacy.agree') }}</button>
      <button class="privacy-sheet__disagree" @tap="onDisagree">
        {{ t('mini.privacy.disagree') }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import { onMounted, onUnmounted, ref } from 'vue'
import { useMiniI18n } from '../../i18n'
import {
  PRIVACY_NEEDED_EVENT,
  agreePrivacy,
  disagreePrivacy,
  isPrivacyPending,
} from '../../shared/privacy-authorize'

const { t } = useMiniI18n()
const visible = ref(false)

// 单监听按载荷分流（true=需要授权，false=已释放）：避免双监听对同一事件的次序依赖。
function onPrivacyEvent(pending: boolean): void {
  visible.value = pending
}

function onAgree(): void {
  agreePrivacy('privacy-sheet-agree')
}

function onDisagree(): void {
  disagreePrivacy()
}

function openContract(): void {
  void Taro.navigateTo({
    url: `/v2/pages/agreement/index?docKey=PRIVACY_POLICY`,
  }).catch(() => undefined)
}

onMounted(() => {
  // 防御：部分测试环境/非常规宿主的 Taro mock 不带 eventCenter——静默跳过订阅，
  // 不让合规弹层拖垮宿主页面挂载（弹层缺席 ≠ 页面坏死）。
  const center = (Taro as { eventCenter?: { on: (n: string, cb: (pending: boolean) => void) => void; off: (n: string, cb: (pending: boolean) => void) => void } | undefined }).eventCenter
  if (center) {
    center.on(PRIVACY_NEEDED_EVENT, onPrivacyEvent)
  }
  // 挂载时若回调已先于本页注册（用户在别的页面触发过但尚未决定），补一次显隐同步。
  if (isPrivacyPending()) {
    visible.value = true
  }
})

onUnmounted(() => {
  const center = (Taro as { eventCenter?: { off: (n: string, cb: (pending: boolean) => void) => void } | undefined }).eventCenter
  center?.off(PRIVACY_NEEDED_EVENT, onPrivacyEvent)
})
</script>

<style lang="scss">
.privacy-sheet__mask {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.5);
  z-index: 9999;
  display: flex;
  align-items: flex-end;
}

.privacy-sheet__panel {
  width: 100%;
  background: #fff;
  border-radius: 24rpx 24rpx 0 0;
  padding: 40rpx 40rpx calc(40rpx + env(safe-area-inset-bottom));
  display: flex;
  flex-direction: column;
  gap: 24rpx;
}

.privacy-sheet__title {
  font-size: calc(32rpx * var(--feige-font-scale, 1));
  font-weight: 600;
  color: #1f2329;
}

.privacy-sheet__body {
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  color: #646a73;
  line-height: 1.6;
}

.privacy-sheet__link {
  font-size: calc(26rpx * var(--feige-font-scale, 1));
  color: #2f6bff;
  text-decoration: underline;
}

.privacy-sheet__agree {
  background: #2f6bff;
  color: #fff;
  font-size: calc(30rpx * var(--feige-font-scale, 1));
  border-radius: 16rpx;
}

.privacy-sheet__disagree {
  background: #f2f3f5;
  color: #646a73;
  font-size: calc(30rpx * var(--feige-font-scale, 1));
  border-radius: 16rpx;
}
</style>
