<template>
  <view class="feige-skeleton" aria-hidden="true">
    <template v-if="variant === 'detail'">
      <view class="feige-skeleton__row">
        <view class="feige-skeleton__avatar" />
        <view class="feige-skeleton__lines">
          <view class="feige-skeleton__line" style="width: 34%" />
            <view class="feige-skeleton__line" style="width: 62%" />
        </view>
      </view>
      <view class="feige-skeleton__media" />
      <view class="feige-skeleton__lines">
        <view class="feige-skeleton__line" style="width: 88%" />
        <view class="feige-skeleton__line" style="width: 70%" />
      </view>
    </template>
    <template v-else>
      <view v-for="i in rows" :key="i" class="feige-skeleton__row">
        <view class="feige-skeleton__avatar" />
        <view class="feige-skeleton__lines">
          <view class="feige-skeleton__line" style="width: 40%" />
          <view class="feige-skeleton__line" style="width: 86%" />
          <view class="feige-skeleton__line" style="width: 58%" />
          <view class="feige-skeleton__media feige-skeleton__media--inlist" />
        </view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
/**
 * 统一骨架屏：列表行（头像 + 行文本 + 媒体块）与详情页两种预设。
 * 全库原本三套手写骨架（feed pulse / content-detail 静态 / secondhand-order shimmer）
 * 互不相同；本组件统一 shimmer 动画与令牌色块，首屏占位与真实卡片同布局——
 * spinner 相位让位给结构化占位，减少首屏跳动。
 */
withDefaults(defineProps<{
  /** list = 信息流/列表页首屏；detail = 详情页首屏 */
  variant?: 'list' | 'detail'
  /** list 变体的行数（默认 3） */
  rows?: number
}>(), { variant: 'list', rows: 3 })
</script>

<style lang="scss">
.feige-skeleton {
  padding: 24rpx;
  display: flex;
  flex-direction: column;
  gap: 28rpx;
}
.feige-skeleton__row {
  display: flex;
  gap: 16rpx;
}
.feige-skeleton__avatar {
  width: 84rpx;
  height: 84rpx;
  border-radius: 50%;
  flex-shrink: 0;
  background: var(--feige-surface-muted);
  animation: feige-skeleton-shimmer 1.4s ease-in-out infinite;
}
.feige-skeleton__lines {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 14rpx;
  min-width: 0;
}
.feige-skeleton__line {
  height: 26rpx;
  border-radius: var(--feige-radius-xs);
  background: var(--feige-surface-muted);
  animation: feige-skeleton-shimmer 1.4s ease-in-out infinite;
}
.feige-skeleton__media {
  height: 320rpx;
  border-radius: var(--feige-radius-md);
  background: var(--feige-surface-muted);
  animation: feige-skeleton-shimmer 1.4s ease-in-out infinite;
}
.feige-skeleton__media--inlist {
  height: 240rpx;
}
@keyframes feige-skeleton-shimmer {
  0% { opacity: 0.45; }
  60% { opacity: 1; }
  100% { opacity: 0.45; }
}
</style>
