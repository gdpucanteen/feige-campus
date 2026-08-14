<template>
  <view class="settings">
    <CustomNavBar :title="t('设置')" show-back />

    <!-- 账号与隐私 -->
    <view class="settings__section">
      <text class="settings__section-title">{{ t('账号与隐私') }}</text>
      <view class="settings__card">
        <view class="settings__item" @tap="goEditProfile">
          <text class="settings__item-icon">👤</text>
          <text class="settings__item-text">{{ t('编辑资料') }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
        <view class="settings__item" @tap="goMyPosts">
          <text class="settings__item-icon">📝</text>
          <text class="settings__item-text">{{ t('我的帖子') }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
        <view class="settings__item" @tap="goMyFollow">
          <text class="settings__item-icon">👥</text>
          <text class="settings__item-text">{{ t('我的关注') }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
        <view class="settings__item" @tap="goMyFans">
          <text class="settings__item-icon">❤️</text>
          <text class="settings__item-text">{{ t('我的粉丝') }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
      </view>
    </view>

    <!-- 服务与帮助 -->
    <view class="settings__section">
      <text class="settings__section-title">{{ t('服务与帮助') }}</text>
      <view class="settings__card">
        <view class="settings__item" @tap="openCustomerService">
          <text class="settings__item-icon">🎧</text>
          <text class="settings__item-text">{{ t('联系客服') }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
        <view class="settings__item" @tap="goRules">
          <text class="settings__item-icon">📋</text>
          <text class="settings__item-text">{{ t('社区规范') }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
        <view class="settings__item" @tap="goFeedback">
          <text class="settings__item-icon">💬</text>
          <text class="settings__item-text">{{ t('意见反馈') }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
        <view class="settings__item" @tap="goAbout">
          <text class="settings__item-icon">ℹ️</text>
          <text class="settings__item-text">{{ t('关于我们') }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
      </view>
    </view>

    <!-- 通用 -->
    <view class="settings__section">
      <text class="settings__section-title">{{ t('通用') }}</text>
      <view class="settings__card">
        <!-- Q1: 暗色模式切换 -->
        <view class="settings__item">
          <text class="settings__item-icon">🌙</text>
          <text class="settings__item-text">{{ t('暗色模式') }}</text>
          <switch :checked="darkMode" color="#4f46e5" @change="toggleDarkMode" />
        </view>
        <!-- Q1: 字号设置 -->
        <view class="settings__item" @tap="showFontSizePicker">
          <text class="settings__item-icon">🔤</text>
          <text class="settings__item-text">{{ t('字体大小') }}</text>
          <text class="settings__item-value">{{ fontSizeLabel }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
        <!-- Q1: 通知开关 -->
        <view class="settings__item">
          <text class="settings__item-icon">🔔</text>
          <text class="settings__item-text">{{ t('消息通知') }}</text>
          <switch :checked="notificationEnabled" color="#4f46e5" @change="toggleNotification" />
        </view>
        <view class="settings__item" @tap="clearCache">
          <text class="settings__item-icon">🗑️</text>
          <text class="settings__item-text">{{ t('清除缓存') }}</text>
          <text class="settings__item-arrow">›</text>
        </view>
      </view>
    </view>

    <!-- 退出登录 -->
    <view class="settings__section">
      <view class="settings__card">
        <view class="settings__item settings__item--logout" @tap="handleLogout">
          <text class="settings__item-text">{{ t('退出登录') }}</text>
        </view>
      </view>
    </view>

    <!-- 版本号 -->
    <view class="settings__version">
      <text>肥哥校园 v2.0.0</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import { ref, computed } from 'vue'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

// Q1: 暗色模式
const darkMode = ref(Taro.getStorageSync('setting_darkMode') || false)
const toggleDarkMode = (e: Event) => {
  const detail = (e as unknown as Taro.MpEvent).detail as { value: boolean }
  darkMode.value = detail.value
  Taro.setStorageSync('setting_darkMode', darkMode.value)
  Taro.showToast({ title: darkMode.value ? t('已切换暗色模式') : t('已切换亮色模式'), icon: 'none' })
}

// Q1: 字号设置
const fontSize = ref(Taro.getStorageSync('setting_fontSize') || 'medium')
const fontSizeLabel = computed(() => {
  const labels: Record<string, string> = { small: t('小'), medium: t('标准'), large: t('大'), xlarge: t('超大') }
  return labels[fontSize.value] || t('标准')
})
const showFontSizePicker = () => {
  Taro.showActionSheet({
    itemList: [t('小'), t('标准'), t('大'), t('超大')],
    success: (res) => {
      const sizes = ['small', 'medium', 'large', 'xlarge']
      fontSize.value = sizes[res.tapIndex] || 'medium'
      Taro.setStorageSync('setting_fontSize', fontSize.value)
      Taro.showToast({ title: t('已设置'), icon: 'success' })
    }
  })
}

// Q1: 通知开关
const notificationEnabled = ref(Taro.getStorageSync('setting_notification') !== false)
const toggleNotification = (e: Event) => {
  const detail = (e as unknown as Taro.MpEvent).detail as { value: boolean }
  notificationEnabled.value = detail.value
  Taro.setStorageSync('setting_notification', notificationEnabled.value)
}

const goEditProfile = () => {
  Taro.navigateTo({ url: '/pages/edit-profile/index' })
}

const goMyPosts = () => {
  Taro.navigateTo({ url: '/pages/my-posts/index' })
}

const goMyFollow = () => {
  Taro.navigateTo({ url: '/pages/my-follow/index' })
}

const goMyFans = () => {
  Taro.navigateTo({ url: '/pages/my-fans/index' })
}

const openCustomerService = () => {
  Taro.showToast({ title: t('客服功能开发中'), icon: 'none' })
}

const goRules = () => {
  Taro.navigateTo({ url: '/package_misc/pages/rules/index' })
}

// AH1: 意见反馈
const goFeedback = () => {
  Taro.navigateTo({ url: '/package_misc/pages/feedback/index' })
}

const goAbout = () => {
  Taro.showModal({
    title: t('关于我们'),
    content: t('肥哥校园 — 专注校园生活服务\n\n如有问题请联系客服'),
    showCancel: false,
    confirmText: t('知道了'),
  })
}

const clearCache = () => {
  Taro.showModal({
    title: t('提示'), content: t('确定清除缓存吗？'),
    success: (res) => {
      if (res.confirm) {
        // 保留登录信息，只清除其他缓存
        const authData = Taro.getStorageSync('feige-auth')
        Taro.clearStorageSync()
        if (authData) Taro.setStorageSync('feige-auth', authData)
        Taro.showToast({ title: t('缓存已清除'), icon: 'success' })
      }
    }
  })
}

const handleLogout = () => {
  Taro.showModal({
    title: t('提示'), content: t('确定退出登录吗？'),
    success: (res) => {
      if (res.confirm) {
        auth.logout()
        Taro.showToast({ title: t('已退出'), icon: 'success' })
        setTimeout(() => Taro.reLaunch({ url: '/pages/login/index' }), 800)
      }
    }
  })
}
</script>

<style lang="scss">
.settings {
  min-height: 100vh; background: #f5f5f5; padding-bottom: env(safe-area-inset-bottom);

  &__section { margin: 24rpx; }
  &__section-title { font-size: 24rpx; color: #999; margin-left: 12rpx; margin-bottom: 12rpx; display: block; }

  &__card { background: #fff; border-radius: 16rpx; overflow: hidden; }

  &__item {
    display: flex; align-items: center; padding: 28rpx 24rpx;
    border-bottom: 1px solid #f5f5f5;
    &:last-child { border-bottom: none; }
    &--logout { justify-content: center; }
  }

  &__item-icon { font-size: 36rpx; margin-right: 16rpx; }
  &__item-text { flex: 1; font-size: 28rpx; color: #333; }
  &__item-value { font-size: 26rpx; color: #999; margin-right: 8rpx; }
  &__item-arrow { font-size: 36rpx; color: #ccc; }

  &__item--logout &__item-text { flex: none; color: #ff4d4f; text-align: center; }

  &__version {
    text-align: center; padding: 48rpx 0; color: #ccc; font-size: 24rpx;
  }
}

@media (prefers-color-scheme: dark) {
  .settings {
    background: #121212;
    &__card { background: #1e1e1e; }
    &__item { border-bottom-color: #333; }
    &__item-text { color: #f5f5f5; }
    &__section-title { color: #666; }
  }
}
</style>
