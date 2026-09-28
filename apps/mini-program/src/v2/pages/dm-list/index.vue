<template>
  <view class="v2-dm-list">
    <view v-if="state === 'loading'" class="v2-dm-list__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-dm-list__phase v2-dm-list__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-dm-list__retry" @tap="load">重试</button>
    </view>

    <view v-else-if="state === 'empty'" class="v2-dm-list__phase">暂无私信会话</view>

    <view v-else class="v2-dm-list__content">
      <view class="v2-dm-list__header">
        <view>
          <text class="v2-dm-list__eyebrow">INBOX</text>
          <text class="v2-dm-list__title">私信</text>
        </view>
        <text class="v2-dm-list__hint">点按会话继续聊天</text>
      </view>
      <view class="v2-dm-list__list">
      <view
        v-for="conversation in conversations"
        :key="conversation.id"
        class="v2-dm-list__item"
        @tap="openChat(conversation.id)"
      >
        <view class="v2-dm-list__avatar">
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
            <view v-if="conversation.unreadCount > 0" class="v2-dm-list__unread">
              <text>{{ unreadLabel(conversation.unreadCount) }}</text>
            </view>
          </view>
        </view>
      </view>

      </view>

      <view v-if="loadingMore" class="v2-dm-list__more">加载中…</view>
      <view v-else-if="moreError" class="v2-dm-list__more v2-dm-list__more--error">{{ moreError }}</view>
      <view v-else-if="hasMore" class="v2-dm-list__more" @tap="loadMore">加载更多</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：私信会话列表（/api/v2/dm/conversations）。
 * 只读列表 + 进入既有会话详情页；会话的"对方后来收紧私信策略"由后端在 open/send 强制，
 * 列表不预判权限（blocked 会话如实标注但不隐藏——事实如此渲染）。
 * 游标分页走 client pager 封装；超过一页时提供显式"加载更多"。
 */
import { onMounted, ref } from 'vue'
import Taro, { useDidShow, usePullDownRefresh } from '@tarojs/taro'
import { listDmConversationsPager } from '../../services/api/content'
import type { DmConversation } from '../../services/api/content'
import { errorTextOf, formatDateTime, type PagePhase } from '../shared/page-utils'

const state = ref<PagePhase>('loading')
const errorText = ref('')
const moreError = ref('')
const loadingMore = ref(false)
const hasMore = ref(false)
const conversations = ref<DmConversation[]>([])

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

async function load(options?: { silent?: boolean }): Promise<void> {
  const silent = options?.silent === true
  if (!silent) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  pager = listDmConversationsPager({ limit: 50 })
  try {
    const page = await pager.next()
    conversations.value = page?.items ?? []
    hasMore.value = page?.hasMore ?? false
    state.value = conversations.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    if (!silent) {
      errorText.value = errorTextOf(cause, '会话加载失败')
      state.value = 'error'
    }
  }
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || !hasMore.value || state.value !== 'success') return
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await pager.next()
    if (!page) {
      hasMore.value = false
      return
    }
    conversations.value = [...conversations.value, ...page.items]
    hasMore.value = page.hasMore
  } catch (cause) {
    moreError.value = errorTextOf(cause, '加载更多失败')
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
  background: var(--feige-bg, #fff);
  color: var(--feige-text, #0a0a0a);

  &__phase {
    padding: 160rpx 40rpx;
    text-align: center;
    color: var(--feige-text-secondary, #6f6f76);
    font-size: 28rpx;
    &--error { color: #d92d4b; }
  }
  &__content { padding: 28rpx 24rpx 48rpx; }
  &__header {
    display: flex;
    align-items: flex-end;
    justify-content: space-between;
    gap: 20rpx;
    padding: 20rpx 8rpx 32rpx;
  }
  &__eyebrow {
    display: block;
    color: var(--feige-text-tertiary, #8f8f96);
    font-size: 20rpx;
    font-weight: 700;
    letter-spacing: 3rpx;
  }
  &__title {
    display: block;
    margin-top: 8rpx;
    color: var(--feige-text, #0a0a0a);
    font-size: 56rpx;
    line-height: 1.05;
    font-weight: 700;
    letter-spacing: -1rpx;
  }
  &__hint {
    max-width: 230rpx;
    color: var(--feige-text-tertiary, #8f8f96);
    font-size: 22rpx;
    line-height: 1.45;
    text-align: right;
  }
  &__list {
    overflow: hidden;
    background: var(--feige-surface, #fff);
    border: 1rpx solid var(--feige-border, #e9e9ed);
    border-radius: 28rpx;
  }
  &__item {
    display: flex;
    gap: 20rpx;
    padding: 28rpx 24rpx;
    border-bottom: 1rpx solid var(--feige-border, #e9e9ed);
    transition: background-color 160ms ease;
    &:last-child { border-bottom: 0; }
    &:active { background: var(--feige-bg-muted, #f6f6f7); }
  }
  &__avatar {
    width: 88rpx;
    height: 88rpx;
    border-radius: 50%;
    background: var(--feige-text, #0a0a0a);
    color: var(--feige-surface, #fff);
    font-size: 30rpx;
    font-weight: 700;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }
  &__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 10rpx; }
  &__row { display: flex; align-items: center; gap: 16rpx; min-width: 0; }
  &__peer { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 30rpx; color: var(--feige-text, #0a0a0a); font-weight: 700; }
  &__time { margin-left: auto; flex-shrink: 0; font-size: 22rpx; color: var(--feige-text-tertiary, #8f8f96); }
  &__preview { flex: 1; min-width: 0; font-size: 26rpx; color: var(--feige-text-secondary, #6f6f76); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  &__unread { min-width: 32rpx; background: var(--feige-accent, #0a0a0a); color: var(--feige-accent-contrast, #fff); font-size: 20rpx; line-height: 32rpx; text-align: center; border-radius: 20rpx; padding: 0 8rpx; flex-shrink: 0; }
  &__more { text-align: center; color: var(--feige-text-secondary, #6f6f76); font-size: 24rpx; padding: 28rpx 0; }
  &__more--error { color: #d92d4b; }
}
</style>
