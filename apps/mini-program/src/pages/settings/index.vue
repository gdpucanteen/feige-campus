<template>
  <view class="settings">
    <CustomNavBar :title="t('设置')" show-back />

    <!-- 账号与隐私 -->
    <view class="settings__section">
      <text class="settings__section-title">{{ t('账号与隐私') }}</text>
      <view class="settings__card">
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goEditProfile">
          <view class="fi fi--md settings__item-icon fi-pen" />
          <text class="settings__item-text">{{ t('编辑资料') }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goMyPosts">
          <view class="fi fi--md settings__item-icon fi-comment" />
          <text class="settings__item-text">{{ t('我的帖子') }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goMyFollow">
          <view class="fi fi--md settings__item-icon fi-users" />
          <text class="settings__item-text">{{ t('我的关注') }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goMyFans">
          <view class="fi fi--md settings__item-icon fi-heart" />
          <text class="settings__item-text">{{ t('我的粉丝') }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
      </view>
    </view>

    <!-- 服务与帮助 -->
    <view class="settings__section">
      <text class="settings__section-title">{{ t('服务与帮助') }}</text>
      <view class="settings__card">
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="openCustomerService">
          <view class="fi fi--md settings__item-icon fi-headset" />
          <text class="settings__item-text">{{ t('联系客服') }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goRules">
          <view class="fi fi--md settings__item-icon fi-check" />
          <text class="settings__item-text">{{ t('社区规范') }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goFeedback">
          <view class="fi fi--md settings__item-icon fi-megaphone" />
          <text class="settings__item-text">{{ t('意见反馈') }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="goAbout">
          <view class="fi fi--md settings__item-icon fi-info" />
          <text class="settings__item-text">{{ t('关于我们') }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
      </view>
    </view>

    <!-- 通用 -->
    <view class="settings__section">
      <text class="settings__section-title">{{ t('通用') }}</text>
      <view class="settings__card">
        <!-- P1-4: 暗色模式（三态: 跟随系统 / 亮色 / 暗色） -->
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="showDarkModePicker">
          <view class="fi fi--md settings__item-icon fi-moon" />
          <text class="settings__item-text">{{ t('暗色模式') }}</text>
          <text class="settings__item-value">{{ darkModeLabel }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
        <!-- Q1: 字号设置 -->
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="showFontSizePicker">
          <view class="fi fi--md settings__item-icon fi-type" />
          <text class="settings__item-text">{{ t('字体大小') }}</text>
          <text class="settings__item-value">{{ fontSizeLabel }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
        <!-- Q1: 通知开关 -->
        <view class="settings__item">
          <view class="fi fi--md settings__item-icon fi-bell" />
          <text class="settings__item-text">{{ t('消息通知') }}</text>
          <switch :checked="notificationEnabled" color="#4f46e5" @change="toggleNotification" />
        </view>
        <view class="settings__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="100" @tap="clearCache">
          <view class="fi fi--md settings__item-icon fi-trash" />
          <text class="settings__item-text">{{ t('清除缓存') }}</text>
          <view class="fi fi--xs fi-chevron-right settings__item-arrow" />
        </view>
      </view>
    </view>

    <!-- 退出登录 -->
    <view class="settings__section">
      <view class="settings__card">
        <view class="settings__item settings__item--logout t-press" hover-class="h-row" :hover-stay-time="100" @tap="handleLogout">
          <text class="settings__item-text">{{ t('退出登录') }}</text>
        </view>
      </view>
    </view>

    <!-- 版本号 -->
    <view class="settings__version">
      <text>肥哥校园 v{{ appVersion }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import { ref, computed } from 'vue'
import { storeToRefs } from 'pinia'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { useAuthStore } from '@/stores/auth'
import { useThemeStore } from '@/stores/theme'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const theme = useThemeStore()

// P1-4: 使用 storeToRefs 保持与 Store 的响应性关联
const { darkPreference, fontSize } = storeToRefs(theme)

// P1-2修复: 版本号从 package.json 编译时注入，不再硬编码
const appVersion = (process.env.APP_VERSION as string) || '2.0.0'

// P1-4: 暗色模式三态选择（跟随系统 / 亮色 / 暗色）
const darkModeLabel = computed(() => {
  const labels: Record<string, string> = {
    auto: t('跟随系统'),
    light: t('亮色'),
    dark: t('暗色'),
  }
  return labels[darkPreference.value] || t('跟随系统')
})
const showDarkModePicker = () => {
  Taro.showActionSheet({
    itemList: [t('跟随系统'), t('亮色'), t('暗色')],
    success: (res) => {
      const prefs = ['auto', 'light', 'dark'] as const
      const pref = prefs[res.tapIndex] || 'auto'
      theme.setDarkPreference(pref)
      Taro.showToast({
        title: pref === 'dark' ? t('已切换暗色模式') : pref === 'light' ? t('已切换亮色模式') : t('已切换跟随系统'),
        icon: 'none',
      })
    }
  })
}

// P1-4: 字号通过全局 Theme Store 生效
const fontSizeLabel = computed(() => {
  const labels: Record<string, string> = { small: t('小'), medium: t('标准'), large: t('大'), xlarge: t('超大') }
  return labels[fontSize.value] || t('标准')
})
const showFontSizePicker = () => {
  Taro.showActionSheet({
    itemList: [t('小'), t('标准'), t('大'), t('超大')],
    success: (res) => {
      const sizes = ['small', 'medium', 'large', 'xlarge'] as const
      const size = sizes[res.tapIndex] || 'medium'
      // 通过全局 Store 设置，所有页面即时生效
      theme.setFontSize(size)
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
  // 反馈页是当前所有平台都支持的客服入口，避免在 H5/开发工具调用不存在的原生 API。
  Taro.navigateTo({ url: '/package_misc/pages/feedback/index' })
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
        // P1-4: 保留主题设置，避免清缓存后主题丢失
        const themePref = Taro.getStorageSync('theme_darkPreference')
        const themeFontSize = Taro.getStorageSync('theme_fontSize')
        Taro.clearStorageSync()
        if (authData) Taro.setStorageSync('feige-auth', authData)
        if (themePref) Taro.setStorageSync('theme_darkPreference', themePref)
        if (themeFontSize) Taro.setStorageSync('theme_fontSize', themeFontSize)
        // P1-4: 重新初始化主题 Store 以同步状态
        theme.init()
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
/* P1-4: 全部颜色改用 CSS 变量，暗色模式由 .theme-dark class 自动切换 */
.settings {
  min-height: 100vh; background: var(--bg-primary);
  padding: 8rpx 0 calc(var(--safe-bottom) + 40rpx);

  &__section { margin: 16rpx var(--space-gutter) 0; }
  /* iOS 分组标题: 小字 + 收一点字距 + 弱化色，靠留白分组，不靠分割线 */
  &__section-title {
    font-size: var(--font-sm); font-weight: 500; color: var(--text-tertiary);
    margin: 0 0 12rpx 12rpx; display: block;
  }

  &__card {
    background: var(--bg-card);
    border: var(--hairline) solid var(--border-light);
    border-radius: var(--radius-xl);
    box-shadow: var(--shadow-sm);
    overflow: hidden;
  }

  &__item {
    display: flex; align-items: center; padding: 28rpx 28rpx;
    border-bottom: var(--hairline) solid var(--border-light);
    &:last-child { border-bottom: none; }
    &--logout { justify-content: center; }
  }

  &__item-icon {
    color: var(--text-secondary);
    margin-right: 20rpx;
    flex-shrink: 0;
  }
  &__item-text { flex: 1; min-width: 0; font-size: var(--font-md); color: var(--text-primary); letter-spacing: -0.2rpx; }
  &__item-value { font-size: var(--font-sm); color: var(--text-tertiary); margin-right: 10rpx; }
  &__item-arrow { color: var(--text-disabled); flex-shrink: 0; }

  &__item--logout &__item-text {
    flex: none; color: var(--danger); text-align: center; font-weight: 600;
  }

  &__version {
    text-align: center; padding: 56rpx 0 8rpx; color: var(--text-disabled);
    font-size: var(--font-sm); font-variant-numeric: tabular-nums;
  }
}
</style>
