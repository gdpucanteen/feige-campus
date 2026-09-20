<template>
  <view :style="entryStyle" hover-class="h-dim" :hover-stay-time="90" @tap="goAiChat">
    <view class="aichat__icon">🤖</view>
    <view class="aichat__content">
      <text class="aichat__title">{{ p.title || 'AI助手' }}</text>
      <text class="aichat__desc">{{ p.desc || '智能问答，随时为你服务' }}</text>
    </view>
    <view v-if="tokenBalance > 0" class="aichat__token">
      <text class="aichat__token-num">{{ tokenBalance }}</text>
      <text class="aichat__token-unit">Tokens</text>
    </view>
    <text class="aichat__arrow">›</text>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { aiApi } from '@/services/api'
import { getWrapperStyle , toNumber } from './composables'

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const tokenBalance = ref(0)

const entryStyle = computed(() => ({
  ...getWrapperStyle(p.value),
  background: (p.value.bgColor as string) || '#eef2ff',
  borderRadius: (toNumber(p.value.borderRadius, 12)) * 2 + 'rpx',
  padding: (toNumber(p.value.paddingTop, 20)) * 2 + 'rpx 32rpx',
  display: 'flex',
  alignItems: 'center',
  gap: '24rpx',
}))

const goAiChat = () => {
  Taro.navigateTo({ url: '/package_ai/pages/ai-chat/index' })
}

onMounted(async () => {
  try {
    const res = await aiApi.getToken() as { balance?: number; totalTokens?: number; remaining?: number }
    tokenBalance.value = res?.balance ?? res?.totalTokens ?? res?.remaining ?? 0
  } catch {
    // 静默失败
  }
})
</script>

<style scoped>
.aichat__icon { font-size: var(--fs-56); }
.aichat__content { flex: 1; }
.aichat__title { font-size: var(--fs-32); font-weight: 700; color: var(--accent-light); display: block; }
.aichat__desc { font-size: var(--fs-24); color: var(--text-tertiary); display: block; margin-top: 4rpx; }
.aichat__token { text-align: right; }
.aichat__token-num { font-size: var(--fs-28); font-weight: 700; color: var(--accent-light); }
.aichat__token-unit { font-size: var(--fs-20); color: var(--text-tertiary); display: block; }
.aichat__arrow { font-size: var(--fs-36); color: var(--text-disabled); }
</style>
