<template>
  <view class="lowcode-post-card" :style="rootStyle" hover-class="lowcode-post-card--hover" @tap.stop="onTap">
    <view class="lowcode-post-card__header">
      <image
        v-if="authorAvatar"
        class="lowcode-post-card__avatar"
        :style="avatarStyle"
        :src="authorAvatar"
        mode="aspectFill"
      />
      <view v-else class="lowcode-post-card__avatar lowcode-post-card__avatar--placeholder" :style="avatarStyle">
        <text class="lowcode-post-card__avatar-text">{{ authorName.charAt(0) || '?' }}</text>
      </view>
      <view class="lowcode-post-card__meta">
        <text class="lowcode-post-card__name" :style="nameStyle">{{ authorName }}</text>
        <text v-if="time" class="lowcode-post-card__time">{{ time }}</text>
      </view>
    </view>
    <text v-if="content" class="lowcode-post-card__content" :style="contentStyle">{{ content }}</text>
    <image
      v-if="imageUrl"
      class="lowcode-post-card__image"
      :style="imageStyle"
      :src="imageUrl"
      mode="widthFix"
    />
    <view class="lowcode-post-card__actions">
      <view class="lowcode-post-card__action">
        <view class="feige-i feige-i-heart-gray lowcode-post-card__action-icon" />
        <text class="lowcode-post-card__action-count">{{ likeCount }}</text>
      </view>
      <view class="lowcode-post-card__action">
        <view class="feige-i feige-i-comment-gray lowcode-post-card__action-icon" />
        <text class="lowcode-post-card__action-count">{{ commentCount }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 帖子卡片：头像 + 昵称/时间 + 正文 + 可选图片 + 点赞/评论计数。
 * 所有颜色/尺寸均可由 props 覆盖，缺省走 --feige-* 设计令牌（暗色自动适配）。
 * 点击上抛 tap，由分发器按 node.events(tap) 供给 actionId。
 */
import { computed } from 'vue'

const props = defineProps<{
  authorName: string
  authorAvatar?: string
  content?: string
  imageUrl?: string
  time?: string
  likeCount?: number
  commentCount?: number
  // 样式覆盖
  avatarSize?: number
  avatarRadius?: number
  nameSize?: number
  nameColor?: string
  contentSize?: number
  contentLineHeight?: number
  contentColor?: string
  imageRadius?: number
  bgColor?: string
  /** 节点 style 的边框/圆角落到真实卡面，而不是只落在被卡片盖住的外层。 */
  borderColor?: string
  borderWidth?: number
  radius?: number
  padding?: number
  /** 逐边边框/逐角圆角/阴影等无法用统一 props 表达的卡面样式。 */
  surfaceStyle?: Record<string, string>
}>()

const emit = defineEmits<{
  (e: 'tap'): void
}>()

const rootStyle = computed(() => ({
  backgroundColor: props.bgColor || 'var(--feige-surface)',
  padding: props.padding !== undefined ? `${rpxLength(props.padding)}` : rpxLength(24),
  borderRadius: props.radius !== undefined ? `${rpxLength(props.radius)}` : 'var(--feige-radius-md)',
  ...(props.borderWidth !== undefined && props.borderWidth > 0 && props.borderColor !== undefined
    ? { border: `${rpxLength(props.borderWidth)} solid ${props.borderColor}` }
    : {}),
  ...(props.surfaceStyle ?? {}),
}))
const avatarStyle = computed(() => {
  const size = `${rpxLength(props.avatarSize ?? 72)}`
  return {
    width: size,
    height: size,
    borderRadius: `${props.avatarRadius ?? 50}%`,
  }
})
const nameStyle = computed(() => ({
  color: props.nameColor || 'var(--feige-text)',
  fontSize: `calc(${rpxLength(props.nameSize ?? 28)} * var(--feige-font-scale, 1))`,
}))
const contentStyle = computed(() => ({
  color: props.contentColor || 'var(--feige-text)',
  fontSize: `calc(${rpxLength(props.contentSize ?? 28)} * var(--feige-font-scale, 1))`,
  lineHeight: props.contentLineHeight ?? 1.6,
}))
const imageStyle = computed(() => ({
  borderRadius: `${rpxLength(props.imageRadius ?? 16)}`,
}))

function onTap(): void { emit('tap') }
</script>

<style>
.lowcode-post-card {
  display: flex;
  flex-direction: column;
  gap: 16rpx;
}
.lowcode-post-card--hover { opacity: 0.85; }
.lowcode-post-card__header {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 16rpx;
}
.lowcode-post-card__avatar {
  flex-shrink: 0;
  background: var(--feige-surface-muted);
}
.lowcode-post-card__avatar--placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
}
.lowcode-post-card__avatar-text {
  color: var(--feige-text-secondary);
  font-weight: 700;
  font-size: calc(28rpx * var(--feige-font-scale, 1));
}
.lowcode-post-card__meta {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4rpx;
}
.lowcode-post-card__name {
  font-weight: 600;
}
.lowcode-post-card__time {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
}
.lowcode-post-card__content {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 3;
  overflow: hidden;
  word-break: break-word;
}
.lowcode-post-card__image {
  width: 100%;
  background: var(--feige-surface-muted);
}
.lowcode-post-card__actions {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 32rpx;
}
.lowcode-post-card__action {
  display: inline-flex;
  align-items: center;
  gap: 8rpx;
}
.lowcode-post-card__action-icon {
  width: 32rpx;
  height: 32rpx;
}
.lowcode-post-card__action-count {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
  font-variant-numeric: tabular-nums;
}
</style>
