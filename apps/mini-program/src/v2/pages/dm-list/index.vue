<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-dm-list">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else-if="state === 'empty'" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-comment-gray v2-dm-list__empty-glyph" /></view>
      <text class="feige-empty__title">暂无私信会话</text>
      <text class="feige-empty__copy">从内容详情或同学主页都可以发起私信。</text>
    </view>

    <view v-else class="v2-dm-list__content">
      <view class="v2-dm-list__header">
        <view>
          <text class="v2-dm-list__eyebrow">INBOX</text>
          <text class="v2-dm-list__title">私信</text>
        </view>
        <text class="v2-dm-list__hint">点按会话继续聊天</text>
      </view>
      <!-- Threads 式搜索：按昵称/预览过滤已加载会话 -->
      <view class="v2-dm-list__search">
        <view class="feige-i feige-i-search-gray v2-dm-list__search-glyph" />
        <input v-model="keyword" class="v2-dm-list__search-input" placeholder="搜索" />
      </view>
      <view class="v2-dm-list__list">
      <view
        v-for="conversation in filteredConversations"
        :key="conversation.id"
        class="v2-dm-list__item"
        @tap="openChat(conversation.id)"
      >
        <view class="feige-avatar feige-avatar--lg">
          <text>{{ initialOf(conversation) }}</text>
        </view>
        <view class="v2-dm-list__main">
          <view class="v2-dm-list__row">
            <text class="v2-dm-list__peer">{{ conversation.peerHandle || '同学' }}</text>
            <text class="v2-dm-list__time">{{ formatDateTime(conversation.lastMessageAt) }}</text>
          </view>
          <view class="v2-dm-list__row">
            <text class="v2-dm-list__preview">
              {{ conversation.blocked ? '会话已屏蔽' : conversation.lastMessagePreview || '（无消息内容）' }}
            </text>
            <view v-if="conversation.unreadCount > 0" class="feige-badge">
              <text>{{ unreadLabel(conversation.unreadCount) }}</text>
            </view>
          </view>
        </view>
      </view>

      </view>

      <view v-if="loadingMore" class="feige-more">加载中…</view>
      <view v-else-if="moreError" class="feige-more feige-more--error">{{ moreError }}</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">加载更多</view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：私信会话列表（/api/v2/dm/conversations）。
 * 只读列表 + 进入既有会话详情页；会话的"对方后来收紧私信策略"由后端在 open/send 强制，
 * 列表不预判权限（blocked 会话如实标注但不隐藏——事实如此渲染）。
 * 游标分页走 client pager 封装；超过一页时提供显式"加载更多"。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useDidShow, usePullDownRefresh } from '@tarojs/taro'
import { listDmConversationsPager } from '../../services/api/content'
import type { DmConversation } from '../../services/api/content'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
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
    || (entry.lastMessagePreview || '').toLowerCase().includes(kw))
})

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

async function load(options?: { silent?: boolean }): Promise<void> {
  const silent = options?.silent === true
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  // 代际守卫（fullaudit-20261006 D-FA-082）：整页刷新使在途 loadMore 的旧 pager 作废，
  // 其旧游标页回来时不得拼进刷新后的新列表（重复/错序）。
  listGeneration += 1
  pager = listDmConversationsPager({ limit: 50 })
  try {
    const page = await pager.next()
    conversations.value = page?.items ?? []
    hasMore.value = page?.hasMore ?? false
    state.value = conversations.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    if (!silent) {
      const info = describePageError(cause, '会话加载失败')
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
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await activePager.next()
    if (generation !== listGeneration || activePager !== pager) {
      return // 中途发生了整页刷新：这页属于旧游标，丢弃
    }
    if (!page) {
      hasMore.value = false
      return
    }
    conversations.value = [...conversations.value, ...page.items]
    hasMore.value = page.hasMore
  } catch (cause) {
    if (generation === listGeneration) {
      moreError.value = errorTextOf(cause, '加载更多失败')
    }
  } finally {
    loadingMore.value = false
  }
}

defineExpose({
  state,
  errorText,
  moreError,
  loadingMore,
  hasMore,
  conversations,
  load,
  loadMore,
  initialOf,
  unreadLabel,
  openChat,
})

onMounted(() => {
  void load()
})

// tab 页切回静默刷新：从 chat 返回后未读/最新会话立即可见，不闪整页 loading
useDidShow(() => {
  if (state.value === 'success' || state.value === 'empty') void load({ silent: true })
})

// 下拉刷新：整页重拉并收起下拉动画
usePullDownRefresh(() => {
  void load().finally(() => {
    void Taro.stopPullDownRefresh()
  })
})
</script>

<style lang="scss">
.v2-dm-list {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);

  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__content { padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom)); }
  /* Threads 式搜索胶囊 */
  &__search {
    display: flex; align-items: center; gap: 14rpx;
    height: 76rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
    margin-bottom: 20rpx;
  }
  &__search-glyph { width: 30rpx; height: 30rpx; }
  &__search-input { flex: 1; height: 76rpx; font-size: calc(27rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__header {
    display: flex;
    align-items: flex-end;
    justify-content: space-between;
    gap: 20rpx;
    padding: 20rpx 4rpx 30rpx;
  }
  &__eyebrow {
    display: block;
    color: var(--feige-primary-lighter);
    font-size: calc(20rpx * var(--feige-font-scale, 1));
    font-weight: 800;
    letter-spacing: 3rpx;
  }
  &__title {
    display: block;
    margin-top: 8rpx;
    color: var(--feige-text);
    font-size: calc(48rpx * var(--feige-font-scale, 1));
    line-height: 1.1;
    font-weight: 700;
    letter-spacing: -0.5rpx;
  }
  &__hint {
    max-width: 230rpx;
    color: var(--feige-text-tertiary);
    font-size: calc(22rpx * var(--feige-font-scale, 1));
    line-height: 1.45;
    text-align: right;
  }
  &__list {
    overflow: hidden;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
  }
  &__item {
    display: flex;
    gap: 20rpx;
    padding: 26rpx 32rpx;
    border-bottom: 1rpx solid var(--feige-border);
    transition: background-color 160ms ease;
    &:last-child { border-bottom: 0; }
    &:active { background: var(--feige-surface-muted); }
  }
  &__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 10rpx; }
  &__row { display: flex; align-items: center; gap: 16rpx; min-width: 0; }
  &__peer { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: calc(29rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 700; }
  &__time { margin-left: auto; flex-shrink: 0; font-size: calc(21rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  &__preview { flex: 1; min-width: 0; font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
}
</style>
