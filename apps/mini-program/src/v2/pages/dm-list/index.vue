<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-dm-list">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <!-- Threads 式页头：大标题 = tab 名「消息」（2026-10-08 实测 /messages 大标题 + 右上动作位）
         发布 dm-list-shell 后整体替换；未发布渲染下面的原生页头，逐像素不变 -->
    <LowcodeShell page-key="dm-list-shell">
      <view class="v2-dm-list__header">
        <text class="v2-dm-list__title">{{ t('mini.dmList.title') }}</text>
        <view class="v2-dm-list__compose feige-press" :aria-label="t('mini.dmList.newMessage')" @tap="openDmNew">
          <view class="feige-i feige-i-edit-strong v2-dm-list__compose-icon" />
        </view>
      </view>
    </LowcodeShell>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <!-- Threads /messages 双胶囊页签（收件箱/陌生消息）→ 本项目口径：私信/通知。
         通知走共享 NotificationsPanel（与独立通知中心页同构），消息列表由此聚合
         IM 会话 + 点赞/评论等提醒。 -->
    <view class="v2-dm-list__tabs">
      <view
        class="v2-dm-list__tab"
        :class="{ 'v2-dm-list__tab--on': activeTab === 'dm' }"
        @tap="switchTab('dm')"
      ><text>{{ t('mini.common.dmLabel') }}</text></view>
      <view
        class="v2-dm-list__tab"
        :class="{ 'v2-dm-list__tab--on': activeTab === 'notify' }"
        @tap="switchTab('notify')"
      ><text>{{ t('mini.common.notificationsLabel') }}</text></view>
    </view>

    <!-- ── 私信页签：收件箱/请求/已隐藏 子页签（Threads 收件箱/陌生消息同型）+ 搜索 + 会话列表 ── -->
    <template v-if="activeTab === 'dm'">
      <view class="v2-dm-list__scopes">
        <view
          v-for="scope in dmScopes"
          :key="scope.value"
          class="v2-dm-list__scope"
          :class="{ 'v2-dm-list__scope--on': activeScope === scope.value }"
          @tap="switchScope(scope.value)"
        >
          <text>{{ scope.label }}</text>
          <view v-if="scope.value === 'dm' && unreadConversations > 0" class="v2-dm-list__scope-badge">
            <text>{{ unreadLabel(unreadConversations) }}</text>
          </view>
          <view
            v-if="scope.value === 'requests' && pendingRequests > 0 && activeScope !== 'requests'"
            class="v2-dm-list__scope-badge"
          >
            <text>{{ pendingRequests > 99 ? '99+' : pendingRequests }}</text>
          </view>
        </view>
      </view>

      <FeigeSkeleton v-if="state === 'loading'" />

      <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

      <FeigeEmpty
        v-else-if="state === 'empty'"
        icon="feige-i-comment-gray"
        :title="emptyTitle"
        :copy="activeScope === 'dm' ? t('mini.dmList.inboxEmptyHint') : t('mini.dmList.requestsEmptyHint')"
      />

      <view v-else class="v2-dm-list__content">
        <!-- Threads 式搜索：仅收件箱。本地过滤已加载会话 + 服务端"搜人开聊"（R-6b）——
             会话多于已加载页时本地过滤会漏，全局搜人补全"找到人直接开聊"的语义。 -->
        <view v-if="activeScope === 'dm'" class="v2-dm-list__search">
          <view class="feige-i feige-i-search-gray v2-dm-list__search-glyph" />
          <input v-model="keyword" placeholder-class="feige-ph" cursor-spacing="20" class="v2-dm-list__search-input" :placeholder="t('mini.dmList.searchPlaceholder')" />
        </view>
        <!-- 搜人结果（R-6b）：点击直接建/复用会话进聊天 -->
        <view v-if="activeScope === 'dm' && keyword.trim()" class="v2-dm-list__people">
          <text class="v2-dm-list__people-title">{{ t('mini.dmList.searchPeople') }}</text>
          <view v-if="peopleSearching" class="v2-dm-list__people-note">{{ t('mini.dmNew.searching') }}</view>
          <view v-else-if="people.length === 0" class="v2-dm-list__people-note">{{ t('mini.dmList.searchEmpty') }}</view>
          <view
            v-for="person in people"
            :key="person.userId"
            class="v2-dm-list__item feige-press"
            @tap="startChatWith(person.userId)"
          >
            <view class="feige-avatar feige-avatar--lg">
              <text>{{ (person.handle || '?').slice(0, 1).toUpperCase() }}</text>
            </view>
            <view class="v2-dm-list__main">
              <view class="v2-dm-list__row">
                <text class="v2-dm-list__peer">{{ person.handle || t('mini.dmList.classmate') }}</text>
              </view>
            </view>
            <view class="feige-pill v2-dm-list__people-cta"><text>{{ t('mini.dmList.searchCta') }}</text></view>
          </view>
        </view>
        <view class="v2-dm-list__list">
          <view
            v-for="conversation in filteredConversations"
            :key="conversation.id"
            class="v2-dm-list__item feige-press"
            :class="{ 'v2-dm-list__item--unread': conversation.unreadCount > 0 }"
            @tap="openChat(conversation.id)"
            @longpress="openConversationActions(conversation)"
          >
            <view class="feige-avatar feige-avatar--lg">
              <text>{{ initialOf(conversation) }}</text>
            </view>
            <view class="v2-dm-list__main">
              <view class="v2-dm-list__row">
                <view class="v2-dm-list__row-main">
                  <text class="v2-dm-list__peer">{{ conversation.peerHandle || t('mini.dmList.classmate') }}</text>
                  <!-- 商品咨询标记（IM 打磨 2026-10-24）：二手咨询会话按商品聚合，行内钉一枚标签 -->
                  <view v-if="conversation.listingId" class="v2-dm-list__listing-tag">
                    <text>{{ t('mini.chat.listingTag') }}</text>
                  </view>
                  <view v-if="conversation.legacyMixedContext" class="v2-dm-list__legacy-tag">
                    <text>{{ t('mini.chat.legacyMixedTag') }}</text>
                  </view>
                  <!-- V125：置顶/免打扰行内标记 -->
                  <view v-if="conversation.pinned" class="v2-dm-list__pref-tag v2-dm-list__pref-tag--pin">
                    <text>{{ t('mini.dmList.pinned') }}</text>
                  </view>
                  <view v-if="conversation.muted" class="v2-dm-list__pref-tag v2-dm-list__pref-tag--mute">
                    <text>{{ t('mini.dmList.muted') }}</text>
                  </view>
                </view>
                <text class="v2-dm-list__time">{{ relativeTimeCn(conversation.lastMessageAt) }}</text>
              </view>
              <view class="v2-dm-list__row">
                <text class="v2-dm-list__preview">{{ previewOf(conversation) }}</text>
                <view v-if="conversation.unreadCount > 0" class="feige-badge feige-badge--unread">
                  <text>{{ unreadLabel(conversation.unreadCount) }}</text>
                </view>
              </view>
              <button v-if="conversation.historyRestriction" class="v2-dm-list__history-remedy"
                @tap.stop="openHistoryRemedy(conversation)">{{ historyRemedy(conversation)?.label }}</button>
              <!-- 请求态行内动作（Threads requests 口径）：接受 → 移入收件箱；隐藏 → 已隐藏 -->
              <view v-if="activeScope === 'requests'" class="v2-dm-list__req-actions">
                <view class="feige-pill v2-dm-list__req-btn v2-dm-list__req-btn--cta feige-press" :class="{ 'v2-dm-list__req-btn--pending': actionPendingId === conversation.id }" @tap.stop="acceptRequest(conversation.id)">
                  <text>{{ t('mini.dmList.accept') }}</text>
                </view>
                <view class="feige-pill feige-pill--plain v2-dm-list__req-btn feige-press" :class="{ 'v2-dm-list__req-btn--pending': actionPendingId === conversation.id }" @tap.stop="hideRequest(conversation.id)">
                  <text>{{ t('mini.dmList.hide') }}</text>
                </view>
              </view>
              <view v-else-if="activeScope === 'hidden'" class="v2-dm-list__req-actions">
                <view class="feige-pill feige-pill--plain v2-dm-list__req-btn feige-press" :class="{ 'v2-dm-list__req-btn--pending': actionPendingId === conversation.id }" @tap.stop="unhideRequest(conversation.id)">
                  <text>{{ t('mini.dmList.unhide') }}</text>
                </view>
              </view>
            </view>
          </view>
        </view>

        <view v-if="loadingMore" class="feige-more">{{ t('mini.dmList.loading') }}</view>
        <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
        <view v-else-if="hasMore" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
      </view>
    </template>

    <!-- ── 通知页签：首开才挂载（不点不拉接口），挂载后常驻（来回切换不丢列表与滚动位）── -->
    <view v-if="notifyEverOpened" v-show="activeTab === 'notify'" class="v2-dm-list__notify">
      <NotificationsPanel ref="notifyPanel" />
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
  <PrivacyAuthorizationSheet />
</template>

<script setup lang="ts">
import { forumDraftScope } from '../../stores/forum-draft-owner'
import { onTokensLifecycle, V2ApiError } from '../../services/api/client'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { syncTabBar } from '../../shared/tabbar-sync'
import PrivacyAuthorizationSheet from '../shared/PrivacyAuthorizationSheet.vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import { useFontScale } from '../../shared/theme'

/**
 * V2 消息 tab（/api/v2/dm/conversations + 共享通知面板）。
 * Threads 口径（2026-10-08 实测 /messages）：大标题 + 筛选胶囊页签 + 搜索 + 会话列表；
 * 本项目 tabBar 只有三槽，通知中心（点赞/评论/关注等提醒）并入本 tab 的「通知」页签，
 * 与独立通知中心页共用 NotificationsPanel（同一数据面，两处入口）。
 * 只读列表 + 进入既有会话详情页；会话的"对方后来收紧私信策略"由后端在 open/send 强制，
 * 列表不预判权限（blocked 会话如实标注但不隐藏——事实如此渲染）。
 * 游标分页走 client pager 封装；超过一页时提供显式"加载更多"。
 */
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import Taro, { useDidShow, usePullDownRefresh, useReachBottom } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import {
  acceptDmRequest,
  createDmConversation,
  getDmUnreadSummary,
  hideDmRequest,
  listDmConversationsPager,
  muteDmConversation,
  pinDmConversation,
  searchUsers,
  unhideDmRequest,
  unmuteDmConversation,
  unpinDmConversation,
} from '../../services/api/content'
import type { DmConversation, UserSummary } from '../../services/api/content'
import { errorTextOf, relativeTimeCn, describePageError, schoolActionRemedyFor, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeSkeleton from '../shared/FeigeSkeleton.vue'
import NotificationsPanel from '../shared/NotificationsPanel.vue'
// R-15 第三刀：登录态只读消费 session store（不写 storage、不改请求参数）。
import { useSessionStore } from '../../stores/session'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.dmList.title')
const sessionStore = useSessionStore()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const moreError = ref('')
const loadingMore = ref(false)
const hasMore = ref(false)
const conversations = ref<DmConversation[]>([])
/** Threads 式搜索：按昵称/预览过滤（纯客户端，只作用于已加载会话）。 */
const keyword = ref('')
const filteredConversations = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return conversations.value
  return conversations.value.filter((entry) =>
    (entry.peerHandle || '').toLowerCase().includes(kw)
    || (!entry.historyRestriction && (entry.lastMessagePreview || '').toLowerCase().includes(kw)))
})

// ── 搜人开聊（R-6b，IM 打磨 2026-10-24）：服务端 /users?query= 全局搜人，点击建/复用会话 ──
const people = ref<UserSummary[]>([])
const peopleSearching = ref(false)
let peopleSeq = 0

let searchDebounce: ReturnType<typeof setTimeout> | null = null
watch(keyword, (raw) => {
  // 活跃会话的服务端搜索（R-6b）：防抖 300ms 重拉 INBOX（scope 非 dm 不搜会话）
  if (searchDebounce) clearTimeout(searchDebounce)
  if (activeScope.value === 'dm' && (state.value === 'success' || state.value === 'empty')) {
    searchDebounce = setTimeout(() => { if (activeScope.value === 'dm') void load({ silent: true }) }, 300)
  }
  const query = raw.trim()
  if (!query) {
    peopleSeq += 1
    people.value = []
    peopleSearching.value = false
    return
  }
  const seq = ++peopleSeq
  peopleSearching.value = true
  searchUsers({ query, limit: 20 })
    .then((page) => {
      if (seq === peopleSeq) people.value = page.items ?? []
    })
    .catch(() => {
      if (seq === peopleSeq) people.value = []
    })
    .finally(() => {
      if (seq === peopleSeq) peopleSearching.value = false
    })
})

/** 搜索结果点击：建/复用会话（准入/租户闸在服务端 open 链路）→ 进聊天页。 */
async function startChatWith(peerUserId: string): Promise<void> {
  try {
    const conversation = await createDmConversation({ peerUserId, source: 'SEARCH' })
    await Taro.navigateTo({ url: `/v2/pages/chat/index?id=${conversation.id}` })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.dmList.failedToStartDm')))
  }
}

// ---------- 私信/通知双页签 ----------
const activeTab = ref<'dm' | 'notify'>('dm')
const notifyEverOpened = ref(false)
const notifyPanel = ref<InstanceType<typeof NotificationsPanel> | null>(null)

function switchTab(tab: 'dm' | 'notify'): void {
  if (activeTab.value === tab) return
  activeTab.value = tab
  if (tab === 'notify') notifyEverOpened.value = true
}

// ---------- 收件箱/请求/已隐藏 子页签（Threads 收件箱/陌生消息同型） ----------
type DmScope = 'dm' | 'requests' | 'hidden'

const activeScope = ref<DmScope>('dm')
/** 请求页签角标（R-3）：等待我处理的陌生消息请求数，>0 且不在请求页签时亮。 */
const pendingRequests = ref(0)
const unreadConversations = ref(0)
/** 会话级在途动作闸：接受/隐藏/取消隐藏/置顶/免打扰响应返回前，同会话连点不再重复发起（服务端幂等兜底，前端前置防重）。 */
const actionPendingId = ref<string | null>(null)
const dmScopes: Array<{ value: DmScope; label: string }> = [
  { value: 'dm', label: t('mini.dmList.inbox') },
  { value: 'requests', label: t('mini.dmList.requests') },
  { value: 'hidden', get label() { return t('mini.enums.data.hidden') } },
]
const SCOPE_QUERY: Record<DmScope, 'INBOX' | 'REQUESTS' | 'HIDDEN' | undefined> = {
  dm: 'INBOX',
  requests: 'REQUESTS',
  hidden: 'HIDDEN',
}

const emptyTitle = computed(() => (activeScope.value === 'dm' ? t('mini.dmList.empty')
  : activeScope.value === 'requests' ? t('mini.dmList.requestsEmpty') : t('mini.dmList.hiddenEmpty')))

/** 行内预览：拉黑如实标注，其余用服务端最新消息渲染（撤回为占位文案）。 */
function previewOf(conversation: DmConversation): string {
  if (conversation.historyRestriction) return t('mini.dmList.historyRestricted')
  if (conversation.blocked) return t('mini.dmList.conversationBlocked')
  return conversation.lastMessagePreview || t('mini.dmList.noContent')
}

function historyRemedy(conversation: DmConversation) {
  return schoolActionRemedyFor('SCHOOL_ACTION_DENIED', conversation.historyRestriction?.recovery)
}

function openHistoryRemedy(conversation: DmConversation): void {
  const remedy = historyRemedy(conversation)
  if (remedy) void Taro.navigateTo({ url: remedy.url })
}

function switchScope(scope: DmScope): void {
  if (activeScope.value === scope) return
  activeScope.value = scope
  keyword.value = ''
  void load()
}

function openDmNew(): void {
  void Taro.navigateTo?.({ url: '/v2/pages-trade/dm-new/index' })
}

async function acceptRequest(conversationId: string): Promise<void> {
  if (actionPendingId.value) return
  actionPendingId.value = conversationId
  try {
    await acceptDmRequest(conversationId)
    feigeToast(t('mini.dmList.movedToInbox'))
    void load({ silent: true })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.dmList.failedToAccept')))
  } finally {
    actionPendingId.value = null
  }
}

async function hideRequest(conversationId: string): Promise<void> {
  if (actionPendingId.value) return
  actionPendingId.value = conversationId
  try {
    await hideDmRequest(conversationId)
    void load({ silent: true })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.dmList.failedToHide')))
  } finally {
    actionPendingId.value = null
  }
}

async function unhideRequest(conversationId: string): Promise<void> {
  if (actionPendingId.value) return
  actionPendingId.value = conversationId
  try {
    await unhideDmRequest(conversationId)
    void load({ silent: true })
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.dmList.failedToUnhide')))
  } finally {
    actionPendingId.value = null
  }
}

// ── V125：长按会话行 → 置顶/取消置顶 + 免打扰/取消免打扰（微信/QQ 同型动作面板） ──
function openConversationActions(conversation: DmConversation): void {
  if (activeScope.value !== 'dm') return
  const items: string[] = []
  items.push(conversation.pinned ? t('mini.dmList.unpin') : t('mini.dmList.pin'))
  items.push(conversation.muted ? t('mini.dmList.unmute') : t('mini.dmList.mute'))
  Taro.showActionSheet({
    itemList: items,
    success: async (res) => {
      if (actionPendingId.value) return
      actionPendingId.value = conversation.id
      try {
        if (res.tapIndex === 0) {
          if (conversation.pinned) await unpinDmConversation(conversation.id)
          else await pinDmConversation(conversation.id)
        } else if (res.tapIndex === 1) {
          if (conversation.muted) await unmuteDmConversation(conversation.id)
          else await muteDmConversation(conversation.id)
        }
        void load({ silent: true })
      } catch (cause) {
        feigeToast(errorTextOf(cause, t('mini.dmList.failedToTogglePref')))
      } finally {
        actionPendingId.value = null
      }
    },
  })
}

let pager: ReturnType<typeof listDmConversationsPager> | null = null

function initialOf(conversation: DmConversation): string {
  const handle = conversation.peerHandle || ''
  return handle ? handle.slice(0, 1).toUpperCase() : '?'
}

function unreadLabel(count: number): string {
  return count > 99 ? '99+' : String(count)
}

function openChat(conversationId: string): void {
  if (!conversationId) return
  Taro.navigateTo({ url: `/v2/pages/chat/index?id=${conversationId}` })
}

let listGeneration = 0
let activeSession = forumDraftScope().session
let detachTokens: (() => void) | undefined

function clearRows(): void {
  listGeneration++
  pager = null
  conversations.value = []
  hasMore.value = false
  moreError.value = ''
  loadingMore.value = false
}

function showAccessFailure(cause: unknown): boolean {
  if (!(cause instanceof V2ApiError) || ![401, 403, 404, 410].includes(cause.httpStatus)) return false
  clearRows()
  const info = describePageError(cause, t('mini.dmList.failedToLoad'))
  errorText.value = info.text
  errorKind.value = info.kind
  state.value = 'error'
  return true
}

function syncOwner(): boolean {
  const session = forumDraftScope().session
  if (activeSession === session) return false
  activeSession = session
  clearRows()
  peopleSeq++
  keyword.value = ''
  people.value = []
  peopleSearching.value = false
  pendingRequests.value = unreadConversations.value = 0
  notifyEverOpened.value = false
  activeTab.value = 'dm'
  state.value = session ? 'loading' : 'error'
  errorText.value = session ? '' : t('mini.shared.loginToView')
  errorKind.value = session ? 'error' : 'auth'
  return true
}

async function load(options?: { silent?: boolean }): Promise<void> {
  const silent = options?.silent === true
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  // 请求页签角标 + tabBar 红点（R-3，2026-10-24）：跨会话未读总览静默拉取，结果进
  // storage（feige_dm_badge_v1，custom-tab-bar 纯展示读取）；失败不亮角标，不打扰主流程
  const owner = forumDraftScope().session
  void getDmUnreadSummary()
    .then((summary) => {
      if (forumDraftScope().session !== owner) return
      unreadConversations.value = summary.unreadConversations ?? 0
      pendingRequests.value = summary.pendingRequests
      if (owner) Taro.setStorageSync('feige_dm_badge_v1', { ...summary, session: owner })
    })
    .catch(() => { pendingRequests.value = 0 })
  // 代际守卫（fullaudit-20261006 D-FA-082）：整页刷新使在途 loadMore 的旧 pager 作废，
  // 其旧游标页回来时不得拼进刷新后的新列表（重复/错序）。
  // 同一个代数也守住并发的 load()：关键词搜索与切 scope 都会发整页请求，先发后到的旧结果
  // 不许覆盖当前页签/当前关键词的结果（游标也来自旧查询）。
  const generation = ++listGeneration
  loadingMore.value = false
  // 服务端会话搜索（R-6b）：昵称包含匹配走 SQL（不再只过滤已加载页）；与本地过滤叠加
  const serverQuery = activeScope.value === 'dm' ? keyword.value.trim() : ''
  pager = listDmConversationsPager({
    limit: 50,
    scope: SCOPE_QUERY[activeScope.value],
    ...(serverQuery ? { query: serverQuery } : {}),
  })
  try {
    const page = await pager.next()
    if (generation !== listGeneration || forumDraftScope().session !== owner) return
    conversations.value = page?.items ?? []
    hasMore.value = page?.hasMore ?? false
    state.value = conversations.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    if (generation !== listGeneration || forumDraftScope().session !== owner || showAccessFailure(cause)) return
    if (!silent) {
      const info = describePageError(cause, t('mini.dmList.failedToLoad'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || !hasMore.value || state.value !== 'success') return
  const generation = listGeneration
  const activePager = pager
  const owner = activeSession
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await activePager.next()
    if (generation !== listGeneration || activePager !== pager || owner !== forumDraftScope().session) {
      return // 中途发生了整页刷新：这页属于旧游标，丢弃
    }
    if (!page) {
      hasMore.value = false
      return
    }
    conversations.value = [...conversations.value, ...page.items]
    hasMore.value = page.hasMore
  } catch (cause) {
    if (generation === listGeneration && owner === forumDraftScope().session && !showAccessFailure(cause)) {
      moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
    }
  } finally {
    if (generation === listGeneration) loadingMore.value = false
  }
}

defineExpose({
  state,
  errorText,
  moreError,
  loadingMore,
  hasMore,
  conversations,
  activeTab,
  activeScope,
  notifyEverOpened,
  actionPendingId,
  load,
  switchScope,
  acceptRequest,
  hideRequest,
  unhideRequest,
  loadMore,
  switchTab,
  initialOf,
  unreadLabel,
  openChat,
})

onMounted(() => {
  detachTokens = onTokensLifecycle(() => {
    if (syncOwner() && activeSession) void load()
  })
  void load()
})

// tab 页切回静默刷新：从 chat 返回后未读/最新会话立即可见，不闪整页 loading；
// 通知页签若处于激活态，面板一并静默刷新（面板自身无页面钩子，由宿主转发）。
useDidShow(() => {
  // R-15 第三刀：静默刷新前只读确认登录态；未登录不发起注定 401 的刷新（首屏 load 不变）。
  sessionStore.syncFromStorage()
  const changed = syncOwner()
  if (!sessionStore.authenticated) return
  if (changed || state.value === 'error') void load()
  else if (state.value === 'success' || state.value === 'empty') void load({ silent: true })
  if (activeTab.value === 'notify') void notifyPanel.value?.load({ silent: true })
  startBadgePolling()
})
// 自定义 tabBar 同步（weapp）：本页是 tabBar.list 登记的第 2 槽（key='dm'）。
// 此前默认五槽第 2 槽是「校园跑腿」，本页无对应槽位 ⇒ 只能写空串 ⇒ 站在消息页时底栏无一槽
// 高亮（F1 任务 1 已把默认五槽改回 广场/消息/发布/通知/我的，这里随之写 'dm'）。
// 换皮肤后回来也要重算色板，逻辑收在 syncTabBar 里。
useDidShow(() => {
  syncTabBar('dm')
})

// ── 红点轮询（R-3/E3 最小版）：tab 页常驻 ⇒ 本页访问过后定时器随小程序存活，
// 用户停在任意页时 60s 拉一次未读总览写 storage；tabBar 实例在页面 show 时从 storage 对齐，
// 任意 tab 切换即见较新红点。未登录/隐藏页不拉；错误静默（下轮重试）。
const BADGE_POLL_MS = 60_000
let badgeTimer: ReturnType<typeof setInterval> | null = null

function refreshBadgeOnly(): void {
  sessionStore.syncFromStorage()
  if (!sessionStore.authenticated) return
  const owner = forumDraftScope().session
  void getDmUnreadSummary()
    .then((summary) => {
      if (forumDraftScope().session !== owner) return
      unreadConversations.value = summary.unreadConversations ?? 0
      pendingRequests.value = summary.pendingRequests
      if (owner) Taro.setStorageSync('feige_dm_badge_v1', { ...summary, session: owner })
    })
    .catch(() => undefined)
}

function startBadgePolling(): void {
  if (badgeTimer !== null) return
  badgeTimer = setInterval(refreshBadgeOnly, BADGE_POLL_MS)
}

function stopBadgePolling(): void {
  if (badgeTimer !== null) {
    clearInterval(badgeTimer)
    badgeTimer = null
  }
}

// 页面 hide 不停轮询：tab 页 hide 后用户在别的 tab，红点存储正需要它保持新鲜；
// 仅页面卸载（小程序关闭/重启）时清理。
onUnmounted(() => {
  detachTokens?.()
  listGeneration++
  peopleSeq++
  stopBadgePolling()
  if (searchDebounce !== null) { clearTimeout(searchDebounce); searchDebounce = null }
})

// 下拉刷新：刷新当前激活页签的数据源并收起下拉动画
usePullDownRefresh(() => {
  const tasks: Array<Promise<void>> = [load()]
  if (activeTab.value === 'notify') tasks.push(notifyPanel.value?.load() ?? Promise.resolve())
  void Promise.all(tasks).finally(() => {
    void Taro.stopPullDownRefresh()
  })
})

// 触底：私信页签翻会话列表，通知页签翻通知列表
useReachBottom(() => {
  if (activeTab.value === 'dm') void loadMore()
  else void notifyPanel.value?.loadMore()
})
</script>

<style lang="scss">
.v2-dm-list {
  &__history-remedy {
    display: inline-flex;
    align-self: flex-start;
    align-items: center;
    width: auto;
    min-height: 64rpx;
    padding: 0 8rpx;
    margin: 0;
    background: transparent;
    color: var(--feige-primary);
    border: 0;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    line-height: 1.35;
    &::after { border: 0; }
  }
  min-height: 100ah;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);

  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__content { padding: 8rpx 28rpx calc(48rpx + env(safe-area-inset-bottom)); }
  &__header {
    display: flex;
    align-items: flex-end;
    gap: 20rpx;
    padding: 20rpx 28rpx 20rpx;
  }
  &__title {
    display: block;
    color: var(--feige-text);
    font-size: calc(48rpx * var(--feige-font-scale, 1));
    line-height: 1.1;
    font-weight: 700;
    letter-spacing: -0.5rpx;
  }
  /* Threads /messages 页签胶囊（2026-10-08 实测）：高 34px、左右 16px、圆角 20px、激活反色 */
  &__tabs {
    display: flex;
    gap: 16rpx;
    padding: 0 28rpx 8rpx;
  }
  &__tab {
    display: flex; align-items: center;
    height: 68rpx; padding: 0 36rpx; border-radius: 40rpx;
    background: var(--feige-surface-muted);
    transition: background-color 120ms ease, color 120ms ease;
    text { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
    &--on { background: var(--feige-text); text { color: var(--feige-bg); } }
  }
  /* Threads 式搜索胶囊 */
  &__search {
    display: flex; align-items: center; gap: 14rpx;
    height: 76rpx; padding: 0 28rpx;
    background: var(--feige-field-bg);
    border-radius: var(--feige-radius-full);
    margin: 8rpx 0 20rpx;
  }
  &__search-glyph { width: 30rpx; height: 30rpx; }
  &__search-input { flex: 1; height: 76rpx; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  /* Threads 式通栏列表（2026-10-07 实测 threads.com/messages）：无卡片边框，发丝线分隔 */
  &__list {
    overflow: hidden;
  }
  &__item {
    display: flex;
    gap: 20rpx;
    padding: 26rpx 8rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    transition: background-color 160ms ease;
    &:last-child { border-bottom: 0; }
    &:active { background: var(--feige-surface-muted); }
  }
  /* Threads/IG 未读行口径：昵称加粗、预览升为主文字色（2026-10-08） */
  &__item--unread {
    .v2-dm-list__peer { font-weight: 700; }
    .v2-dm-list__preview { color: var(--feige-text); font-weight: 600; }
  }
  &__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 10rpx; }
  &__row { display: flex; align-items: center; gap: 16rpx; min-width: 0; }
  &__row-main { flex: 1; min-width: 0; display: flex; align-items: center; gap: 10rpx; }
  &__peer { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 500; }
  /* 商品咨询标记（IM 打磨 2026-10-24）：不占位抢宽，昵称截断让位 */
  &__listing-tag {
    flex-shrink: 0;
    padding: 2rpx 10rpx;
    border-radius: 8rpx;
    background: var(--feige-surface-muted);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
  }
  &__legacy-tag {
    display: inline-flex;
    align-items: center;
    margin-left: 8rpx;
    padding: 2rpx 10rpx;
    border-radius: 999rpx;
    background: var(--feige-warning-bg);
    color: var(--feige-warning);
    font-size: calc(19rpx * var(--feige-font-scale, 1));
  }
  /* V125：置顶/免打扰行内小标签（与 listing-tag 同尺寸，不抢昵称宽度） */
  &__pref-tag {
    flex-shrink: 0;
    padding: 2rpx 10rpx;
    border-radius: 8rpx;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    &--pin { background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
    &--mute { background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
  }
  /* 搜人开聊（R-6b）：结果区标题/空态/发起 CTA */
  &__people {
    display: flex; flex-direction: column;
    padding: 0 28rpx 12rpx;
  }
  &__people-title {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    padding: 8rpx 0;
  }
  &__people-note {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    padding: 12rpx 0;
  }
  &__people-cta { flex-shrink: 0; }
  /* 请求页签角标（R-3）：红底白字小圆角，>99 截断 99+ */
  &__scope-badge {
    min-width: 30rpx;
    height: 30rpx;
    padding: 0 8rpx;
    border-radius: 15rpx;
    background: var(--feige-danger, #ed4956);
    color: var(--feige-on-danger);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    display: inline-flex;
    align-items: center;
    justify-content: center;
    margin-left: 8rpx;
  }
  &__time { margin-left: auto; flex-shrink: 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  &__preview { flex: 1; min-width: 0; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  /* 收件箱/请求/已隐藏 子页签：降级为文字页签 + 下划线。
     此前与一级「私信/通知」同为黑底胶囊，一屏两枚黑胶囊分不清主次（390 实测两行胶囊堆叠）。 */
  &__scopes {
    display: flex;
    gap: 34rpx;
    padding: 2rpx 28rpx 6rpx;
  }
  &__scope {
    position: relative;
    display: flex; align-items: center;
    height: 56rpx; padding: 0;
    background: transparent;
    text { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 500; color: var(--feige-text-tertiary); }
    &--on {
      background: transparent;
      text { color: var(--feige-text); font-weight: 700; }
      &::after {
        content: '';
        position: absolute; left: 0; right: 0; bottom: 6rpx;
        height: 3rpx; border-radius: 2rpx;
        background: var(--feige-text);
      }
    }
  }
  &__compose {
    margin-left: auto;
    width: 72rpx; height: 72rpx; border-radius: 50%;
    background: var(--feige-surface-muted);
    display: flex; align-items: center; justify-content: center;
  }
  &__compose-icon { width: 34rpx; height: 34rpx; }
  &__req-actions {
    display: flex; gap: 16rpx; margin-top: 12rpx;
  }
  &__req-btn {
    height: 56rpx; line-height: 56rpx; padding: 0 30rpx;
    display: inline-flex; align-items: center;
    text { line-height: 1; }
  }
  /* 主行动（接受陌生请求）= CTA 蓝；隐藏/取消隐藏走 --plain 灰 */
  &__req-btn--cta.feige-pill {
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    text { color: var(--feige-on-cta); }
  }
  /* 在途防重：响应返回前置灰，不叠加按压反馈 */
  &__req-btn--pending {
    opacity: 0.5;
    pointer-events: none;
  }
  /* 嵌入的通知面板：tab 页内不需要 100ah 撑高 */
  &__notify .v2-notify { min-height: auto; padding-top: 8rpx; }
}
</style>
