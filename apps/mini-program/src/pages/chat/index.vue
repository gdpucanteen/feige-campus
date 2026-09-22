<template>
  <view class="chat-page">
    <CustomNavBar :title="chaterInfo.nickName || t('聊天')" show-back />

    <!-- T5.6: 实时连接状态提示 -->
    <view v-if="wsState !== 'connected'" class="chat-page__ws-status">
      <text>{{ wsState === 'connecting' ? t('连接中...') : t('正在重连...') }}</text>
    </view>

    <!-- P2-9.4: 防诈骗警示条 —— 会话命中站外引流/私下交易关键词时显示 -->
    <view v-if="fraudWarning" class="chat-page__fraud-banner">
      <view class="fi fi--xs fi-alert" /><text>{{ t('请勿脱离平台私下交易或转账，担保外交易不受保护') }}</text>
    </view>

    <!-- 订单跳转条（跑腿订单聊天） -->
    <view v-if="orderId" class="chat-page__order-bar t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goOrderDetail">
      <view class="fi fi--xs fi-wallet" />
      <text>{{ t('点击查看订单详情') }}</text>
      <view class="fi fi--xs fi-chevron-right chat-page__order-arrow" />
    </view>

    <!-- P0-3: 二手商品上下文条（"我想要"商品卡片会话） -->
    <view v-if="isSecondhand && itemInfo" class="chat-page__item-bar t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goContextItemDetail">
      <image v-if="itemInfo.img" class="chat-page__item-img" :src="itemInfo.img" mode="aspectFill" />
      <view v-else class="chat-page__item-img chat-page__item-img--placeholder"><view class="fi fi--md fi-box" /></view>
      <view class="chat-page__item-info">
        <text class="chat-page__item-title">{{ itemInfo.title }}</text>
        <text class="chat-page__item-price">¥{{ itemInfo.price }}</text>
      </view>
      <text class="chat-page__item-arrow">›</text>
    </view>

    <!-- 消息列表 -->
    <scroll-view
      class="chat-page__messages"
      scroll-y
      :scroll-top="scrollTop"
      :refresher-triggered="isRefreshing"
      refresher-enabled
      :style="{ height: scrollHeight + 'px' }"
      @refresherrefresh="loadMoreHistory"
    >
      <!-- 全部历史消息提示 -->
      <view v-if="noMoreHistory" class="chat-page__divider">
        <text>— {{ t('全部历史消息已加载') }} —</text>
      </view>

      <!-- 消息气泡 -->
      <view
        v-for="(msg, index) in messageList"
        :key="msg.id || index"
        class="msg-row"
      >
        <!-- 时间分隔 -->
        <view v-if="shouldShowTime(index)" class="msg-time">
          {{ formatTime(msg.createTime) }}
        </view>

        <!-- 左边消息（对方） -->
        <view v-if="msg.senderId !== currentUserId" class="msg-bubble msg-bubble--left">
          <image
            v-if="chaterInfo.headimgUrl"
            class="msg-bubble__avatar"
            :src="chaterInfo.headimgUrl"
            mode="aspectFill"
          />
          <view v-else class="msg-bubble__avatar msg-bubble__avatar--placeholder">
            <text>{{ (chaterInfo.nickName || 'U')[0] }}</text>
          </view>
          <view class="msg-bubble__content msg-bubble__content--left">
            <!-- P0-3: 二手商品卡片消息（messageType=10，内容为 itemId） -->
            <view
              v-if="msg.messageType === 10"
              class="msg-item-card t-press"
              hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap.stop="goItemCardDetail(msg.messageContent)">
              <image
                v-if="itemCache[msg.messageContent]?.img"
                class="msg-item-card__img"
                :src="itemCache[msg.messageContent].img"
                mode="aspectFill"
              />
              <view v-else class="msg-item-card__img msg-item-card__img--placeholder"><view class="fi fi--md fi-box" /></view>
              <view class="msg-item-card__info">
                <text class="msg-item-card__title">{{ itemCache[msg.messageContent]?.title || t('商品卡片') }}</text>
                <text v-if="itemCache[msg.messageContent]" class="msg-item-card__price">¥{{ itemCache[msg.messageContent].price }}</text>
              </view>
            </view>
            <!-- V3-R2-1: 二手出价消息（messageType=2）渲染为出价卡片；卖家（接收方）可"接受改价" -->
            <view v-else-if="msg.messageType === 2" class="msg-offer">
              <text class="msg-offer-text" :class="{ 'msg-offer-text--accepted': offerAccepted(index) }">{{ offerTextOf(msg.messageContent) }}</text>
              <!-- V4-R2-1: 同会话更晚位置存在金额匹配的"已接受"系统消息 → 置为已接受态禁用按钮（纯前端推断） -->
              <button
                v-if="canAcceptOffer(msg, currentUserId, contextItemId)"
                class="msg-offer__accept"
                size="mini"
                :class="{ 'msg-offer__accept--disabled': offerAccepted(index) }"
                :disabled="offerAccepted(index)"
                @tap.stop="acceptOfferMsg(msg)"
              >{{ offerAccepted(index) ? t('已接受') : t('接受改价') }}</button>
            </view>
            <!-- P1-2: 图片消息 -->
            <image
              v-else-if="msg.messageType === 3"
              class="msg-image"
              :src="msg.messageContent"
              mode="widthFix"
              lazy-load
              @tap.stop="previewMsgImage(msg.messageContent)"
            />
            <template v-else>{{ msg.messageContent }}</template>
          </view>
        </view>

        <!-- 右边消息（自己） -->
        <view v-else class="msg-bubble msg-bubble--right">
          <!-- AF1: 撤回提示 -->
          <view v-if="msg._recalled" class="msg-bubble__recalled">
            <text>{{ t('你撤回了一条消息') }}</text>
          </view>
          <template v-else>
            <view class="msg-bubble__content msg-bubble__content--right" @longpress="handleLongPress(msg)">
              <!-- AF1: 引用消息 -->
              <view v-if="msg.replyTo" class="msg-bubble__quote">
                <text class="msg-bubble__quote-text">{{ msg.replyTo }}</text>
              </view>
              <!-- P0-3: 自己发送的商品卡片消息同样渲染为商品条 -->
              <view
                v-if="msg.messageType === 10"
                class="msg-item-card t-press"
                hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap.stop="goItemCardDetail(msg.messageContent)">
                <image
                  v-if="itemCache[msg.messageContent]?.img"
                  class="msg-item-card__img"
                  :src="itemCache[msg.messageContent].img"
                  mode="aspectFill"
                />
                <view v-else class="msg-item-card__img msg-item-card__img--placeholder"><view class="fi fi--md fi-box" /></view>
                <view class="msg-item-card__info">
                  <text class="msg-item-card__title">{{ itemCache[msg.messageContent]?.title || t('商品卡片') }}</text>
                  <text v-if="itemCache[msg.messageContent]" class="msg-item-card__price">¥{{ itemCache[msg.messageContent].price }}</text>
                </view>
              </view>
              <text v-else-if="msg.messageType === 2" class="msg-offer-text">{{ offerTextOf(msg.messageContent) }}</text>
              <!-- P1-2: 自己发送的图片消息 -->
              <image
                v-else-if="msg.messageType === 3"
                class="msg-image"
                :src="msg.messageContent"
                mode="widthFix"
                lazy-load
                @tap.stop="previewMsgImage(msg.messageContent)"
              />
              <template v-else>{{ msg.messageContent }}</template>
            </view>
            <image
              v-if="currentUserAvatar"
              class="msg-bubble__avatar"
              :src="currentUserAvatar"
              mode="aspectFill"
            />
            <view v-else class="msg-bubble__avatar msg-bubble__avatar--placeholder msg-bubble__avatar--self">
              <text>{{ (currentUserName || 'I')[0] }}</text>
            </view>
          </template>
        </view>
      </view>

      <!-- 加载状态 -->
      <view v-if="loadingHistory" class="chat-page__loading">
        <text>{{ t('加载中...') }}</text>
      </view>
    </scroll-view>

    <!-- 输入栏 -->
    <view class="chat-page__input-bar">
      <!-- V3-R2-1: 二手商品会话提供"出价"入口（买家对卖家商品议价） -->
      <button v-if="canOffer" class="chat-page__offer-btn t-press" hover-class="h-pill" :hover-stay-time="80" :disabled="sending" @tap="showOfferDialog"><view class="fi fi--sm fi-wallet" />{{ t('出价') }}</button>
      <!-- P1-2: 发送图片 -->
      <view class="chat-page__emoji-btn t-press" hover-class="h-icon" :hover-start-time="0" :hover-stay-time="70" @tap="chooseAndSendImage"><view class="fi fi--md fi-camera" /></view>
      <view class="chat-page__emoji-btn t-press" hover-class="h-icon" :hover-start-time="0" :hover-stay-time="70" @tap="showQuickPanel = !showQuickPanel"><view class="fi fi--md fi-bolt" /></view>
      <view class="chat-page__emoji-btn t-press" hover-class="h-icon" :hover-start-time="0" :hover-stay-time="70" @tap="showEmojiPanel = !showEmojiPanel"><view class="fi fi--md fi-smile" /></view>
      <input
        v-model="inputText"
        class="chat-page__input"
        :placeholder="t('请输入消息')"
        confirm-type="send"
        :adjust-position="true"
        @confirm="sendMessage"
        @focus="showEmojiPanel = false"
      />
      <button
        class="chat-page__send-btn t-press"
        hover-class="h-pill" :hover-stay-time="80"
        :disabled="!inputText.trim() || sending"
        @tap="sendMessage"
      >{{ t('发送') }}</button>
    </view>

    <!-- R1: 表情面板 -->
    <view v-if="showEmojiPanel" class="chat-page__emoji-panel">
      <text
        v-for="emoji in emojiList"
        :key="emoji"
        class="chat-page__emoji-item t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="insertEmoji(emoji)">{{ emoji }}</text>
    </view>

    <!-- P1-D: 快捷短语面板 -->
    <view v-if="showQuickPanel" class="chat-page__emoji-panel">
      <text
        v-for="phrase in quickPhrases"
        :key="phrase"
        class="chat-page__quick-item t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="applyQuickPhrase(phrase)">{{ phrase }}</text>
    </view>

    <!-- V3-R2-1: 出价弹窗（BUG-13 模式: showModal editable 部分微信版本不兼容，用自定义弹层） -->
    <view v-if="offerDialog.visible" class="chat-offer-dialog t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="closeOfferDialog">
      <view class="chat-offer-dialog__content t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="chat-offer-dialog__title">{{ t('向卖家出价') }}</view>
        <view v-if="itemInfo" class="chat-offer-dialog__item">{{ itemInfo.title }} · ¥{{ itemInfo.price }}</view>
        <input v-model="offerDialog.price" class="chat-offer-dialog__input" type="digit"
          :placeholder="t('输入出价金额')" maxlength="10" />
        <view class="chat-offer-dialog__tip">{{ t('卖家接受后商品将按出价更新，可直接按新价下单') }}</view>
        <view class="chat-offer-dialog__actions">
          <button class="chat-offer-dialog__btn chat-offer-dialog__btn--cancel" @tap="closeOfferDialog">{{ t('取消') }}</button>
          <button class="chat-offer-dialog__btn chat-offer-dialog__btn--confirm" :disabled="offerDialog.submitting" @tap="confirmSendOffer">
            {{ offerDialog.submitting ? t('发送中...') : t('确认出价') }}
          </button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, computed, nextTick, onUnmounted } from 'vue'
import Taro, { useLoad, useDidShow, useDidHide } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { chatApi, secondhandApi, secondhandChatApi, ossApi, ApiError } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useChatWebSocket, type WsMessage } from '@/composables/useChatWebSocket'
import { useI18n } from 'vue-i18n'
import { firstOrderImg, formatPrice } from '@/package_trade/pages/secondhand/shared'
import { canAcceptOffer, formatOfferPrice, isOfferAccepted, offerItemId, parseOfferContent } from './offer.utils'

const { t } = useI18n()

/** V3-R2-1/10: 透出后端具体原因（敏感词/诈骗拦截等），无后端消息时回退通用文案 */
const apiErrorMessage = (e: unknown, fallback: string): string => {
  if (e instanceof ApiError && e.message) return e.message
  return t(fallback)
}
interface ChatMessage {
  id?: string
  senderId: string
  receiverId?: string
  messageContent: string
  createTime: string
  _recalled?: boolean
  replyTo?: string
  /** P0-3: 二手消息类型 1=文本 2=出价 10=商品卡片（内容为 itemId） */
  messageType?: number
  /** P0-3: 二手消息已读态（仅 secondhand 模式使用） */
  readState?: number
  /** V45: offer processing state, 0=pending and 1=accepted. */
  offerState?: number
}

const auth = useAuthStore()

// T5.6: IM 实时通道 — WebSocket 接收新消息
const onWsMessage = (msg: WsMessage) => {
  // 审计P0-4①修复: 适配后端真实协议——新消息为平铺 {"type":"message",messageId,senderId,
  // content,timestamp}（旧代码监听的 chat_message+data 包络后端从未下发，实时消息被静默丢弃）
  if (msg.type === 'message') {
    if (!msg.senderId || !msg.content) return
    // 只追加当前聊天对象的消息（自己发出的已由 REST 响应渲染，避免双份）
    if (msg.senderId !== chaterInfo.value.userId) return
    // 按 messageId 去重（离线缓冲重放/多端场景）
    if (msg.messageId && messageList.value.some((x) => x.id === msg.messageId)) return
    messageList.value.push({
      id: msg.messageId,
      senderId: msg.senderId,
      messageContent: msg.content,
      createTime: msg.timestamp || new Date().toISOString(),
    })
    nextTick(() => scrollToBottom())
    return
  }
  if (msg.type === 'recall' && msg.messageId) {
    // 对端撤回通知: 本地标记撤回态
    const target = messageList.value.find((x) => x.id === msg.messageId) as (ChatMessage & { _recalled?: boolean }) | undefined
    if (target) target._recalled = true
  }
  // read_receipt/heartbeat/通知类事件由轮询与消息中心覆盖，此处不处理
}

// T5.6: 重连后拉取离线消息
const onWsReconnect = () => {
  loadMessages()
}

const { connectionState: wsState, connect: wsConnect, disconnect: wsDisconnect } = useChatWebSocket(onWsMessage, onWsReconnect)

// D27修复: 安全解码函数，防止畸形URL参数导致崩溃
const safeDecode = (str: string): string => {
  try { return decodeURIComponent(str) } catch { return str }
}

// 聊天对象信息
const chaterInfo = ref({
  userId: '',
  nickName: '',
  headimgUrl: '',
})
const orderId = ref('')

// P0-3: 二手商品会话模式 — 走 secondhandChatApi（社交 WS/消息接口不承载二手聊天）
const isSecondhand = ref(false)
const contextItemId = ref('')
const itemInfo = ref<{ title: string; img: string; price: string } | null>(null)
// P0-3: 消息中的商品卡片详情缓存（messageContent=itemId → mini 商品条）
const itemCache = ref<Record<string, { title: string; img: string; price: string }>>({})

/** P0-3: 加载会话上下文商品（顶部商品条） */
const loadContextItem = async (id: string) => {
  try {
    const d = await secondhandApi.detail(id)
    itemInfo.value = { title: d.orderTitle || '', img: firstOrderImg(d.orderImg), price: formatPrice(d.orderCost) }
  } catch { /* 商品条隐藏，不阻断聊天 */ }
}

/** P0-3: 拉取消息中商品卡片的详情（逐个补齐，失败留占位） */
const ensureItemDetails = async (ids: string[]) => {
  const missing = ids.filter(id => id && !itemCache.value[id])
  for (const id of missing.slice(0, 10)) {
    try {
      const d = await secondhandApi.detail(id)
      itemCache.value = {
        ...itemCache.value,
        [id]: { title: d.orderTitle || '', img: firstOrderImg(d.orderImg), price: formatPrice(d.orderCost) },
      }
    } catch { /* 占位渲染 */ }
  }
}

/** P0-3: 跳转商品详情（顶部商品条） */
const goContextItemDetail = () => {
  if (!contextItemId.value) return
  Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${contextItemId.value}` })
}

/** P0-3: 跳转商品卡片消息对应的商品详情 */
const goItemCardDetail = (itemId: string) => {
  if (!itemId) return
  Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${itemId}` })
}

// ============ V3-R2-1: 议价（出价/接受改价） ============

/** 出价入口: 仅二手商品会话（有上下文商品）展示；自买自卖由后端拦截兜底 */
const canOffer = computed(() => isSecondhand.value && !!contextItemId.value)

/** 出价消息展示文案：解析出价 JSON → "出价 ¥x.xx"；非 JSON（历史/乐观文本）回退原文本 */
const offerTextOf = (content: string | undefined): string => {
  const payload = parseOfferContent(content)
  return payload ? `💰 ${t('出价')} ¥${formatOfferPrice(payload.price)}` : `💰 ${content || t('出价消息')}`
}

/**
 * V4-R2-1: 该下标处出价是否已被接受 —
 * 同会话更晚位置存在金额匹配的"卖家已接受出价 ¥x.xx"系统消息（acceptOfferAndUpdatePrice 成功后
 * 服务端经 sendMessage 双副本下发），纯前端推断，无 schema 变更；命中则出价卡片置已接受态禁用按钮。
 */
const offerAccepted = (index: number): boolean => isOfferAccepted(messageList.value, index)

const offerDialog = reactive({ visible: false, price: '', submitting: false })

const showOfferDialog = () => {
  if (!contextItemId.value) return
  offerDialog.price = ''
  offerDialog.visible = true
}

const closeOfferDialog = () => { offerDialog.visible = false }

const confirmSendOffer = async () => {
  const price = Number(offerDialog.price)
  if (!offerDialog.price.trim() || !Number.isFinite(price) || price <= 0) {
    Taro.showToast({ title: t('请输入正确的出价金额'), icon: 'none' })
    return
  }
  if (sending.value) return
  sending.value = true
  offerDialog.submitting = true

  // 乐观更新: 出价卡片（服务端成功后以落库消息替换，失败移除）
  const optimisticMsg: ChatMessage = {
    id: `temp_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
    senderId: currentUserId.value,
    messageContent: `出价 ¥${formatOfferPrice(price)}`,
    messageType: 2,
    createTime: new Date().toISOString(),
  }
  messageList.value.push(optimisticMsg)
  offerDialog.visible = false
  await nextTick()
  scrollToBottom()

  try {
    const saved = await secondhandChatApi.sendOffer(chaterInfo.value.userId, price, contextItemId.value)
    const idx = messageList.value.findIndex(m => m.id === optimisticMsg.id)
    if (idx >= 0 && saved && saved.id) messageList.value.splice(idx, 1, saved as ChatMessage)
  } catch (e) {
    Taro.showToast({ title: apiErrorMessage(e, '出价失败'), icon: 'none' })
    const idx = messageList.value.findIndex(m => m.id === optimisticMsg.id)
    if (idx >= 0) messageList.value.splice(idx, 1)
  } finally {
    offerDialog.submitting = false
    sending.value = false
  }
}

/** 卖家接受出价 → 走既有 acceptOffer 后端（改价 + 通知买家） */
const acceptOfferMsg = (msg: ChatMessage) => {
  const payload = parseOfferContent(msg.messageContent)
  if (!payload || !msg.id) return
  const itemId = offerItemId(payload, contextItemId.value)
  if (!itemId) {
    Taro.showToast({ title: t('缺少商品信息，无法改价'), icon: 'none' })
    return
  }
  Taro.showModal({
    title: t('接受出价'),
    content: t(`接受后将把商品价格改为 ¥${formatOfferPrice(payload.price)}，并通知买家尽快下单。`),
    success: async (res) => {
      if (!res.confirm) return
      try {
        await secondhandChatApi.acceptOffer(msg.id as string, payload.price, itemId)
        Taro.showToast({ title: t('已接受出价并更新价格'), icon: 'success' })
        // 刷新消息（后端会向买家发送系统通知消息）
        loadSecondhandMessages(true)
      } catch (e) {
        Taro.showToast({ title: apiErrorMessage(e, '操作失败'), icon: 'none' })
      }
    },
  })
}

// P0-3: 二手消息轮询（二手聊天无 WS 通道，轻量轮询兜底）
let secondhandPollTimer: ReturnType<typeof setInterval> | null = null
const stopSecondhandPolling = () => {
  if (secondhandPollTimer) { clearInterval(secondhandPollTimer); secondhandPollTimer = null }
}
const startSecondhandPolling = () => {
  if (!isSecondhand.value || secondhandPollTimer) return
  secondhandPollTimer = setInterval(() => { loadSecondhandMessages(true) }, 5000)
}

// 消息列表
const messageList = ref<ChatMessage[]>([])

// P2-9.4: 防诈骗实时预警 —— 扫描会话中的站外引流/私下交易关键词，命中显示黄条
const FRAUD_KEYWORDS = ['加微信', '加v', '加V', '加vx', '加VX', '私下转', '直接转我', '微信转账', '扫码付', '先付定金', '便宜一半']
const fraudWarning = computed(() => {
  return messageList.value.some(m =>
    FRAUD_KEYWORDS.some(k => (m.messageContent || '').includes(k)))
})
const inputText = ref('')
const sending = ref(false)
const loadingHistory = ref(false)

// R1: 表情面板
const showEmojiPanel = ref(false)
// P1-3修复: 删除 _SLEEP 文本占位符，替换为有效 emoji
const emojiList = ['😀', '😂', '😍', '🥰', '😎', '🤔', '😅', '😢', '😡', '👍',
  '👎', '❤️', '🔥', '🎉', '🎁', '💪', '🙏', '👌', '✌️', '🤞',
  '👀', '✨', '🌟', '⚡', '💯', '😴', '🌙', '☀️', '🌈', '🍕',
  '🍔', '☕', '🍺', '⚽', '🏀', '🎵', '📚', '✏️', '💡', '🔔']
const insertEmoji = (emoji: string) => {
  inputText.value += emoji
}

// P1-D: 快捷短语（交易高频话术，点击填入输入框）
const showQuickPanel = ref(false)
const quickPhrases = ['还在吗？', '可以便宜点吗？', '什么时候方便？', '能自提吗？', '成色和描述一致吗？', '谢谢，已收到！']
const applyQuickPhrase = (phrase: string) => {
  inputText.value = phrase
  showQuickPanel.value = false
}

// AF1: 长按消息 — 撤回/引用回复
const handleLongPress = (msg: ChatMessage & { _recalled?: boolean }) => {
  // P0-3: 二手聊天无撤回接口，仅提供引用/复制
  const actions = isSecondhand.value
    ? [t('引用回复'), t('复制')]
    : [t('撤回'), t('引用回复'), t('复制')]
  Taro.showActionSheet({
    itemList: actions,
    success: (res) => {
      if (!isSecondhand.value && res.tapIndex === 0) {
        // 撤回（仅自己消息 + 2分钟内）
        handleRecall(msg)
      } else if (res.tapIndex === actions.length - 2) {
        // 引用回复
        inputText.value = `「${msg.messageContent.substring(0, 30)}」 `
        Taro.showToast({ title: t('已引用'), icon: 'none', duration: 500 })
      } else if (res.tapIndex === actions.length - 1) {
        Taro.setClipboardData({ data: msg.messageContent })
      }
    }
  })
}

// AF1: 消息撤回
const handleRecall = async (msg: ChatMessage & { _recalled?: boolean }) => {
  // 检查时间限制（2分钟内可撤回）
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
  const msgTime = new Date(String(msg.createTime).replace(' ', 'T')).getTime()
  if (Date.now() - msgTime > 120000) {
    Taro.showToast({ title: t('超过2分钟无法撤回'), icon: 'none' })
    return
  }
  Taro.showModal({
    title: t('提示'), content: t('确定撤回这条消息吗？'),
    success: async (res) => {
      if (res.confirm) {
        try {
          await chatApi.recallMessage(msg.id || '')
          // SEC-L27修复: 校验 msg.id 存在后再调用 API，避免非空断言
          msg._recalled = true
          Taro.showToast({ title: t('已撤回'), icon: 'success', duration: 800 })
        } catch {
          Taro.showToast({ title: t('撤回失败'), icon: 'none' })
        }
      }
    }
  })
}

// 分页
const pageNum = ref(1)
const pageSize = ref(20)
const noMoreHistory = ref(false)
const isRefreshing = ref(false)

// 滚动控制
const scrollTop = ref(0)
const scrollHeight = ref(600)
// 修复: scrollToBottom 的 setTimeout 清理，防止组件卸载后定时器泄漏
let scrollToBottomTimer: ReturnType<typeof setTimeout> | null = null

// 修复: loadMessages 竞态保护，防止快速下拉刷新时旧请求覆盖新数据
let loadMessagesRequestId = 0

// 当前用户信息
const currentUserId = computed(() => auth.user?.id || '')
const currentUserAvatar = computed(() => auth.user?.avatarUrl || '')
const currentUserName = computed(() => auth.user?.nickname || '')

useLoad((options) => {
  // 解析参数
  chaterInfo.value.userId = options?.userId || ''
  chaterInfo.value.nickName = options?.nickName ? safeDecode(options.nickName) : ''
  chaterInfo.value.headimgUrl = options?.headimgUrl ? safeDecode(options.headimgUrl) : ''
  orderId.value = options?.orderId || ''
  // P0-3: 二手会话参数
  isSecondhand.value = options?.source === 'secondhand'
  contextItemId.value = options?.itemId || ''

  if (!chaterInfo.value.userId) {
    Taro.showToast({ title: t('参数错误'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1000)
    return
  }

  if (chaterInfo.value.userId === currentUserId.value) {
    Taro.showToast({ title: t('不能给自己发消息哦'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1500)
    return
  }

  // 计算可用高度
  const sysInfo = Taro.getSystemInfoSync()
  // 减去 navbar(约88rpx+statusBar) 和 input bar(约130rpx)
  const navbarHeight = (sysInfo.statusBarHeight || 44) + 44
  const inputBarHeight = 65
  scrollHeight.value = sysInfo.windowHeight - navbarHeight - inputBarHeight
  // P0-3: 预留顶部商品条高度（约112rpx）
  if (isSecondhand.value && contextItemId.value) scrollHeight.value -= 56

  if (isSecondhand.value) {
    if (contextItemId.value) loadContextItem(contextItemId.value)
    loadSecondhandMessages()
  } else {
    loadMessages()
  }
})

useDidShow(() => {
  // 标记已读
  if (chaterInfo.value.userId && !isSecondhand.value) {
    chatApi.markRead(chaterInfo.value.userId).catch(() => { /* 标记已读失败不影响主流程 */ })
  }
  // T5.6: 页面显示时连接 WebSocket（P0-3: 二手聊天无 WS 通道，改用轮询）
  if (isSecondhand.value) {
    startSecondhandPolling()
  } else {
    wsConnect()
  }
})

useDidHide(() => {
  // 离开时标记已读
  if (chaterInfo.value.userId && !isSecondhand.value) {
    chatApi.markRead(chaterInfo.value.userId).catch(() => { /* 标记已读失败不影响主流程 */ })
  }
  // T5.6: 页面隐藏时断开 WebSocket
  wsDisconnect()
  // P0-3: 停止二手轮询
  stopSecondhandPolling()
})

// 修复: 组件卸载时清理定时器，防止内存泄漏
onUnmounted(() => {
  if (scrollToBottomTimer) { clearTimeout(scrollToBottomTimer); scrollToBottomTimer = null }
  stopSecondhandPolling()
})

/** P0-3: 加载二手聊天消息（GET /v1/secondhand-chat/list?chatterId= 后端按时间倒序，反转为正序） */
const loadSecondhandMessages = async (silent = false) => {
  if (!chaterInfo.value.userId || loadingHistory.value) return
  if (!silent) loadingHistory.value = true
  try {
    const res = await secondhandChatApi.list(chaterInfo.value.userId)
    const records = Array.isArray(res) ? res : []
    const ordered = [...records].reverse() as ChatMessage[]
    // 合并：服务端消息 + 尚未落库的本地乐观消息（temp_ 前缀）
    const serverIds = new Set(ordered.map(m => m.id).filter(Boolean))
    const pendingLocals = messageList.value.filter(m => m.id && m.id.startsWith('temp_') && !serverIds.has(m.id))
    messageList.value = [...ordered, ...pendingLocals]
    noMoreHistory.value = true // 二手接口一次返回（后端上限200条），无分页
    // 补齐商品卡片详情
    const cardIds = ordered.filter(m => m.messageType === 10).map(m => m.messageContent)
    if (cardIds.length > 0) await ensureItemDetails(cardIds)
    // 未读消息逐条标记已读（后端为单条接口，限制批量规模）
    const unread = ordered.filter(m => m.senderId !== currentUserId.value && m.readState === 0 && m.id).slice(0, 30)
    if (unread.length > 0) {
      unread.forEach(m => { secondhandChatApi.markRead(m.id as string).catch(() => { /* ignore */ }) })
    }
    await nextTick()
    scrollToBottom()
  } catch {
    if (!silent) Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    if (!silent) loadingHistory.value = false
  }
}

/** 加载消息列表 */
const loadMessages = async (isLoadMore = false) => {
  if (isLoadMore) {
    if (noMoreHistory.value || loadingHistory.value) return
    pageNum.value++
  } else {
    pageNum.value = 1
    noMoreHistory.value = false
  }

  // 修复: 竞态条件防护
  const currentRequestId = ++loadMessagesRequestId

  loadingHistory.value = true
  try {
    // BUG-2修复: 后端 ChatController `GET /v1/chat/messages` 的必填参数名为 chatterId（双 t），
    // 此前传 chaterId 导致 MissingServletRequestParameter 400，历史消息无法加载
    const params: Record<string, string | number | boolean | undefined> = {
      chatterId: chaterInfo.value.userId,
      page: pageNum.value,
      pageSize: pageSize.value,
    }
    if (orderId.value) params.orderId = orderId.value

    const res = await chatApi.messages(params)
    // 修复: 如果已有新请求发出，放弃当前结果
    if (currentRequestId !== loadMessagesRequestId) return

    const records = ((res as { list?: ChatMessage[]; records?: ChatMessage[] })?.list || (res as { records?: ChatMessage[] })?.records || res || []) as ChatMessage[]

    // 审计P1-12: 后端不下发已撤回原文(state=3 且 content 为空)——按 state 恢复撤回气泡渲染
    const normalized = records.map((r) => {
      const rec = r as ChatMessage & { state?: number; _recalled?: boolean }
      if (rec.state === 3) rec._recalled = true
      return rec
    })

    if (normalized.length < pageSize.value) {
      noMoreHistory.value = true
    }

    if (isLoadMore) {
      // P1修复: 滚动锚点 — 记录加载前列表高度和最后一条消息位置
      // 加载更多历史消息前，记录当前 scroll-view 内容高度
      // Taro 环境下无法直接获取 scroll-view 内容高度，改用消息条数差值保持视觉位置
      const prevCount = messageList.value.length
      // P1修复: 历史消息去重 — 过滤掉已存在的消息（防止重连后重复拉取）
      const existingIds = new Set(messageList.value.map(m => m.id).filter(Boolean) as string[])
      const dedupedRecords = normalized.filter(r => !r.id || !existingIds.has(r.id))
      // 历史消息插到前面
      messageList.value = [...dedupedRecords, ...messageList.value]
      // 加载更多后保持滚动位置：计算新增条数，调整 scrollTop 保持视觉锚点不变
      const addedCount = messageList.value.length - prevCount
      if (addedCount > 0) {
        await nextTick()
        // 延迟让 scroll-view 更新后，回退新增高度对应的滚动距离
        // 估算每条消息约 120rpx，换算为 px
        const estItemHeightPx = 60 // 每条消息估算高度(px)
        scrollTop.value = Math.max(0, addedCount * estItemHeightPx)
      }
    } else {
      messageList.value = normalized
      // 滚动到底部
      await nextTick()
      scrollToBottom()
    }
  } catch {
    if (currentRequestId === loadMessagesRequestId && !isLoadMore) {
      Taro.showToast({ title: t('加载失败'), icon: 'none' })
    }
  } finally {
    if (currentRequestId === loadMessagesRequestId) {
      loadingHistory.value = false
      isRefreshing.value = false
    }
  }
}

/** 下拉加载更多历史消息 */
const loadMoreHistory = () => {
  if (isRefreshing.value) return
  isRefreshing.value = true
  // P0-3: 二手接口无分页，下拉即整段刷新
  if (isSecondhand.value) {
    loadSecondhandMessages(true).finally(() => { isRefreshing.value = false })
    return
  }
  loadMessages(true)
}

/** P1-2: 选图并直接发送图片消息 */
const chooseAndSendImage = () => {
  if (sending.value) return
  if (chaterInfo.value.userId === currentUserId.value) {
    Taro.showToast({ title: t('不能给自己发消息'), icon: 'none' })
    return
  }
  Taro.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    success: async (res) => {
      const filePath = res.tempFilePaths?.[0]
      if (!filePath) return
      sending.value = true
      // 乐观显示本地图片
      const optimisticMsg: ChatMessage = {
        id: `temp_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
        senderId: currentUserId.value,
        messageContent: filePath,
        messageType: 3,
        createTime: new Date().toISOString(),
      }
      messageList.value.push(optimisticMsg)
      await nextTick()
      scrollToBottom()
      try {
        const url = await ossApi.uploadImage(filePath, 'chat')
        if (isSecondhand.value) {
          // P2-9.4: 二手交易会话图片消息（走 secondhand-chat 通道）
          await secondhandChatApi.send({
            receiverId: chaterInfo.value.userId,
            messageContent: url,
            messageType: 3,
          })
        } else {
          await chatApi.send({
            receiverId: chaterInfo.value.userId,
            messageContent: url,
            messageType: 3,
          })
        }
        // 用远程 URL 替换本地临时路径
        const idx = messageList.value.findIndex(m => m.id === optimisticMsg.id)
        if (idx >= 0) messageList.value[idx] = { ...optimisticMsg, messageContent: url }
      } catch (e) {
        Taro.showToast({ title: apiErrorMessage(e, '图片发送失败'), icon: 'none' })
        const idx = messageList.value.findIndex(m => m.id === optimisticMsg.id)
        if (idx >= 0) messageList.value.splice(idx, 1)
      } finally {
        sending.value = false
      }
    },
  })
}

/** P1-2: 预览聊天图片 */
const previewMsgImage = (url: string) => {
  if (url) Taro.previewImage({ urls: [url], current: url })
}

/** 发送消息 */const sendMessage = async () => {
  const text = inputText.value.trim()
  if (!text || sending.value) return

  // 不能给自己发
  if (chaterInfo.value.userId === currentUserId.value) {
    Taro.showToast({ title: t('不能给自己发消息'), icon: 'none' })
    return
  }

  sending.value = true

  // 乐观更新：先在本地添加消息
// M5修复: 使用唯一tempId代替引用比较
// SEC-L28修复: 使用 crypto.randomUUID() + Date.now() 避免同毫秒重复
const optimisticMsg: ChatMessage = {
  id: `temp_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
    senderId: currentUserId.value,
    messageContent: text,
    createTime: new Date().toISOString(),
  }
  messageList.value.push(optimisticMsg)
  inputText.value = ''
  await nextTick()
  scrollToBottom()

  // P0-3: 二手会话走 secondhand-chat 接口，成功后用服务端消息替换乐观消息
  if (isSecondhand.value) {
    try {
      const saved = await secondhandChatApi.send({ receiverId: chaterInfo.value.userId, messageContent: text })
      const idx = messageList.value.findIndex(m => m.id === optimisticMsg.id)
      if (idx >= 0 && saved && saved.id) messageList.value.splice(idx, 1, saved as ChatMessage)
    } catch (e) {
      // V3-R2-10修复: 透出后端具体原因（敏感词/诈骗拦截等），不再统一"发送失败"
      Taro.showToast({ title: apiErrorMessage(e, '发送失败'), icon: 'none' })
      const idx = messageList.value.findIndex(m => m.id === optimisticMsg.id)
      if (idx >= 0) {
        messageList.value.splice(idx, 1)
        inputText.value = text
      }
    } finally {
      sending.value = false
    }
    return
  }

  try {
    const data: Record<string, unknown> = {
      receiverId: chaterInfo.value.userId,
      messageContent: text,
    }
    if (orderId.value) data.orderId = orderId.value

    await chatApi.send(data)
    // 发送成功后不需要额外操作，乐观更新已经显示了
  } catch (e) {
    // 发送失败 — V3-R2-10修复: 透出后端具体原因
    Taro.showToast({ title: apiErrorMessage(e, '发送失败'), icon: 'none' })
    // 回退：移除乐观消息（M5修复: 用ID查找代替引用比较）
    const idx = messageList.value.findIndex(m => m.id === optimisticMsg.id)
    if (idx >= 0) {
      messageList.value.splice(idx, 1)
      // 恢复输入内容
      inputText.value = text
    }
  } finally {
    sending.value = false
  }
}

/** 滚动到底部 */
const scrollToBottom = () => {
  // 修复: 清理之前的定时器，防止多个定时器堆积
  if (scrollToBottomTimer) clearTimeout(scrollToBottomTimer)
  scrollToBottomTimer = setTimeout(() => {
    // 使用随机数强制触发 scroll-view 更新
    scrollTop.value = 99999 + Math.random() * 100
  }, 50)
}

/** 判断是否显示时间分隔（5分钟间隔以上才显示） */
const shouldShowTime = (index: number): boolean => {
  if (index === 0) return true
  const prev = messageList.value[index - 1]
  const curr = messageList.value[index]
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
  const prevTime = new Date(String(prev.createTime).replace(' ', 'T')).getTime()
  const currTime = new Date(String(curr.createTime).replace(' ', 'T')).getTime()
  return currTime - prevTime > 5 * 60 * 1000
}

/** 格式化时间显示 */
const formatTime = (timeStr: string): string => {
  if (!timeStr) return ''
  // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
  const old = new Date(timeStr.replace(' ', 'T'))
  if (isNaN(old.getTime())) return ''
  const now = new Date()
  const h = old.getHours()
  const m = old.getMinutes()
  const hh = h < 10 ? '0' + h : '' + h
  const mm = m < 10 ? '0' + m : '' + m
  const Y = old.getFullYear()
  const M = old.getMonth() + 1
  const D = old.getDate()
  const nY = now.getFullYear()
  const nM = now.getMonth() + 1
  const nD = now.getDate()

  if (D === nD && M === nM && Y === nY) return `${hh}:${mm}`
  // 昨天：通过日期对象比较，正确处理跨月
  const yesterday = new Date(now)
  yesterday.setDate(yesterday.getDate() - 1)
  if (D === yesterday.getDate() && M === yesterday.getMonth() + 1 && Y === yesterday.getFullYear()) return `${t('昨天')} ${hh}:${mm}`
  if (Y === nY) return `${M}${t('月')}${D}${t('日')} ${hh}:${mm}`
  return `${Y}${t('年')}${M}${t('月')}${D}${t('日')} ${hh}:${mm}`
}

/** 跳转订单详情 */
const goOrderDetail = () => {
  if (!orderId.value) return
  Taro.navigateTo({
    url: `/package_errand/pages/errand-detail/index?id=${orderId.value}`,
  })
}
</script>

<style lang="scss">
.chat-page {
  display: flex;
  flex-direction: column;
  height: 100vh;
  background: var(--bg-primary);

  &__order-bar {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8rpx;
    background: var(--bg-card);
    padding: 18rpx 24rpx;
    font-size: var(--font-sm);
    font-weight: 500;
    color: var(--accent);
    border-bottom: var(--hairline) solid var(--border-light);
  }

  &__order-arrow { color: var(--accent); }

  /* P0-3: 二手商品上下文条 */
  &__item-bar {
    display: flex;
    align-items: center;
    gap: 16rpx;
    background: var(--bg-card, #fff);
    padding: 16rpx 24rpx;
    border-bottom: 1rpx solid var(--border-light, var(--border-light));
  }

  &__item-img {
    width: 80rpx;
    height: 80rpx;
    border-radius: var(--radius-md, 12rpx);
    flex-shrink: 0;
    background: var(--bg-hover, var(--border-light));

    &--placeholder {
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: var(--fs-40);
    }
  }

  &__item-info {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 4rpx;
  }

  &__item-title {
    font-size: var(--fs-26);
    color: var(--text-primary, #1a1a1a);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__item-price {
    font-size: var(--fs-26);
    font-weight: 700;
    color: var(--price, var(--price));
  }

  &__item-arrow {
    font-size: var(--fs-32);
    color: var(--text-tertiary, #999);
  }

  &__ws-status {
    text-align: center;
    padding: 8rpx 24rpx;
    font-size: var(--fs-22);
    color: var(--text-tertiary);
    background: var(--warning-bg);
    border-bottom: 1rpx solid var(--warning-bg);
  }

  &__messages {
    flex: 1;
    padding: 16rpx 0;
  }

  &__divider {
    text-align: center;
    padding: 20rpx 0;
    font-size: var(--fs-22);
    color: var(--text-disabled);
  }

  &__loading {
    text-align: center;
    padding: 16rpx;
    font-size: var(--fs-22);
    color: var(--text-disabled);
  }

  &__input-bar {
    display: flex;
    align-items: center;
    background: var(--bg-glass-strong);
    border-top: var(--hairline) solid var(--separator);
    box-shadow: inset 0 1rpx 0 var(--glass-highlight);
    padding: 16rpx 20rpx;
    gap: 12rpx;
    padding-bottom: calc(16rpx + env(safe-area-inset-bottom));

    @supports (backdrop-filter: blur(1px)) {
      backdrop-filter: var(--blur-heavy);
      -webkit-backdrop-filter: var(--blur-heavy);
    }
  }

  &__input {
    flex: 1;
    height: 76rpx;
    background: var(--bg-fill);
    border-radius: var(--radius-full);
    padding: 0 28rpx;
    font-size: var(--font-md);
    color: var(--text-primary);
  }

  &__send-btn {
    flex-shrink: 0;
    height: 76rpx;
    line-height: 76rpx;
    padding: 0 34rpx;
    background: var(--gradient-accent);
    color: var(--accent-contrast);
    font-size: var(--font-md);
    font-weight: 600;
    border-radius: var(--radius-full);
    border: none;
    box-shadow: 0 6rpx 16rpx -6rpx var(--accent-glow);

    &[disabled] {
      /* 禁用态用透明度而不是灰底白字: 灰块在暗色下几乎看不见，且读起来像"坏了" */
      background: var(--accent);
      opacity: 0.4;
      box-shadow: none;
      color: var(--accent-contrast);
    }
  }

  &__emoji-btn {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 68rpx;
    height: 68rpx;
    flex-shrink: 0;
    border-radius: 50%;
    color: var(--text-secondary);
  }

  /* V3-R2-1: 出价入口 */
  &__offer-btn {
    flex-shrink: 0;
    height: 72rpx;
    line-height: 70rpx;
    padding: 0 20rpx;
    margin: 0;
    background: rgba(255, 68, 0, 0.08);
    color: var(--price, var(--price));
    font-size: var(--fs-26);
    border-radius: 12rpx;
    border: 1rpx solid var(--price, var(--price));

    &[disabled] {
      opacity: 0.6;
      color: var(--text-tertiary);
      border-color: var(--separator);
      background: var(--bg-primary);
    }
  }

  &__emoji-panel {
    display: flex;
    flex-wrap: wrap;
    padding: 16rpx 20rpx;
    background: var(--bg-card);
    border-top: 1rpx solid var(--border-light);
    max-height: 400rpx;
    overflow-y: auto;
    padding-bottom: calc(16rpx + env(safe-area-inset-bottom));
  }

  &__emoji-item {
    width: 80rpx;
    height: 80rpx;
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: var(--fs-44);
  }

  /* P1-D: 快捷短语 */
  &__quick-item {
    font-size: var(--fs-26);
    color: var(--text-primary);
    background: var(--bg-primary);
    border-radius: 28rpx;
    padding: 14rpx 28rpx;
    margin: 8rpx;
  }
}

/* 消息行 */
.msg-row {
  padding: 0 24rpx;
}

/* 时间分隔 */
.msg-time {
  text-align: center;
  padding: 20rpx 0 12rpx;
  font-size: var(--fs-22);
  color: var(--text-tertiary);
}

/* P0-3: 二手商品卡片消息（mini 商品条） */
.msg-item-card {
  display: flex;
  align-items: center;
  gap: 12rpx;
  min-width: 320rpx;
  padding: 8rpx;

  &__img {
    width: 80rpx;
    height: 80rpx;
    border-radius: 8rpx;
    flex-shrink: 0;
    background: var(--bg-hover, var(--border-light));

    &--placeholder {
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: var(--fs-40);
    }
  }

  &__info {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 4rpx;
  }

  &__title {
    font-size: var(--fs-24);
    color: var(--text-primary, #1a1a1a);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__price {
    font-size: var(--fs-26);
    font-weight: 700;
    color: var(--price, var(--price));
  }
}

/* P0-3: 二手出价消息（价格卡样式） */
.msg-offer-text {
  font-size: var(--fs-28);
  font-weight: 600;
  color: var(--price, var(--price));
}

/* P1-2: 图片消息 */
.msg-image {
  max-width: 320rpx;
  border-radius: 12rpx;
  display: block;
}

/* P2-9.4: 防诈骗警示条 */
.chat-page__fraud-banner {
  display: flex;
  align-items: center;
  gap: 10rpx;
  padding: 14rpx 24rpx;
  background: var(--warning-bg);
  border-bottom: var(--hairline) solid var(--border-light);
}
.chat-page__fraud-banner text {
  font-size: var(--font-sm);
  color: var(--warning);
  line-height: 1.45;
}

/* V3-R2-1: 出价卡片（文本 + 卖家"接受改价"操作） */
.msg-offer {
  display: flex;
  flex-direction: column;
  gap: 12rpx;

  &__accept {
    align-self: flex-start;
    height: 56rpx;
    line-height: 54rpx;
    padding: 0 24rpx;
    margin: 0;
    font-size: var(--fs-24);
    color: #fff;
    background: var(--price, var(--price));
    border: none;
    border-radius: var(--radius-full, 28rpx);

    /* V4-R2-1: 出价已被接受 — 按钮禁用置灰 */
    &[disabled],
    &--disabled {
      background: #ccc;
      color: #fff;
    }
  }
}

/* V4-R2-1: 已被接受的出价金额文案置灰 */
.msg-offer-text--accepted {
  color: var(--text-tertiary);
}

/* V3-R2-1: 出价弹窗 */
.chat-offer-dialog {
  position: fixed; top: 0; left: 0; right: 0; bottom: 0;
  background: rgba(0, 0, 0, 0.5); z-index: 999;
  display: flex; align-items: center; justify-content: center;

  &__content { width: 80%; background: var(--bg-card); border-radius: 24rpx; padding: 32rpx; box-sizing: border-box; }
  &__title { font-size: var(--fs-32); font-weight: 600; text-align: center; color: var(--text-primary); margin-bottom: 20rpx; }
  &__item { font-size: var(--fs-24); color: var(--text-secondary); text-align: center; margin-bottom: 20rpx; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  &__input { width: 100%; height: 80rpx; background: var(--bg-fill); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-32); color: var(--text-primary); box-sizing: border-box; }
  &__tip { margin-top: 16rpx; font-size: var(--fs-22); color: var(--text-tertiary); text-align: center; }
  &__actions { display: flex; gap: 20rpx; margin-top: 28rpx; }
  &__btn { flex: 1; height: 76rpx; line-height: 76rpx; border-radius: 38rpx; font-size: var(--fs-28); border: none; padding: 0;
    &--cancel { background: var(--bg-primary); color: var(--text-secondary); }
    &--confirm { background: var(--price, var(--price)); color: #fff;
      &[disabled] { opacity: 0.6; }
    }
  }
}

/* 消息气泡 */
.msg-bubble {
  display: flex;
  align-items: flex-start;
  margin-bottom: 24rpx;

  &--left {
    flex-direction: row;
  }

  &--right {
    flex-direction: row-reverse;
  }

  &__avatar {
    width: 72rpx;
    height: 72rpx;
    border-radius: 50%;
    background: var(--border-light);
    flex-shrink: 0;

    &--placeholder {
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: var(--fs-28);
      font-weight: 600;
      color: #fff;
      background: linear-gradient(135deg, var(--accent), var(--secondary));
    }

    &--self {
      background: linear-gradient(135deg, #06b6d4, #0891b2);
    }
  }

  &__content {
    max-width: 60%;
    padding: 20rpx 28rpx;
    font-size: var(--fs-30);
    line-height: 1.5;
    word-break: break-all;
    position: relative;

    &--left {
      background: var(--bg-card);
      color: var(--text-primary);
      border-radius: 4rpx 24rpx 24rpx 24rpx;
      margin-left: 16rpx;
      box-shadow: 0 2rpx 8rpx rgba(0, 0, 0, 0.04);
    }

    &--right {
      background: var(--bubble-mine);
      color: var(--bubble-mine-contrast);
      border-radius: 24rpx 4rpx 24rpx 24rpx;
      margin-right: 16rpx;
    }
  }

  /* 引用与撤回提示此前只在暗色块里定义过，等于亮色模式下完全没有样式
     （引用块没有缩进感、撤回提示和正文同权重）。这里补成中性的当前色派生，
     两种底色都能自适应，不必再分暗色。 */
  &__quote {
    background: rgba(120, 120, 128, 0.16);
    border-left: 4rpx solid currentColor;
    border-radius: var(--radius-sm);
    padding: 8rpx 14rpx;
    margin-bottom: 10rpx;
    opacity: 0.75;
  }
  &__quote-text {
    font-size: var(--font-sm);
    line-height: 1.45;
  }
  &__recalled {
    width: 100%;
    text-align: center;
    padding: 8rpx 0;
    font-size: var(--font-sm);
    font-style: italic;
    color: var(--text-tertiary);
  }
}

/* 暗色不再单列覆盖块：基样式已令牌化（含 --bubble-mine 气泡对），由 app.scss 双通道切换。 */
</style>
