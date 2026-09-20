<template>
  <view :style="getWrapperStyle(p)">
    <view class="invite-poster">
      <view class="invite-poster__top">
        <text class="invite-poster__title">邀请好友</text>
        <text class="invite-poster__code">{{ p.inviteCode || '点击生成' }}</text>
      </view>
      <view v-if="p.showQrcode" class="invite-poster__qrcode">
        <text class="invite-poster__qrcode-placeholder">📱</text>
        <text class="invite-poster__qrcode-tip">扫码一起加入</text>
      </view>
      <view v-if="p.showShare" class="invite-poster__action">
        <text class="invite-poster__share-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="handleShare">分享给好友</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import Taro from '@tarojs/taro'
import { getWrapperStyle } from './composables'

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})

const handleShare = () => {
  Taro.showShareMenu({ withShareTicket: true })
}
</script>

<style scoped>
.invite-poster { text-align: center; }
.invite-poster__top { margin-bottom: 32rpx; }
.invite-poster__title { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); display: block; }
.invite-poster__code { font-size: var(--fs-40); font-weight: 800; color: var(--accent); display: block; margin-top: 16rpx; letter-spacing: 8rpx; }
.invite-poster__qrcode { display: flex; flex-direction: column; align-items: center; gap: 8rpx; margin: 32rpx 0; }
.invite-poster__qrcode-placeholder { font-size: var(--fs-120); }
.invite-poster__qrcode-tip { font-size: var(--fs-24); color: var(--text-tertiary); }
.invite-poster__action { margin-top: 16rpx; }
.invite-poster__share-btn { display: inline-block; padding: 16rpx 64rpx; background: var(--accent); color: #fff; font-size: var(--fs-28); font-weight: 600; border-radius: 40rpx; }
</style>
