<template>
  <view class="my-fans">
    <CustomNavBar :title="t('我的粉丝')" show-back />
    <!-- 禁止关注开关 -->
    <view class="my-fans__switch-row">
      <text class="my-fans__switch-label">{{ t('禁止其他人关注我') }}</text>
      <switch
        :checked="banFollow"
        color="#4F46E5"
        @change="handleBanFollowChange"
      />
    </view>
    <!-- 骨架屏 -->
    <Skeleton v-if="loading" type="default" :count="6" :loading="true" />
    <!-- 空状态 -->
    <view v-else-if="fansList.length === 0" class="my-fans__empty">
      <text>{{ t('暂无粉丝') }}</text>
    </view>
    <!-- 粉丝列表 -->
    <view v-else class="my-fans__list">
      <view
        v-for="item in fansList"
        :key="item.userId"
        class="my-fans__item"
        @tap="goUserHome(item.userId)"
      >
        <image
          v-if="item.headimgUrl"
          class="my-fans__avatar"
          :src="item.headimgUrl"
          mode="aspectFill"
          lazy-load
        />
        <view v-else class="my-fans__avatar my-fans__avatar--placeholder">
          <text>{{ (item.nickName || t('肥'))[0] }}</text>
        </view>
        <view class="my-fans__info">
          <text class="my-fans__name">{{ item.nickName || t('校园用户') }}</text>
          <text class="my-fans__intro">{{ item.introduction || t('暂无简介') }}</text>
        </view>
        <text class="my-fans__arrow">›</text>
      </view>
      <view v-if="!hasMore && fansList.length > 0" class="my-fans__nomore">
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
import { userApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
interface FanItem {
  userId: string
  nickName?: string
  headimgUrl?: string
  introduction?: string
}

const fansList = ref<FanItem[]>([])
const loading = ref(true)
const page = ref(1)
const hasMore = ref(true)
const banFollow = ref(false)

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
    const res = await userApi.getFollowers(auth.user?.id || '', page.value, 20)
    const records = (res?.list || []) as FanItem[]
    if (isLoadMore) {
      fansList.value = [...fansList.value, ...records]
    } else {
      fansList.value = records
    }
    hasMore.value = records.length === 20
  } catch {
    // BUG-23修复: 加载更多失败时回退页码
    if (isLoadMore && page.value > 1) page.value--
    if (!isLoadMore) fansList.value = []
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
    loadMoreLoading.value = false
  }
}

const handleBanFollowChange = async (e: Event) => {
  const detail = (e as unknown as { detail: { value: boolean } }).detail
  try {
    await userApi.setBanFollow(detail.value ? 1 : 0)
    banFollow.value = detail.value
    Taro.showToast({
      title: detail.value ? t('已禁止其他用户关注你') : t('现在其他用户可以关注你了'),
      icon: 'none',
    })
  } catch {
    Taro.showToast({ title: t('设置失败'), icon: 'none' })
  }
}

const goUserHome = (userId: string) => {
  Taro.navigateTo({ url: `/pages/user-home/index?userId=${userId}` })
}
</script>

<style lang="scss">
.my-fans {
  min-height: 100vh; background: #f5f5f5;

  &__switch-row {
    display: flex; align-items: center; justify-content: space-between;
    padding: 24rpx; background: #fff;
    border-bottom: 1px solid #f0f0f0;
  }
  &__switch-label { font-size: 28rpx; color: #333; font-weight: 500; }

  &__list { padding: 16rpx 24rpx; }

  &__item {
    display: flex; align-items: center; padding: 24rpx;
    background: #fff; border-radius: 16rpx; margin-bottom: 12rpx;
  }

  &__avatar {
    width: 80rpx; height: 80rpx; border-radius: 50%; flex-shrink: 0;
    &--placeholder {
      background: #4f46e5; color: #fff;
      display: flex; align-items: center; justify-content: center;
      font-size: 32rpx;
    }
  }

  &__info { flex: 1; margin-left: 20rpx; display: flex; flex-direction: column; gap: 8rpx; }
  &__name { font-size: 30rpx; font-weight: 500; color: #333; }
  &__intro { font-size: 24rpx; color: #999; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

  &__arrow { font-size: 36rpx; color: #ccc; }

  &__empty {
    display: flex; justify-content: center; align-items: center;
    height: 50vh; color: #999; font-size: 28rpx;
  }

  &__nomore { text-align: center; padding: 24rpx; color: #ccc; font-size: 24rpx; }
}

@media (prefers-color-scheme: dark) {
  .my-fans {
    background: #121212;
    &__switch-row { background: #1e1e1e; border-bottom-color: #333; }
    &__switch-label { color: #f5f5f5; }
    &__item { background: #1e1e1e; }
    &__name { color: #f5f5f5; }
  }
}
</style>
