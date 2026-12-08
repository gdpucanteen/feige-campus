<template>
  <view class="lowcode-rich-text" :style="rootStyle">
    <view
      v-for="(block, index) in blocks"
      :key="index"
      :class="`lowcode-rich-text__${block.kind}`"
      :style="blockStyle"
    >
      <text>{{ block.text }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed } from 'vue'

/**
 * 富文本（受限 Markdown）：解析 #/##/### 标题、- 列表、段落。
 * 新增 fontSize/lineHeight/textColor/textAlign 为可选排版配置；未配置时不注入行内样式，
 * 完全回退既有字号/颜色默认，旧节点行为不变。颜色未指定时走 --feige-text。
 */
const props = defineProps<{
  markdown: string
  fontSize?: number
  lineHeight?: number
  textColor?: string
  textAlign?: string
}>()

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

/** 行高/对齐作用于根容器，向下继承。 */
const rootStyle = computed(() => {
  const style: Record<string, string> = {}
  if (props.lineHeight !== undefined) style['line-height'] = String(props.lineHeight)
  if (props.textAlign) style['text-align'] = props.textAlign
  return style
})

/** 字号/颜色作用到每个块，覆盖 .lowcode-rich-text__* 的默认值。 */
const blockStyle = computed(() => {
  const style: Record<string, string> = {}
  if (props.fontSize !== undefined) style['font-size'] = `calc(${rpxLength(props.fontSize)} * var(--feige-font-scale, 1))`
  if (props.textColor) style.color = props.textColor
  return style
})
</script>

<style>
.lowcode-rich-text { display: flex; flex-direction: column; gap: 12rpx; line-height: 1.7; }
.lowcode-rich-text__heading { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
.lowcode-rich-text__paragraph, .lowcode-rich-text__bullet { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
</style>
