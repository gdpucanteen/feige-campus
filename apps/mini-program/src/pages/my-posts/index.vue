<template>
  <view class="my-posts">
    <CustomNavBar :title="t('我的帖子')" show-back />
    <!-- 骨架屏 -->
    <Skeleton v-if="loading" type="post-list" :count="5" :loading="true" />
    <!-- 空状态 -->
    <view v-else-if="postList.length === 0" class="my-posts__empty">
      <text>{{ t('暂无帖子') }}</text>
    </view>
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
import { ref } from 'vue'
import Taro, { useLoad, useReachBottom } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import PostCard, { type PostCardContent } from '@/components/PostCard.vue'
import { userApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const postList = ref<PostCardContent[]>([])
const loading = ref(true)
const page = ref(1)
const hasMore = ref(true)

useLoad(() => {
  loadData()
})

useReachBottom(() => {
  if (hasMore.value && !loading.value) {
    page.value++
    loadData(true)
  }
})

const loadData = async (isLoadMore = false) => {
  if (!isLoadMore) { page.value = 1; loading.value = true }
  try {
    const res = await userApi.getMyPosts({ page: page.value, pageSize: 10 })
    const records = (res?.list || []) as PostCardContent[]
    if (isLoadMore) {
      postList.value = [...postList.value, ...records]
    } else {
      postList.value = records
    }
    hasMore.value = records.length === 10
  } catch {
    if (!isLoadMore) postList.value = []
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}
</script>

<style lang="scss">
.my-posts {
  min-height: 100vh; background: #f5f5f5;
  &__list { padding: 24rpx; }
  &__empty {
    display: flex; justify-content: center; align-items: center;
    height: 60vh; color: #999; font-size: 28rpx;
  }
  &__nomore { text-align: center; padding: 24rpx; color: #ccc; font-size: 24rpx; }
}
</style>
