<template>
  <view class="ai-page">
    <CustomNavBar :title="t('AI助手')" show-back />
    <scroll-view scroll-y class="ai-msgs" :scroll-top="scrollTop">
      <view v-for="(msg, i) in messages" :key="i" :class="['ai-msg', msg.role === 'user' ? 'ai-msg--user' : 'ai-msg--bot']">
        <text>{{ msg.content }}</text>
      </view>
      <view v-if="thinking" class="ai-msg ai-msg--bot"><text>思考中...</text></view>
    </scroll-view>
    <view v-if="aiLabel" class="ai-ai-label">{{ aiLabel }}</view>
    <view class="ai-input">
      <input v-model="input" class="ai-input__field" :placeholder="t('问点什么...')" @confirm="send" />
      <button class="ai-input__btn" @tap="send">{{ t('发送') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, nextTick, onUnmounted } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { aiApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

const messages = ref<{ role: string; content: string }[]>([{ role: 'bot', content: t('你好！我是肥哥校园AI助手，有什么可以帮你的？') }])
const input = ref('')
const thinking = ref(false)
const scrollTop = ref(0)
const aiLabel = ref('')

// BUG-28修复: scroll-top 值不变时 Vue 不会触发 scroll-view 更新（原实现两次固定赋 99999，
// 仅第一条消息会滚动）。改为单调递增的 bucket，保证每次赋值都与上次不同。
let scrollBucket = 0
const scrollToBottom = () => {
  nextTick(() => {
    scrollBucket += 1
    scrollTop.value = scrollBucket * 100000
  })
}

// ============ SSE 流式解析（/v1/ai/chat/stream） ============
// 后端事件: 初始 event:ai-label (AI生成标识)，随后默认 message 事件按 delta 分块推送纯文本

/** UTF-8 增量解码 — 优先 TextDecoder(stream)，环境不支持时手动处理跨 chunk 截断的多字节序列 */
function createUtf8Decoder(): (bytes: Uint8Array) => string {
  const dec = typeof TextDecoder !== 'undefined' ? new TextDecoder('utf-8') : null
  if (dec) {
    return (bytes) => dec.decode(bytes, { stream: true })
  }
  let pending: number[] = []
  return (bytes) => {
    const all = pending.length ? pending.concat(Array.from(bytes)) : Array.from(bytes)
    pending = []
    let out = ''
    let i = 0
    while (i < all.length) {
      const b = all[i]
      let need = 0
      let cp = 0
      if (b < 0x80) { cp = b }
      else if ((b & 0xe0) === 0xc0) { need = 1; cp = b & 0x1f }
      else if ((b & 0xf0) === 0xe0) { need = 2; cp = b & 0x0f }
      else if ((b & 0xf8) === 0xf0) { need = 3; cp = b & 0x07 }
      else { out += '\uFFFD'; i += 1; continue }
      if (i + need >= all.length) {
        pending = all.slice(i)
        break
      }
      let valid = true
      for (let j = 1; j <= need; j += 1) {
        if ((all[i + j] & 0xc0) !== 0x80) { valid = false; break }
        cp = (cp << 6) | (all[i + j] & 0x3f)
      }
      if (!valid) { out += '\uFFFD'; i += 1; continue }
      i += need + 1
      out += String.fromCodePoint(cp)
    }
    return out
  }
}

let streamTask: { abort: () => void } | null = null
onUnmounted(() => {
  // 离开页面中断进行中的 SSE 请求
  try { streamTask?.abort() } catch { /* ignore */ }
})

// V2-5修复: 后端 AI_TOKEN_INSUFFICIENT=70001（扣积分在 SseEmitter 创建之前执行，
// 余额不足直接抛 BusinessException 返回 JSON 错误体，非 SSE 流）
const AI_TOKEN_INSUFFICIENT_CODE = 70001

/** V2-5修复: 安全解析后端 JSON 错误体（{code, message} / CommonResult），非 JSON 返回 null */
function safeParseErrorBody(raw: string): { code?: number; message?: string } | null {
  const text = raw.trim()
  if (!text || !text.startsWith('{')) return null
  try {
    return JSON.parse(text) as { code?: number; message?: string }
  } catch { return null }
}

const send = async () => {
  if (!input.value.trim() || thinking.value) return
  if (!auth.isAuthenticated) {
    Taro.showToast({ title: t('请先登录'), icon: 'none' })
    return
  }
  const text = input.value
  messages.value.push({ role: 'user', content: text })
  input.value = ''
  thinking.value = true
  scrollToBottom()

  // BUG-3修复: 改用真正的 AI 聊天 SSE 接口 /v1/ai/chat/stream（aiApi.chatStreamUrl）。
  // 原实现误把 /v1/ai/search（帖子语义搜索）当聊天接口用——其返回 {contents,total,...}
  // 没有 answer/content/message 字段，机器人永远只回复兜底文案，且每次白扣 1 积分。
  const replyIndex = messages.value.length
  messages.value.push({ role: 'bot', content: '' })
  let got = ''
  let rawText = '' // V2-5修复: 保留原始响应文本，失败时解析 JSON 错误体透出真实 message
  let statusCode = 0
  let errMsg = ''

  // SSE 流式解析（微信/H5 两平台共用）:
  // 后端事件: 初始 event:ai-label (AI生成标识)，随后默认 message 事件按 delta 分块推送纯文本
  const decode = createUtf8Decoder()
  let buffer = ''
  let currentEvent = 'message'
  let dataLines: string[] = []
  const flushEvent = () => {
    if (currentEvent === 'message' && dataLines.length > 0) {
      const delta = dataLines.join('\n')
      if (delta) {
        got += delta
        messages.value[replyIndex].content = got
        scrollToBottom()
      }
    } else if (currentEvent === 'ai-label') {
      // T2.3: AI 生成标识事件 — 展示标识文案
      try {
        const info = JSON.parse(dataLines.join('\n')) as { aiLabel?: string }
        if (info?.aiLabel) aiLabel.value = info.aiLabel
      } catch { /* 非 JSON 标识忽略 */ }
    }
    dataLines = []
    currentEvent = 'message'
  }
  const handleSseText = (chunkText: string) => {
    buffer += chunkText
    let idx: number
    while ((idx = buffer.indexOf('\n')) >= 0) {
      const line = buffer.slice(0, idx).replace(/\r$/, '')
      buffer = buffer.slice(idx + 1)
      if (line === '') { flushEvent(); continue }
      if (line.startsWith('event:')) { currentEvent = line.slice(6).trim(); continue }
      if (line.startsWith('data:')) { dataLines.push(line.slice(5).replace(/^ /, '')); continue }
      // 其他行（id:/retry:/注释）按 SSE 规范忽略
    }
  }
  const onChunkText = (chunkText: string) => {
    rawText += chunkText
    handleSseText(chunkText)
  }

  try {
    const header: Record<string, string> = { Accept: 'text/event-stream' }
    if (auth.accessToken) header['Authorization'] = `Bearer ${auth.accessToken}`

    if (process.env.TARO_ENV === 'h5') {
      // V2-8修复: Taro H5 的 request 实现无 onChunkReceived（同步 TypeError，
      // 导致 H5 端所有 AI 聊天必挂）— H5 用 fetch + ReadableStream 读 SSE；
      // 微信小程序端保持 enableChunked + onChunkReceived 能力。
      const controller = new AbortController()
      streamTask = { abort: () => controller.abort() }
      const res = await fetch(aiApi.chatStreamUrl(text), {
        method: 'GET',
        headers: header,
        signal: controller.signal,
      })
      statusCode = res.status
      if (!res.ok) {
        // 错误体（如积分不足的 JSON）读出来供 finally 透出
        rawText = await res.text().catch(() => '')
        throw new Error(`${t('请求失败')}(${res.status})`)
      }
      const reader = res.body?.getReader?.()
      if (!reader) throw new Error(t('当前环境不支持流式读取'))
      for (;;) {
        const { done, value } = await reader.read()
        if (done) break
        onChunkText(decode(value))
      }
    } else {
      const task = Taro.request<string>({
        url: aiApi.chatStreamUrl(text),
        method: 'GET',
        enableChunked: true,
        timeout: 65000,
        header,
      })
      streamTask = task
      task.onChunkReceived((res: { data: ArrayBuffer }) => {
        try {
          onChunkText(decode(new Uint8Array(res.data)))
        } catch (e) { console.warn('SSE chunk 解析失败', e) }
      })
      const final = await task
      statusCode = final?.statusCode || 0
    }

    // 流结束时冲刷残留事件（服务端可能未以空行结尾）
    if (buffer) {
      buffer += '\n'
      handleSseText('')
    }
    flushEvent()
  } catch (e: unknown) {
    const err = e as { errMsg?: string; message?: string; name?: string }
    const aborted = !!err?.errMsg?.includes('abort') || err?.name === 'AbortError'
    errMsg = aborted ? t('已中断') : err?.message || err?.errMsg || t('网络错误')
  } finally {
    streamTask = null
    thinking.value = false
    if (!got) {
      // 无任何流式内容 — 透出真实错误（积分扣费等校验在 SSE 建立前抛出，返回 JSON 体）
      const parsed = safeParseErrorBody(rawText)
      let detail = errMsg
      if (!detail && statusCode && statusCode >= 400) {
        detail = statusCode === 401
          ? t('登录已过期，请重新登录')
          : parsed?.message || `${t('请求失败')}(${statusCode})`
      } else if (!detail && parsed?.message) {
        // HTTP 层无错误但响应体是 JSON 错误（网关/代理改写场景兜底）
        detail = parsed.message
      }
      // V2-5修复: 积分不足（错误码 70001）给明确充值引导，不再泛化为"服务不可用"
      const insufficient =
        parsed?.code === AI_TOKEN_INSUFFICIENT_CODE ||
        detail.includes('积分不足') ||
        rawText.includes('积分不足')
      messages.value[replyIndex].content = insufficient
        ? t('AI 资源点不足，请在"我的-增值服务"中充值后再试')
        : detail
          ? `${t('AI 服务暂时不可用')}: ${detail}`
          : t('AI 未返回内容，请稍后重试')
    } else {
      messages.value[replyIndex].content = got
    }
    scrollToBottom()
  }
}
</script>

<style lang="scss">
.ai-page { height: 100vh; display: flex; flex-direction: column; background: #f5f5f5; }
.ai-msgs { flex: 1; padding: 24rpx; }
.ai-msg { max-width: 80%; padding: 20rpx 24rpx; border-radius: 16rpx; margin-bottom: 16rpx; font-size: 28rpx; }
.ai-msg--user { background: #4f46e5; color: #fff; margin-left: auto; }
.ai-msg--bot { background: #fff; color: #333; }
.ai-ai-label { padding: 4rpx 24rpx 0; font-size: 20rpx; color: #999; text-align: center; }
.ai-input { display: flex; padding: 16rpx; background: #fff; border-top: 1rpx solid #f0f0f0; }
.ai-input__field { flex: 1; height: 72rpx; background: #f5f5f5; border-radius: 36rpx; padding: 0 24rpx; font-size: 28rpx; }
.ai-input__btn { margin-left: 16rpx; background: #4f46e5; color: #fff; border-radius: 36rpx; padding: 0 32rpx; font-size: 28rpx; border: none; }
</style>
