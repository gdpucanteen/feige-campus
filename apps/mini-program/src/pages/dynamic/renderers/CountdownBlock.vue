<template>
  <view :style="getWrapperStyle(p)">
    <view style="text-align: center; padding: 24rpx">
      <text style="font-size: 48rpx; font-weight: bold; color: #ff4d4f">{{ remaining }}</text>
      <text style="font-size: 24rpx; color: #999; display: block; margin-top: 8rpx">{{ p.label || '距活动结束' }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed, ref, onMounted, onUnmounted } from 'vue'

interface CountdownBlockData {
  endTime?: string
  label?: string
  bgColor?: string
  borderRadius?: number
}

interface BlockData {
  id?: string
  type?: string
  props?: CountdownBlockData
}

const props = defineProps<{ block: BlockData; props: CountdownBlockData; countdownMap?: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})

const remaining = ref('00:00:00')
let timer: ReturnType<typeof setInterval> | null = null

const updateCountdown = () => {
  if (!p.value.endTime) return
  const end = new Date(p.value.endTime).getTime()
  const now = Date.now()
  const diff = Math.max(0, end - now)
  const days = Math.floor(diff / 86400000)
  const hours = Math.floor((diff % 86400000) / 3600000)
  const mins = Math.floor((diff % 3600000) / 60000)
  const secs = Math.floor((diff % 60000) / 1000)
  remaining.value = (days > 0 ? days + '天 ' : '') + `${String(hours).padStart(2, '0')}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`
}

onMounted(() => {
  updateCountdown()
  timer = setInterval(updateCountdown, 1000)
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
})
</script>
