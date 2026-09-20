<template>
  <!-- 骨架屏组件 — 用于数据加载前的占位（颜色走 app.scss token，暗色自动适配）
       post-list 形态刻意与首页真实瀑布流同构（2 列 + 封面 + 两行文字 + 底栏），
       骨架与内容形状不一致会在数据到达瞬间产生"整页重排"，比等待更伤手感。 -->
  <view v-if="loading" class="skeleton">
    <!-- 帖子列表骨架 -->
    <view v-if="type === 'post-list'" class="skeleton__waterfall">
      <view v-for="i in count" :key="i" class="skeleton__card">
        <view
          v-if="i % 2 === 1"
          class="sk-block skeleton__cover"
          :style="{ height: i % 4 === 1 ? '300rpx' : '240rpx' }"
        />
        <view class="skeleton__card-body">
          <view class="sk-block skeleton__line skeleton__line--title" />
          <view class="sk-block skeleton__line skeleton__line--content" />
          <view class="sk-block skeleton__line skeleton__line--content skeleton__line--short" />
          <view class="skeleton__card-footer">
            <view class="sk-block skeleton__line skeleton__line--avatar" />
            <view class="sk-block skeleton__line skeleton__line--tag" />
            <view class="sk-block skeleton__line skeleton__line--tag" />
          </view>
        </view>
      </view>
    </view>
    <!-- 用户/通知列表骨架（头像 + 两行文本，适配粉丝/关注/私信/通知列表） -->
    <view v-else-if="type === 'user-list'" class="skeleton__list">
      <view v-for="i in count" :key="i" class="skeleton__user-card">
        <view class="sk-block skeleton__line skeleton__line--avatar" />
        <view class="skeleton__user-body">
          <view class="sk-block skeleton__line skeleton__line--name" />
          <view class="sk-block skeleton__line skeleton__line--intro" />
        </view>
      </view>
    </view>
    <!-- 通用骨架 -->
    <view v-else class="skeleton__default">
      <view v-for="i in count" :key="i" class="sk-block skeleton__line" :style="{ width: widths[i % widths.length] }" />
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
/* 微光扫过：渐变 + background-position 动画，比整块改亮度更轻 */
.sk-block {
  border-radius: var(--radius-sm);
  background: linear-gradient(100deg,
    var(--bg-fill) 30%, var(--border-light) 48%, var(--bg-fill) 66%);
  background-size: 220% 100%;
  animation: skeleton-shimmer 1.6s var(--ease-in-out-quart) infinite;
}

.skeleton {
  /* 28 处调用方依赖组件自带内边距，去掉会让骨架贴到屏幕边缘 */
  padding: 16rpx;

  &__waterfall { column-count: 2; column-gap: 14rpx; }

  &__card {
    break-inside: avoid;
    margin-bottom: 14rpx;
    background: var(--bg-card);
    border: var(--hairline) solid var(--border-light);
    border-radius: var(--radius-xl);
    overflow: hidden;
  }
  &__cover { width: 100%; height: 300rpx; border-radius: 0; }
  &__card-body { padding: 20rpx; display: flex; flex-direction: column; gap: 12rpx; }
  &__card-footer { display: flex; align-items: center; gap: 12rpx; margin-top: 6rpx; }

  &__list { display: flex; flex-direction: column; gap: 16rpx; }

  &__user-card {
    display: flex; align-items: center; gap: 20rpx; padding: 24rpx 20rpx;
    background: var(--bg-card); border-radius: var(--radius-xl);
    border: var(--hairline) solid var(--border-light);
  }
  &__user-body { flex: 1; display: flex; flex-direction: column; gap: 12rpx; }

  &__line {
    height: 24rpx;
    &--avatar { width: 44rpx; height: 44rpx; border-radius: 50%; flex-shrink: 0; }
    &--title { width: 72%; height: 30rpx; }
    &--content { width: 100%; }
    &--short { width: 58%; }
    &--tag { width: 80rpx; height: 26rpx; border-radius: var(--radius-full); }
    &--name { width: 40%; height: 28rpx; }
    &--intro { width: 75%; height: 22rpx; }
  }

  &__default { display: flex; flex-direction: column; gap: 16rpx; padding: 20rpx; }
}

@keyframes skeleton-shimmer {
  0%   { background-position: 220% 0; }
  100% { background-position: -20% 0; }
}
</style>
