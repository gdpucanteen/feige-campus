<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-chat feige-page">
    <!-- WS 通道在 V2 契约中尚未提供：如实说明，页面停留时以 REST 轮询自动刷新（不伪装实时） -->
    <view class="v2-chat__offline">
      <text>消息暂非实时推送 · 停留时每 15 秒自动刷新，也可下拉刷新</text>
    </view>

    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <!-- empty（无历史消息）与 success 共用会话面板：空会话也要能发第一条消息 -->
    <view v-else class="v2-chat__panel">
      <view class="v2-chat__messages">
        <view v-if="hasEarlier" class="v2-chat__earlier" @tap="loadEarlier">
          <text>{{ loadingEarlier ? '加载中…' : '查看更早的消息' }}</text>
        </view>
        <view v-if="messages.length === 0" class="v2-chat__empty">会话暂无消息，打个招呼吧</view>
        <template v-for="row in timeline" :key="row.key">
          <view v-if="row.type === 'divider'" class="v2-chat__time">
            <text>{{ row.label }}</text>
          </view>
          <view
            v-else
            class="v2-chat__bubble-row"
            :class="{ 'v2-chat__bubble-row--self': isSelf(row.message) }"
          >
            <view class="v2-chat__bubble-wrap">
              <view
                class="v2-chat__bubble"
                :class="{ 'v2-chat__bubble--self': isSelf(row.message), 'v2-chat__bubble--recalled': row.message.recalled }"
                @longpress="onRecall(row.message)"
              >
                <text>{{ row.message.recalled ? '（已撤回）' : row.message.body }}</text>
              </view>
              <view v-if="isSelf(row.message) && !row.message.recalled" class="v2-chat__meta">
                <text class="v2-chat__time-mini">{{ timeOf(row.message) }}</text>
                <text class="v2-chat__read" :class="{ 'v2-chat__read--on': isRead(row.message) }">{{ isRead(row.message) ? '已读' : '未读' }}</text>
              </view>
              <view v-else-if="!row.message.recalled" class="v2-chat__meta">
                <text class="v2-chat__time-mini">{{ timeOf(row.message) }}</text>
              </view>
            </view>
          </view>
        </template>
      </view>

      <feige-emoji-picker v-if="emojiOpen" @insert="(face) => (draft += face)" @backspace="draft = draft.slice(0, -1)" />

      <!-- 陌生人首条门槛（Threads/IG 口径）：已发出消息且对方从未回复 → 锁定输入，
           等对方回复后解锁。服务端未强制，这是客户端如实按会话事实呈现的门。 -->
      <view v-if="awaitingPeerReply" class="v2-chat__gate">
        <view class="feige-i feige-i-lock-gray v2-chat__gate-icon" />
        <text class="v2-chat__gate-text">已送达 · {{ peerHandle || '对方' }}回复后才能继续发送</text>
      </view>
      <view v-else class="v2-chat__composer">
        <text class="v2-chat__emoji-toggle" @tap="emojiOpen = !emojiOpen">😊</text>
        <input v-model="draft" class="v2-chat__input" placeholder="输入消息…" :disabled="state === 'submitting'" confirm-type="send" @confirm="handleSend" />
        <button
          class="v2-chat__send"
          :disabled="state === 'submitting' || !draft.trim()"
          @tap="handleSend"
        >
          <view class="feige-i feige-i-send-white v2-chat__send-icon" />
          <text>{{ state === 'submitting' ? '发送中…' : '发送' }}</text>
        </button>
      </view>
      <text v-if="sendError" class="v2-chat__error">{{ sendError }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：私聊会话。
 * 诚实原则：V2 契约尚未提供 WS/实时通道，页面顶部如实说明，收发全部走 REST；
 * 页面停留时以 15 秒轮询拉取最新消息（REST 是真实能力，不伪装实时推送）。
 * 已读回执：进入/轮询时把"对方发的、还没读过"的消息逐条上报（markDmMessageRead）；
 * 自己消息的已读状态来自服务端 readStatus/readAt（对端置读后回填），未读如实展示。
 * 幂等：每条消息生成 clientMessageId（UUIDv7），发送失败重试复用同一 ID，服务端按 ID 去重。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import Taro, { usePullDownRefresh } from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { dmMessagesPager, listDmConversations, markDmMessageRead, recallDmMessage, sendDmMessage } from '../../services/api/content'
import type { DmMessage } from '../../services/api/content'
import { me } from '../../services/api/identity'
import { errorTextOf, uuidV7, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmojiPicker from '../shared/FeigeEmojiPicker.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// The V2 wire contract carries read state in DmMessage.readStatus/readAt.
// Keep optional local fields only for older cached responses and fixture compatibility.
type LocalDmMessage = DmMessage & { readAt?: string | null; readStatus?: string }

const POLL_INTERVAL_MS = 15_000

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const sendError = ref('')
const messages = ref<LocalDmMessage[]>([])
const draft = ref('')
const emojiOpen = ref(false)
const sendingId = ref('')
const selfUserId = ref('')
const hasEarlier = ref(false)
const loadingEarlier = ref(false)
const readMessageIds = new Set<string>()

let pager: ReturnType<typeof dmMessagesPager> | null = null
let pollTimer: ReturnType<typeof setInterval> | null = null

const conversationId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.id ?? ''
})

function isSelf(message: LocalDmMessage): boolean {
  return message.senderUserId === selfUserId.value
}

/**
 * 陌生人首条门槛（Threads/IG 口径的 UI 呈现）：会话里已有消息、全部是自己发的
 * （对方从未回复）→ 锁定输入栏直到对方回复。服务端契约无此强制（后端后补），
 * 客户端只按会话事实如实判定：peerEverReplied 依据消息 senderUserId。
 */
const peerEverReplied = computed(() => messages.value.some((message) => !isSelf(message) && !message.recalled))
const awaitingPeerReply = computed(() => messages.value.length > 0 && isSelf(messages.value[messages.value.length - 1]) && !peerEverReplied.value)
const peerHandle = ref('')

function isRead(message: LocalDmMessage): boolean {
  return message.readStatus === 'READ' || Boolean(message.readAt)
}

/** 时间轴：跨天或间隔超过 5 分钟时插一条时间分割线。 */
type TimelineRow =
  | { type: 'divider'; key: string; label: string }
  | { type: 'message'; key: string; message: LocalDmMessage }

const timeline = computed<TimelineRow[]>(() => {
  const rows: TimelineRow[] = []
  let previous: LocalDmMessage | null = null
  for (const message of messages.value) {
    const sentAt = Date.parse(message.sentAt)
    const sameDay = previous && sameCalendarDay(Date.parse(previous.sentAt), sentAt)
    const gapOk = previous && sentAt - Date.parse(previous.sentAt) < 5 * 60_000
    if (!previous || !sameDay || !gapOk) {
      rows.push({ type: 'divider', key: `d-${message.id}`, label: dividerLabel(sentAt) })
    }
    rows.push({ type: 'message', key: message.id, message })
    previous = message
  }
  return rows
})

function sameCalendarDay(a: number, b: number): boolean {
  const da = new Date(a)
  const db = new Date(b)
  return da.getFullYear() === db.getFullYear() && da.getMonth() === db.getMonth() && da.getDate() === db.getDate()
}

function dividerLabel(sentAtMs: number): string {
  const date = new Date(sentAtMs)
  const hhmm = `${pad(date.getHours())}:${pad(date.getMinutes())}`
  const now = new Date()
  const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime()
  if (sentAtMs >= startOfToday) return `今天 ${hhmm}`
  if (sentAtMs >= startOfToday - 86_400_000) return `昨天 ${hhmm}`
  return `${date.getMonth() + 1}月${date.getDate()}日 ${hhmm}`
}

function timeOf(message: LocalDmMessage): string {
  const date = new Date(Date.parse(message.sentAt))
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`
}

function pad(value: number): string {
  return String(value).padStart(2, '0')
}

function sortAscending(list: LocalDmMessage[]): LocalDmMessage[] {
  return [...list].sort((a, b) => Date.parse(a.sentAt) - Date.parse(b.sentAt))
}

/** 拉取最新一页并与本地合并（按 id 去重 + 字段回填），保持时间升序；供装载与轮询共用。 */
async function fetchLatestAndMerge(): Promise<void> {
  if (!conversationId.value) return
  const fresh = dmMessagesPager(conversationId.value, { limit: 50 })
  const page = await fresh.next()
  if (!page) return
  const merged = new Map(messages.value.map((message) => [message.id, message]))
  for (const incoming of page.items) {
    const existing = merged.get(incoming.id)
    merged.set(incoming.id, existing ? { ...existing, ...incoming } : incoming)
  }
  messages.value = sortAscending([...merged.values()])
}

function startPolling(): void {
  if (pollTimer !== null || !conversationId.value) return
  pollTimer = setInterval(() => {
    if (state.value !== 'success' && state.value !== 'empty') return
    void refreshLatest()
  }, POLL_INTERVAL_MS)
}

function stopPolling(): void {
  if (pollTimer !== null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

/** 轮询一步：拉最新 + 上报已读；失败静默（下一轮重试），不打断输入。 */
async function refreshLatest(): Promise<void> {
  try {
    await fetchLatestAndMerge()
    void markPeerMessagesRead()
  } catch {
    // 轮询失败不惊扰：下个周期自然重试
  }
}

async function load(): Promise<void> {
  if (!conversationId.value) {
    state.value = 'empty'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  try {
    try {
      const user = await me()
      selfUserId.value = user.userId
    } catch {
      selfUserId.value = ''
    }
    // 对方昵称：从会话列表反查（门槛提示用）；独立容错——它失败绝不拖垮消息装载
    void (async () => {
      try {
        const page = await listDmConversations({ limit: 50 })
        const hit = (page.items ?? []).find((entry) => entry.id === conversationId.value)
        if (hit?.peerHandle) peerHandle.value = hit.peerHandle
      } catch {
        // 列表不可达：门槛提示回落"对方"
      }
    })()
    pager = dmMessagesPager(conversationId.value, { limit: 50 })
    const page = await pager.next()
    messages.value = page?.items ?? []
    hasEarlier.value = page?.hasMore ?? false
    state.value = messages.value.length === 0 ? 'empty' : 'success'
    void markPeerMessagesRead()
  } catch (cause) {
    const info = describePageError(cause, '消息加载失败')
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

/** 加载更早：pager 游标按时间回走，返回的是更早的一页，前插保持正序。 */
async function loadEarlier(): Promise<void> {
  if (!pager || loadingEarlier.value || !hasEarlier.value) return
  loadingEarlier.value = true
  try {
    const page = await pager.next()
    if (!page) {
      hasEarlier.value = false
      return
    }
    // 前插语义：同时间戳的旧页排在已有消息之前（测试锁定的口径），不同时间戳再按时间归位
    const known = new Set(messages.value.map((message) => message.id))
    const older = page.items.filter((incoming) => !known.has(incoming.id))
    messages.value = sortAscending([...older, ...messages.value])
    hasEarlier.value = page.hasMore
  } catch (cause) {
    errorText.value = errorTextOf(cause, '更早消息加载失败')
  } finally {
    loadingEarlier.value = false
  }
}

/**
 * 已读回执：进入/轮询时把"对方发的、还没读过"的消息逐条上报，
 * 否则会话列表的未读角标永不消失。不阻塞主流程，失败静默（下次重试）。
 */
async function markPeerMessagesRead(): Promise<void> {
  const unread = messages.value.filter((message) => (
    !isSelf(message)
    && !message.recalled
    && !readMessageIds.has(message.id)
    && !message.readAt
  ))
  if (unread.length === 0) return
  const results = await Promise.allSettled(unread.map((message) => markDmMessageRead(message.id)))
  results.forEach((result, index) => {
    if (result.status === 'fulfilled') {
      const messageId = unread[index].id
      readMessageIds.add(messageId)
      const target = messages.value.find((message) => message.id === messageId)
      if (target) target.readAt = result.value.readAt
    }
  })
}

/** 撤回自己的消息：长按 → 确认 → 服务端撤回（对端按 state 渲染已撤回气泡）。 */
async function onRecall(message: LocalDmMessage): Promise<void> {
  if (message.recalled || !isSelf(message) || state.value === 'submitting') return
  const confirmed = await Taro.showModal({ title: '撤回消息', content: '确定撤回这条消息吗？' })
  if (!confirmed.confirm) return
  try {
    const recalled = await recallDmMessage(message.id)
    const index = messages.value.findIndex((item) => item.id === message.id)
    if (index >= 0) messages.value.splice(index, 1, recalled)
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '撤回失败'), icon: 'none' })
  }
}

async function handleSend(): Promise<void> {
  const body = draft.value.trim()
  if (!body || !conversationId.value || state.value === 'submitting') return
  // 陌生人首条门槛（UI 已锁定；此守卫兜底轮询窗口期的竞态）
  if (awaitingPeerReply.value) {
    sendError.value = '已送达 · 等对方回复后才能继续发送'
    return
  }
  // 重试复用同一 clientMessageId：失败不换 ID，服务端幂等去重，不会出现第二条消息事实
  if (!sendingId.value) sendingId.value = uuidV7()
  emojiOpen.value = false
  state.value = 'submitting'
  sendError.value = ''
  try {
    const sent = await sendDmMessage(conversationId.value, {
      clientMessageId: sendingId.value,
      kind: 'TEXT',
      body,
    }, { skipRetry: true })
    messages.value = [...messages.value, sent]
    draft.value = ''
    sendingId.value = ''
    state.value = 'success'
  } catch (cause) {
    // 失败保留 sendingId 供原样重试（服务端按 ID 幂等去重）；但用户若已改了内容，
    // 这条草稿就是"另一条消息"，必须换新 ID——否则弱网下首次发送实际已到达时，
    // 改写后的第二条会被服务端按旧 ID 去重吞掉。
    if (draft.value.trim() !== body) sendingId.value = ''
    // 私信准入拒绝的稳定码是 ACCESS_DENIED（§13.3：拒绝统一此码且不回带策略名）
    sendError.value = cause instanceof V2ApiError && cause.code === 'ACCESS_DENIED'
      ? '对方设置了私信权限，无法发送'
      : errorTextOf(cause, '发送失败，消息未丢失，可重试')
    state.value = 'success'
  }
}

defineExpose({
  state,
  errorText,
  sendError,
  messages,
  draft,
  selfUserId,
  sendingId,
  hasEarlier,
  loadingEarlier,
  load,
  loadEarlier,
  refreshLatest,
  markPeerMessagesRead,
  onRecall,
  handleSend,
  isSelf,
  isRead,
})

onMounted(() => {
  void load()
  startPolling()
})

onUnmounted(() => {
  stopPolling()
})

// 下拉刷新：立即拉最新并收起下拉动画
usePullDownRefresh(() => {
  void refreshLatest().finally(() => {
    void Taro.stopPullDownRefresh()
  })
})
</script>

<style lang="scss">
.v2-chat {
  min-height: 100vh;
  background: var(--feige-bg);
  display: flex;
  flex-direction: column;

  &__offline {
    background: var(--feige-warning-bg);
    color: var(--feige-warning);
    font-size: calc(22rpx * var(--feige-font-scale, 1));
    padding: 12rpx 28rpx;
    text-align: center;
  }
  &__panel { flex: 1; display: flex; flex-direction: column; }
  &__messages { flex: 1; padding: 28rpx 28rpx 20rpx; display: flex; flex-direction: column; gap: 14rpx; }
  &__time {
    align-self: center;
    margin: 12rpx 0 4rpx;
    padding: 6rpx 22rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
    text { color: var(--feige-text-tertiary); font-size: calc(21rpx * var(--feige-font-scale, 1)); }
  }
  &__bubble-row {
    display: flex;
    &--self { justify-content: flex-end; }
  }
  &__bubble-wrap {
    max-width: 76%;
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 6rpx;
    .v2-chat__meta { flex-direction: row; }
  }
  &__bubble-row--self .v2-chat__bubble-wrap { align-items: flex-end; }
  &__meta {
    display: flex;
    align-items: center;
    gap: 10rpx;
    padding: 0 6rpx;
  }
  &__time-mini { color: var(--feige-text-tertiary); font-size: calc(20rpx * var(--feige-font-scale, 1)); font-variant-numeric: tabular-nums; }
  &__read { color: var(--feige-text-tertiary); font-size: calc(20rpx * var(--feige-font-scale, 1)); }
  &__read--on { color: var(--feige-primary); }
  &__bubble {
    background: var(--feige-surface-muted);
    border: 0;
    border-radius: 28rpx 28rpx 28rpx 8rpx;
    padding: 18rpx 26rpx;
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    color: var(--feige-text);
    line-height: 1.55;
    word-break: break-word;
    /* Threads 口径：自己 = 反色实心（浅色模式黑底白字/深色模式白底黑字），对方 = 灰底 */
    &--self {
      background: var(--feige-text);
      color: var(--feige-bg);
      border-radius: 28rpx 28rpx 8rpx 28rpx;
      box-shadow: none;
    }
    &--recalled { background: transparent; color: var(--feige-text-tertiary); border: 0; box-shadow: none; }
  }
  &__empty { text-align: center; color: var(--feige-text-tertiary); font-size: calc(26rpx * var(--feige-font-scale, 1)); padding: 56rpx 0; }
  &__earlier {
    align-self: center;
    color: var(--feige-primary);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    padding: 8rpx 0;
  }
  &__emoji-row {
    display: flex;
    flex-wrap: wrap;
    gap: 18rpx;
    padding: 18rpx 28rpx;
    background: var(--feige-surface);
    border-top: 1rpx solid var(--feige-border);
  }
  &__emoji { font-size: calc(44rpx * var(--feige-font-scale, 1)); line-height: 1.2; }
  &__emoji-toggle { font-size: calc(44rpx * var(--feige-font-scale, 1)); line-height: 1; flex-shrink: 0; }
  // 底部输入区固定贴底：全面屏被 Home Indicator 遮挡，用安全区补底（不支持 env 的旧环境回退原值）
  &__composer {
    display: flex; gap: 14rpx; align-items: center;
    background: var(--feige-surface);
    border-top: 1rpx solid var(--feige-border);
    padding: 20rpx 24rpx;
    padding-bottom: calc(20rpx + constant(safe-area-inset-bottom));
    padding-bottom: calc(20rpx + env(safe-area-inset-bottom));
  }
  &__input {
    flex: 1; height: 76rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__send {
    display: inline-flex; align-items: center; justify-content: center; gap: 8rpx;
    width: 150rpx; height: 76rpx;
    background: var(--feige-text); color: var(--feige-bg);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &[disabled] { opacity: 0.35; }
  }
  &__send-icon { width: 28rpx; height: 28rpx; }
  /* 陌生人首条门槛锁定条（Threads/IG 口径） */
  &__gate {
    display: flex; align-items: center; justify-content: center; gap: 12rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
    margin: 0 24rpx;
    height: 84rpx;
    margin-bottom: calc(16rpx + env(safe-area-inset-bottom));
  }
  &__gate-icon { width: 30rpx; height: 30rpx; }
  &__gate-text {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
  &__error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); padding: 0 28rpx 16rpx; }
}
</style>
