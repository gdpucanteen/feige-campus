<template>
  <view :style="{ height: (toNumber(p.height, 20)) * 2 + 'rpx' }" />
</template>

<script setup lang="ts">
import { toNumber } from './composables'
import { computed } from 'vue'

interface SpacerBlockData {
  height?: number
}

interface BlockData {
  type?: string
  props?: SpacerBlockData
}

const props = defineProps<{ block: BlockData; props: SpacerBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
