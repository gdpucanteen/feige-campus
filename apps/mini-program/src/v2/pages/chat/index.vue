<template>
  <view class="v2-chat">
    <!-- WS 未接通：如实提示离线，不假装在线 -->
    <view class="v2-chat__offline">
      <text>实时通道未接通 · 消息经服务端接口收发，下拉/重进刷新最新消息</text>
    </view>

    <view v-if="state === 'loading'" class="v2-chat__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-chat__phase v2-chat__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-chat__retry" @tap="load">重试</button>
    </view>

    <!-- empty（无历史消息）与 success 共用会话面板：空会话也要能发第一条消息 -->
    <view v-else class="v2-chat__panel">
      <view class="v2-chat__messages">
        <view v-if="hasEarlier" class="v2-chat__earlier" @tap="loadEarlier">
          <text>{{ loadingEarlier ? '加载中…' : '加载更早的消息' }}</text>
        </view>
        <view v-if="messages.length === 0" class="v2-chat__empty">会话暂无消息，打个招呼吧</view>
        <view
          v-for="message in messages"
          :key="message.id"
          class="v2-chat__bubble-row"
          :class="{ 'v2-chat__bubble-row--self': isSelf(message) }"
        >
          <view
            class="v2-chat__bubble"
            :class="{ 'v2-chat__bubble--self': isSelf(message), 'v2-chat__bubble--recalled': message.recalled }"
            @longpress="onRecall(message)"
          >
            <text>{{ message.recalled ? '（已撤回）' : message.body }}</text>
          </view>
        </view>
      </view>

      <view class="v2-chat__composer">
        <input v-model="draft" class="v2-chat__input" placeholder="输入消息…" :disabled="state === 'submitting'" />
        <button
          class="v2-chat__send"
          :disabled="state === 'submitting' || !draft.trim()"
          @tap="handleSend"
        >{{ state === 'submitting' ? '发送中…' : '发送' }}</button>
      </view>
      <text v-if="sendError" class="v2-chat__error">{{ sendError }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：私聊会话。
 * 诚实原则：V2 WS 通道尚未接通，页面顶部固定离线横幅，收发全部走 REST（契约存在），
 * 不渲染任何"在线/对方正在输入"的假状态。
 * 幂等：每条消息生成 clientMessageId（UUIDv7），发送失败重试复用同一 ID，服务端按 ID 去重。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { usePullDownRefresh } from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { dmMessagesPager, markDmMessageRead, recallDmMessage, sendDmMessage } from '../../services/api/content'
import type { DmMessage } from '../../services/api/content'
import { me } from '../../services/api/identity'
import { errorTextOf, uuidV7, type PagePhase } from '../shared/page-utils'

// The V2 wire contract carries read state in DmReadReceipt. Keep this optional
// local field only for older cached responses and fixture compatibility.
type LocalDmMessage = DmMessage & { readAt?: string }

const state = ref<PagePhase>('loading')
const errorText = ref('')
const sendError = ref('')
const messages = ref<LocalDmMessage[]>([])
const draft = ref('')
const sendingId = ref('')
const selfUserId = ref('')
const hasEarlier = ref(false)
const loadingEarlier = ref(false)
const readMessageIds = new Set<string>()

let pager: ReturnType<typeof dmMessagesPager> | null = null

const conversationId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.id ?? ''
})

function isSelf(message: LocalDmMessage): boolean {
  return message.senderUserId === selfUserId.value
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
    pager = dmMessagesPager(conversationId.value, { limit: 50 })
    const page = await pager.next()
    messages.value = page?.items ?? []
    hasEarlier.value = page?.hasMore ?? false
    state.value = messages.value.length === 0 ? 'empty' : 'success'
    void markPeerMessagesRead()
  } catch (cause) {
    errorText.value = errorTextOf(cause, '消息加载失败')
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
    messages.value = [...page.items, ...messages.value]
    hasEarlier.value = page.hasMore
  } catch (cause) {
    errorText.value = errorTextOf(cause, '更早消息加载失败')
  } finally {
    loadingEarlier.value = false
  }
}

/**
 * 已读回执：进入会话即把"对方发的、还没读过"的消息逐条上报，
 * 否则会话列表的未读角标永不消失。不阻塞主流程，失败静默（下次进入重试）。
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
  // 重试复用同一 clientMessageId：失败不换 ID，服务端幂等去重，不会出现第二条消息事实
  if (!sendingId.value) sendingId.value = uuidV7()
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
  markPeerMessagesRead,
  onRecall,
  handleSend,
  isSelf,
})

onMounted(() => {
  void load()
})

// 下拉刷新：兑现页面横幅"下拉刷新最新消息"的承诺（此前横幅是虚假文案）
usePullDownRefresh(() => {
  void load().finally(() => {
    void Taro.stopPullDownRefresh()
  })
})
</script>

<style lang="scss">
.v2-chat {
  min-height: 100vh;
  background: #f5f6fa;
  display: flex;
  flex-direction: column;

  &__offline {
    background: #fff7e6; color: #ad6800; font-size: 24rpx;
    padding: 12rpx 24rpx; text-align: center;
  }
  &__phase { padding: 120rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__panel { flex: 1; display: flex; flex-direction: column; }
  &__messages { flex: 1; padding: 24rpx; display: flex; flex-direction: column; gap: 16rpx; }
  &__bubble-row {
    display: flex;
    &--self { justify-content: flex-end; }
  }
  &__bubble {
    max-width: 70%; background: #fff; border-radius: 16rpx; padding: 16rpx 24rpx;
    font-size: 28rpx; color: #1f2329;
    &--self { background: #4f46e5; color: #fff; }
    &--recalled { background: #f0f1f5; color: #8f959e; }
  }
  &__empty { text-align: center; color: #8f959e; font-size: 26rpx; padding: 48rpx 0; }
  &__earlier {
    text-align: center;
    color: #4f46e5;
    font-size: 24rpx;
    padding: 8rpx 0;
  }
  // 底部输入区固定贴底：全面屏被 Home Indicator 遮挡，用安全区补底（不支持 env 的旧环境回退原值）
  &__composer {
    display: flex; gap: 16rpx; background: #fff;
    padding: 24rpx;
    padding-bottom: calc(24rpx + constant(safe-area-inset-bottom));
    padding-bottom: calc(24rpx + env(safe-area-inset-bottom));
  }
  &__input {
    flex: 1; height: 76rpx; padding: 0 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__send {
    width: 140rpx; height: 76rpx; line-height: 76rpx; background: #4f46e5; color: #fff;
    border-radius: 12rpx; font-size: 28rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__error { font-size: 24rpx; color: #d03050; padding: 0 24rpx 16rpx; }
  &__retry { margin: 16rpx 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
}
</style>
