<template>
  <view class="my-follow">
    <CustomNavBar :title="t('我的关注')" show-back />
    <!-- AL1: 搜索栏 -->
    <view class="my-follow__search">
      <view class="my-follow__search-icon fi fi--md fi-search" />
      <input v-model="searchKey" class="my-follow__search-input" :placeholder="t('搜索关注的人...')" />
    </view>
    <!-- 骨架屏 -->
    <Skeleton v-if="loading" type="user-list" :count="6" :loading="true" />
    <!-- P1-15: 错误态（加载失败，可重试） -->
    <ErrorState v-else-if="loadError" :text="t('关注列表加载失败')" :hint="t('请检查网络连接后重试')" :retry-text="t('重新加载')" @retry="handleRetry" />
    <!-- 空状态 -->
    <EmptyState v-else-if="followList.length === 0" type="follow" :text="t('还没有关注任何人')" :hint="t('去帖子广场看看感兴趣的同学吧')" />
    <!-- 关注列表 -->
    <view v-else class="my-follow__list">
      <view
        v-for="item in filteredList"
        :key="item.userId"
        class="my-follow__item"
      >
        <view class="my-follow__user t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goUserHome(item.userId)">
          <image
            v-if="item.headimgUrl"
            class="my-follow__avatar"
            :src="item.headimgUrl"
            mode="aspectFill"
            lazy-load
          />
          <view v-else class="my-follow__avatar my-follow__avatar--placeholder">
            <text>{{ (item.nickName || t('肥'))[0] }}</text>
          </view>
          <view class="my-follow__info">
            <view class="my-follow__name-row">
              <text class="my-follow__name">{{ item.nickName || t('校园用户') }}</text>
              <!-- AL1: 互关标记 -->
              <text v-if="item.mutualFollow" class="my-follow__mutual">{{ t('互关') }}</text>
            </view>
            <text class="my-follow__intro">{{ item.introduction || t('暂无简介') }}</text>
          </view>
        </view>
        <button
          class="my-follow__btn"
          @tap="handleUnfollow(item)"
        >{{ t('取消关注') }}</button>
      </view>
      <view v-if="!hasMore && followList.length > 0" class="my-follow__nomore">
        <text>{{ t('没有更多了') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, useReachBottom } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import EmptyState from '@/components/EmptyState.vue'
import ErrorState from '@/components/ErrorState.vue'
import { userApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
interface FollowItem {
  userId: string
  nickName?: string
  headimgUrl?: string
  introduction?: string
  mutualFollow?: boolean
}

const followList = ref<FollowItem[]>([])
const loading = ref(true)
// P1-15: 首屏加载失败态（内联 ErrorState + 重试，替代纯 toast）
const loadError = ref(false)
const page = ref(1)
const hasMore = ref(true)
const searchKey = ref('')

// AL1: 搜索过滤
const filteredList = computed(() => {
  if (!searchKey.value.trim()) return followList.value
  const key = searchKey.value.toLowerCase()
  return followList.value.filter(item =>
    (item.nickName || '').toLowerCase().includes(key) ||
    (item.introduction || '').toLowerCase().includes(key)
  )
})

useLoad(() => {
  loadData()
})

useReachBottom(() => {
  // BUG-23修复: 加载更多使用独立的在途锁，防止并发跳页
  if (hasMore.value && !loading.value && !loadMoreLoading.value) {
    page.value++
    loadData(true)
  }
})

// BUG-23修复: 加载更多在途标记
const loadMoreLoading = ref(false)

const loadData = async (isLoadMore = false) => {
  if (!isLoadMore) { page.value = 1; loading.value = true; loadError.value = false } else { loadMoreLoading.value = true }
  try {
    const res = await userApi.getFollowing(auth.user?.id || '', page.value, 20)
    const records = (res?.list || []) as FollowItem[]
    if (isLoadMore) {
      followList.value = [...followList.value, ...records]
    } else {
      followList.value = records
    }
    hasMore.value = records.length === 20
  } catch {
    // BUG-23修复: 加载更多失败时回退页码
    if (isLoadMore && page.value > 1) page.value--
    if (!isLoadMore) { followList.value = []; loadError.value = true }
    else Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
    loadMoreLoading.value = false
  }
}

// P1-15: 错误态重试
const handleRetry = () => { loadData() }

const handleUnfollow = (item: FollowItem) => {
  Taro.showModal({
    title: t('提示'), content: `确定取消关注 ${item.nickName || t('该用户')} 吗？`,
    success: async (res) => {
      if (res.confirm) {
        try {
          await userApi.unfollow(item.userId)
          followList.value = followList.value.filter(f => f.userId !== item.userId)
          Taro.showToast({ title: t('已取消关注'), icon: 'none', duration: 800 })
        } catch {
          Taro.showToast({ title: t('操作失败'), icon: 'none' })
        }
      }
    }
  })
}

const goUserHome = (userId: string) => {
  Taro.navigateTo({ url: `/pages/user-home/index?userId=${userId}` })
}
</script>

<style lang="scss">
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.my-follow {
  min-height: 100vh; background: var(--bg-primary);

  &__list { padding: 16rpx 24rpx; }

  /* AL1: 搜索栏 */
  &__search { display: flex; align-items: center; gap: 8rpx; margin: 16rpx 24rpx; height: 64rpx; background: var(--bg-card); border-radius: var(--radius-full); padding: 0 24rpx; }
  &__search-icon { font-size: var(--fs-28); }
  &__search-input { flex: 1; font-size: var(--fs-26); color: var(--text-primary); }

  /* AL1: 互关标记 */
  &__name-row { display: flex; align-items: center; gap: 8rpx; }
  &__mutual { font-size: var(--fs-18); color: var(--accent); background: var(--accent-bg); padding: 2rpx 8rpx; border-radius: var(--radius-xs); }

  &__item {
    display: flex; align-items: center; justify-content: space-between;
    padding: 24rpx; background: var(--bg-card); border-radius: var(--radius-lg); margin-bottom: 12rpx;
  }

  &__user { display: flex; align-items: center; flex: 1; min-width: 0; }

  &__avatar {
    width: 80rpx; height: 80rpx; border-radius: 50%; flex-shrink: 0;
    &--placeholder {
      background: var(--accent); color: var(--accent-contrast);
      display: flex; align-items: center; justify-content: center;
      font-size: var(--fs-32);
    }
  }

  &__info { flex: 1; margin-left: 20rpx; display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
  &__name { font-size: var(--fs-30); font-weight: 500; color: var(--text-primary); }
  &__intro { font-size: var(--fs-24); color: var(--text-tertiary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

  &__btn {
    font-size: var(--fs-24); padding: 12rpx 24rpx; border-radius: var(--radius-full);
    background: var(--bg-hover); color: var(--text-secondary); border: none; line-height: 1.5;
    flex-shrink: 0; margin-left: 16rpx;
  }

  &__nomore { text-align: center; padding: 24rpx; color: var(--text-disabled); font-size: var(--fs-24); }
}
</style>
