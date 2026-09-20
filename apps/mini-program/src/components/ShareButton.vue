<!--
  T7.2: ShareButton — 皮肤化分享按钮组件

  使用 <button open-type="share"> 替代死 view 分享按钮。
  在 Skyline + glass-easel 渲染下，需页面 config 声明 enableShareAppMessage: true。

  使用方式:
    <ShareButton />
    <ShareButton type="card" :title="shareInfo.title" />
    <ShareButton type="icon" />

  接入规格:
    1. 确保页面 config 已声明 enableShareAppMessage: true
    2. 确保 onShareAppMessage 已返回 useShareCenter 的 shareInfo
-->
<template>
  <button
    class="share-btn t-press"
    :class="[`share-btn--${type}`, `share-btn--${size}`]"
    open-type="share"
    hover-class="h-pill" :hover-stay-time="80"
    :disabled="disabled"
  >
    <!-- 图标模式 -->
    <template v-if="type === 'icon'">
      <view class="fi fi-forward share-btn__icon" />
    </template>

    <!-- 卡片模式 -->
    <template v-else-if="type === 'card'">
      <view class="share-btn__card">
        <text class="share-btn__card-title">{{ title }}</text>
        <view class="share-btn__card-action">
          <text class="share-btn__card-icon">↗</text>
          <text class="share-btn__card-text">分享</text>
        </view>
      </view>
    </template>

    <!-- 默认按钮模式 -->
    <template v-else>
      <view class="fi fi-forward share-btn__icon" />
      <text class="share-btn__text">{{ label }}</text>
    </template>
  </button>
</template>

<script setup lang="ts">
/**
 * ShareButton Props
 */
interface ShareButtonProps {
  /** 按钮类型: default(带文字按钮) | icon(纯图标) | card(卡片式) */
  type?: 'default' | 'icon' | 'card'
  /** 按钮尺寸: small | medium | large */
  size?: 'small' | 'medium' | 'large'
  /** 按钮文字（type=default 时生效） */
  label?: string
  /** 卡片标题（type=card 时生效） */
  title?: string
  /** 是否禁用 */
  disabled?: boolean
}

withDefaults(defineProps<ShareButtonProps>(), {
  type: 'default',
  size: 'medium',
  label: '分享',
  title: '',
  disabled: false,
})
</script>

<style lang="scss">
.share-btn {
  // 重置 button 默认样式
  padding: 0;
  margin: 0;
  background: transparent;
  border: none;
  line-height: normal;
  display: inline-flex;
  align-items: center;
  justify-content: center;

  // 去除按钮默认边框（微信小程序 button 有默认边框）
  &::after {
    border: none;
  }

  // ---- default 类型 ----
  &--default {
    background: var(--accent, var(--accent));
    color: #fff;
    border-radius: var(--radius-md, 12rpx);
    gap: 8rpx;

    &.share-btn--small {
      height: 56rpx;
      padding: 0 20rpx;
      font-size: var(--fs-24);
    }
    &.share-btn--medium {
      height: 72rpx;
      padding: 0 32rpx;
      font-size: var(--fs-28);
    }
    &.share-btn--large {
      height: 88rpx;
      padding: 0 40rpx;
      font-size: var(--fs-32);
    }
  }

  // ---- icon 类型 ----
  &--icon {
    background: rgba(0, 0, 0, 0.05);
    color: var(--text-secondary, #666);
    border-radius: 50%;

    &.share-btn--small {
      width: 56rpx;
      height: 56rpx;
      .share-btn__icon { width: 28rpx; height: 28rpx; }
    }
    &.share-btn--medium {
      width: 72rpx;
      height: 72rpx;
      .share-btn__icon { width: 32rpx; height: 32rpx; }
    }
    &.share-btn--large {
      width: 88rpx;
      height: 88rpx;
      .share-btn__icon { width: 36rpx; height: 36rpx; }
    }
  }

  // ---- card 类型 ----
  &--card {
    background: var(--bg-card, #fff);
    border-radius: var(--radius-md, 12rpx);
    width: 100%;
    box-shadow: var(--shadow, 0 2rpx 12rpx rgba(0, 0, 0, 0.06));

    .share-btn__card {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 24rpx 32rpx;
      width: 100%;
    }
    .share-btn__card-title {
      font-size: var(--fs-28);
      color: var(--text-primary, #1a1a1a);
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      flex: 1;
      margin-right: 16rpx;
    }
    .share-btn__card-action {
      display: flex;
      align-items: center;
      gap: 6rpx;
      flex-shrink: 0;
    }
    .share-btn__card-icon {
      font-size: var(--fs-28);
      color: var(--accent, var(--accent));
    }
    .share-btn__card-text {
      font-size: var(--fs-26);
      color: var(--accent, var(--accent));
    }
  }

  // ---- 通用元素 ----
  &__icon {
    font-size: var(--fs-28);
  }
  &__text {
    font-size: var(--fs-28);
  }

  // ---- 禁用状态 ----
  &:disabled {
    opacity: 0.5;
  }
}
</style>
