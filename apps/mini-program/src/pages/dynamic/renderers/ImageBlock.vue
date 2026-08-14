<template>
  <view>
    <image v-if="props.src" :src="props.src" :mode="props.mode || 'aspectFill'"
      :style="{ width: props.width || '100%', height: (props.height || 120) * 2 + 'rpx', borderRadius: (props.borderRadius || 8) * 2 + 'rpx' }"
      @tap="onTap" />
    <view v-else :style="{ width: props.width || '100%', height: (props.height || 120) * 2 + 'rpx', borderRadius: (props.borderRadius || 8) * 2 + 'rpx', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center' }">
      <text style="color:#ccc;font-size:24rpx">请上传图片</text>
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
