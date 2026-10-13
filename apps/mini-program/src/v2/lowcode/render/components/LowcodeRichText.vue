<template>
  <view class="lowcode-rich-text">
    <view v-for="(block, index) in blocks" :key="index" :class="`lowcode-rich-text__${block.kind}`">
      <text>{{ block.text }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ markdown: string }>()

type Block = { kind: 'heading' | 'paragraph' | 'bullet'; text: string }
const blocks = computed<Block[]>(() => props.markdown
  .split(/\r?\n/)
  .map((line) => line.trim())
  .filter(Boolean)
  .map((line) => {
    if (line.startsWith('### ')) return { kind: 'heading', text: line.slice(4) }
    if (line.startsWith('## ')) return { kind: 'heading', text: line.slice(3) }
    if (line.startsWith('# ')) return { kind: 'heading', text: line.slice(2) }
    if (line.startsWith('- ')) return { kind: 'bullet', text: `• ${line.slice(2)}` }
    return { kind: 'paragraph', text: line }
  }))
</script>

<style>
.lowcode-rich-text { display: flex; flex-direction: column; gap: 12rpx; line-height: 1.7; }
.lowcode-rich-text__heading { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-rich-text__paragraph, .lowcode-rich-text__bullet { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
</style>