<template>
  <!-- 骨架屏组件 — 用于数据加载前的占位（颜色走 app.scss token，暗色自动适配） -->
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
    <!-- 用户/通知列表骨架（头像 + 两行文本，适配粉丝/关注/私信/通知列表） -->
    <view v-else-if="type === 'user-list'" class="skeleton__list">
      <view v-for="i in count" :key="i" class="skeleton__user-card">
        <view class="skeleton__line skeleton__line--avatar" />
        <view class="skeleton__user-body">
          <view class="skeleton__line skeleton__line--name" />
          <view class="skeleton__line skeleton__line--intro" />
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
  type?: 'post-list' | 'user-list' | 'default'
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
    background: var(--bg-card); border-radius: var(--radius-lg);
    box-shadow: var(--shadow-sm);
  }

  &__post-body { flex: 1; display: flex; flex-direction: column; gap: 12rpx; }

  &__post-footer { display: flex; gap: 16rpx; margin-top: 8rpx; }

  &__user-card {
    display: flex; align-items: center; gap: 20rpx; padding: 24rpx 20rpx;
    background: var(--bg-card); border-radius: var(--radius-lg);
  }

  &__user-body { flex: 1; display: flex; flex-direction: column; gap: 12rpx; }

  &__line {
    height: 24rpx; border-radius: var(--radius-sm);
    background: linear-gradient(90deg, var(--border-light) 25%, var(--border-color) 50%, var(--border-light) 75%);
    background-size: 200% 100%;
    animation: skeleton-shimmer 1.5s infinite;
  }

  &__line--avatar { width: 72rpx; height: 72rpx; border-radius: 50%; flex-shrink: 0; }
  &__line--title { width: 60%; height: 32rpx; }
  &__line--content { width: 100%; }
  &__line--tag { width: 80rpx; height: 32rpx; border-radius: var(--radius-full); }
  &__line--name { width: 40%; height: 28rpx; }
  &__line--intro { width: 75%; height: 22rpx; }

  &__default { display: flex; flex-direction: column; gap: 16rpx; padding: 20rpx; }
}

@keyframes skeleton-shimmer {
  0% { background-position: 200% 0; }
  100% { background-position: -200% 0; }
}
</style>
