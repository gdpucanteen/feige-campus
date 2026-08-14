<template>
  <view
    :style="getFloatStyle(props)"
    @tap="onTap">
    <text :style="{ fontSize: (props.size || 48) * 2 + 'rpx', color: props.textColor || '#fff' }">{{ props.icon || '➕' }}</text>
    <text v-if="props.text" :style="{ fontSize: '24rpx', color: props.textColor || '#fff', marginLeft: '8rpx' }">{{ props.text }}</text>
  </view>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { getFloatStyle, handleAction } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
const { t } = useI18n()
const onTap = () => handleAction(props, t)
</script>
