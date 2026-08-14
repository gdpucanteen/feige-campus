<template>
  <view>
    <button :style="getBtnStyle(props)" @tap="onTap">{{ props.text }}</button>
  </view>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { getBtnStyle, handleAction } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
const { t } = useI18n()
const onTap = () => handleAction(props, t)
</script>
