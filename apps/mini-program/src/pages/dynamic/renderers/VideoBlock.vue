<template>
  <video :src="p.src" :poster="p.poster"
    :autoplay="p.autoplay" :loop="p.loop" :controls="p.controls"
    :style="{ width: '100%', height: (toNumber(p.height, 200)) * 2 + 'rpx', borderRadius: (toNumber(p.borderRadius, 8)) * 2 + 'rpx' }" />
</template>

<script setup lang="ts">
import { toNumber } from './composables'
import { computed } from 'vue'

interface VideoBlockData {
  src?: string
  poster?: string
  autoplay?: boolean
  loop?: boolean
  controls?: boolean
  height?: number
  borderRadius?: number
}

interface BlockData {
  type?: string
  props?: VideoBlockData
}

const props = defineProps<{ block: BlockData; props: VideoBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
