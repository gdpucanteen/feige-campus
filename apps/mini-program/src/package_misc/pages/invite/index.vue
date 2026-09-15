<template>
  <view class="invite-page">
    <CustomNavBar :title="t('邀请好友')" show-back />

    <view class="invite-page__hero">
      <text class="invite-page__hero-title">🎁 {{ t('邀请好友，赚积分') }}</text>
      <text class="invite-page__hero-desc">{{ t('好友注册时填入你的邀请码，你获得 20 积分奖励') }}</text>
    </view>

    <!-- 我的邀请码 -->
    <view class="invite-page__card">
      <text class="invite-page__card-label">{{ t('我的邀请码') }}</text>
      <view class="invite-page__code-row">
        <text class="invite-page__code">{{ myInviteCode || '—' }}</text>
        <text class="invite-page__copy" @tap="handleCopy">{{ t('复制') }}</text>
      </view>
      <text class="invite-page__tip">{{ t('好友在登录页填入邀请码完成注册即生效') }}</text>
    </view>

    <!-- 邀请方式 -->
    <view class="invite-page__card">
      <text class="invite-page__card-label">{{ t('邀请方式') }}</text>
      <view class="invite-page__ways">
        <button class="invite-page__way" open-type="share">
          <text style="font-size: 40rpx">📤</text>
          <text class="invite-page__way-text">{{ t('分享给好友') }}</text>
        </button>
        <view class="invite-page__way" @tap="handleCopyLink">
          <text style="font-size: 40rpx">🔗</text>
          <text class="invite-page__way-text">{{ t('复制邀请链接') }}</text>
        </view>
      </view>
    </view>

    <!-- 规则 -->
    <view class="invite-page__card">
      <text class="invite-page__card-label">{{ t('活动规则') }}</text>
      <view class="invite-page__rules">
        <text class="invite-page__rule">1. {{ t('将邀请码分享给未注册的同学') }}</text>
        <text class="invite-page__rule">2. {{ t('好友在登录页的"邀请码"栏填入你的邀请码') }}</text>
        <text class="invite-page__rule">3. {{ t('好友注册成功后，你的账户自动到账 20 积分') }}</text>
        <text class="invite-page__rule">4. {{ t('积分可在积分商城兑换好物，邀请人数不限') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import Taro, { useShareAppMessage } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

// 邀请码 = 本人 userId（注册时作为 inviteCode 传入）
const myInviteCode = computed(() => auth.user?.id || '')

const handleCopy = () => {
  if (!myInviteCode.value) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  Taro.setClipboardData({
    data: myInviteCode.value,
    success: () => Taro.showToast({ title: t('邀请码已复制'), icon: 'success', duration: 800 }),
  })
}

const handleCopyLink = () => {
  if (!myInviteCode.value) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  const path = `/pages/login/index?inviteCode=${myInviteCode.value}`
  Taro.setClipboardData({
    data: path,
    success: () => Taro.showToast({ title: t('邀请链接已复制'), icon: 'success', duration: 800 }),
  })
}

// 分享卡片携带邀请码，好友从小程序消息进入登录页自动填充
useShareAppMessage(() => ({
  title: t('快来肥哥校园，和我一起校园生活！'),
  path: `/pages/login/index?inviteCode=${myInviteCode.value}`,
}))
</script>

<style lang="scss">
.invite-page { min-height: 100vh; background: #f5f5f5; padding-bottom: 40rpx; }

.invite-page__hero {
  margin: 16rpx; padding: 40rpx 32rpx;
  background: linear-gradient(135deg, #4f46e5, #7c3aed);
  border-radius: 20rpx;
  display: flex; flex-direction: column; gap: 12rpx;
}
.invite-page__hero-title { font-size: 36rpx; font-weight: 700; color: #fff; }
.invite-page__hero-desc { font-size: 24rpx; color: rgba(255,255,255,0.85); }

.invite-page__card {
  margin: 0 16rpx 16rpx; padding: 28rpx;
  background: #fff; border-radius: 16rpx;
  display: flex; flex-direction: column; gap: 16rpx;
}
.invite-page__card-label { font-size: 28rpx; font-weight: 600; color: #333; }

.invite-page__code-row {
  display: flex; align-items: center; justify-content: space-between;
  background: #f3f4ff; border-radius: 12rpx; padding: 24rpx;
}
.invite-page__code { font-size: 32rpx; font-weight: 700; color: #4f46e5; letter-spacing: 2rpx; word-break: break-all; }
.invite-page__copy { color: #4f46e5; font-size: 26rpx; font-weight: 600; padding: 8rpx 16rpx; }
.invite-page__tip { font-size: 22rpx; color: #999; }

.invite-page__ways { display: flex; gap: 16rpx; }
.invite-page__way {
  flex: 1;
  display: flex; flex-direction: column; align-items: center; gap: 10rpx;
  background: #f8f9ff; border-radius: 12rpx; padding: 28rpx 0;
  border: none; line-height: 1.4;
  &::after { border: none; }
}
.invite-page__way-text { font-size: 24rpx; color: #333; }

.invite-page__rules { display: flex; flex-direction: column; gap: 10rpx; }
.invite-page__rule { font-size: 24rpx; color: #666; line-height: 1.6; }

@media (prefers-color-scheme: dark) {
  .invite-page { background: #121212; }
  .invite-page__card { background: #1e1e1e; }
  .invite-page__card-label { color: #ccc; }
  .invite-page__code-row { background: #312e81; }
  .invite-page__tip, .invite-page__rule { color: #888; }
}
</style>
