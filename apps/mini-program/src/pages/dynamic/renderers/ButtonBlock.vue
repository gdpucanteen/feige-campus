<template>
  <view :style="getBtnStyle(p)" hover-class="h-dim" :hover-stay-time="90" @tap="handleAction(p)">{{ p.text || '按钮' }}</view>
</template>

<script setup lang="ts">
import { handleAction, getBtnStyle } from './composables'
import { computed } from 'vue'

interface ButtonBlockData {
  text?: string
  bgColor?: string
  textColor?: string
  round?: boolean
  fullWidth?: boolean
  fontSize?: number
  bold?: boolean
  actionType?: string
  actionUrl?: string
}

interface BlockData {
  type?: string
  props?: ButtonBlockData
}

const props = defineProps<{ block: BlockData; props: ButtonBlockData }>()
const p = computed(() => props.props || props.block?.props || {})
</script>
