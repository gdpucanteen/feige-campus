<template>
  <view class="my-follow">
    <CustomNavBar :title="t('我的关注')" show-back />
    <!-- AL1: 搜索栏 -->
    <view class="my-follow__search">
      <text class="my-follow__search-icon">🔍</text>
      <input v-model="searchKey" class="my-follow__search-input" :placeholder="t('搜索关注的人...')" />
    </view>
    <!-- 骨架屏 -->
    <Skeleton v-if="loading" type="default" :count="6" :loading="true" />
    <!-- 空状态 -->
    <view v-else-if="followList.length === 0" class="my-follow__empty">
      <text>{{ t('暂无关注') }}</text>
    </view>
    <!-- 关注列表 -->
    <view v-else class="my-follow__list">
      <view
        v-for="item in filteredList"
        :key="item.userId"
        class="my-follow__item"
      >
        <view class="my-follow__user" @tap="goUserHome(item.userId)">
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
  if (!isLoadMore) { page.value = 1; loading.value = true } else { loadMoreLoading.value = true }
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
    if (!isLoadMore) followList.value = []
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
    loadMoreLoading.value = false
  }
}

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
.my-follow {
  min-height: 100vh; background: #f5f5f5;

  &__list { padding: 16rpx 24rpx; }

  /* AL1: 搜索栏 */
  &__search { display: flex; align-items: center; gap: 8rpx; margin: 16rpx 24rpx; height: 64rpx; background: #fff; border-radius: 32rpx; padding: 0 24rpx; }
  &__search-icon { font-size: 28rpx; }
  &__search-input { flex: 1; font-size: 26rpx; }

  /* AL1: 互关标记 */
  &__name-row { display: flex; align-items: center; gap: 8rpx; }
  &__mutual { font-size: 18rpx; color: #4f46e5; background: #eef2ff; padding: 2rpx 8rpx; border-radius: 4rpx; }

  &__item {
    display: flex; align-items: center; justify-content: space-between;
    padding: 24rpx; background: #fff; border-radius: 16rpx; margin-bottom: 12rpx;
  }

  &__user { display: flex; align-items: center; flex: 1; min-width: 0; }

  &__avatar {
    width: 80rpx; height: 80rpx; border-radius: 50%; flex-shrink: 0;
    &--placeholder {
      background: #4f46e5; color: #fff;
      display: flex; align-items: center; justify-content: center;
      font-size: 32rpx;
    }
  }

  &__info { flex: 1; margin-left: 20rpx; display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
  &__name { font-size: 30rpx; font-weight: 500; color: #333; }
  &__intro { font-size: 24rpx; color: #999; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

  &__btn {
    font-size: 24rpx; padding: 12rpx 24rpx; border-radius: 24rpx;
    background: #f5f5f5; color: #666; border: none; line-height: 1.5;
    flex-shrink: 0; margin-left: 16rpx;
  }

  &__empty {
    display: flex; justify-content: center; align-items: center;
    height: 50vh; color: #999; font-size: 28rpx;
  }

  &__nomore { text-align: center; padding: 24rpx; color: #ccc; font-size: 24rpx; }
}

@media (prefers-color-scheme: dark) {
  .my-follow {
    background: #121212;
    &__item { background: #1e1e1e; }
    &__name { color: #f5f5f5; }
    &__btn { background: #333; color: #aaa; }
  }
}
</style>
