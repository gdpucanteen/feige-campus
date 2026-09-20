<template>
  <view class="my-posts">
    <CustomNavBar :title="t('我的帖子')" show-back />
    <!-- 骨架屏 -->
    <Skeleton v-if="loading" type="post-list" :count="5" :loading="true" />
    <!-- P1-15: 错误态（加载失败，可重试） -->
    <ErrorState v-else-if="loadError" :text="t('帖子加载失败')" :hint="t('请检查网络连接后重试')" :retry-text="t('重新加载')" @retry="handleRetry" />
    <!-- 空状态 -->
    <EmptyState v-else-if="postList.length === 0" type="post" :text="t('还没有发布过帖子')" :hint="t('去首页发布第一帖吧')" :action-text="t('去发帖')" @action="goPublish" />
    <!-- 帖子列表 -->
    <view v-else class="my-posts__list">
      <PostCard
        v-for="item in postList"
        :key="item.contentId"
        :content="item"
      />
      <view v-if="!hasMore" class="my-posts__nomore">
        <text>{{ t('没有更多了') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * T5.4 修复: my-posts 页面数据链路字段/接口错位
 *
 * 根因: userApi.getMyPosts 调用 /v1/content/my-posts（不存在的端点）
 * 修复: 改用 contentApi.getUserContents(userId) → /v1/content/user/{userId}
 * 字段映射: 后端 Content 实体字段 → PostCardContent
 *   contentId → contentId
 *   title → title
 *   contentText → contentText
 *   contentUrl → contentUrl (JSON string)
 *   upNum → upNum
 *   commentNum → commentNum
 *   forwardNum → forwardNum
 */
import { ref } from 'vue'
import Taro, { useLoad, useReachBottom } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import EmptyState from '@/components/EmptyState.vue'
import ErrorState from '@/components/ErrorState.vue'
import PostCard, { type PostCardContent } from '@/components/PostCard.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const authStore = useAuthStore()
const postList = ref<PostCardContent[]>([])
const loading = ref(true)
// P1-15: 首屏加载失败态（内联 ErrorState + 重试，替代纯 toast）
const loadError = ref(false)
const page = ref(1)
const hasMore = ref(true)

useLoad(() => {
  loadData()
})

useReachBottom(() => {
  // BUG-23修复: 加载更多使用独立的在途锁（loading 仅在首页加载时置位），
  // 防止上一次分页请求在途时再次触底并发发出跳页请求
  if (hasMore.value && !loading.value && !loadMoreLoading.value) {
    page.value++
    loadData(true)
  }
})

/** 将后端 Content 实体映射为 PostCardContent */
const mapContent = (raw: Record<string, unknown>): PostCardContent => {
  return {
    contentId: String(raw.contentId ?? raw.id ?? ''),
    userId: raw.userId as string | undefined,
    title: String(raw.title ?? ''),
    contentText: String(raw.contentText ?? raw.text ?? ''),
    contentUrl: raw.contentUrl as string | string[] | undefined,
    coverUrl: raw.coverUrl as string | undefined,
    headimgUrl: raw.headimgUrl as string | undefined,
    nickName: raw.nickName as string | undefined,
    plateName: raw.plateName as string | undefined,
    upNum: Number(raw.upNum ?? 0),
    commentNum: Number(raw.commentNum ?? 0),
    forwardNum: Number(raw.forwardNum ?? 0),
    // BUG-7修复: 后端 Content 实体字段为 liked/collected（无 isLiked/isCollected）
    liked: Boolean(raw.liked),
    collected: Boolean(raw.collected),
  }
}

// BUG-23修复: 加载更多在途标记
const loadMoreLoading = ref(false)

const loadData = async (isLoadMore = false) => {
  const userId = authStore.user?.id
  if (!userId) {
    Taro.showToast({ title: t('请先登录'), icon: 'none' })
    loading.value = false
    return
  }
  if (!isLoadMore) { page.value = 1; loading.value = true; loadError.value = false } else { loadMoreLoading.value = true }
  try {
    // T5.4: 使用 /v1/content/user/{userId} 端点替代不存在的 /v1/content/my-posts
    const res = await contentApi.getUserContents(userId, {
      page: page.value,
      pageSize: 10,
    }) as { list: Record<string, unknown>[]; hasMore: boolean }
    const records = (res?.list || []).map(mapContent)
    if (isLoadMore) {
      postList.value = [...postList.value, ...records]
    } else {
      postList.value = records
    }
    hasMore.value = records.length === 10
  } catch {
    // BUG-23修复: 加载更多失败时回退页码，防止此后永远缺那一页数据
    if (isLoadMore && page.value > 1) page.value--
    if (!isLoadMore) { postList.value = []; loadError.value = true }
    else Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
    loadMoreLoading.value = false
  }
}

// P1-15: 错误态重试
const handleRetry = () => { loadData() }

// P1-15: 空态引导
const goPublish = () => Taro.navigateTo({ url: '/pages/publish/index' })
</script>

<style lang="scss">
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.my-posts {
  min-height: 100vh; background: var(--bg-primary);
  &__list { padding: 24rpx; }
  &__nomore { text-align: center; padding: 24rpx; color: var(--text-disabled); font-size: var(--fs-24); }
}
</style>
