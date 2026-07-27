<template>
  <!-- 骨架屏组件 — 用于数据加载前的占位 -->
  <view v-if="loading" class="skeleton">
    <!-- 帖子列表骨架 -->
    <view v-if="type === 'post-list'" class="skeleton__list">
      <view v-for="i in count" :key="i" class="skeleton__post-card">
        <view class="skeleton__line skeleton__line--avatar" />
        <view class="skeleton__post-body">
          <view class="skeleton__line skeleton__line--title" />
          <view class="skeleton__line skeleton__line--content" />
          <view class="skeleton__line skeleton__line--content" style="width: 70%" />
          <view class="skeleton__post-footer">
            <view class="skeleton__line skeleton__line--tag" />
            <view class="skeleton__line skeleton__line--tag" />
            <view class="skeleton__line skeleton__line--tag" />
          </view>
        </view>
      </view>
    </view>
    <!-- 通用骨架 -->
    <view v-else class="skeleton__default">
      <view v-for="i in count" :key="i" class="skeleton__line" :style="{ width: widths[i % widths.length] }" />
    </view>
  </view>
</template>

<script setup lang="ts">
withDefaults(defineProps<{
  loading?: boolean
  type?: 'post-list' | 'default'
  count?: number
}>(), {
  loading: true,
  type: 'default',
  count: 3,
})
const widths = ['100%', '80%', '60%', '90%', '50%']
</script>

<style lang="scss">
.skeleton {
  padding: 16rpx;

  &__list { display: flex; flex-direction: column; gap: 16rpx; }

  &__post-card {
    display: flex; gap: 16rpx; padding: 20rpx;
    background: #fff; border-radius: 16rpx;
    box-shadow: 0 2rpx 12rpx rgba(0,0,0,0.04);
  }

  &__post-body { flex: 1; display: flex; flex-direction: column; gap: 12rpx; }

  &__post-footer { display: flex; gap: 16rpx; margin-top: 8rpx; }

  &__line {
    height: 24rpx; border-radius: 8rpx;
    background: linear-gradient(90deg, #f0f0f0 25%, #e0e0e0 50%, #f0f0f0 75%);
    background-size: 200% 100%;
    animation: skeleton-shimmer 1.5s infinite;
  }

  &__line--avatar { width: 72rpx; height: 72rpx; border-radius: 50%; flex-shrink: 0; }
  &__line--title { width: 60%; height: 32rpx; }
  &__line--content { width: 100%; }
  &__line--tag { width: 80rpx; height: 32rpx; border-radius: 16rpx; }

  &__default { display: flex; flex-direction: column; gap: 16rpx; padding: 20rpx; }
}

@keyframes skeleton-shimmer {
  0% { background-position: 200% 0; }
  100% { background-position: -200% 0; }
}
</style>
