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
    <Skeleton v-if="loading" type="user-list" :count="6" :loading="true" />
    <!-- P1-15: 错误态（加载失败，可重试） -->
    <ErrorState v-else-if="loadError" :text="t('粉丝列表加载失败')" :hint="t('请检查网络连接后重试')" :retry-text="t('重新加载')" @retry="handleRetry" />
    <!-- 空状态 -->
    <EmptyState v-else-if="fansList.length === 0" type="follow" :text="t('还没有粉丝')" :hint="t('多发优质内容，吸引同学关注吧')" />
    <!-- 粉丝列表 -->
    <view v-else class="my-fans__list">
      <view
        v-for="item in fansList"
        :key="item.userId"
        class="my-fans__item t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goUserHome(item.userId)">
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
import EmptyState from '@/components/EmptyState.vue'
import ErrorState from '@/components/ErrorState.vue'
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
// P1-15: 首屏加载失败态（内联 ErrorState + 重试，替代纯 toast）
const loadError = ref(false)
const page = ref(1)
const hasMore = ref(true)
const banFollow = ref(false)

// V57: 从本人资料恢复"禁止被关注"开关状态（此前固定 false，开关纯摆设）
const loadBanFollowState = async () => {
  try {
    const res = await userApi.getMyProfile() as unknown as { banFollow?: number }
    banFollow.value = res.banFollow === 1
  } catch {
    // 拉取失败保持默认关闭，不阻塞粉丝列表
  }
}

useLoad(() => {
  void loadBanFollowState()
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
    if (!isLoadMore) { fansList.value = []; loadError.value = true }
    else Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
    loadMoreLoading.value = false
  }
}

// P1-15: 错误态重试
const handleRetry = () => { loadData() }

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
/* 颜色全部走 app.scss theme token：prefers-color-scheme 与 .theme-dark 双通道自动适配 */
.my-fans {
  min-height: 100vh; background: var(--bg-primary);

  &__switch-row {
    display: flex; align-items: center; justify-content: space-between;
    padding: 24rpx; background: var(--bg-card);
    border-bottom: 1rpx solid var(--border-light);
  }
  &__switch-label { font-size: var(--fs-28); color: var(--text-primary); font-weight: 500; }

  &__list { padding: 16rpx 24rpx; }

  &__item {
    display: flex; align-items: center; padding: 24rpx;
    background: var(--bg-card); border-radius: var(--radius-lg); margin-bottom: 12rpx;
  }

  &__avatar {
    width: 80rpx; height: 80rpx; border-radius: 50%; flex-shrink: 0;
    &--placeholder {
      background: var(--accent); color: var(--accent-contrast);
      display: flex; align-items: center; justify-content: center;
      font-size: var(--fs-32);
    }
  }

  &__info { flex: 1; margin-left: 20rpx; display: flex; flex-direction: column; gap: 8rpx; }
  &__name { font-size: var(--fs-30); font-weight: 500; color: var(--text-primary); }
  &__intro { font-size: var(--fs-24); color: var(--text-tertiary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

  &__arrow { font-size: var(--fs-36); color: var(--text-disabled); }

  &__nomore { text-align: center; padding: 24rpx; color: var(--text-disabled); font-size: var(--fs-24); }
}
</style>
