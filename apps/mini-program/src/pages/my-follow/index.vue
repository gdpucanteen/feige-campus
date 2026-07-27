<template>
  <view class="my-follow">
    <CustomNavBar :title="t('我的关注')" show-back />
    <!-- 骨架屏 -->
    <Skeleton v-if="loading" type="default" :count="6" :loading="true" />
    <!-- 空状态 -->
    <view v-else-if="followList.length === 0" class="my-follow__empty">
      <text>{{ t('暂无关注') }}</text>
    </view>
    <!-- 关注列表 -->
    <view v-else class="my-follow__list">
      <view
        v-for="item in followList"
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
            <text class="my-follow__name">{{ item.nickName || t('校园用户') }}</text>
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
import { ref } from 'vue'
import Taro, { useLoad, useReachBottom } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { userApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const followList = ref<Record<string, any>[]>([])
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
    const res = await userApi.getFollowing(auth.user?.id || '', page.value, 20)
    const records = (res?.list || []) as Record<string, any>[]
    if (isLoadMore) {
      followList.value = [...followList.value, ...records]
    } else {
      followList.value = records
    }
    hasMore.value = records.length === 20
  } catch {
    if (!isLoadMore) followList.value = []
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const handleUnfollow = (item: Record<string, any>) => {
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
