<template>
  <view class="content-detail">
    <CustomNavBar :title="t('帖子详情')" show-back transparent />
    <view v-if="loading" class="detail-loading"><text>加载中...</text></view>
    <view v-else-if="!content" class="detail-empty"><text>{{ t('帖子不存在或已被删除') }}</text></view>
    <scroll-view v-else scroll-y class="detail-scroll" @scrolltolower="loadMoreComments">
      <view class="author-bar">
        <image class="author-avatar" :src="content.headimgUrl || ''" mode="aspectFill" />
        <view class="author-info">
          <text class="author-name">{{ content.nickName }}</text>
          <text class="author-meta">{{ content.plateName }} · {{ content.place || t('未知') }}</text>
        </view>
        <text class="post-time">{{ content.createTime }}</text>
      </view>
      <text class="detail-title">{{ content.title }}</text>
      <view class="detail-content"><text>{{ content.contentText }}</text></view>
      <view v-if="images.length" class="detail-images">
        <image v-for="(url, i) in images" :key="i" class="detail-image" :src="url" mode="widthFix" lazy-load @tap="previewImage(images, url)" />
      </view>
      <view class="detail-stats">
        <text>阅读 {{ content.readNum }}</text>
        <text>点赞 {{ content.upNum }}</text>
        <text>评论 {{ content.commentNum }}</text>
      </view>
      <view class="comment-section">
        <text class="section-title">评论 ({{ content.commentNum }})</text>
        <view v-if="comments.length === 0" class="empty-comments"><text>暂无评论，快来发表第一条吧~</text></view>
        <view v-for="comment in comments" :key="comment.commentId" class="comment-item">
          <image class="comment-avatar" :src="comment.headimgUrl || ''" mode="aspectFill" />
          <view class="comment-body">
            <text class="comment-author">{{ comment.nickName }}</text>
            <text class="comment-text">{{ comment.commentText }}</text>
            <view class="comment-meta">
              <text class="comment-time">{{ comment.createTime }}</text>
              <text class="comment-like">❤ {{ comment.upNum }}</text>
            </view>
          </view>
        </view>
        <view v-if="hasMoreComments" class="load-more"><text>加载更多...</text></view>
      </view>
    </scroll-view>
    <view v-if="content" class="bottom-bar">
      <view class="bar-item" @tap="handleLike"><text>{{ liked ? '❤️' : '🤍' }} {{ content.upNum + likeDelta }}</text></view>
      <view class="bar-item"><text>💬 {{ content.commentNum }}</text></view>
      <view class="bar-item" @tap="handleCollect"><text>{{ collected ? '🔖' : '📑' }}</text></view>
      <view class="bar-item"><text>↗ 分享</text></view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi, commentApi } from '@/services/api'
import type { PageResult } from '@/services/api/core'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
// 帖子详情数据结构（匹配后端实际返回字段）
interface DetailContent {
  contentId: string
  title: string
  contentText: string
  contentUrl?: string
  headimgUrl?: string
  nickName?: string
  plateName?: string
  place?: string
  createTime?: string
  readNum?: number
  upNum: number
  commentNum: number
  isLiked?: boolean
  isCollected?: boolean
}

// 评论数据结构
interface DetailComment {
  commentId: string
  headimgUrl?: string
  nickName?: string
  commentText: string
  createTime?: string
  upNum: number
}

const loading = ref(true)
const content = ref<DetailContent | null>(null)
const comments = ref<DetailComment[]>([])
const commentPage = ref(1)
const hasMoreComments = ref(true)
const liked = ref(false)
const likeDelta = ref(0) // Bug#31修复: 追踪相对于初始状态的点赞变化量，防止已点赞时重复计数
const collected = ref(false)
const commentsLoading = ref(false)

const contentId = ref('')

const images = computed(() => {
  if (!content.value?.contentUrl) return []
  try {
    // 尝试 JSON 解析（与 PostCard 组件保持一致）
    const parsed = JSON.parse(content.value.contentUrl)
    return Array.isArray(parsed) ? parsed : [content.value.contentUrl]
  } catch {
    // 如果不是 JSON，按逗号分隔
    return content.value.contentUrl.split(',').filter(Boolean)
  }
})

useLoad((options) => {
  contentId.value = options?.id || ''
  loadData()
})

usePullDownRefresh(() => {
  // 修复: 下拉刷新应同时刷新帖子和评论
  commentPage.value = 1
  Promise.all([loadData(), loadComments()]).finally(() => Taro.stopPullDownRefresh())
})

const loadData = async () => {
  if (!contentId.value) return
  loading.value = true
  try {
    content.value = await contentApi.getDetail(contentId.value) as unknown as DetailContent
    // 修复Bug#57: 页面加载时从服务端获取点赞/收藏状态
    try { liked.value = await contentApi.checkLike(contentId.value) } catch { liked.value = false }
    try { collected.value = await contentApi.checkCollect(contentId.value) } catch { collected.value = false }
    await loadComments()
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false }
}

const loadComments = async () => {
  if (commentsLoading.value) return
  commentsLoading.value = true
  try {
    const res = await commentApi.getMain(contentId.value, commentPage.value, 20) as unknown as PageResult<DetailComment>
    comments.value = commentPage.value === 1 ? res.list : [...comments.value, ...res.list]
    hasMoreComments.value = res.hasMore
  } catch (e) { console.warn('加载评论失败', e) } finally { commentsLoading.value = false }
}

const loadMoreComments = () => { if (hasMoreComments.value && !commentsLoading.value) { commentPage.value++; loadComments() } }

const handleLike = async () => {
  try { await contentApi.like(contentId.value); liked.value = !liked.value; likeDelta.value += liked.value ? 1 : -1; Taro.vibrateShort({ type: 'light' }) }
  catch { Taro.showToast({ title: t('请先登录'), icon: 'none' }) }
}
// 修复Bug#56: handleCollect应调用后端API持久化收藏状态，而非仅切换本地状态
const handleCollect = async () => {
  try { await contentApi.collect(contentId.value); collected.value = !collected.value; Taro.vibrateShort({ type: 'medium' }) }
  catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
}
const previewImage = (urls: string[], current: string) => Taro.previewImage({ urls, current })
</script>

<style lang="scss">
.content-detail { min-height: 100vh; background: #fff; }
.detail-loading, .detail-empty { display: flex; align-items: center; justify-content: center; height: 60vh; color: #999; }
.detail-scroll { height: calc(100vh - 180rpx); }
.author-bar { display: flex; align-items: center; padding: 24rpx; }
.author-avatar { width: 72rpx; height: 72rpx; border-radius: 50%; }
.author-info { flex: 1; margin-left: 16rpx; display: flex; flex-direction: column; }
.author-name { font-size: 28rpx; font-weight: 600; }
.author-meta { font-size: 22rpx; color: #999; }
.post-time { font-size: 22rpx; color: #ccc; }
.detail-title { display: block; font-size: 36rpx; font-weight: 700; padding: 0 24rpx; }
.detail-content { padding: 16rpx 24rpx; font-size: 28rpx; color: #333; line-height: 1.8; }
.detail-images { padding: 0 24rpx; }
.detail-image { width: 100%; border-radius: 8rpx; margin-bottom: 12rpx; }
.detail-stats { display: flex; gap: 24rpx; padding: 16rpx 24rpx; font-size: 24rpx; color: #999; }
.comment-section { padding: 24rpx; }
.section-title { font-size: 30rpx; font-weight: 600; margin-bottom: 16rpx; display: block; }
.empty-comments { text-align: center; padding: 48rpx; color: #ccc; font-size: 26rpx; }
.comment-item { display: flex; padding: 16rpx 0; border-bottom: 1rpx solid #f5f5f5; }
.comment-avatar { width: 56rpx; height: 56rpx; border-radius: 50%; }
.comment-body { flex: 1; margin-left: 16rpx; }
.comment-author { font-size: 24rpx; font-weight: 600; }
.comment-text { display: block; font-size: 26rpx; color: #333; margin: 8rpx 0; }
.comment-meta { display: flex; gap: 24rpx; font-size: 22rpx; color: #999; }
.load-more { text-align: center; padding: 24rpx; font-size: 24rpx; color: #ccc; }
.bottom-bar { display: flex; height: 100rpx; border-top: 1rpx solid #f0f0f0; background: #fff; }
.bar-item { flex: 1; display: flex; align-items: center; justify-content: center; font-size: 26rpx; color: #666; }
</style>
