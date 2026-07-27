<template>
  <view class="mine-page">
    <CustomNavBar :title="t('我的')" transparent />
    <!-- 用户信息卡片 -->
    <view class="mine-page__profile">
      <template v-if="auth.isAuthenticated">
        <view class="mine-page__avatar">
          <image v-if="auth.user?.avatarUrl" class="mine-page__avatar-img" :src="auth.user.avatarUrl" mode="aspectFill" />
          <text v-else class="mine-page__avatar-default">{{ auth.user?.nickname?.[0] || t('肥') }}</text>
        </view>
        <view class="mine-page__info">
          <text class="mine-page__nickname">{{ auth.user?.nickname || t('校园用户') }}</text>
          <text class="mine-page__score">积分: {{ auth.user?.score || 0 }}</text>
        </view>
      </template>
      <template v-else>
        <view class="mine-page__avatar"><text class="mine-page__avatar-default">?</text></view>
        <view class="mine-page__info">
          <button class="mine-page__login-btn" @tap="goLogin">{{ t('点击登录') }}</button>
        </view>
      </template>
    </view>
    <!-- 功能列表 -->
    <view class="mine-page__menu">
      <view v-for="item in menuItems" :key="item.text" class="mine-page__menu-item" @tap="() => item.url && Taro.navigateTo({ url: item.url })">
        <text style="font-size: 40rpx">{{ item.icon }}</text>
        <text class="mine-page__menu-text">{{ item.text }}</text>
        <text class="mine-page__menu-arrow">›</text>
      </view>
    </view>
    <view v-if="auth.isAuthenticated" class="mine-page__logout">
      <button class="mine-page__logout-btn" @tap="handleLogout">{{ t('退出登录') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

const menuItems = [
  { icon: '🛵', text: t('跑腿大厅'), url: '/package_errand/pages/errand-list/index' },
  { icon: '🛍️', text: t('二手交易'), url: '/package_trade/pages/secondhand/index' },
  { icon: '📦', text: t('交易中心'), url: '/package_trade/pages/secondhand/my-center' },
  { icon: '🎉', text: t('组局'), url: '/package_trade/pages/party-list/index' },
  { icon: '🤖', text: t('AI助手'), url: '/package_ai/pages/ai-chat/index' },
  { icon: '📅', text: t('课程表'), url: '/package_schedule/pages/schedule/index' },
  { icon: '📊', text: t('评分系统'), url: '/package_rating/pages/category-list/index' },
  { icon: '🌐', text: t('跨校广场'), url: '/package_cross/pages/square/index' },
  { icon: '💰', text: t('悬赏大厅'), url: '/package_misc/pages/reward/index' },
  { icon: '🔥', text: t('热帖榜'), url: '/package_misc/pages/hot-posts/index' },
  { icon: '🏷️', text: t('板块广场'), url: '/package_misc/pages/plate-list/index' },
  { icon: '⏰', text: t('打卡活动'), url: '/package_misc/pages/clock-in/index' },
  { icon: '🎁', text: t('积分兑换'), url: '/package_misc/pages/exchange-center/index' },
  { icon: '🎉', text: t('活动中心'), url: '/package_misc/pages/activity-list/index' },
  { icon: '📋', text: t('我的发布'), url: '/pages/my-posts/index' },
  { icon: '❤️', text: t('我的关注'), url: '/pages/my-follow/index' },
  { icon: '👥', text: t('我的粉丝'), url: '/pages/my-fans/index' },
  { icon: '🎓', text: t('校友认证'), url: '/package_misc/pages/verify/index' },
  { icon: '💳', text: t('增值服务'), url: '/package_misc/pages/recharge/index' },
  { icon: '🏫', text: t('切换学校'), url: '/package_misc/pages/change-school/index' },
  { icon: '⚙️', text: t('设置'), url: '/pages/settings/index' },
  { icon: 'ℹ️', text: t('关于我们'), url: '/package_misc/pages/about/index' },
]

const goLogin = () => Taro.navigateTo({ url: '/pages/login/index' })
const handleLogout = () => {
  Taro.showModal({
    title: t('提示'), content: t('确定退出登录吗？'),
    success: (res) => { if (res.confirm) { auth.logout(); Taro.showToast({ title: t('已退出'), icon: 'success' }) } },
  })
}
</script>

<style lang="scss">
.mine-page {
  min-height: 100vh; background: #f5f5f5;
  &__profile { display: flex; align-items: center; padding: 32rpx 24rpx; background: linear-gradient(135deg, #4f46e5, #7c3aed); }
  &__avatar { width: 100rpx; height: 100rpx; border-radius: 50%; background: rgba(255,255,255,0.3); display: flex; align-items: center; justify-content: center; overflow: hidden; }
  &__avatar-img { width: 100%; height: 100%; }
  &__avatar-default { font-size: 40rpx; color: #fff; font-weight: 600; }
  &__info { margin-left: 24rpx; display: flex; flex-direction: column; gap: 8rpx; }
  &__nickname { font-size: 34rpx; font-weight: 600; color: #fff; }
  &__score { font-size: 24rpx; color: rgba(255,255,255,0.8); }
  &__login-btn { font-size: 28rpx; color: #fff; background: transparent; border: 1px solid rgba(255,255,255,0.5); border-radius: 30rpx; padding: 8rpx 32rpx; }
  &__menu { margin: 24rpx; background: #fff; border-radius: 16rpx; overflow: hidden; }
  &__menu-item { display: flex; align-items: center; padding: 24rpx; border-bottom: 1rpx solid #f5f5f5; }
  &__menu-text { flex: 1; margin-left: 16rpx; font-size: 28rpx; color: #333; }
  &__menu-arrow { font-size: 32rpx; color: #ccc; }
  &__logout { margin: 32rpx 24rpx; }
  &__logout-btn { width: 100%; height: 88rpx; border-radius: 44rpx; background: #fff; color: #ff4d4f; font-size: 30rpx; border: none; }
}
</style>
