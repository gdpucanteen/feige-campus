<template>
  <!-- 用户卡片 -->
  <div
    v-if="type === 'user-card'"
    :style="{ background: data.bgColor || '#fff', display: 'flex', alignItems: 'center', gap: '12px' }"
  >
    <div
      v-if="data.showAvatar"
      :style="{ width: (data.avatarSize||48)+'px', height: (data.avatarSize||48)+'px', borderRadius: '50%', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff', fontSize: (data.avatarSize||48)*0.4+'px' }"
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
        >积分: 1000</span>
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
    :style="{ background: data.bgColor || '#4f46e5', color: data.textColor || '#fff', textAlign: 'center', fontSize: (data.fontSize||16)+'px', fontWeight: '600' }"
  >
    <span>{{ data.label }}</span>
    <span style="margin-left:8px;font-size:1.2em">00:00:00</span>
  </div>

  <!-- 优惠券 -->
  <div
    v-else-if="type === 'coupon'"
    :style="{ background: data.bgColor || '#ff4d4f', color: data.textColor || '#fff', borderRadius: (data.borderRadius||8)+'px', display: 'flex', alignItems: 'center', overflow: 'hidden', opacity: data.expired ? 0.5 : 1 }"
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
    :style="{ background: data.bgColor || '#fff', borderRadius: (data.borderRadius||12)+'px', overflow: 'hidden', boxShadow: '0 2px 12px rgba(0,0,0,0.08)' }"
  >
    <div :style="{ height: '140px', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '32px', color: '#ccc' }">
      <img
        v-if="data.image"
        :src="data.image"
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
        已报名 {{ data.joinCount || 0 }} 人
      </div>
    </div>
  </div>

  <!-- 悬浮按钮 -->
  <div v-else-if="type === 'float-button'">
    <div :style="{ position: 'relative', display: 'flex', justifyContent: data.position?.includes('right') ? 'flex-end' : 'flex-start' }">
      <div :style="{ width: (data.size||48)+'px', height: (data.size||48)+'px', borderRadius: '50%', background: data.bgColor, color: data.textColor, display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: (data.size||48)*0.5+'px', boxShadow: '0 4px 12px rgba(0,0,0,0.2)' }">
        {{ data.icon || '➕' }}
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { BlockProps } from './shared'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

defineProps<{
  type: string
  data: BlockProps
}>()
</script>
