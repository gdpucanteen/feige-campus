<template>
  <view class="lowcode-user-card" :style="rootStyle" hover-class="lowcode-user-card--hover" @tap.stop="onTap">
    <image
      v-if="avatar"
      class="lowcode-user-card__avatar"
      :style="avatarStyle"
      :src="avatar"
      mode="aspectFill"
    />
    <view v-else class="lowcode-user-card__avatar lowcode-user-card__avatar--placeholder" :style="avatarStyle">
      <text class="lowcode-user-card__avatar-text">{{ name.charAt(0) || '?' }}</text>
    </view>
    <view class="lowcode-user-card__body">
      <view class="lowcode-user-card__name-row">
        <text class="lowcode-user-card__name" :style="nameStyle">{{ name }}</text>
        <text v-if="isVerified" class="lowcode-user-card__verified">✓</text>
      </view>
      <text v-if="bio" class="lowcode-user-card__bio" :style="bioStyle">{{ bio }}</text>
    </view>
    <text v-if="disabled" class="lowcode-user-card__disabled">{{ disabledText || t('mini.lcTxt.account-unavailable') }}</text>
    <text v-else class="lowcode-user-card__button" :style="buttonStyle" @tap.stop="onButtonTap">{{ followStatus }}</text>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
/**
 * 用户卡片：头像 + 昵称（认证标记）+ 简介 + 关注按钮。
 * 头像大小/边框、昵称/简介颜色字号、按钮样式均可由 props 覆盖。
 * 卡片点击上抛 tap；按钮点击单独上抛 follow-tap（阻止冒泡）。
 */
import { computed } from 'vue'
import { useMiniI18n } from '../../../i18n'

const { t } = useMiniI18n()

const props = defineProps<{
  name: string
  avatar?: string
  bio?: string
  isVerified?: boolean
  followStatus?: string
  /** 账号不可用（封禁/停用）：只显示状态文案，不给一个还能点的关注/私信按钮 */
  disabled?: boolean
  disabledText?: string
  // 样式覆盖
  avatarSize?: number
  avatarBorder?: string
  nameSize?: number
  nameColor?: string
  bioColor?: string
  bioSize?: number
  buttonBgColor?: string
  buttonTextColor?: string
  bgColor?: string
  /** 节点 style 的边框/圆角落到真实卡面，而不是只落在被卡片盖住的外层。 */
  borderColor?: string
  borderWidth?: number
  radius?: number
  padding?: number
  surfaceStyle?: Record<string, string>
}>()

const emit = defineEmits<{
  (e: 'tap'): void
  (e: 'follow-tap'): void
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
  const size = `${rpxLength(props.avatarSize ?? 88)}`
  return {
    width: size,
    height: size,
    borderRadius: '50%',
    border: props.avatarBorder || '0',
  }
})
const nameStyle = computed(() => ({
  color: props.nameColor || 'var(--feige-text)',
  fontSize: `calc(${rpxLength(props.nameSize ?? 30)} * var(--feige-font-scale, 1))`,
}))
const bioStyle = computed(() => ({
  color: props.bioColor || 'var(--feige-text-secondary)',
  fontSize: `calc(${rpxLength(props.bioSize ?? 24)} * var(--feige-font-scale, 1))`,
}))
const buttonStyle = computed(() => ({
  backgroundColor: props.buttonBgColor || 'var(--feige-text)',
  color: props.buttonTextColor || 'var(--feige-bg)',
}))

function onTap(): void { emit('tap') }
function onButtonTap(): void { emit('follow-tap') }
</script>

<style>
.lowcode-user-card {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 20rpx;
}
.lowcode-user-card--hover { opacity: 0.85; }
.lowcode-user-card__avatar {
  flex-shrink: 0;
  background: var(--feige-surface-muted);
}
.lowcode-user-card__avatar--placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
}
.lowcode-user-card__avatar-text {
  color: var(--feige-text-secondary);
  font-weight: 700;
  font-size: calc(32rpx * var(--feige-font-scale, 1));
}
.lowcode-user-card__body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6rpx;
}
.lowcode-user-card__name-row {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 8rpx;
}
.lowcode-user-card__name {
  font-weight: 700;
}
.lowcode-user-card__verified {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28rpx;
  height: 28rpx;
  border-radius: 50%;
  background: var(--feige-primary);
  color: var(--feige-on-cta);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  font-weight: 700;
}
.lowcode-user-card__bio {
  line-height: 1.4;
  word-break: break-word;
}
.lowcode-user-card__button {
  flex-shrink: 0;
  padding: 0 28rpx;
  height: 56rpx;
  line-height: 56rpx;
  border-radius: var(--feige-radius-full);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  font-weight: 600;
}
.lowcode-user-card__disabled {
  flex-shrink: 0;
  padding: 0 20rpx;
  height: 56rpx;
  line-height: 56rpx;
  border-radius: var(--feige-radius-full);
  border: 1rpx solid var(--feige-border);
  background: var(--feige-surface);
  color: var(--feige-text-secondary);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
}
</style>
