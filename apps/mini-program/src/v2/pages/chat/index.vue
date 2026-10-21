<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-chat feige-page" :class="{ 'v2-chat--h5nav': !feigeWeappRuntime }">
  <!-- ═══════════════════════════════════════════════════════════
       顶部壳（低代码可配区 / top shell slot）：聊天栏
       —— 返回 + 对方昵称 + ⋯ 菜单入口；后续低代码化可整体替换
       ═══════════════════════════════════════════════════════════ -->
  <!-- Threads 会话页头（统一顶栏口径）：左返回箭头 + 中间对方昵称(32rpx/700) + 右 ⋯ 操作钮 -->
  <view class="v2-chat__header">
    <view class="v2-chat__back feige-press" :aria-label="t('mini.chat.ariaBack')" @tap="goBack">
      <view class="feige-i feige-i-chevron-gray v2-chat__back-icon" />
    </view>
    <text class="v2-chat__header-name">{{ peerHandle || t('mini.chat.defaultTitle') }}</text>
    <view class="v2-chat__more feige-press" :aria-label="t('mini.chat.ariaMenu')" @tap="menuOpen = true">
      <view class="feige-i feige-i-more-gray v2-chat__more-icon" />
    </view>
  </view>
  <!-- ═══════════════════════════════════════════════════════════
       顶部壳 end
       ═══════════════════════════════════════════════════════════ -->

  <!-- 通道状态如实展示：WS 已连接 = 实时推送在线（条收起）；未连接 = 15 秒 REST 轮询兜底 -->
  <view v-if="channelState !== 'open'" class="v2-chat__offline">
      <text>{{ channelState === 'connecting' ? t('mini.chat.channelConnecting') : t('mini.chat.channelFallback') }}</text>
    </view>

    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.common.loading') }}</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <!-- empty（无历史消息）与 success 共用会话面板：空会话也要能发第一条消息 -->
    <view v-else class="v2-chat__panel">
      <!-- ═══════════════════════════════════════════════════════════
           业务芯（硬编码 / business core）：消息流 —— 保持不动
           ═══════════════════════════════════════════════════════════ -->
      <view class="v2-chat__messages">
        <!-- 对方名片卡（Threads 会话页顶部居中卡，2026-10-08 实测）：头像/昵称/粉丝数/互关文案
             + 查看主页/关注按钮。数据来自关系聚合端点（following 初始态/互关/真实粉丝数），
             昵称与对端 ID 反查会话列表。 -->
        <view v-if="peerHandle" class="v2-chat__card">
          <view class="feige-avatar v2-chat__card-avatar">{{ peerInitial }}</view>
          <text class="v2-chat__card-name">{{ peerHandle }}</text>
          <text v-if="peerFollowersText" class="v2-chat__card-meta">{{ peerFollowersText }}</text>
          <text v-if="mutualText" class="v2-chat__card-meta">{{ mutualText }}</text>
          <view class="v2-chat__card-actions">
            <view class="v2-chat__card-action feige-press" @tap="openPeerProfile">
              <view class="feige-i feige-i-user-gray v2-chat__card-action-icon" />
              <text>{{ t('mini.chat.viewProfile') }}</text>
            </view>
            <view class="v2-chat__card-action feige-press" @tap="toggleFollowPeer">
              <view class="feige-i feige-i-plus-indigo v2-chat__card-action-icon" />
              <text>{{ followingPeer ? t('mini.chat.following') : t('mini.chat.follow') }}</text>
            </view>
          </view>
        </view>
        <view v-if="hasEarlier" class="v2-chat__earlier feige-press" @tap="loadEarlier">
          <text>{{ loadingEarlier ? t('mini.common.loading') : t('mini.chat.loadEarlier') }}</text>
        </view>
        <view v-if="messages.length === 0" class="v2-chat__empty">{{ t('mini.chat.empty') }}</view>
        <template v-for="row in timeline" :key="row.key">
          <view v-if="row.type === 'divider'" class="v2-chat__time">
            <text>{{ row.label }}</text>
          </view>
        <view
          v-else
          class="v2-chat__bubble-row"
          :class="{
            'v2-chat__bubble-row--self': isSelf(row.message),
            'v2-chat__bubble-row--enter': row.message.id === newestMessageId,
          }"
        >
            <view class="v2-chat__bubble-wrap">
              <view
                class="v2-chat__bubble"
                :class="{ 'v2-chat__bubble--self': isSelf(row.message), 'v2-chat__bubble--recalled': row.message.recalled }"
                @longpress="onRecall(row.message)"
              >
                <text>{{ row.message.recalled ? t('mini.chat.recalled') : row.message.body }}</text>
              </view>
              <view v-if="isSelf(row.message) && !row.message.recalled" class="v2-chat__meta">
                <text class="v2-chat__time-mini">{{ timeOf(row.message) }}</text>
                <text v-if="isRead(row.message)" class="v2-chat__read v2-chat__read--on">{{ t('mini.common.read') }}</text>
                <view v-else class="v2-chat__unread-dot" :aria-label="t('mini.common.unread')" />
              </view>
              <view v-else-if="!row.message.recalled" class="v2-chat__meta">
                <text class="v2-chat__time-mini">{{ timeOf(row.message) }}</text>
              </view>
            </view>
          </view>
        </template>
      </view>
      <!-- ═══════════════════════════════════════════════════════════
           业务芯 end（消息流到此结束）
           ═══════════════════════════════════════════════════════════ -->

      <!-- ═══════════════════════════════════════════════════════════
           底部壳（低代码可配区 / bottom shell slot）：输入栏
           —— 表情选择 + 输入框 + 红心快捷键 + 发送钮 + 锁定条；后续低代码化可整体替换
           ═══════════════════════════════════════════════════════════ -->
      <feige-emoji-picker v-if="emojiOpen" @insert="(face) => (draft += face)" @backspace="draft = draft.slice(0, -1)" />

      <!-- 拉黑态（Threads/IG 口径）：双向 DM 禁发由服务端强制，输入位如实呈现锁定条 -->
      <view v-if="peerBlocked" class="v2-chat__gate">
        <view class="feige-i feige-i-lock-gray v2-chat__gate-icon" />
        <text class="v2-chat__gate-text">{{ t('mini.chat.gateBlocked') }}</text>
      </view>
      <!-- 陌生消息请求（Threads 口径）：发起方在对方接受前最多 3 条（服务端硬闸 DM_REQUEST_LIMIT）。
           名额没用完就能正常打字发送——此前整体锁死输入与自己的契约矛盾（提示说"还可发 3 条"却发不了）；
           名额耗尽才呈现锁定条。 -->
      <template v-else-if="pendingOpener && requestRemaining <= 0">
        <view class="v2-chat__gate">
          <view class="feige-i feige-i-lock-gray v2-chat__gate-icon" />
          <text class="v2-chat__gate-text">{{ requestGateText }}</text>
        </view>
      </template>
      <template v-else>
        <view v-if="pendingOpener" class="v2-chat__request-banner">
          <text>{{ t('mini.chat.requestBanner', { remaining: requestRemaining }) }}</text>
        </view>
        <view class="v2-chat__composer">
          <view class="feige-i feige-i-smile-gray v2-chat__emoji-toggle feige-press" @tap="emojiOpen = !emojiOpen" />
          <input v-model="draft" class="v2-chat__input" :placeholder="t('mini.chat.inputPlaceholder')" :disabled="state === 'submitting'" confirm-type="send" @confirm="handleSend" />
          <!-- IG DM 同款红心快捷键：一键把 ❤️ 作为真实消息发出（未输入时生效；不打断已输入草稿） -->
          <view
            v-if="!draft.trim()"
            class="v2-chat__heart feige-press"
            :aria-label="t('mini.chat.ariaSend')"
            @tap="sendQuickHeart"
          >
            <view
              class="feige-i v2-chat__heart-icon"
              :class="[heartPopping ? 'feige-i-heart-red' : 'feige-i-heart-gray', { 'v2-chat__heart-icon--pop': heartPopping }]"
            />
          </view>
          <button
            class="v2-chat__send"
            :disabled="state === 'submitting' || !draft.trim()"
            :aria-label="t('mini.chat.ariaSend')"
            @tap="handleSend"
          >
            <view class="feige-i feige-i-send-white v2-chat__send-icon" />
          </button>
        </view>
        <text v-if="sendError" class="v2-chat__error">{{ sendError }}</text>
      </template>
      <!-- ═══════════════════════════════════════════════════════════
           底部壳 end
           ═══════════════════════════════════════════════════════════ -->
      <!-- 滚动锚：新消息/发送后滚到列表底部（Threads 会话贴底口径） -->
      <view class="v2-chat__end" />
    </view>

    <!-- ⋯ 菜单（Threads 会话页实测：限制/拉黑/举报，V68 起全部为真实能力） -->
    <feige-action-sheet :visible="menuOpen" :actions="menuActions" @select="onMenuSelect" @close="menuOpen = false" />

    <!-- 举报理由抽屉（Threads 举报选项同型的中文投影；选中即提交） -->
    <feige-action-sheet
      :visible="reportSheetOpen"
      :actions="reportReasons"
      @select="(key: string) => submitReport(key as ReportReasonCode)"
      @close="reportSheetOpen = false"
    />
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：私聊会话。
 * 诚实原则：V2 契约尚未提供 WS/实时通道，页面顶部如实说明，收发全部走 REST；
 * 实时：WS 通道（GET /api/v2/ws/chat）负责收方向推送，REST 仍是唯一事实源
 * （推送只触发 merge，不直接渲染载荷）；15 秒轮询保留做对账与断线兜底，
 * 通道状态如实展示在顶部条（连接中/未连接），不伪装常在线。
 * 已读回执：进入/轮询时把"对方发的、还没读过"的消息逐条上报（markDmMessageRead）；
 * 自己消息的已读状态来自服务端 readStatus/readAt（对端置读后回填），未读如实展示。
 * 幂等：每条消息生成 clientMessageId（UUIDv7），发送失败重试复用同一 ID，服务端按 ID 去重。
 */
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import Taro, { usePullDownRefresh } from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import type { components } from '@api-schema'
type Schemas = components['schemas']
import { currentAccessToken, V2_BASE_URL } from '../../services/api/client'
// R-15 收尾：登录态只读自 session store（WS 握手令牌仍走既有 client 读取，数据流不变）。
import { useSessionStore } from '../../stores/session'
import { dmMessagesPager, getUserRelationship, listBlockedUsers, listDmConversations, listUserRestricts, markDmMessageRead, recallDmMessage, reportUser, sendDmMessage, setFollow, setUserBlocked, setUserRestricted } from '../../services/api/content'
import type { DmMessage } from '../../services/api/content'
import { me } from '../../services/api/identity'
import { errorTextOf, uuidV7, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmojiPicker from '../shared/FeigeEmojiPicker.vue'
import FeigeActionSheet from '../shared/FeigeActionSheet.vue'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()
const sessionStore = useSessionStore()

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// The V2 wire contract carries read state in DmMessage.readStatus/readAt.
// Keep optional local fields only for older cached responses and fixture compatibility.
type LocalDmMessage = DmMessage & { readAt?: string | null; readStatus?: string }

const POLL_INTERVAL_MS = 15_000
/** WS 心跳（服务端 ping/pong 帧见 handler 线协议）；部署默认 60s 读超时由它兜住。 */
const WS_PING_INTERVAL_MS = 30_000
/** 断线重连退避：1s 起步指数退避封顶 30s。 */
const WS_RECONNECT_BASE_MS = 1_000
const WS_RECONNECT_MAX_MS = 30_000
/**
 * 1008 鉴权关闭（令牌失效/角色不符）不是永久死亡：轮询先兜底，**30s 后用新令牌重试长连**。
 * 旧实现置 wsClosedByUs=true 后整页不再重连——令牌刷新或重登后实时通道也回不来，直到重进页面。
 */
const WS_AUTH_RECONNECT_MS = 30_000

/**
 * 实时通道（契约 GET /api/v2/ws/chat，2026-10-08 接入）：
 *  - 鉴权：访问令牌走 Sec-WebSocket-Protocol 子协议（浏览器/小程序 API 不能自定义握手头）；
 *  - 推送帧：{"type":"chat.message","eventId":"…","conversationId":"…",…}，按 eventId 去重；
 *  - REST 仍是唯一事实源：收到推送只触发一次 merge（fetchLatestAndMerge），不直接渲染载荷，
 *    避免 WS 载荷与 REST 视图两套形状漂移；15 秒轮询保留做对账与断线兜底；
 *  - 通道状态如实展示在顶部条（连接中/未连接），连接成功收起。
 */
const channelState = ref<'connecting' | 'open' | 'fallback'>('connecting')
/** 轮询是否在跑：WS 打开时暂停（避免双通道重复拉取），断线/鉴权失败时恢复做兜底。 */
const pollingActive = ref(false)
/** WS 发送的待确认表：clientMessageId → {resolve, reject}（onMessage 按 id 路由）。 */
const pendingAcks = new Map<string, { resolve: (messageId: string) => void; reject: (cause: WsSendRejected) => void }>()
/** 确定性拒绝（服务端业务错误帧）：换传输重试也一样，不走 REST 兜底。 */
class WsSendRejected extends Error {
  constructor(readonly code: string, detail: string) {
    super(detail)
  }
}
const WS_ACK_TIMEOUT_MS = 3_000

/**
 * 经 WS 通道发送（{"type":"chat.send"} 帧，服务端回 chat.ack/chat.error）：
 *  - ack → 已持久化（调用方经 REST 对账 merge 落消息）；
 *  - error 帧 → WsSendRejected(code, detail)，确定性业务拒绝，换传输也一样；
 *  - 3s 无 ack / 通道不可用 → 'unavailable'，调用方回退 REST（同一 clientMessageId，
 *    服务端 uk_message_client 跨传输去重，不会产生第二条消息）。
 */
function trySendViaSocket(clientMessageId: string, body: string): Promise<
  { outcome: 'acked' } | { outcome: 'rejected'; code: string; detail: string } | { outcome: 'unavailable' }
> {
  if (channelState.value !== 'open' || !socketTask) {
    return Promise.resolve({ outcome: 'unavailable' })
  }
  return new Promise((resolve) => {
    const timer = setTimeout(() => {
      pendingAcks.delete(clientMessageId)
      resolve({ outcome: 'unavailable' })
    }, WS_ACK_TIMEOUT_MS)
    pendingAcks.set(clientMessageId, {
      resolve: () => {
        clearTimeout(timer)
        resolve({ outcome: 'acked' })
      },
      reject: (cause) => {
        clearTimeout(timer)
        resolve({ outcome: 'rejected', code: cause.code, detail: cause.message })
      },
    })
    socketTask?.send({
      data: JSON.stringify({ type: 'chat.send', conversationId: conversationId.value, clientMessageId, body }),
    })
  })
}

/** chat.error 错误码 → 用户文案（与 REST 路径同口径）。 */
function wsSendErrorCopy(code: string, detail: string): string {
  if (code === 'ACCESS_DENIED') return t('mini.chat.accessDenied')
  if (code === 'DM_REQUEST_LIMIT') return t('mini.chat.sendLimitReached')
  return detail || t('mini.chat.sendFailed')
}
let socketTask: Taro.SocketTask | null = null
let wsGeneration = 0
let wsClosedByUs = false
let wsReconnectTimer: ReturnType<typeof setTimeout> | null = null
let wsPingTimer: ReturnType<typeof setInterval> | null = null
const seenPushEventIds = new Set<string>()

function stopWsTimers(): void {
  if (wsPingTimer !== null) {
    clearInterval(wsPingTimer)
    wsPingTimer = null
  }
}

function scheduleWsReconnect(delayOverrideMs?: number): void {
  if (wsClosedByUs) return
  const attempts = Math.min(wsGeneration, 5)
  const delay = delayOverrideMs
    ?? Math.min(WS_RECONNECT_BASE_MS * 2 ** attempts, WS_RECONNECT_MAX_MS)
  if (wsReconnectTimer !== null) clearTimeout(wsReconnectTimer)
  wsReconnectTimer = setTimeout(() => {
    if (!wsClosedByUs) startRealtime()
  }, delay)
}

function startRealtime(): void {
  // R-15 收尾：登录态判断只读 session store；WS 子协议仍需原始 token（数据流要求），
  // 因此 token 仍经既有 currentAccessToken() 读取，只是不再由它单独决定登录态。
  sessionStore.syncFromStorage()
  const token = sessionStore.authenticated ? currentAccessToken() : null
  if (!token) {
    channelState.value = 'fallback'
    // 没令牌时轮询兜底；不排重连（未登录重连只是空转）。
    startPolling()
    return
  }
  channelState.value = 'connecting'
  const generation = ++wsGeneration
  const url = `${V2_BASE_URL.replace(/^http/, 'ws')}/api/v2/ws/chat`
  // Taro 各版本 connectSocket 可能返回 SocketTask 或 Promise<SocketTask>：resolve 包一层兼容；
  // 过期代次的连接到手即弃
  void Promise.resolve(Taro.connectSocket({ url, protocols: [token] })).then((task) => {
    if (generation !== wsGeneration) {
      task.close({})
      return
    }
    socketTask = task
    task.onOpen(() => {
    if (generation !== wsGeneration) return
    channelState.value = 'open'
    // WS 已接通：暂停 15s 轮询（旧实现双通道常开，长连正常时仍每 15s 拉 50 条）。
    stopPolling()
    seenPushEventIds.clear()
    stopWsTimers()
    wsPingTimer = setInterval(() => {
      socketTask?.send({ data: JSON.stringify({ type: 'ping' }) })
    }, WS_PING_INTERVAL_MS)
    // 重连成功即刻对账一次（离线窗口的补发由服务端 flush 汇入同一条 merge）
    void refreshLatest()
  })
  socketTask.onMessage(({ data }) => {
    if (generation !== wsGeneration || typeof data !== 'string') return
    let frame: { type?: string; eventId?: string; conversationId?: string; clientMessageId?: string;
      messageId?: string; code?: string; message?: { conversationId?: string } }
    try {
      frame = JSON.parse(data)
    } catch {
      return // 坏帧忽略（服务端对坏帧本就回 chat.error 不断连）
    }
    // 发送确认/错误帧：按 clientMessageId 路由回等待中的 handleSend
    if (frame.type === 'chat.ack' || frame.type === 'chat.error') {
      const ackId = typeof frame.clientMessageId === 'string' ? frame.clientMessageId : ''
      const pending = ackId ? pendingAcks.get(ackId) : undefined
      if (pending) {
        pendingAcks.delete(ackId)
        if (frame.type === 'chat.ack') pending.resolve(String(frame.messageId ?? ''))
        else pending.reject(new WsSendRejected(String(frame.code ?? 'INTERNAL_ERROR'), String(frame.message ?? t('mini.chat.sendFailed'))))
      }
      return
    }
    // 线格式（E2E 实测钉死）：conversationId 在 message 对象内
    const frameConversation = frame.message?.conversationId ?? frame.conversationId
    if (frame.type !== 'chat.message' || !frame.eventId || frameConversation !== conversationId.value) return
    // eventId 去重：重复投递不得渲染两条（线协议口径）
    if (seenPushEventIds.has(frame.eventId)) return
    seenPushEventIds.add(frame.eventId)
    if (state.value !== 'success' && state.value !== 'empty') return
    void refreshLatest()
    void markPeerMessagesRead()
  })
  task.onError(() => {
    if (generation !== wsGeneration) return
    channelState.value = 'fallback'
    stopWsTimers()
    startPolling()
  })
  task.onClose((result) => {
    if (generation !== wsGeneration) return
    stopWsTimers()
    channelState.value = 'fallback'
    // 无论何种关闭先恢复轮询兜底；1008 鉴权失败用更长退避重试长连（令牌可能已刷新/重登）。
    startPolling()
    if (result.code === 1008) {
      scheduleWsReconnect(WS_AUTH_RECONNECT_MS)
      return
    }
    scheduleWsReconnect()
    })
  }).catch(() => {
    if (generation !== wsGeneration) return
    channelState.value = 'fallback'
    startPolling()
    scheduleWsReconnect()
  })
}

function stopRealtime(): void {
  wsClosedByUs = true
  wsGeneration += 1
  stopWsTimers()
  if (wsReconnectTimer !== null) {
    clearTimeout(wsReconnectTimer)
    wsReconnectTimer = null
  }
  socketTask?.close({})
  socketTask = null
}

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

/** 最新一条消息 id：入场动画只挂 newest 气泡（新消息滑入，整列表不齐动）。 */
const newestMessageId = computed(() => messages.value[messages.value.length - 1]?.id ?? '')

// ── 红心快捷发送（IG DM 口径）：未输入时 ❤️ 一键直发真实文本消息；输入中不抢草稿 ──
const heartPopping = ref(false)
let heartPopTimer: ReturnType<typeof setTimeout> | null = null

function sendQuickHeart(): void {
  if (draft.value.trim() || state.value === 'submitting') return
  if (peerBlocked.value || (pendingOpener.value && requestRemaining.value <= 0)) return
  heartPopping.value = true
  if (heartPopTimer !== null) clearTimeout(heartPopTimer)
  heartPopTimer = setTimeout(() => { heartPopping.value = false }, 450)
  draft.value = '❤️'
  void handleSend()
}

// ── 新消息贴底（Threads 会话口径）：装载/收发/轮询合并后滚到列表末尾 ──
function scrollToEnd(): void {
  if (process.env.TARO_ENV === 'h5') {
    if (typeof document === 'undefined') return
    const container = document.querySelector('.v2-chat__messages')
    container?.scrollTo({ top: container.scrollHeight, behavior: 'smooth' })
    return
  }
  void Taro.pageScrollTo?.({ selector: '.v2-chat__end', duration: 240 })?.catch?.(() => undefined)
}

// 前插历史期间禁止"新消息贴底"：loadEarlier 会改变 messages.length，但用户此刻正在向上翻阅，
// 把他拽回底部是明显 bug。置位后由 loadEarlier 的 finally 在 nextTick 复位（watcher 先于
// nextTick 回调 flush，因此这次前插一定被跳过）。
let suppressAutoScroll = false

watch(() => messages.value.length, () => {
  if (suppressAutoScroll) return
  void nextTick(() => scrollToEnd())
})

let pager: ReturnType<typeof dmMessagesPager> | null = null
let pollTimer: ReturnType<typeof setInterval> | null = null

const conversationId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.id ?? ''
})

function isSelf(message: LocalDmMessage): boolean {
  return message.senderUserId === selfUserId.value
}

/** 统一顶栏左返回：优先回退到上一页，页面栈为空时回消息 tab。 */
function goBack(): void {
  Taro.navigateBack().catch(() => Taro.switchTab({ url: '/v2/pages/dm-list/index' }))
}

/**
 * 陌生人首条门槛（Threads/IG 口径的 UI 呈现）：会话里已有消息、全部是自己发的
 * （对方从未回复）→ 锁定输入栏直到对方回复。服务端契约无此强制（后端后补），
 * 客户端只按会话事实如实判定：peerEverReplied 依据消息 senderUserId。
 */
const peerHandle = ref('')

// ── 对方名片卡（Threads 会话页顶部居中卡，2026-10-08 实测）──
const peerUserId = ref('')
const peerFollowersText = ref('')
const mutualText = ref('')
const followingPeer = ref(false)
const followSubmitting = ref(false)
const peerInitial = computed(() => ([...peerHandle.value][0] ?? '?'))
/**
 * 陌生消息请求（Threads 口径）：会话在"我的收件箱"里且 pendingRequest=true → 我就是发起方
 * （接收方的请求会话只出现在 scope=REQUESTS，不在收件箱）。服务端硬闸是 3 条
 * （DM_REQUEST_LIMIT），剩余名额按"我发出的在架消息数"如实折算，不本地虚构解锁时机。
 */
const pendingOpener = ref(false)
const REQUEST_MESSAGE_LIMIT = 3
const requestRemaining = computed(() => {
  // 与服务端口径一致：撤回不释放名额（Threads 口径）——撤回的消息仍计入已发送条数，
  // 防止撤回重发绕过请求态 3 条限制。
  const sentOwn = messages.value.filter((message) => isSelf(message)).length
  return Math.max(0, REQUEST_MESSAGE_LIMIT - sentOwn)
})
const requestGateText = computed(() => (pendingOpener.value
  ? (requestRemaining.value > 0
      ? t('mini.chat.requestRemaining', { count: requestRemaining.value })
      : t('mini.chat.requestExhausted'))
  : ''))

/**
 * 关系聚合一次读齐（GET /users/{id}/relationship）：关注初始态、互关文案与真实粉丝数。
 * 失败降级：粉丝数/互关不展示、关注按钮从"关注"起步——不伪装已核实的关系。
 */
async function loadPeerCard(): Promise<void> {
  if (!peerUserId.value) return
  try {
    const relationship = await getUserRelationship(peerUserId.value)
    followingPeer.value = relationship.following
    // 关系聚合端点给真实计数（不再是 follows 一页的 99+ 折算口径）
    peerFollowersText.value = t('mini.chat.followersCount', { count: relationship.followersCount })
    mutualText.value = relationship.mutualFollow ? t('mini.chat.mutualFollow') : t('mini.chat.noMutualFollow')
  } catch {
    peerFollowersText.value = ''
    mutualText.value = ''
  }
}

/** 关注：契约无"查询关注态"读端点，与 user-profile 同口径——从 false 起步、以 setFollow 返回为准。 */
async function toggleFollowPeer(): Promise<void> {
  if (!peerUserId.value || followSubmitting.value) return
  followSubmitting.value = true
  try {
    const result = await setFollow({ targetUserId: peerUserId.value, follow: !followingPeer.value })
    followingPeer.value = result.following
    Taro.showToast({ title: result.following ? t('mini.chat.toastFollowed') : t('mini.chat.toastUnfollowed'), icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, t('mini.chat.followFailed')), icon: 'none' })
  } finally {
    followSubmitting.value = false
  }
}

function openPeerProfile(): void {
  if (peerUserId.value) void Taro.navigateTo?.({ url: `/v2/pages/user-profile/index?userId=${peerUserId.value}` })
}

// ── ⋯ 菜单（Threads 会话页 2026-10-08 实测：限制/拉黑/举报）──
const menuOpen = ref(false)
const peerBlocked = ref(false)
const blockSubmitting = ref(false)

/** 举报理由（契约 ReportCreateRequest.reason 8 值，Threads 举报选项同型的中文投影）。 */
const reportReasons: Array<{ key: string; label: string; icon: string }> = [
  { key: 'HARASSMENT', label: t('mini.chat.reportReason.HARASSMENT'), icon: 'feige-i-flag-red' },
  { key: 'FRAUD', label: t('mini.chat.reportReason.FRAUD'), icon: 'feige-i-flag-red' },
  { key: 'PORN', label: t('mini.chat.reportReason.PORN'), icon: 'feige-i-flag-red' },
  { key: 'VIOLENCE', label: t('mini.chat.reportReason.VIOLENCE'), icon: 'feige-i-flag-red' },
  { key: 'POLITICAL', label: t('mini.chat.reportReason.POLITICAL'), icon: 'feige-i-flag-red' },
  { key: 'PRIVACY_LEAK', label: t('mini.chat.reportReason.PRIVACY_LEAK'), icon: 'feige-i-flag-red' },
  { key: 'ADVERTISEMENT', label: t('mini.chat.reportReason.ADVERTISEMENT'), icon: 'feige-i-flag-red' },
  { key: 'OTHER', label: t('mini.chat.reportReason.OTHER'), icon: 'feige-i-flag-red' },
]
const reportSheetOpen = ref(false)
const reportSubmitting = ref(false)

/**
 * 菜单项全部为真实能力（V68 起）：主页/关注/限制/拉黑/举报。
 * 限制态与拉黑态都从"我的清单"反查（清单短，100 条封顶）。
 */
const menuActions = computed(() => ([
  { key: 'profile', label: t('mini.chat.viewProfile'), icon: 'feige-i-user-gray' },
  { key: 'follow', label: followingPeer.value ? t('mini.chat.unfollow') : t('mini.chat.follow'), icon: 'feige-i-plus-indigo' },
  { key: 'restrict', label: peerRestricted.value ? t('mini.chat.menuUnrestrict') : t('mini.chat.menuRestrict'), icon: 'feige-i-shield-gray' },
  peerBlocked.value
    ? { key: 'unblock', label: t('mini.chat.menuUnblock'), icon: 'feige-i-lock-gray' }
    : { key: 'block', label: t('mini.chat.menuBlock'), icon: 'feige-i-lock-gray', danger: true },
  { key: 'report', label: t('mini.chat.menuReport'), icon: 'feige-i-flag-red', danger: true },
]))

async function onMenuSelect(key: string): Promise<void> {
  if (key === 'profile') {
    openPeerProfile()
    return
  }
  if (key === 'follow') {
    await toggleFollowPeer()
    return
  }
  if (key === 'block' || key === 'unblock') {
    await toggleBlockPeer(key === 'block')
    return
  }
  if (key === 'restrict') {
    await toggleRestrictPeer(!peerRestricted.value)
    return
  }
  if (key === 'report') {
    reportSheetOpen.value = true
  }
}

// ── 限制（Threads restrict 口径的确认说明 + 状态设置） ──
const peerRestricted = ref(false)
const restrictSubmitting = ref(false)

async function toggleRestrictPeer(restrict: boolean): Promise<void> {
  if (!peerUserId.value || restrictSubmitting.value) return
  if (restrict) {
    const confirmed = await Taro.showModal({
      title: t('mini.chat.restrictTitle', { handle: peerHandle.value || t('mini.chat.peerFallback') }),
      content: t('mini.chat.restrictContent'),
    })
    if (!confirmed?.confirm) return
  }
  restrictSubmitting.value = true
  try {
    const result = await setUserRestricted({ targetUserId: peerUserId.value, restricted: restrict })
    peerRestricted.value = result.restricted
    Taro.showToast({ title: result.restricted ? t('mini.chat.toastRestricted') : t('mini.chat.toastUnrestricted'), icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, restrict ? t('mini.chat.restrictFailed') : t('mini.chat.unrestrictFailed')), icon: 'none' })
  } finally {
    restrictSubmitting.value = false
  }
}

/** 举报提交（理由抽屉选中即提交；detail 输入不在本批，契约可空）。 */
type ReportReasonCode = NonNullable<Schemas['ReportCreateRequest']['reason']>
async function submitReport(reason: ReportReasonCode): Promise<void> {
  if (!peerUserId.value || reportSubmitting.value) return
  reportSubmitting.value = true
  try {
    await reportUser(peerUserId.value, { reason })
    Taro.showToast({ title: t('mini.chat.reportSubmitted'), icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, t('mini.chat.reportFailed')), icon: 'none' })
  } finally {
    reportSubmitting.value = false
  }
}

/** 拉黑（V55，DM 作用域 v1：双向 DM 禁发）——与 user-profile 同口径：
 *  拉黑有确认框（带后果说明），解除立即执行；状态以 setUserBlocked 返回为准。 */
async function toggleBlockPeer(block: boolean): Promise<void> {
  if (!peerUserId.value || blockSubmitting.value) return
  if (block) {
    const confirmed = await Taro.showModal({
      title: t('mini.chat.blockTitle', { handle: peerHandle.value || t('mini.chat.peerFallback') }),
      content: t('mini.chat.blockContent'),
    })
    if (!confirmed?.confirm) return
  }
  blockSubmitting.value = true
  try {
    await setUserBlocked({ targetUserId: peerUserId.value, blocked: block })
    peerBlocked.value = block
    Taro.showToast({ title: block ? t('mini.chat.toastBlocked') : t('mini.chat.toastUnblocked'), icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, block ? t('mini.chat.blockFailed') : t('mini.chat.unblockFailed')), icon: 'none' })
  } finally {
    blockSubmitting.value = false
  }
}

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
  if (sentAtMs >= startOfToday) return t('mini.chat.today', { time: hhmm })
  if (sentAtMs >= startOfToday - 86_400_000) return t('mini.chat.yesterday', { time: hhmm })
  return t('mini.chat.dateLabel', { month: date.getMonth() + 1, day: date.getDate(), time: hhmm })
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
  if (pollTimer !== null || !conversationId.value) {
    pollingActive.value = pollTimer !== null
    return
  }
  pollingActive.value = true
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
  pollingActive.value = false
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
    // 对方名片：从会话列表反查（昵称 + 对端 ID，供名片卡/关注/主页跳转）；独立容错——它失败绝不拖垮消息装载
    void (async () => {
      try {
        const page = await listDmConversations({ limit: 50 })
        const hit = (page.items ?? []).find((entry) => entry.id === conversationId.value)
        if (hit?.peerHandle) peerHandle.value = hit.peerHandle
        peerUserId.value = hit?.peerUserId ?? ''
        pendingOpener.value = hit?.pendingRequest ?? false
        void loadPeerCard()
        // 拉黑/限制状态：各从我的清单一页内判定（清单极短，100 条封顶足够，V55/V68 同口径）
        try {
          const [blockedPage, restrictPage] = await Promise.all([
            listBlockedUsers({ limit: 100 }),
            listUserRestricts({ limit: 100 }),
          ])
          peerBlocked.value = (blockedPage.items ?? []).some((entry) => entry.userId === peerUserId.value)
          peerRestricted.value = (restrictPage.items ?? []).some((entry) => entry.userId === peerUserId.value)
        } catch {
          peerBlocked.value = false // 状态不可得按未拉黑呈现：真正禁发由服务端在 send 强制
          peerRestricted.value = false
        }
      } catch {
        // 列表不可达：名片卡隐藏，门槛提示回落"对方"
      }
    })()
    pager = dmMessagesPager(conversationId.value, { limit: 50 })
    const page = await pager.next()
    // 服务端按"最新优先"返回（首页即最新一页，页内倒序）；这里归位为时间升序渲染，
    // 与 loadEarlier / fetchLatestAndMerge 同一口径（此前直接赋值会以倒序渲染最新在前）。
    messages.value = sortAscending(page?.items ?? [])
    hasEarlier.value = page?.hasMore ?? false
    state.value = messages.value.length === 0 ? 'empty' : 'success'
    void markPeerMessagesRead()
  } catch (cause) {
    const info = describePageError(cause, t('mini.chat.loadFailed'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

/** 加载更早：pager 游标按时间回走，返回的是更早的一页，前插保持正序。 */
async function loadEarlier(): Promise<void> {
  if (!pager || loadingEarlier.value || !hasEarlier.value) return
  loadingEarlier.value = true
  // 前插历史会改变列表长度；禁止贴底滚动，并在 H5 把视口锚回原消息（scrollHeight 增量）。
  suppressAutoScroll = true
  const container = process.env.TARO_ENV === 'h5' && typeof document !== 'undefined'
    ? document.querySelector('.v2-chat__messages')
    : null
  const beforeHeight = container ? container.scrollHeight : 0
  const beforeTop = container ? container.scrollTop : 0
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
    if (container) {
      await nextTick()
      container.scrollTop = beforeTop + (container.scrollHeight - beforeHeight)
    }
  } catch (cause) {
    errorText.value = errorTextOf(cause, t('mini.chat.loadEarlierFailed'))
  } finally {
    loadingEarlier.value = false
    void nextTick(() => { suppressAutoScroll = false })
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
  const confirmed = await Taro.showModal({ title: t('mini.chat.recallTitle'), content: t('mini.chat.recallContent') })
  if (!confirmed.confirm) return
  try {
    const recalled = await recallDmMessage(message.id)
    const index = messages.value.findIndex((item) => item.id === message.id)
    if (index >= 0) messages.value.splice(index, 1, recalled)
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, t('mini.chat.recallFailed')), icon: 'none' })
  }
}

async function handleSend(): Promise<void> {
  const body = draft.value.trim()
  if (!body || !conversationId.value || state.value === 'submitting') return
  // 陌生请求 3 条硬闸（服务端 DM_REQUEST_LIMIT 的客户端投影；UI 已锁，此守卫兜底竞态）
  if (pendingOpener.value && requestRemaining.value <= 0) {
    sendError.value = t('mini.chat.sendLimitReached')
    return
  }
  // 重试复用同一 clientMessageId：失败不换 ID，服务端幂等去重，不会出现第二条消息事实
  if (!sendingId.value) sendingId.value = uuidV7()
  emojiOpen.value = false
  state.value = 'submitting'
  sendError.value = ''
  try {
    // 通道开着 → 走 WS chat.send（同一条连接）；确定性错误帧直接落文案，
    // 超时/通道失效回退 REST（同一 clientMessageId，服务端跨传输去重不会重发第二条）。
    if (channelState.value === 'open') {
      const wsOutcome = await trySendViaSocket(sendingId.value, body)
      if (wsOutcome.outcome === 'acked') {
        await refreshLatest()
        draft.value = ''
        sendingId.value = ''
        state.value = 'success'
        return
      }
      if (wsOutcome.outcome === 'rejected') {
        sendError.value = wsSendErrorCopy(wsOutcome.code, wsOutcome.detail)
        state.value = 'success'
        return
      }
    }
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
      ? t('mini.chat.accessDenied')
      : errorTextOf(cause, t('mini.chat.sendFailed'))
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
  peerHandle,
  peerUserId,
  peerFollowersText,
  mutualText,
  followingPeer,
  pendingOpener,
  requestRemaining,
  loadPeerCard,
  toggleFollowPeer,
  openPeerProfile,
  menuOpen,
  menuActions,
  peerBlocked,
  peerRestricted,
  reportSheetOpen,
  onMenuSelect,
  toggleBlockPeer,
  toggleRestrictPeer,
  submitReport,
  channelState,
  pollingActive,
  pendingAcks,
})

onMounted(() => {
  void load()
  startPolling()
  startRealtime()
})

onUnmounted(() => {
  stopPolling()
  stopRealtime()
  if (heartPopTimer !== null) clearTimeout(heartPopTimer)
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
  /* H5 全局底栏（61PX 高）避让：页面定高为「父容器内容高 − 底栏」——父容器已扣除顶部
     chrome 栏内边距，百分比随视口自适应；消息区内部滚动（页面不再滚）。
     weapp 无全局底栏不启用，保持整页滚动 + 原生下拉刷新 */
  &--h5nav {
    min-height: 0;
    height: calc(100% - 61PX);
    .v2-chat__panel { min-height: 0; }
    .v2-chat__messages { min-height: 0; overflow-y: auto; }
  }

  &__offline {
    background: var(--feige-warning-bg);
    color: var(--feige-warning);
    font-size: calc(22rpx * var(--feige-font-scale, 1));
    padding: 12rpx 28rpx;
    text-align: center;
  }
  &__panel { flex: 1; display: flex; flex-direction: column; }
  /* 统一顶栏（与 wallet/topics 子页同构）：左返回箭头 + 中间昵称(32rpx/700) + 右 ⋯ 钮，左右边距 28rpx */
  &__header {
    display: flex; align-items: center; gap: 12rpx;
    padding: calc(env(safe-area-inset-top, 0px) + 20rpx) 28rpx 16rpx;
  }
  &__back {
    width: 64rpx; height: 64rpx; flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
    margin-left: -12rpx;
  }
  &__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
  &__header-name {
    flex: 1; min-width: 0;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text);
  }
  &__more {
    width: 64rpx; height: 64rpx; flex-shrink: 0;
    border-radius: 50%;
    background: var(--feige-surface-muted);
    display: flex; align-items: center; justify-content: center;
  }
  &__more-icon { width: 32rpx; height: 32rpx; }
  &__messages { flex: 1; padding: 28rpx 28rpx 20rpx; display: flex; flex-direction: column; gap: 14rpx; }
  /* 对方名片卡（Threads 会话页顶部居中卡，2026-10-08 实测 390px 视口）：
     头像 80px、昵称加粗、粉丝数灰字、双动作（图标+小字，纵排） */
  &__card {
    display: flex; flex-direction: column; align-items: center; gap: 10rpx;
    padding: 28rpx 24rpx 24rpx;
  }
  &__card-avatar { width: 160rpx; height: 160rpx; font-size: calc(56rpx * var(--feige-font-scale, 1)); }
  &__card-name { font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); margin-top: 6rpx; }
  &__card-meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__card-actions { display: flex; gap: 96rpx; margin-top: 20rpx; }
  &__card-action {
    display: flex; flex-direction: column; align-items: center; gap: 10rpx;
    text { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  }
  &__card-action-icon { width: 40rpx; height: 40rpx; }
  &__time {
    align-self: center;
    margin: 16rpx 0 8rpx;
    text { color: var(--feige-text-tertiary); font-size: calc(22rpx * var(--feige-font-scale, 1)); }
  }
  &__bubble-row {
    display: flex;
    &--self { justify-content: flex-end; }
  }
  /* 新消息入场（Threads 会话口径）：仅 newest 气泡滑入淡现，整列表不齐动 */
  &__bubble-row--enter .v2-chat__bubble {
    animation: feige-msg-in 0.24s cubic-bezier(0.22, 1, 0.36, 1);
  }
  @keyframes feige-msg-in {
    from { transform: translateY(10rpx) scale(0.97); opacity: 0; }
    to { transform: translateY(0) scale(1); opacity: 1; }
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
  /* 未读小红点（自己发出、对方未读）：替代旧"未读"灰字 */
  &__unread-dot {
    width: 12rpx; height: 12rpx; border-radius: 50%;
    background: var(--feige-danger);
  }
  &__bubble {
    background: var(--feige-surface-muted);
    border: 0;
    /* Threads 气泡：其余角 16rpx 大圆角，靠发送方一侧的顶角小圆角(4rpx)——
       对方(左)左上小角，自己(右)右上小角 */
    border-radius: 4rpx 16rpx 16rpx 16rpx;
    padding: 16rpx 24rpx;
    font-size: calc(30rpx * var(--feige-font-scale, 1));
    color: var(--feige-text);
    line-height: 1.5;
    word-break: break-word;
    &--self {
      background: var(--feige-cta);
      color: #ffffff;
      border-radius: 16rpx 4rpx 16rpx 16rpx;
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
  &__emoji-toggle { width: 44rpx; height: 44rpx; flex-shrink: 0; }
  /* 红心快捷键（IG DM 同位）：未输入草稿时一键直发 ❤️，点按弹跳转红 */
  &__heart {
    width: 68rpx; height: 68rpx; flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
  }
  &__heart-icon { width: 44rpx; height: 44rpx; }
  &__heart-icon--pop { animation: feige-heart-pop 0.45s cubic-bezier(0.28, 1.7, 0.5, 1); }
  /* 贴底滚动锚 */
  &__end { height: 2rpx; flex-shrink: 0; }
  // 陌生请求态提示条：名额未用完时可正常打字发送，此条只如实说明剩余名额
  &__request-banner {
    text-align: center;
    padding: 12rpx 24rpx 0;
    text { font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  }
  // 底部输入区（Threads 会话页，2026-10-08 实测）：整条"悬浮胶囊"容器（灰底大圆角、无通栏边线），
  // 表情钮与输入在胶囊内，发送是胶囊尾部的圆形反色钮；安全区补底防 Home Indicator 遮挡
  &__composer {
    display: flex; gap: 10rpx; align-items: center;
    background: var(--feige-surface-muted);
    border: 0;
    border-radius: var(--feige-radius-full);
    margin: 16rpx 24rpx 0;
    padding: 10rpx 10rpx 10rpx 20rpx;
    margin-bottom: calc(12rpx + constant(safe-area-inset-bottom));
    margin-bottom: calc(12rpx + env(safe-area-inset-bottom));
  }
  &__input {
    flex: 1; height: 72rpx; padding: 0 8rpx;
    background: transparent;
    border: 0;
    font-size: calc(30rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__send {
    display: flex; align-items: center; justify-content: center;
    height: 64rpx; padding: 0 30rpx; flex-shrink: 0;
    margin: 0;
    background: var(--feige-cta); color: #ffffff;
    border: 0; border-radius: var(--feige-radius-full);
    &::after { border: 0; }
    &[disabled] { opacity: 0.35; }
    &:active { transform: scale(0.98); }
  }
  &__send-icon { width: 30rpx; height: 30rpx; }
  /* 陌生人首条门槛锁定条（Threads/IG 口径）：与输入胶囊同形，占位其位置 */
  &__gate {
    display: flex; align-items: center; justify-content: center; gap: 12rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
    margin: 16rpx 24rpx 0;
    height: 88rpx;
    margin-bottom: calc(12rpx + env(safe-area-inset-bottom));
  }
  &__gate-icon { width: 30rpx; height: 30rpx; }
  &__gate-text {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
  &__error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); padding: 0 28rpx 16rpx; }
}
</style>
