<template>
  <view class="topic-detail">
    <CustomNavBar :title="t('话题')" show-back transparent />

    <!-- 话题头部 -->
    <view class="topic-detail__header">
      <view class="topic-detail__info">
        <text class="topic-detail__name">#{{ topic.name || topicName }}</text>
        <text class="topic-detail__desc">{{ topic.description || t('看看大家都在聊什么') }}</text>
        <view class="topic-detail__meta">
          <text>{{ topic.postCount || 0 }} {{ t('篇帖子') }}</text>
          <text>{{ topic.subscribeCount || 0 }} {{ t('人订阅') }}</text>
        </view>
      </view>
      <view
        :class="['topic-detail__subscribe', { 'topic-detail__subscribe--active': subscribed }]"
        class="t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="handleToggleSubscribe">{{ subscribed ? t('已订阅') : t('+ 订阅') }}</view>
    </view>

    <!-- 话题内 feed -->
    <view class="topic-detail__feed-head">
      <text class="topic-detail__feed-title">{{ t('话题内容') }}</text>
    </view>
    <view v-if="loading && posts.length === 0" class="topic-detail__loading">
      <Skeleton :loading="true" type="post-list" :count="3" />
    </view>
    <view v-else-if="posts.length === 0" class="topic-detail__empty">
      <view class="medal medal--accent"><view class="fi fi--xl fi-label" /></view>
      <text class="topic-detail__empty-text">{{ t('这个话题还没有内容，来发第一帖吧~') }}</text>
    </view>
    <view v-else class="topic-detail__list">
      <PostCard v-for="post in posts" :key="post.contentId" :content="post" />
      <view v-if="!hasMore" class="topic-detail__end"><text>{{ t('没有更多了') }}</text></view>
      <view v-else class="topic-detail__load-more t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="loadMore">
        <text>{{ loading ? t('加载中...') : t('加载更多') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import PostCard from '@/components/PostCard.vue'
import Skeleton from '@/components/Skeleton.vue'
import { contentApi } from '@/services/api'
import type { PostCardContent } from '@/components/PostCard.vue'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

interface TopicInfo {
  id?: string | number
  name?: string
  description?: string
  postCount?: number
  subscribeCount?: number
}

const topic = ref<TopicInfo>({})
const topicName = ref('')
const subscribed = ref(false)
const posts = ref<PostCardContent[]>([])
const page = ref(1)
const pageSize = 10
const hasMore = ref(true)
const loading = ref(false)
let requestSeq = 0

useLoad(async (options) => {
  topicName.value = decodeURIComponent(options?.name || '')
  if (!topicName.value) {
    Taro.showToast({ title: t('话题不存在'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 800)
    return
  }
  loadTopicInfo()
  loadPosts()
})

usePullDownRefresh(() => {
  // BUG-39修复: 刷新前重置页码（原实现用当前 page.value，翻到第 N 页后下拉
  // 会把列表整体替换为第 N 页数据，丢失前几页）
  page.value = 1
  Promise.all([loadTopicInfo(), loadPosts()]).finally(() => Taro.stopPullDownRefresh())
})

const loadTopicInfo = async () => {
  try {
    // by-name 接口幂等返回话题详情
    const res = await contentApi.getTopicByName(topicName.value) as unknown as TopicInfo
    if (res) {
      topic.value = res
      if (auth.isAuthenticated && res.id !== null && res.id !== undefined) {
        try {
          subscribed.value = await contentApi.isTopicSubscribed(String(res.id))
        } catch { /* ignore */ }
      }
    }
  } catch { /* 头部失败不阻塞 feed */ }
}

const loadPosts = async () => {
  const seq = ++requestSeq
  loading.value = true
  try {
    const res = await contentApi.searchByTopic(topicName.value, page.value, pageSize) as unknown as { list?: PostCardContent[]; hasMore?: boolean }
    if (seq !== requestSeq) return
    const list = res?.list || []
    posts.value = page.value === 1 ? list : [...posts.value, ...list]
    hasMore.value = !!res?.hasMore
  } catch {
    if (page.value > 1) page.value--
    if (seq === requestSeq) Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    if (seq === requestSeq) loading.value = false
  }
}

const loadMore = () => {
  if (hasMore.value && !loading.value) {
    page.value++
    loadPosts()
  }
}

const handleToggleSubscribe = async () => {
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  const topicId = topic.value.id !== null && topic.value.id !== undefined ? String(topic.value.id) : ''
  if (!topicId) { Taro.showToast({ title: t('操作失败'), icon: 'none' }); return }
  try {
    const now = await contentApi.toggleSubscribeTopic(topicId)
    subscribed.value = !!now
    if (topic.value.subscribeCount !== null && topic.value.subscribeCount !== undefined) {
      topic.value.subscribeCount += subscribed.value ? 1 : -1
    }
    Taro.showToast({ title: subscribed.value ? t('订阅成功') : t('已取消订阅'), icon: 'none', duration: 800 })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}
</script>

<style lang="scss">
.topic-detail { min-height: 100vh; background: var(--bg-primary); padding-bottom: 40rpx; }

.topic-detail__header {
  display: flex; align-items: center;
  padding: 48rpx 32rpx 36rpx;
  background: linear-gradient(135deg, var(--accent), var(--secondary));
}
.topic-detail__info { flex: 1; display: flex; flex-direction: column; gap: 10rpx; }
.topic-detail__name { font-size: var(--fs-38); font-weight: 700; color: #fff; }
.topic-detail__desc {
  font-size: var(--fs-24); color: rgba(255,255,255,0.85);
  overflow: hidden; text-overflow: ellipsis; display: -webkit-box;
  -webkit-box-orient: vertical; -webkit-line-clamp: 2;
}
.topic-detail__meta { display: flex; gap: 24rpx; font-size: var(--fs-22); color: rgba(255,255,255,0.75); }
.topic-detail__subscribe {
  flex-shrink: 0;
  padding: 12rpx 32rpx; border-radius: 36rpx;
  background: var(--bg-card); color: var(--accent); font-size: var(--fs-26); font-weight: 600;
  &--active { background: rgba(255,255,255,0.25); color: #fff; }
}

.topic-detail__feed-head { padding: 24rpx 32rpx 8rpx; }
.topic-detail__feed-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }

.topic-detail__loading, .topic-detail__empty {
  display: flex; flex-direction: column; align-items: center;
  padding: 120rpx 0;
}
.topic-detail__empty-text { font-size: var(--fs-26); color: var(--text-tertiary); margin-top: 16rpx; }
.topic-detail__list { padding: 16rpx; }
.topic-detail__end { text-align: center; padding: 24rpx; font-size: var(--fs-24); color: var(--text-disabled); }
.topic-detail__load-more { text-align: center; padding: 24rpx; font-size: var(--fs-26); color: var(--accent); }

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
