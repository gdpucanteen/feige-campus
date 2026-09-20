<template>
  <view class="v2-detail">
    <view v-if="state === 'loading'" class="v2-detail__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-detail__phase v2-detail__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-detail__retry" @tap="load">重试</button>
    </view>

    <!-- 服务端访问策略拒绝（accessGranted=false 占位返回）：不猜内容，只给认证引导 -->
    <view v-else-if="restricted" class="v2-detail__phase">
      <text class="v2-detail__restricted">{{ restrictedText }}</text>
      <text v-if="content?.excerpt" class="v2-detail__excerpt">{{ content.excerpt }}</text>
      <button class="v2-detail__retry" @tap="goVerify">去完成学生认证</button>
    </view>

    <view v-else-if="state === 'empty'" class="v2-detail__phase">内容不存在或已删除</view>

    <view v-else class="v2-detail__panel">
      <view class="v2-detail__main">
        <text v-if="content?.title" class="v2-detail__title">{{ content?.title }}</text>
        <view class="v2-detail__meta">
          <text>{{ content?.author?.handle ?? '匿名' }}</text>
          <text>{{ createdAtText }}</text>
        </view>
        <text class="v2-detail__body">{{ content?.body }}</text>
        <view class="v2-detail__stats">
          <text>赞 {{ content?.stats?.reactionCount ?? 0 }}</text>
          <text>评 {{ content?.stats?.commentCount ?? 0 }}</text>
          <text>转 {{ content?.stats?.repostCount ?? 0 }}</text>
        </view>
      </view>

      <view class="v2-detail__comments">
        <text class="v2-detail__section">评论</text>
        <view v-if="comments.length === 0" class="v2-detail__empty">还没有评论</view>
        <view v-for="comment in comments" :key="comment.id" class="v2-detail__comment">
          <text class="v2-detail__comment-author">{{ comment.author?.handle ?? '匿名' }}</text>
          <text class="v2-detail__comment-body">{{ comment.body }}</text>
        </view>
        <button
          v-if="hasMoreComments"
          class="v2-detail__more"
          :disabled="state === 'submitting'"
          @tap="loadMoreComments"
        >{{ state === 'submitting' ? '加载中…' : '加载更多评论' }}</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：内容详情。
 * 访问策略：服务端对未认证学生返回占位（accessGranted=false）或 403 学生认证家族错误码，
 * 两种情况都渲染"完成学生认证后可查看"，绝不展示受限正文。
 */
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { CONTENT_PATHS, getContent, listComments } from '../../services/api/content'
import type { Comment, Content } from '../../services/api/content'
import { errorTextOf, formatDateTime, STUDENT_VERIFY_GUIDE_TEXT, type PagePhase } from '../shared/page-utils'

const state = ref<PagePhase>('loading')
const errorText = ref('')
const content = ref<Content | null>(null)
const restricted = ref(false)
const restrictedText = ref(STUDENT_VERIFY_GUIDE_TEXT)
const comments = ref<Comment[]>([])
const nextCursor = ref<string | null>(null)
const hasMoreComments = ref(false)

const contentId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.id ?? ''
})

const createdAtText = computed(() => formatDateTime(content.value?.createdAt))

async function load(): Promise<void> {
  if (!contentId.value) {
    state.value = 'empty'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  restricted.value = false
  try {
    const loaded = await getContent(contentId.value)
    content.value = loaded
    // 契约：命中访问策略时服务端不下发正文，只下发 excerpt 占位
    if (loaded.accessGranted === false || (!loaded.body && loaded.excerpt)) {
      restricted.value = true
      restrictedText.value = STUDENT_VERIFY_GUIDE_TEXT
      state.value = 'success'
      return
    }
    state.value = 'success'
    await loadComments()
  } catch (cause) {
    errorText.value = errorTextOf(cause, '内容加载失败')
    state.value = 'error'
  }
}

async function loadComments(): Promise<void> {
  const page = await listComments(contentId.value, { limit: 20 })
  comments.value = page.items
  nextCursor.value = page.nextCursor
  hasMoreComments.value = page.hasMore && page.nextCursor !== null
}

async function loadMoreComments(): Promise<void> {
  if (!nextCursor.value || state.value === 'submitting') return
  state.value = 'submitting'
  try {
    const page = await listComments(contentId.value, { limit: 20, cursor: nextCursor.value })
    comments.value = [...comments.value, ...page.items]
    nextCursor.value = page.nextCursor
    hasMoreComments.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    errorText.value = errorTextOf(cause, '评论加载失败')
  } finally {
    state.value = 'success'
  }
}

function goVerify(): void {
  void Taro.navigateTo?.({ url: '/v2/pages/auth/index' })
}

defineExpose({
  state,
  errorText,
  content,
  restricted,
  restrictedText,
  comments,
  hasMoreComments,
  load,
  loadMoreComments,
  CONTENT_PATHS,
})

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-detail {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase { padding: 120rpx 0; text-align: center; color: #666; display: flex; flex-direction: column; gap: 24rpx; align-items: center;
    &--error { color: #d03050; } }
  &__restricted { font-size: 32rpx; color: #1f2329; font-weight: 600; }
  &__excerpt { font-size: 26rpx; color: #8f959e; }
  &__panel { display: flex; flex-direction: column; gap: 24rpx; }
  &__main {
    background: #fff; border-radius: 16rpx; padding: 32rpx;
    display: flex; flex-direction: column; gap: 16rpx;
  }
  &__title { font-size: 36rpx; font-weight: 700; color: #1f2329; }
  &__meta { display: flex; gap: 24rpx; font-size: 24rpx; color: #8f959e; }
  &__body { font-size: 30rpx; color: #1f2329; line-height: 1.6; white-space: pre-wrap; }
  &__stats { display: flex; gap: 32rpx; font-size: 24rpx; color: #646a73; }
  &__comments { background: #fff; border-radius: 16rpx; padding: 32rpx; display: flex; flex-direction: column; gap: 16rpx; }
  &__section { font-size: 30rpx; font-weight: 600; color: #1f2329; }
  &__empty { font-size: 26rpx; color: #8f959e; text-align: center; padding: 24rpx 0; }
  &__comment { display: flex; flex-direction: column; gap: 8rpx; border-bottom: 2rpx solid #f0f1f5; padding-bottom: 16rpx; }
  &__comment-author { font-size: 24rpx; color: #4f46e5; }
  &__comment-body { font-size: 28rpx; color: #1f2329; }
  &__more { background: #fff; color: #4f46e5; font-size: 26rpx; }
  &__retry { margin: 0 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
}
</style>
