<template>
  <view :style="{ background: p.bgColor || '#fff', display: 'flex', alignItems: 'center' }" @tap="onTap">
    <view v-if="p.showAvatar" :style="{ width: (p.avatarSize || 48) * 2 + 'rpx', height: (p.avatarSize || 48) * 2 + 'rpx', borderRadius: '50%', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff', fontSize: (p.avatarSize || 48) * 0.8 + 'rpx' }">
      {{ auth.user?.nickname?.[0] || 'U' }}
    </view>
    <view style="flex: 1; margin-left: 24rpx">
      <text v-if="p.showNickname" style="font-size: 32rpx; font-weight: 600">{{ auth.user?.nickname || t('未登录') }}</text>
      <view style="display: flex; gap: 16rpx; margin-top: 4rpx">
        <text v-if="p.showScore" style="font-size: 24rpx; color: #999">积分: {{ auth.user?.score || 0 }}</text>
        <text v-if="p.showLevel" style="font-size: 24rpx; color: #4f46e5">Lv.{{ p.level || 1 }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { handleAction } from './composables'
import { computed } from 'vue'

interface UserCardBlockData {
  bgColor?: string
  showAvatar?: boolean
  avatarSize?: number
  showNickname?: boolean
  showScore?: boolean
  showLevel?: boolean
  level?: number
  action?: string
  url?: string
}

interface BlockData {
  type?: string
  props?: UserCardBlockData
}

const auth = useAuthStore()
const { t } = useI18n()
const props = defineProps<{ block: BlockData; props: UserCardBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
const onTap = () => handleAction(props.props || {}, t)
</script>
