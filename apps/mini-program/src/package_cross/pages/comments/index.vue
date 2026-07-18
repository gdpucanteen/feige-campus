<template>
  <view class="comments-page">
    <CustomNavBar title="评论" show-back />

    <scroll-view scroll-y class="comments-page__list" @scrolltolower="loadMore">
      <view v-if="loading && commentList.length === 0" class="comments-page__loading">加载中...</view>
      <view v-if="!loading && commentList.length === 0" class="comments-page__empty">暂无评论，快来抢沙发~</view>

      <view v-for="(comment, i) in commentList" :key="i" class="comments-page__item">
        <image class="comments-page__avatar" :src="comment.headimgUrl || ''" mode="aspectFill" />
        <view class="comments-page__item-body">
          <view class="comments-page__item-header">
            <text class="comments-page__item-name">{{ comment.nickName || '匿名' }}</text>
            <text class="comments-page__item-school">{{ comment.schoolName }}</text>
          </view>
          <text class="comments-page__item-text">{{ comment.commentText }}</text>
          <view class="comments-page__item-meta">
            <text class="comments-page__item-time">{{ comment.createTime }}</text>
            <view class="comments-page__item-actions">
              <text @tap="toggleCommentLike(comment)">👍 {{ comment.likeNum || 0 }}</text>
              <text @tap="reply(comment)">回复</text>
            </view>
          </view>
          <!-- 子回复 -->
          <view v-if="comment.replies && comment.replies.length > 0" class="comments-page__replies">
            <view v-for="(reply, ri) in comment.replies" :key="ri" class="comments-page__reply">
              <text class="comments-page__reply-name">{{ reply.nickName }}</text>
              <text v-if="reply.toNickName" class="comments-page__reply-to"> 回复 </text>
              <text v-if="reply.toNickName" class="comments-page__reply-name">{{ reply.toNickName }}</text>
              <text class="comments-page__reply-text">：{{ reply.commentText }}</text>
            </view>
          </view>
        </view>
      </view>

      <view v-if="loading && commentList.length > 0" class="comments-page__more">加载中...</view>
      <view v-if="!loading && !hasMore && commentList.length > 0" class="comments-page__end">没有更多了</view>
    </scroll-view>

    <!-- 底部输入 -->
    <view class="comments-page__input-bar">
      <input class="comments-page__input" v-model="inputText" :placeholder="placeholder" confirm-type="send" @confirm="sendComment" />
      <view class="comments-page__send-btn" @tap="sendComment">发送</view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'

const contentId = ref('')
const loading = ref(false)
const hasMore = ref(true)
const page = ref(1)
const inputText = ref('')
const replyTo = ref<any>(null)
const commentList = ref<any[]>([])

const placeholder = computed(() => replyTo.value ? `回复 ${replyTo.value.nickName}` : '写评论...')

useLoad((options) => {
  contentId.value = options?.id || ''
  if (!contentId.value) {
    Taro.showToast({ title: '参数错误', icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 1000)
    return
  }
  loadComments()
})

const loadComments = async (isLoadMore = false) => {
  if (loading.value) return
  if (!isLoadMore) { page.value = 1 }
  loading.value = true
  try {
    const res = await contentApi.comments(Number(contentId.value), { page: page.value, pageSize: 20 } as Record<string, string | number | boolean | undefined>)
    const items = Array.isArray(res) ? res : (res?.list || [])
    if (isLoadMore) {
      commentList.value = [...commentList.value, ...items]
    } else {
      commentList.value = items
    }
    hasMore.value = items.length >= 20
  } catch (e: any) {
    Taro.showToast({ title: e?.message || '加载失败', icon: 'none' })
  } finally {
    loading.value = false
  }
}

const loadMore = () => {
  if (hasMore.value && !loading.value) {
    page.value++
    loadComments(true)
  }
}

const reply = (comment: any) => {
  replyTo.value = comment
}

const sendComment = async () => {
  if (!inputText.value) { Taro.showToast({ title: '请输入评论', icon: 'none' }); return }
  try {
    await contentApi.comment(Number(contentId.value), {
      commentText: inputText.value,
      parentId: replyTo.value?.commentId,
    } as Record<string, string | number | boolean | undefined>)
    inputText.value = ''
    replyTo.value = null
    Taro.showToast({ title: '评论成功', icon: 'success' })
    loadComments()
  } catch (e: any) {
    Taro.showToast({ title: e?.message || '评论失败', icon: 'none' })
  }
}

const toggleCommentLike = async (comment: any) => {
  try {
    await contentApi.likeComment(comment.commentId)
    comment.isLike = !comment.isLike
    comment.likeNum = (comment.likeNum || 0) + (comment.isLike ? 1 : -1)
  } catch (e) { console.warn('加载评论失败', e) }
}
</script>

<style lang="scss">
.comments-page { min-height: 100vh; background: #f5f5f5; }
.comments-page__list { height: calc(100vh - 120rpx); }
.comments-page__loading, .comments-page__empty { text-align: center; padding: 80rpx; color: #999; font-size: 28rpx; }
.comments-page__more, .comments-page__end { text-align: center; padding: 24rpx; color: #ccc; font-size: 24rpx; }
.comments-page__item { display: flex; background: #fff; padding: 24rpx; margin: 0 16rpx 8rpx; border-radius: 12rpx; }
.comments-page__avatar { width: 64rpx; height: 64rpx; border-radius: 50%; background: #eee; flex-shrink: 0; }
.comments-page__item-body { flex: 1; margin-left: 16rpx; }
.comments-page__item-header { display: flex; align-items: center; gap: 12rpx; margin-bottom: 8rpx; }
.comments-page__item-name { font-size: 28rpx; font-weight: 600; color: #333; }
.comments-page__item-school { font-size: 22rpx; color: #4f46e5; background: #eef2ff; padding: 2rpx 8rpx; border-radius: 6rpx; }
.comments-page__item-text { font-size: 28rpx; color: #333; line-height: 1.6; display: block; }
.comments-page__item-meta { display: flex; justify-content: space-between; align-items: center; margin-top: 12rpx; }
.comments-page__item-time { font-size: 22rpx; color: #999; }
.comments-page__item-actions { display: flex; gap: 24rpx; font-size: 24rpx; color: #666; }
.comments-page__replies { background: #f9f9f9; border-radius: 12rpx; padding: 16rpx; margin-top: 12rpx; }
.comments-page__reply { font-size: 26rpx; color: #666; margin-bottom: 8rpx; }
.comments-page__reply-name { color: #4f46e5; font-weight: 500; }
.comments-page__reply-to { color: #999; }
.comments-page__reply-text { color: #333; }
.comments-page__input-bar { position: fixed; bottom: 0; left: 0; right: 0; display: flex; align-items: center; gap: 16rpx; padding: 16rpx 24rpx; background: #fff; box-shadow: 0 -4rpx 16rpx rgba(0,0,0,0.06); }
.comments-page__input { flex: 1; height: 72rpx; background: #f5f5f5; border-radius: 36rpx; padding: 0 32rpx; font-size: 28rpx; }
.comments-page__send-btn { background: #4f46e5; color: #fff; padding: 16rpx 32rpx; border-radius: 36rpx; font-size: 28rpx; font-weight: 600; }
</style>
