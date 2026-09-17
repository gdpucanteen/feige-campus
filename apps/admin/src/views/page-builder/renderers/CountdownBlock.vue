<template>
  <div :style="frameStyle">
    <div :style="{ fontSize: toNumber(data.fontSize, 16)+'px', fontWeight: 600, marginBottom: '8px', opacity: 0.9 }">{{ data.label }}</div>
    <div style="display:flex;align-items:center;justify-content:center;gap:6px">
      <div style="display:flex;flex-direction:column;align-items:center">
        <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">{{ String(countdownTime.days).padStart(2, '0') }}</div>
        <span style="font-size:10px;opacity:0.7;margin-top:2px">天</span>
      </div>
      <span style="font-size:1.2em;opacity:0.5">:</span>
      <div style="display:flex;flex-direction:column;align-items:center">
        <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">{{ String(countdownTime.hours).padStart(2, '0') }}</div>
        <span style="font-size:10px;opacity:0.7;margin-top:2px">时</span>
      </div>
      <span style="font-size:1.2em;opacity:0.5">:</span>
      <div style="display:flex;flex-direction:column;align-items:center">
        <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">{{ String(countdownTime.minutes).padStart(2, '0') }}</div>
        <span style="font-size:10px;opacity:0.7;margin-top:2px">分</span>
      </div>
      <span style="font-size:1.2em;opacity:0.5">:</span>
      <div style="display:flex;flex-direction:column;align-items:center">
        <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">{{ String(countdownTime.seconds).padStart(2, '0') }}</div>
        <span style="font-size:10px;opacity:0.7;margin-top:2px">秒</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch, onUnmounted } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const frameStyle = computed(() => ({
  background: `linear-gradient(135deg, ${props.data.bgColor || 'var(--accent, var(--feige-primary))'}, ${props.data.bgColor || 'var(--accent-light, var(--feige-primary-light))'})`,
  color: props.data.textColor || '#fff',
  textAlign: 'center' as const,
  padding: toNumber(props.data.paddingTop, 12) + 'px 16px',
  borderRadius: toNumber(props.data.borderRadius, 8) + 'px',
}))

// P2-26: 倒计时实时更新
const countdownTime = ref({ days: 0, hours: 0, minutes: 0, seconds: 0 })
let countdownTimer: ReturnType<typeof setInterval> | null = null

const updateCountdown = () => {
  const endTime = props.data.endTime
  if (!endTime) {
    countdownTime.value = { days: 0, hours: 0, minutes: 0, seconds: 0 }
    return
  }
  const end = new Date(endTime).getTime()
  if (isNaN(end)) {
    countdownTime.value = { days: 0, hours: 0, minutes: 0, seconds: 0 }
    return
  }
  const diff = end - Date.now()
  if (diff <= 0) {
    countdownTime.value = { days: 0, hours: 0, minutes: 0, seconds: 0 }
    return
  }
  countdownTime.value = {
    days: Math.floor(diff / (1000 * 60 * 60 * 24)),
    hours: Math.floor((diff % (1000 * 60 * 60 * 24)) / (1000 * 60 * 60)),
    minutes: Math.floor((diff % (1000 * 60 * 60)) / (1000 * 60)),
    seconds: Math.floor((diff % (1000 * 60)) / 1000),
  }
}

watch(() => props.data.endTime, () => {
  updateCountdown()
  if (countdownTimer) clearInterval(countdownTimer)
  countdownTimer = setInterval(updateCountdown, 1000)
}, { immediate: true })

onUnmounted(() => {
  if (countdownTimer) clearInterval(countdownTimer)
})

// 暴露内部状态供测试与父级调试（script setup 默认封闭）
defineExpose({ countdownTime })
</script>
