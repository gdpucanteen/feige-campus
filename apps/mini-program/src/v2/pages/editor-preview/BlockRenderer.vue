<template>
  <View class="preview-block" :style="wrapperStyle">
    <View v-if="block.type === 'title'" class="block-title">
      <Text class="block-title__content" :style="textStyle">{{ textProp('content', '标题') }}</Text>
      <Text v-if="textProp('subTitle')" class="block-title__subtitle">{{ textProp('subTitle') }}</Text>
    </View>

    <Text v-else-if="block.type === 'text'" class="block-text" :style="textStyle">{{ textProp('content', '文本内容') }}</Text>

    <View v-else-if="block.type === 'rich-text'" class="block-rich-text">
      <RichText v-if="safeRichText" :nodes="safeRichText" />
      <Text class="block-rich-text__fallback">{{ richTextPlain }}</Text>
    </View>

    <Button v-else-if="block.type === 'button'" class="block-button" :style="buttonStyle" disabled>
      {{ textProp('text', '按钮') }}
    </Button>

    <View v-else-if="block.type === 'image'" class="block-image">
      <Image v-if="safeImageSrc" :src="safeImageSrc" :style="imageStyle" mode="aspectFill" />
      <Text v-else class="block-placeholder">图片地址不可用</Text>
    </View>

    <View v-else-if="block.type === 'notice'" class="block-notice" :style="noticeStyle">
      <Text class="block-notice__icon">{{ textProp('icon', 'ⓘ') }}</Text>
      <Text class="block-notice__text">{{ textProp('text', '校园通知') }}</Text>
    </View>

    <View v-else-if="block.type === 'grid'" class="block-grid" :style="gridStyle">
      <View v-for="item in gridItems" :key="`${item.text}-${item.icon}`" class="block-grid__item">
        <Text class="block-grid__icon">{{ item.icon }}</Text>
        <Text class="block-grid__label">{{ item.text }}</Text>
      </View>
    </View>

    <View v-else-if="block.type === 'post-list'" class="block-list">
      <Text class="block-section-title">{{ textProp('title', '校园帖子') }}</Text>
      <View v-for="item in previewItems('帖子')" :key="item" class="block-list__row"><Text>{{ item }}</Text><Text class="block-list__meta">刚刚</Text></View>
    </View>

    <View v-else-if="block.type === 'secondhand-list'" class="block-list">
      <Text class="block-section-title">{{ textProp('title', '二手闲置') }}</Text>
      <View v-for="item in previewItems('闲置物品')" :key="item" class="block-list__row"><Text>{{ item }}</Text><Text class="block-list__price">¥ 99</Text></View>
    </View>

    <View v-else-if="block.type === 'errand-list'" class="block-list">
      <Text class="block-section-title">{{ textProp('title', '互助跑腿') }}</Text>
      <View v-for="item in previewItems('待帮助任务')" :key="item" class="block-list__row"><Text>{{ item }}</Text><Text class="block-list__meta">待接单</Text></View>
    </View>

    <View v-else-if="block.type === 'schedule-table'" class="block-schedule">
      <Text class="block-section-title">课程表</Text>
      <View v-for="row in scheduleRows" :key="row.time" class="block-schedule__row">
        <Text class="block-schedule__time">{{ row.time }}</Text><Text>{{ row.course }}</Text>
      </View>
    </View>

    <View v-else-if="block.type === 'chat-entry'" class="block-entry">
      <Text class="block-entry__icon">◌</Text><View><Text class="block-section-title">私信</Text><Text class="block-entry__desc">{{ textProp('previewText', '暂无新的消息') }}</Text></View><Text v-if="numberProp('unreadCount')" class="block-entry__badge">{{ numberProp('unreadCount') }}</Text>
    </View>

    <View v-else-if="block.type === 'ai-chat-entry'" class="block-entry block-entry--ai">
      <Text class="block-entry__icon">✦</Text><View><Text class="block-section-title">{{ textProp('title', '飞鸽助手') }}</Text><Text class="block-entry__desc">{{ textProp('desc', '有问题，问问校园 AI') }}</Text></View>
    </View>

    <View v-else-if="block.type === 'divider'" class="block-divider" />
    <View v-else-if="block.type === 'spacer'" class="block-spacer" :style="{ height: `${numberProp('height', 16)}rpx` }" />
    <View v-else-if="block.type === 'card'" class="block-card"><Text v-if="textProp('title')" class="block-section-title">{{ textProp('title') }}</Text><Text>{{ textProp('content', '卡片内容') }}</Text></View>
    <View v-else-if="block.type === 'search-bar'" class="block-search">搜索校园内容</View>
    <View v-else class="block-placeholder">暂不支持的组件</View>
  </View>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Button, Image, RichText, Text, View } from '@tarojs/components'
import {
  computeButtonStyle,
  computeGridStyle,
  computeImageStyle,
  computeNoticeStyle,
  computeTextStyle,
  computeWrapperStyle,
  type BlockData,
  type GridItem,
} from '@feige/page-renderer-schema'

const props = defineProps<{
  block: BlockData
  globalTokens?: Record<string, unknown>
}>()

const blockProps = computed(() => props.block.props ?? {})
const wrapperStyle = computed(() => computeWrapperStyle(blockProps.value, 'mini'))
const textStyle = computed(() => computeTextStyle(blockProps.value, 'mini'))
const buttonStyle = computed(() => computeButtonStyle(blockProps.value, 'mini'))
const imageStyle = computed(() => computeImageStyle(blockProps.value, 'mini'))
const noticeStyle = computed(() => computeNoticeStyle(blockProps.value, 'mini'))
const gridStyle = computed(() => computeGridStyle(blockProps.value, 'mini'))

function textProp(key: string, fallback = ''): string {
  const value = blockProps.value[key]
  return typeof value === 'string' && value.trim() ? value : fallback
}

function numberProp(key: string, fallback = 0): number {
  const value = Number(blockProps.value[key])
  return Number.isFinite(value) ? value : fallback
}

// ==================== 富文本白名单净化 ====================
// 旧实现是正则黑名单（删 script/on*/javascript:），可被 <scr<script>ipt> 嵌套重组、
// 无空格 onerror、HTML 实体编码绕过；H5 端 rich-text 渲染真实 DOM，必须是白名单。

const ALLOWED_TAGS = new Set([
  'p', 'br', 'hr', 'span', 'div', 'strong', 'b', 'em', 'i', 'u', 's',
  'ul', 'ol', 'li', 'blockquote', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
  'table', 'thead', 'tbody', 'tr', 'td', 'th', 'img', 'a',
])
const ALLOWED_ATTRS = new Set(['href', 'src', 'alt', 'title', 'colspan', 'rowspan'])

/** 数字/十六进制实体解码（控制字符直接丢），先解码再判定协议，堵 jav&#x09;ascript: 绕过。 */
function decodeHtmlEntities(value: string): string {
  return value
    .replace(/&#x([0-9a-f]+);/gi, (_raw, hex: string) => {
      const code = parseInt(hex, 16)
      return code > 0 && code < 32 ? '' : String.fromCodePoint(code)
    })
    .replace(/&#(\d+);/g, (_raw, dec: string) => {
      const code = parseInt(dec, 10)
      return code > 0 && code < 32 ? '' : String.fromCodePoint(code)
    })
    .replace(/&quot;/gi, '"')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&amp;/gi, '&')
}

/** 属性值白名单判定：解码后协议必须是 http(s)/相对路径/锚点；data:/javascript: 等一律拒绝。 */
function sanitizeAttrValue(raw: string): string | null {
  const decoded = decodeHtmlEntities(raw).trim().replace(/[\0\b\t\n\r\f]/g, '')
  if (/^(?:javascript|vbscript|data|file):/i.test(decoded)) return null
  if (/[<>]/.test(decoded)) return null
  return decoded
}

function sanitizeRichText(input: string): string {
  // 1) 成对危险块连内容一起丢（script/style/iframe/object/embed/form）
  let working = input.replace(
    /<(script|style|iframe|object|embed|form)\b[^>]*>[\s\S]*?<\/\1\s*>/gi,
    '',
  )
  // 2) 逐标签白名单过滤：不在 ALLOWED_TAGS 的标签（含 meta/link/base 与未闭合危险标签）整体剥掉
  let result = ''
  let lastIndex = 0
  const tagPattern = /<(\/?)([a-zA-Z][a-zA-Z0-9-]*)((?:"[^"]*"|'[^']*'|[^>])*?)>/g
  let match: RegExpExecArray | null
  while ((match = tagPattern.exec(working)) !== null) {
    result += working.slice(lastIndex, match.index)
    lastIndex = tagPattern.lastIndex
    const [full, slash, rawName, rawAttrs = ''] = match
    const name = rawName.toLowerCase()
    if (!ALLOWED_TAGS.has(name)) continue
    if (slash) {
      result += `</${name}>`
      continue
    }
    const attrs: string[] = []
    const attrPattern = /([a-zA-Z-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/g
    let attrMatch: RegExpExecArray | null
    while ((attrMatch = attrPattern.exec(rawAttrs)) !== null) {
      const attrName = attrMatch[1].toLowerCase()
      if (!ALLOWED_ATTRS.has(attrName)) continue // on* 事件、style、target、rel 等一律不放行
      const value = sanitizeAttrValue(attrMatch[2] ?? attrMatch[3] ?? attrMatch[4] ?? '')
      if (value === null) continue
      attrs.push(`${attrName}="${value.replace(/"/g, '&quot;')}"`)
    }
    const selfClosed = /\/\s*>$/.test(full)
    result += attrs.length > 0 ? `<${name} ${attrs.join(' ')}${selfClosed ? ' /' : ''}>` : `<${name}${selfClosed ? ' /' : ''}>`
  }
  result += working.slice(lastIndex)
  return result
}

function stripMarkup(input: string): string {
  return input.replace(/<[^>]*>/g, '').replace(/&nbsp;/gi, ' ').replace(/&lt;/gi, '<').replace(/&gt;/gi, '>').trim()
}

const safeRichText = computed(() => {
  const raw = typeof blockProps.value.html === 'string' ? blockProps.value.html : ''
  return sanitizeRichText(raw)
})
const richTextPlain = computed(() => stripMarkup(safeRichText.value) || '富文本内容')

function isSafeImageUrl(value: unknown): value is string {
  if (typeof value !== 'string' || !value.trim()) return false
  return /^(?:https?:\/\/|\/|data:image\/)/i.test(value.trim()) && !/[\s"'<>]/.test(value)
}

const safeImageSrc = computed(() => isSafeImageUrl(blockProps.value.src) ? blockProps.value.src : '')

const gridItems = computed<GridItem[]>(() => {
  const value = blockProps.value.items
  if (Array.isArray(value)) return value.filter((item): item is GridItem => Boolean(item && typeof item === 'object' && typeof item.text === 'string'))
  if (typeof value === 'string') {
    try {
      const parsed: unknown = JSON.parse(value)
      return Array.isArray(parsed) ? parsed.filter((item): item is GridItem => Boolean(item && typeof item === 'object' && typeof (item as GridItem).text === 'string')) : []
    } catch {
      return []
    }
  }
  return [{ icon: '◎', text: '校园服务' }]
})

function previewItems(label: string): string[] {
  const raw = blockProps.value.items
  if (Array.isArray(raw)) {
    return raw.slice(0, 3).map((item, index) => typeof item === 'string' ? item : (item && typeof item === 'object' && 'title' in item && typeof item.title === 'string' ? item.title : `${label} ${index + 1}`))
  }
  return [`${label} 1`, `${label} 2`]
}

const scheduleRows = computed(() => [
  { time: '08:00', course: textProp('course1', '暂无课程') },
  { time: '10:00', course: textProp('course2', '自习 / 空闲') },
])
</script>

<style scoped>
.preview-block { box-sizing: border-box; width: 100%; color: #1d2433; font-size: 28rpx; }
.block-title, .block-entry, .block-card { display: flex; align-items: center; gap: 16rpx; }
.block-title { flex-direction: column; align-items: flex-start; padding: 8rpx 24rpx; }
.block-title__content { font-size: 40rpx; font-weight: 700; }
.block-title__subtitle, .block-entry__desc, .block-list__meta { color: #8b93a3; font-size: 24rpx; }
.block-text, .block-rich-text { display: block; padding: 8rpx 24rpx; }
.block-rich-text__fallback { display: block; margin-top: 8rpx; color: #667085; }
.block-button { margin: 8rpx 24rpx; }
.block-image { min-height: 160rpx; display: flex; align-items: center; justify-content: center; background: #f4f5f7; }
.block-image image { display: block; }
.block-placeholder { display: block; padding: 30rpx 24rpx; color: #98a2b3; text-align: center; background: #f8f9fb; }
.block-notice { display: flex; align-items: center; gap: 12rpx; padding: 18rpx 24rpx; }
.block-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 18rpx; padding: 22rpx; }
.block-grid__item { display: flex; flex-direction: column; align-items: center; gap: 8rpx; }
.block-grid__icon { font-size: 36rpx; color: #4f46e5; }
.block-grid__label { font-size: 24rpx; }
.block-list, .block-schedule { padding: 20rpx 24rpx; }
.block-section-title { display: block; font-weight: 700; }
.block-list__row, .block-schedule__row { display: flex; justify-content: space-between; gap: 16rpx; padding: 18rpx 0; border-bottom: 1rpx solid #eef0f4; }
.block-list__price, .block-entry__badge { color: #4f46e5; font-weight: 700; }
.block-schedule__time { width: 110rpx; color: #8b93a3; }
.block-entry { padding: 22rpx 24rpx; }
.block-entry__icon { width: 56rpx; height: 56rpx; display: grid; place-items: center; border-radius: 50%; color: #fff; background: #4f46e5; }
.block-entry__badge { margin-left: auto; min-width: 36rpx; text-align: center; }
.block-divider { height: 1rpx; background: #e8eaf0; }
.block-spacer { width: 100%; }
.block-search { margin: 12rpx 24rpx; padding: 18rpx 24rpx; border-radius: 999rpx; color: #98a2b3; background: #f3f4f6; }
</style>
