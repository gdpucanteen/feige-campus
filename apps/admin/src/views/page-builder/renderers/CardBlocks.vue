<template>
  <!-- 用户卡片 -->
  <div
    v-if="type === 'user-card'"
    :style="userCardStyle"
  >
    <div
      v-if="data.showAvatar"
      :style="avatarStyle"
    >
      U
    </div>
    <div style="flex:1">
      <div
        v-if="data.showNickname"
        style="font-size:16px;font-weight:600"
      >{{ t('用户昵称') }}</div>
      <div style="display:flex;gap:8px;margin-top:2px">
        <span
          v-if="data.showScore"
          style="font-size:12px;color:#999"
        >{{ t('积分') }}: 1000</span>
        <span
          v-if="data.showLevel"
          style="font-size:12px;color:#4f46e5"
        >Lv.{{ data.level || 1 }}</span>
      </div>
    </div>
  </div>

  <!-- 倒计时 -->
  <div
    v-else-if="type === 'countdown'"
    :style="countdownStyle"
  >
    <span>{{ data.label }}</span>
    <span style="margin-left:8px;font-size:1.2em">{{ countdownDisplay }}</span>
  </div>

  <!-- 优惠券 -->
  <div
    v-else-if="type === 'coupon'"
    :style="couponStyle"
  >
    <div style="flex:0 0 auto;padding:12px 20px;text-align:center;border-right:2px dashed rgba(255,255,255,0.3)">
      <div style="font-size:24px;font-weight:bold">
        ¥{{ data.amount }}
      </div>
      <div style="font-size:11px;opacity:0.8">
        {{ data.unit }}
      </div>
    </div>
    <div style="flex:1;padding:12px">
      <div style="font-size:14px;font-weight:600">
        {{ data.title }}
      </div>
      <div style="font-size:12px;opacity:0.8;margin-top:2px">
        {{ data.desc }}
      </div>
    </div>
  </div>

  <!-- 活动卡片 -->
  <div
    v-else-if="type === 'activity-card'"
    :style="activityCardStyle"
  >
    <div style="height:140px;background:#f5f5f5;display:flex;align-items:center;justify-content:center;font-size:32px;color:#ccc">
      <img
        v-if="data.image"
        :src="String(data.image)"
        style="width:100%;height:100%;object-fit:cover"
        loading="lazy"
      >
      <span v-else>🎯</span>
    </div>
    <div style="padding:12px 16px">
      <div style="font-size:16px;font-weight:600;margin-bottom:4px">
        {{ data.title }}
      </div>
      <div style="font-size:13px;color:#999;line-height:1.5;margin-bottom:8px">
        {{ data.desc }}
      </div>
      <div style="display:flex;gap:12px;font-size:12px;color:#999">
        <span v-if="data.startTime">🕐 {{ data.startTime }}</span>
        <span v-if="data.location">📍 {{ data.location }}</span>
      </div>
      <div style="margin-top:8px;font-size:12px;color:#4f46e5">
        {{ t('已报名') }} {{ data.joinCount || 0 }} {{ t('人') }}
      </div>
    </div>
  </div>

  <!-- 悬浮按钮 -->
  <div v-else-if="type === 'float-button'">
    <div :style="floatButtonWrapStyle">
      <div :style="floatButtonStyle">
        {{ data.icon || '➕' }}
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, onUnmounted, watch, type CSSProperties } from 'vue'
import type { BlockProps } from './shared'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

const props = defineProps<{
  type: string
  data: BlockProps
}>()

const userCardStyle = computed<CSSProperties>(() => ({
  background: String(props.data.bgColor || '#fff'),
  display: 'flex',
  alignItems: 'center',
  gap: '12px',
}))

const avatarSize = computed(() => Number(props.data.avatarSize || 48))

const avatarStyle = computed<CSSProperties>(() => ({
  width: avatarSize.value + 'px',
  height: avatarSize.value + 'px',
  borderRadius: '50%',
  background: 'linear-gradient(135deg, #667eea, #764ba2)',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  color: '#fff',
  fontSize: avatarSize.value * 0.4 + 'px',
}))

const countdownStyle = computed<CSSProperties>(() => ({
  background: String(props.data.bgColor || '#4f46e5'),
  color: String(props.data.textColor || '#fff'),
  textAlign: 'center',
  fontSize: (Number(props.data.fontSize) || 16) + 'px',
  fontWeight: '600',
}))

// 倒计时实时更新
const countdownDisplay = ref('00:00:00')
let countdownTimer: ReturnType<typeof setInterval> | null = null

const updateCountdown = () => {
  const endTime = props.data.endTime
  if (!endTime) {
    countdownDisplay.value = '00:00:00'
    return
  }
  const end = new Date(String(endTime)).getTime()
  if (isNaN(end)) {
    countdownDisplay.value = '00:00:00'
    return
  }
  const diff = end - Date.now()
  if (diff <= 0) {
    countdownDisplay.value = '00:00:00'
    return
  }
  const days = Math.floor(diff / (1000 * 60 * 60 * 24))
  const hours = Math.floor((diff % (1000 * 60 * 60 * 24)) / (1000 * 60 * 60))
  const minutes = Math.floor((diff % (1000 * 60 * 60)) / (1000 * 60))
  const seconds = Math.floor((diff % (1000 * 60)) / 1000)
  if (days > 0) {
    countdownDisplay.value = `${days}d ${String(hours).padStart(2,'0')}:${String(minutes).padStart(2,'0')}:${String(seconds).padStart(2,'0')}`
  } else {
    countdownDisplay.value = `${String(hours).padStart(2,'0')}:${String(minutes).padStart(2,'0')}:${String(seconds).padStart(2,'0')}`
  }
}

watch(() => props.type, (newType) => {
  if (countdownTimer) { clearInterval(countdownTimer); countdownTimer = null }
  if (newType === 'countdown') {
    updateCountdown()
    countdownTimer = setInterval(updateCountdown, 1000)
  }
}, { immediate: true })

onUnmounted(() => {
  if (countdownTimer) clearInterval(countdownTimer)
})

const couponStyle = computed<CSSProperties>(() => ({
  background: String(props.data.bgColor || '#ff4d4f'),
  color: String(props.data.textColor || '#fff'),
  borderRadius: (Number(props.data.borderRadius) || 8) + 'px',
  display: 'flex',
  alignItems: 'center',
  overflow: 'hidden',
  opacity: props.data.expired ? 0.5 : 1,
}))

const activityCardStyle = computed<CSSProperties>(() => ({
  background: String(props.data.bgColor || '#fff'),
  borderRadius: (Number(props.data.borderRadius) || 12) + 'px',
  overflow: 'hidden',
  boxShadow: '0 2px 12px rgba(0,0,0,0.08)',
}))

const floatButtonWrapStyle = computed<CSSProperties>(() => ({
  position: 'relative',
  display: 'flex',
  justifyContent: String(props.data.position || '').includes('right') ? 'flex-end' : 'flex-start',
}))

const floatButtonSize = computed(() => Number(props.data.size || 48))

const floatButtonStyle = computed<CSSProperties>(() => ({
  width: floatButtonSize.value + 'px',
  height: floatButtonSize.value + 'px',
  borderRadius: '50%',
  background: String(props.data.bgColor || ''),
  color: String(props.data.textColor || ''),
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  fontSize: floatButtonSize.value * 0.5 + 'px',
  boxShadow: '0 4px 12px rgba(0,0,0,0.2)',
}))
</script>
