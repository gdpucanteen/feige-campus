<template>
  <view>
    <view :style="{ fontSize: (props.fontSize||20)*2+'rpx', color: props.color, fontWeight: props.fontWeight, textAlign: props.textAlign || 'left' }">{{ props.content }}</view>
    <view v-if="props.subTitle" :style="{ fontSize: '26rpx', color: props.subColor, marginTop: '8rpx', textAlign: props.textAlign || 'left' }">{{ props.subTitle }}</view>
    <view v-if="props.showDivider" :style="{ height: '2rpx', background: props.dividerColor, marginTop: '16rpx' }" />
  </view>
</template>

<script setup lang="ts">
// eslint-disable-next-line @typescript-eslint/no-explicit-any
defineProps<{ block: any; props: Record<string, any> }>()
</script>
