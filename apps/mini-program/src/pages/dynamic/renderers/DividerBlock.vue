<template>
  <view :style="{ height: ((toNumber(p.height, 1)) * 2) + 'rpx', background: p.color || '#f0f0f0', margin: ((toNumber(p.marginTop, 10)) * 2) + 'rpx ' + ((toNumber(p.marginSide, 24)) * 2) + 'rpx' }" />
</template>

<script setup lang="ts">
import { toNumber } from './composables'
import { computed } from 'vue'

interface DividerBlockData {
  height?: number
  color?: string
  marginTop?: number
  marginSide?: number
}

interface BlockData {
  type?: string
  props?: DividerBlockData
}

const props = defineProps<{ block: BlockData; props: DividerBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
