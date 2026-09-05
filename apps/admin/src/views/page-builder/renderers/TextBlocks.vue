<template>
  <!-- 文本 -->
  <div
    v-if="type === 'text'"
    :style="textStyle"
  >
    {{ data.content }}
  </div>

  <!-- 标题 -->
  <div v-else-if="type === 'title'">
    <div :style="titleStyle">
      {{ data.content }}
    </div>
    <div
      v-if="data.subTitle"
      :style="subTitleStyle"
    >
      {{ data.subTitle }}
    </div>
    <div
      v-if="data.showDivider"
      :style="dividerStyle"
    />
  </div>

  <!-- 按钮 -->
  <div
    v-else-if="type === 'button'"
    style="padding: 0"
  >
    <button
      :style="btnStyle"
      @click="noop"
    >
      {{ data.text }}
    </button>
  </div>

  <!-- 富文本 (XSS修复: 通过 DOMPurify 净化后渲染) -->
  <div
    v-else-if="type === 'rich-text'"
    :style="richTextStyle"
    v-html="sanitizedHtml"
  />

  <!-- 自定义HTML (XSS修复: 通过 DOMPurify 净化) -->
  <div
    v-else-if="type === 'html'"
    v-html="sanitizedHtml"
  />
</template>

<script setup lang="ts">
import { computed, type CSSProperties } from 'vue'
import { sanitizeHtml, toNumber, type BlockProps } from './shared'

const { type, data } = defineProps<{
  type: string
  data: BlockProps
}>()

const noop = () => { /* noop */ }

const sanitizedHtml = computed(() => sanitizeHtml(data.html))

const titleStyle = computed<CSSProperties>(() => ({
  fontSize: toNumber(data.fontSize, 20) + 'px',
  color: String(data.color || ''),
  fontWeight: String(data.fontWeight || ''),
  textAlign: String(data.textAlign || '') as CSSProperties['textAlign'],
}))

const subTitleStyle = computed<CSSProperties>(() => ({
  fontSize: '13px',
  color: String(data.subColor || ''),
  marginTop: '4px',
  textAlign: String(data.textAlign || '') as CSSProperties['textAlign'],
}))

const dividerStyle = computed<CSSProperties>(() => ({
  height: '1px',
  background: String(data.dividerColor || ''),
  marginTop: '8px',
}))

const richTextStyle = computed<CSSProperties>(() => ({
  fontSize: toNumber(data.fontSize, 14) + 'px',
  color: String(data.color || ''),
  lineHeight: 1.8,
}))

const textStyle = computed<CSSProperties>(() => ({
  fontSize: toNumber(data.fontSize, 14) + 'px',
  color: String(data.color || '#333'),
  fontWeight: String(data.fontWeight || 'normal'),
  textAlign: String(data.textAlign || 'left') as CSSProperties['textAlign'],
  lineHeight: toNumber(data.lineHeight, 1.6),
  letterSpacing: toNumber(data.letterSpacing, 0) + 'px',
  wordBreak: 'break-word',
}))

const btnStyle = computed<CSSProperties>(() => ({
  width: data.fullWidth ? '100%' : 'auto',
  padding: '8px 24px',
  background: String(data.bgColor || ''),
  color: String(data.textColor || ''),
  border: 'none',
  borderRadius: data.round ? '24px' : '6px',
  fontSize: toNumber(data.fontSize, 14) + 'px',
  fontWeight: data.bold ? 'bold' : 'normal',
  cursor: 'pointer',
}))
</script>
