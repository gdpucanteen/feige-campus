<template>
  <view class="v2-dm-list">
    <view v-if="state === 'loading'" class="v2-dm-list__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-dm-list__phase v2-dm-list__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-dm-list__retry" @tap="load">重试</button>
    </view>

    <view v-else-if="state === 'empty'" class="v2-dm-list__phase">暂无私信会话</view>

    <view v-else class="v2-dm-list__list">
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
import Taro from '@tarojs/taro'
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

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  moreError.value = ''
  pager = listDmConversationsPager({ limit: 50 })
  try {
    const page = await pager.next()
    conversations.value = page?.items ?? []
    hasMore.value = page?.hasMore ?? false
    state.value = conversations.value.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause, '会话加载失败')
    state.value = 'error'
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
</script>

<style lang="scss">
.v2-dm-list {
  min-height: 100vh;
  background: #f5f6fa;

  &__phase { padding: 160rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__list { background: #fff; }
  &__item {
    display: flex;
    gap: 20rpx;
    padding: 24rpx;
    border-bottom: 2rpx solid #f2f3f5;
  }
  &__avatar {
    width: 88rpx;
    height: 88rpx;
    border-radius: 50%;
    background: #eef0ff;
    color: #4f46e5;
    font-size: 32rpx;
    font-weight: 600;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }
  &__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
  &__row { display: flex; align-items: center; gap: 16rpx; }
  &__peer { font-size: 30rpx; color: #1d2129; font-weight: 600; }
  &__time { margin-left: auto; font-size: 22rpx; color: #c9cdd4; }
  &__preview {
    flex: 1;
    font-size: 26rpx;
    color: #86909c;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  &__unread {
    background: #f53f3f;
    color: #fff;
    font-size: 20rpx;
    border-radius: 20rpx;
    padding: 2rpx 12rpx;
    flex-shrink: 0;
  }
  &__more { text-align: center; color: #86909c; font-size: 24rpx; padding: 24rpx 0; }
}
</style>
