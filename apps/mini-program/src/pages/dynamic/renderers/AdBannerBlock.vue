<template>
  <view @tap="onTap">
    <image v-if="props.src" :src="props.src" mode="aspectFill" :style="{ width: '100%', height: (props.height || 80) * 2 + 'rpx', borderRadius: (props.borderRadius || 12) * 2 + 'rpx' }" />
    <view v-else :style="{ height: (props.height || 80) * 2 + 'rpx', borderRadius: (props.borderRadius || 12) * 2 + 'rpx', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center' }">
      <text style="color: #fff; font-size: 28rpx">广告位</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { handleAction } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
const { t } = useI18n()
const onTap = () => handleAction(props, t)
</script>
