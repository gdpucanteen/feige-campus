<template>
  <view :style="{ background: 'linear-gradient(135deg, ' + (props.gradientFrom || '#667eea') + ', ' + (props.gradientTo || '#764ba2') + ')', height: (props.height || 120) * 2 + 'rpx', borderRadius: (props.borderRadius || 0) * 2 + 'rpx', display: 'flex', alignItems: 'center', padding: '0 40rpx' }">
    <text v-if="props.showIcon" :style="{ fontSize: (props.iconSize || 40) * 2 + 'rpx', marginRight: '32rpx' }">{{ props.icon || '🍲' }}</text>
    <view :style="{ textAlign: props.textAlign || 'left', flex: 1 }">
      <text :style="{ fontSize: (props.titleSize || 24) * 2 + 'rpx', fontWeight: '800', color: props.textColor || '#fff' }">{{ props.title }}</text>
      <text v-if="props.subtitle" :style="{ fontSize: (props.subtitleSize || 14) * 2 + 'rpx', color: props.textColor || '#fff', opacity: 0.8, display: 'block', marginTop: '8rpx' }">{{ props.subtitle }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
