<template>
  <view class="ai-page">
    <CustomNavBar :title="t('AI助手')" show-back />

    <!-- 会话工具条: 当前标题 + 余额 + 新对话/历史入口（P0-2 会话持久化 / P1-2 余额展示） -->
    <view class="ai-session-bar">
      <text class="ai-session-bar__title">{{ sessionTitle || t('新对话') }}</text>
      <view class="ai-session-bar__actions">
        <text class="ai-session-bar__balance t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goRecharge">⚡ {{ balanceText }}</text>
        <button class="ai-session-bar__btn" size="mini" @tap="onNewSession()">{{ t('新对话') }}</button>
        <button class="ai-session-bar__btn ai-session-bar__btn--ghost" size="mini" @tap="openSessions">{{ t('历史') }}</button>
      </view>
    </view>

    <scroll-view scroll-y class="ai-msgs" :scroll-top="scrollTop">
      <view
        v-for="(msg, i) in messages"
        :key="i"
        :class="['ai-msg', msg.role === 'user' ? 'ai-msg--user' : 'ai-msg--bot']"
        @longpress="msg.role !== 'user' && copyMessage(msg)"
      >
        <!-- 用户消息: 纯文本 -->
        <template v-if="msg.role === 'user'">
          <text>{{ msg.content }}</text>
        </template>
        <!-- P1-3: bot 消息按轻量 Markdown 结构化渲染（无 HTML/v-html，插值自动转义） -->
        <template v-else>
          <view v-for="(block, bi) in renderBlocks(msg.content)" :key="bi" :class="['md-block', `md-block--${block.type}`]">
            <text v-if="block.type === 'heading'" :class="['md-heading', `md-heading--${block.level}`]">
              <text v-for="(sp, si) in block.spans" :key="si" :class="spanClass(sp)">{{ sp.text }}</text>
            </text>
            <!-- 代码块: 横向滚动 -->
            <scroll-view v-else-if="block.type === 'code'" scroll-x class="md-code-scroll">
              <text class="md-code">{{ block.code }}</text>
            </scroll-view>
            <view v-else-if="block.type === 'list'" class="md-list">
              <view v-for="(item, li) in block.items" :key="li" class="md-list__row">
                <text class="md-list__bullet">{{ block.ordered ? `${li + 1}.` : '•' }}</text>
                <text class="md-list__text"><text v-for="(sp, si) in item" :key="si" :class="spanClass(sp)">{{ sp.text }}</text></text>
              </view>
            </view>
            <view v-else-if="block.type === 'quote'" class="md-quote">
              <text><text v-for="(sp, si) in block.spans" :key="si" :class="spanClass(sp)">{{ sp.text }}</text></text>
            </view>
            <text v-else class="md-para"><text v-for="(sp, si) in block.spans" :key="si" :class="spanClass(sp)">{{ sp.text }}</text></text>
          </view>
          <!-- P1-1: 流式输出中的光标 -->
          <text v-if="thinking && i === messages.length - 1" class="md-cursor">▍</text>
          <!-- P1-1: bot 消息操作区（复制 / 末条可重新生成） -->
          <view v-if="canAct(i)" class="ai-msg__actions">
            <text class="ai-msg__action t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="copyMessage(msg)">{{ t('复制') }}</text>
            <text v-if="canRegenerate(i)" class="ai-msg__action t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="regenerate">{{ t('重新生成') }}</text>
          </view>
        </template>
      </view>
      <view v-if="thinking && lastBubbleEmpty" class="ai-msg ai-msg--bot"><text>思考中...</text></view>
    </scroll-view>
    <view v-if="aiLabel" class="ai-ai-label">{{ aiLabel }}</view>
    <view class="ai-input">
      <input v-model="input" class="ai-input__field" :placeholder="t('问点什么...')" @confirm="send" />
      <!-- P1-1: 生成中"发送"切换为"停止"（微信端 task.abort / H5 端 AbortController） -->
      <button v-if="thinking" class="ai-input__btn ai-input__btn--stop" @tap="stopGeneration">{{ t('停止') }}</button>
      <button v-else class="ai-input__btn" @tap="send">{{ t('发送') }}</button>
    </view>

    <!-- 历史会话抽屉: 列表 + 切换 + 删除 + 新建 -->
    <view v-if="showSessions" class="ai-drawer-mask t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showSessions = false">
      <view class="ai-drawer t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="ai-drawer__head">
          <text class="ai-drawer__title">{{ t('历史会话') }}</text>
          <button class="ai-session-bar__btn" size="mini" @tap="onNewSession()">{{ t('+ 新对话') }}</button>
        </view>
        <scroll-view scroll-y class="ai-drawer__list">
          <view v-if="sessionsLoading" class="ai-drawer__empty"><text>{{ t('加载中...') }}</text></view>
          <view v-else-if="sessions.length === 0" class="ai-drawer__empty"><text>{{ t('暂无历史会话') }}</text></view>
          <view
            v-for="s in sessions"
            :key="s.id"
            :class="['ai-drawer__item', s.id === sessionId ? 'ai-drawer__item--active' : '']"
            class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="onSelectSession(s)">
            <view class="ai-drawer__item-main">
              <text class="ai-drawer__item-title">{{ s.title || t('新对话') }}</text>
              <text class="ai-drawer__item-time">{{ fmtTime(s.updateTime || s.createTime) }}</text>
            </view>
            <text class="ai-drawer__item-del t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap.stop="onDeleteSession(s)">{{ t('删除') }}</text>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed, nextTick, onMounted, onUnmounted } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
// 按需直接引入（barrel 未导出 aiChatApi，见 index.ts 头注释的按需引入建议）
import { aiApi, aiChatApi, type AIChatSessionItem } from '@/services/api/ai'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { parseMarkdown, type MdBlock, type MdInline } from './markdown'

const { t } = useI18n()
const auth = useAuthStore()

const messages = ref<{ role: string; content: string }[]>([{ role: 'bot', content: t('你好！我是肥哥校园AI助手，有什么可以帮你的？') }])
const input = ref('')
const thinking = ref(false)
const scrollTop = ref(0)
const aiLabel = ref('')

// ============ P1-2: AI 资源点余额展示 ============
const tokenBalance = ref<number | null>(null)
const balanceText = computed(() => (tokenBalance.value === null ? t('余额...') : String(tokenBalance.value)))
const refreshBalance = async () => {
  if (!auth.isAuthenticated) return
  try {
    const res = await aiApi.getToken()
    if (res && typeof res.balance === 'number') tokenBalance.value = res.balance
  } catch { /* 余额拉取失败不影响聊天 */ }
}
const goRecharge = () => {
  if (!auth.isAuthenticated) {
    Taro.showToast({ title: t('请先登录'), icon: 'none' })
    return
  }
  Taro.navigateTo({ url: '/package_misc/pages/recharge/index' })
}

// ============ P1-3: Markdown 渲染（结构化节点 + 内容级 memo，流式增量下避免整页重解析） ============
const blockCache = new Map<string, MdBlock[]>()
const renderBlocks = (content: string): MdBlock[] => {
  if (!content) return []
  const hit = blockCache.get(content)
  if (hit) return hit
  const parsed = parseMarkdown(content)
  if (blockCache.size > 200) blockCache.clear()
  blockCache.set(content, parsed)
  return parsed
}
const spanClass = (sp: MdInline) => ({ 'md-bold': sp.type === 'bold', 'md-inline-code': sp.type === 'code' })
const lastBubbleEmpty = computed(() => {
  const last = messages.value[messages.value.length - 1]
  return !!last && last.role !== 'user' && !last.content
})

// ============ 会话持久化状态（P0-2） ============
const sessionId = ref('')
const sessionTitle = ref('')
const sessions = ref<AIChatSessionItem[]>([])
const showSessions = ref(false)
const sessionsLoading = ref(false)
type SessionPage = Awaited<ReturnType<typeof aiChatApi.listSessions>>
const sessionItems = (page: SessionPage | null | undefined): AIChatSessionItem[] =>
  page?.list ?? page?.records ?? []

const WELCOME = () => t('你好！我是肥哥校园AI助手，有什么可以帮你的？')
const resetToWelcome = () => {
  messages.value = [{ role: 'bot', content: WELCOME() }]
}

/** 进入页面: 默认拉最近会话恢复；无会话/失败时降级为无会话模式（发送时懒创建/不持久化） */
onMounted(() => {
  if (!auth.isAuthenticated) return
  initSession()
  refreshBalance()
})

const initSession = async () => {
  try {
    const res = await aiChatApi.listSessions(1, 20)
    sessions.value = sessionItems(res)
    if (sessions.value.length > 0) {
      await loadSession(sessions.value[0])
    } else {
      await onNewSession(true)
    }
  } catch {
    // 会话服务不可用时降级: 不阻塞聊天（发送时 sessionId 为空走旧无会话链路）
  }
}

/** 加载旧会话消息（区分 user/assistant 气泡渲染） */
const loadSession = async (s: AIChatSessionItem) => {
  sessionId.value = s.id
  sessionTitle.value = s.title || t('新对话')
  try {
    const list = await aiChatApi.listMessages(s.id)
    const history = (list || []).map((m) => ({
      role: m.role === 'user' ? 'user' : 'bot',
      content: m.content,
    }))
    messages.value = history.length > 0 ? history : [{ role: 'bot', content: WELCOME() }]
    scrollToBottom()
  } catch {
    messages.value = [{ role: 'bot', content: WELCOME() }]
  }
}

const onNewSession = async (silent = false) => {
  if (thinking.value) {
    if (!silent) Taro.showToast({ title: t('生成中，请先停止'), icon: 'none' })
    return
  }
  try {
    const created = await aiChatApi.createSession()
    if (created?.id) {
      sessions.value = [created, ...sessions.value.filter((x) => x.id !== created.id)]
      sessionId.value = created.id
      sessionTitle.value = created.title || t('新对话')
      resetToWelcome()
    }
  } catch {
    if (!silent) Taro.showToast({ title: t('创建会话失败'), icon: 'none' })
  } finally {
    showSessions.value = false
  }
}

const openSessions = async () => {
  showSessions.value = true
  sessionsLoading.value = true
  try {
    const res = await aiChatApi.listSessions(1, 20)
    sessions.value = sessionItems(res)
  } catch {
    sessions.value = []
  } finally {
    sessionsLoading.value = false
  }
}

const onSelectSession = async (s: AIChatSessionItem) => {
  if (thinking.value) {
    Taro.showToast({ title: t('生成中，请先停止'), icon: 'none' })
    return
  }
  if (s.id === sessionId.value) {
    showSessions.value = false
    return
  }
  await loadSession(s)
  showSessions.value = false
}

const onDeleteSession = (s: AIChatSessionItem) => {
  if (thinking.value) {
    Taro.showToast({ title: t('生成中，请先停止'), icon: 'none' })
    return
  }
  Taro.showModal({
    title: t('删除会话'),
    content: t('确定删除该会话吗？删除后不可恢复'),
    success: async (res) => {
      if (!res.confirm) return
      try {
        await aiChatApi.deleteSession(s.id)
        sessions.value = sessions.value.filter((x) => x.id !== s.id)
        if (s.id === sessionId.value) {
          // 删除的是当前会话: 优先切到最近一个，否则静默新建
          if (sessions.value.length > 0) {
            await loadSession(sessions.value[0])
          } else {
            await onNewSession(true)
          }
        }
        Taro.showToast({ title: t('已删除'), icon: 'success' })
      } catch {
        Taro.showToast({ title: t('删除失败'), icon: 'none' })
      }
    },
  })
}

/** 确保存在可用的 sessionId（无则懒创建），失败返回空串（降级无会话聊天） */
const ensureSession = async (): Promise<string> => {
  if (sessionId.value) return sessionId.value
  try {
    const created = await aiChatApi.createSession()
    if (created?.id) {
      sessions.value = [created, ...sessions.value]
      sessionId.value = created.id
      sessionTitle.value = created.title || t('新对话')
      return created.id
    }
  } catch { /* 降级为无会话聊天 */ }
  return ''
}

const fmtTime = (time?: string) => {
  if (!time) return ''
  return time.replace('T', ' ').slice(5, 16)
}

// BUG-28修复: scroll-top 值不变时 Vue 不会触发 scroll-view 更新（原实现两次固定赋 99999，
// 仅第一条消息会滚动）。改为单调递增的 bucket，保证每次赋值都与上次不同。
let scrollBucket = 0
const scrollToBottom = () => {
  nextTick(() => {
    scrollBucket += 1
    scrollTop.value = scrollBucket * 100000
  })
}

// ============ P1-1: 消息操作 ============
/** bot 气泡可用操作: 有内容、非正在流式的末条、且前面存在用户提问（排除欢迎语） */
const canAct = (i: number) => {
  const msg = messages.value[i]
  if (!msg || msg.role === 'user' || !msg.content) return false
  if (thinking.value && i === messages.value.length - 1) return false
  return messages.value.slice(0, i).some((m) => m.role === 'user')
}
/** 仅最后一条 bot 消息（非生成中）可重新生成 */
const canRegenerate = (i: number) => !thinking.value && i === messages.value.length - 1 && canAct(i)

/** P1-3: 复制 bot 消息原文（长按气泡或点"复制"）— V5-R2-F10: 失败不再静默 */
const copyMessage = (msg: { role: string; content: string }) => {
  if (!msg.content) return
  Taro.setClipboardData({
    data: msg.content,
    success: () => Taro.showToast({ title: t('已复制'), icon: 'none', duration: 800 }),
    fail: () => Taro.showToast({ title: t('复制失败，内容可能过长'), icon: 'none' }),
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

// P1-1: 用户主动停止标记 — 中断后保留已生成部分并追加"已停止"标注
const userStopped = ref(false)
const stopGeneration = () => {
  if (!thinking.value) return
  userStopped.value = true
  try { streamTask?.abort() } catch { /* ignore */ }
}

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
  input.value = ''
  messages.value.push({ role: 'user', content: text })
  scrollToBottom()
  await requestReply(text)
}

/** P1-1: 重新生成 — 移除末条 assistant 气泡，用最后一条 user 消息原样重发（同一 sessionId） */
const regenerate = async () => {
  if (thinking.value) return
  let userIdx = -1
  for (let i = messages.value.length - 2; i >= 0; i -= 1) {
    if (messages.value[i].role === 'user') { userIdx = i; break }
  }
  if (userIdx < 0) {
    Taro.showToast({ title: t('没有可重新生成的提问'), icon: 'none' })
    return
  }
  const text = messages.value[userIdx].content
  messages.value.splice(messages.value.length - 1, 1)
  await requestReply(text)
}

/** 发起一次 SSE 流式回答（send 与 regenerate 共用；生成中禁用发送/重新生成/会话切换） */
const requestReply = async (text: string) => {
  if (thinking.value) return
  thinking.value = true
  userStopped.value = false
  scrollToBottom()

  // P0-2: 发送时携带 sessionId（无则懒创建；创建失败降级为无会话聊天）
  const sid = await ensureSession()

  // BUG-3修复: 改用真正的 AI 聊天 SSE 接口 /v1/ai/chat/stream（aiChatApi.chatStreamUrl）。
  // P0-1: 后端按 sessionId 读最近10条历史组装多轮上下文，流式完成后异步落库。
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
    while (true) {
      const idx = buffer.indexOf('\n')
      if (idx < 0) break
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
      const res = await fetch(aiChatApi.chatStreamUrl(text, sid || undefined), {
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
        url: aiChatApi.chatStreamUrl(text, sid || undefined),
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
    errMsg = aborted ? t('已停止生成') : err?.message || err?.errMsg || t('网络错误')
  } finally {
    streamTask = null
    thinking.value = false
    if (got) {
      // P1-1: 保留已生成部分；用户主动停止时追加标注
      messages.value[replyIndex].content = userStopped.value
        ? `${got}\n\n${t('（已停止生成）')}`
        : got
    } else if (userStopped.value) {
      // 一个字都没生成就停止
      messages.value[replyIndex].content = t('已停止生成')
    } else {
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
    }
    scrollToBottom()
    // P1-2: 每次对话消耗资源点，发送结束后刷新余额
    refreshBalance()
  }
}
</script>

<style lang="scss">
.ai-page { height: 100vh; display: flex; flex-direction: column; background: var(--bg-primary); }
.ai-session-bar { display: flex; align-items: center; justify-content: space-between; padding: 12rpx 24rpx; background: var(--bg-card); border-bottom: 1rpx solid var(--border-light); }
.ai-session-bar__title { flex: 1; font-size: var(--fs-26); color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ai-session-bar__actions { display: flex; align-items: center; margin-left: 16rpx; }
.ai-session-bar__balance { font-size: var(--fs-22); color: var(--warning); background: var(--warning-bg); border-radius: 24rpx; padding: 6rpx 18rpx; margin-right: 4rpx; white-space: nowrap; }
.ai-session-bar__btn { margin: 0 0 0 12rpx; background: var(--accent); color: #fff; border-radius: 28rpx; padding: 0 24rpx; font-size: var(--fs-22); line-height: 52rpx; height: 52rpx; border: none; }
.ai-session-bar__btn--ghost { background: var(--bg-card); color: var(--accent); border: 1rpx solid var(--accent); }
.ai-msgs { flex: 1; padding: 24rpx; }
.ai-msg { max-width: 80%; padding: 20rpx 24rpx; border-radius: 16rpx; margin-bottom: 16rpx; font-size: var(--fs-28); }
.ai-msg--user { background: var(--accent); color: #fff; margin-left: auto; }
.ai-msg--bot { background: var(--bg-card); color: var(--text-primary); }
.ai-msg__actions { display: flex; gap: 24rpx; margin-top: 12rpx; padding-top: 8rpx; border-top: 1rpx solid var(--border-light); }
.ai-msg__action { font-size: var(--fs-22); color: var(--accent); }

// 轻量 Markdown 渲染
.md-block { margin: 4rpx 0; }
.md-heading { display: block; font-weight: 600; color: var(--text-primary); }
.md-heading--1 { font-size: var(--fs-34); }
.md-heading--2 { font-size: var(--fs-32); }
.md-heading--3 { font-size: var(--fs-30); }
.md-para { display: block; line-height: 1.6; }
.md-bold { font-weight: 600; }
.md-inline-code { font-family: Menlo, Consolas, monospace; font-size: var(--fs-24); color: var(--warning); background: var(--warning-bg); border-radius: 6rpx; padding: 2rpx 8rpx; }
.md-code-scroll { width: 100%; background: #0f172a; border-radius: 12rpx; padding: 16rpx 20rpx; box-sizing: border-box; margin: 8rpx 0; }
.md-code { display: inline-block; min-width: 100%; color: #e2e8f0; font-family: Menlo, Consolas, monospace; font-size: var(--fs-24); line-height: 1.5; white-space: pre; }
.md-list { display: block; }
.md-list__row { display: flex; margin: 4rpx 0; }
.md-list__bullet { margin-right: 12rpx; color: var(--accent); }
.md-list__text { flex: 1; line-height: 1.6; }
.md-quote { border-left: 6rpx solid #c7d2fe; background: var(--bg-primary); border-radius: 0 8rpx 8rpx 0; padding: 12rpx 16rpx; margin: 8rpx 0; color: var(--text-secondary); line-height: 1.6; }
.md-cursor { color: var(--accent); animation: md-blink 1s step-end infinite; }
@keyframes md-blink { 50% { opacity: 0; } }
.ai-ai-label { padding: 4rpx 24rpx 0; font-size: var(--fs-20); color: var(--text-tertiary); text-align: center; }
.ai-input { display: flex; padding: 16rpx; background: var(--bg-card); border-top: 1rpx solid var(--border-light); }
.ai-input__field { flex: 1; height: 72rpx; background: var(--bg-primary); border-radius: 36rpx; padding: 0 24rpx; font-size: var(--fs-28); }
.ai-input__btn { margin-left: 16rpx; background: var(--accent); color: #fff; border-radius: 36rpx; padding: 0 32rpx; font-size: var(--fs-28); border: none; }
.ai-input__btn--stop { background: var(--danger); }

// 历史会话抽屉
.ai-drawer-mask { position: fixed; inset: 0; background: rgba(0, 0, 0, 0.4); z-index: 100; display: flex; align-items: flex-start; justify-content: flex-start; }
.ai-drawer { width: 78%; max-width: 640rpx; height: 100%; background: var(--bg-card); padding: 24rpx; box-sizing: border-box; display: flex; flex-direction: column; }
.ai-drawer__head { display: flex; align-items: center; justify-content: space-between; padding-bottom: 16rpx; border-bottom: 1rpx solid var(--border-light); }
.ai-drawer__title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
.ai-drawer__list { flex: 1; }
.ai-drawer__empty { padding: 60rpx 0; text-align: center; color: var(--text-tertiary); font-size: var(--fs-26); }
.ai-drawer__item { display: flex; align-items: center; justify-content: space-between; padding: 20rpx 16rpx; border-radius: 12rpx; border-bottom: 1rpx solid var(--separator); }
.ai-drawer__item--active { background: var(--accent-bg); }
.ai-drawer__item-main { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.ai-drawer__item-title { font-size: var(--fs-26); color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ai-drawer__item-time { margin-top: 4rpx; font-size: var(--fs-20); color: var(--text-tertiary); }
.ai-drawer__item-del { margin-left: 16rpx; font-size: var(--fs-22); color: var(--danger); padding: 8rpx 12rpx; }
</style>
