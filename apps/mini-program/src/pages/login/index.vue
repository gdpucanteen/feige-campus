<template>
  <view class="login-page">
    <CustomNavBar :title="t('登录')" show-back />
    <view class="login-page__hero">
      <text style="font-size: 80rpx">🎓</text>
      <text class="login-page__title">{{ t('肥哥校园') }}</text>
      <text class="login-page__subtitle">{{ t('让校园生活更精彩') }}</text>
    </view>
    <view class="login-page__actions">
      <button class="login-page__btn login-page__btn--primary" :loading="loading" @tap="handleWxLogin">{{ t('微信一键登录') }}</button>
    </view>
    <view class="login-page__footer">
      <text class="login-page__agreement">登录即代表同意《用户协议》和《隐私政策》</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { authApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const auth = useAuthStore()

interface WxLoginResult {
  userId: string
  nickname: string
  avatarUrl: string | null
  accessToken: string
  refreshToken: string
  schoolId?: number
}

const handleWxLogin = async () => {
  loading.value = true
  try {
    const { code } = await Taro.login()
    // 修复Bug#60: 移除 any 类型，使用明确的接口类型
    const result = await authApi.wxLogin(code) as WxLoginResult
    auth.login({
      user: { id: result.userId, nickname: result.nickname || t('校园用户'), avatarUrl: result.avatarUrl, gender: 0, score: 0 },
      accessToken: result.accessToken, refreshToken: result.refreshToken,
      schoolId: result.schoolId || 1,
    })
    Taro.showToast({ title: t('登录成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch (err) {
    // 修复Bug#60: 区分不同错误类型给出更友好的提示
    const errorMsg = err instanceof Error ? err.message : t('登录失败')
    Taro.showToast({ title: errorMsg, icon: 'none' })
  } finally {
    loading.value = false
  }
}
</script>

<style lang="scss">
.login-page {
  min-height: 100vh; background: #fff;
  &__hero { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0 80rpx; }
  &__title { font-size: 48rpx; font-weight: 700; color: #1a1a1a; margin-top: 24rpx; }
  &__subtitle { font-size: 28rpx; color: #999; margin-top: 8rpx; }
  &__actions { padding: 0 48rpx; }
  &__btn { width: 100%; height: 88rpx; border-radius: 44rpx; font-size: 32rpx; display: flex; align-items: center; justify-content: center; border: none; }
  &__btn--primary { background: #4f46e5; color: #fff; }
  &__footer { padding: 48rpx; text-align: center; }
  &__agreement { font-size: 24rpx; color: #ccc; }
}
</style>
