<template>
  <view :style="{ background: props.bgColor || '#fff', display: 'flex', alignItems: 'center' }" @tap="onTap">
    <view v-if="props.showAvatar" :style="{ width: (props.avatarSize || 48) * 2 + 'rpx', height: (props.avatarSize || 48) * 2 + 'rpx', borderRadius: '50%', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff', fontSize: (props.avatarSize || 48) * 0.8 + 'rpx' }">
      {{ auth.user?.nickname?.[0] || 'U' }}
    </view>
    <view style="flex: 1; margin-left: 24rpx">
      <text v-if="props.showNickname" style="font-size: 32rpx; font-weight: 600">{{ auth.user?.nickname || t('未登录') }}</text>
      <view style="display: flex; gap: 16rpx; margin-top: 4rpx">
        <text v-if="props.showScore" style="font-size: 24rpx; color: #999">积分: {{ auth.user?.score || 0 }}</text>
        <text v-if="props.showLevel" style="font-size: 24rpx; color: #4f46e5">Lv.{{ props.level || 1 }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { handleAction } from './composables'
const auth = useAuthStore()
const { t } = useI18n()
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
const onTap = () => handleAction(props, t)
</script>
