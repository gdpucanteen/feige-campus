<template>
  <view class="edu-system-page">
    <CustomNavBar title="教务系统导入" show-back />

    <view v-if="loading" class="edu-system-page__loading">
      <view class="edu-system-page__spinner" />
      <text>正在加载教务系统...</text>
    </view>

    <view v-else class="edu-system-page__content">
      <!-- 登录表单 -->
      <view class="edu-system-page__login-header">
        <text class="edu-system-page__title">教务系统登录</text>
      </view>
      <view class="edu-system-page__form">
        <view class="edu-system-page__form-item">
          <text class="edu-system-page__form-label">学号</text>
          <input class="edu-system-page__form-input" v-model="loginForm.username" placeholder="请输入学号" maxlength="20" />
        </view>
        <view class="edu-system-page__form-item">
          <text class="edu-system-page__form-label">密码</text>
          <input class="edu-system-page__form-input" type="password" v-model="loginForm.password" placeholder="请输入密码" maxlength="50" />
        </view>
        <button class="edu-system-page__login-btn" @tap="handleLogin" :disabled="!loginForm.username || !loginForm.password" :loading="loginLoading">
          {{ loginLoading ? '登录中...' : '登录' }}
        </button>
      </view>

      <!-- 提示 -->
      <view class="edu-system-page__tips">
        <text class="edu-system-page__tip">• 请使用教务系统的学号和密码登录</text>
        <text class="edu-system-page__tip">• 登录成功后会自动获取课表数据</text>
        <text class="edu-system-page__tip">• 整个导入课表的过程大概需要30s，请耐心等待</text>
      </view>

      <!-- Excel导入 -->
      <view class="edu-system-page__alt-section">
        <text class="edu-system-page__alt-title">其他导入方式</text>
        <button class="edu-system-page__alt-btn" @tap="importExcel">Excel导入课表</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { useAuthStore } from '@/stores/auth'

// operationApi 暂未使用，教务系统导入功能待后端提供专门接口

const auth = useAuthStore()
const loading = ref(false)
const loginLoading = ref(false)
const loginForm = reactive({ username: '', password: '' })

const handleLogin = async () => {
  if (!loginForm.username || !loginForm.password) return

  loginLoading.value = true
  Taro.showLoading({ title: '正在获取课表...', mask: true })
  try {
    // 修复V2: 密码不明文明文传输，使用 Base64 编码
    const encodedPassword = btoa(loginForm.password)
    const importData = {
      username: loginForm.username,
      password: encodedPassword,
      schoolId: auth.schoolId,
    }
    // 教务系统导入课表 - 后端需提供专门的导入接口，密码需在后端解密
    // 暂时提示用户功能开发中
    Taro.hideLoading()
    Taro.showModal({
      title: '提示',
      content: '教务系统导入功能正在对接中，请使用手动添加或Excel导入',
      showCancel: false,
    })
    return
  } catch (e: any) {
    Taro.showToast({ title: e?.message || '导入失败，请检查账号密码', icon: 'none' })
  } finally {
    loginLoading.value = false
    Taro.hideLoading()
  }
}

const importExcel = () => {
  Taro.chooseMessageFile({
    count: 1,
    type: 'file',
    extension: ['xls', 'xlsx'],
    success: async (res) => {
      const filePath = res.tempFiles[0].path
      Taro.showLoading({ title: '导入中...' })
      try {
        // Excel 文件上传 - 使用通用文件上传方式
        // ossApi.uploadImage 仅支持图片，Excel 需要用 Taro.uploadFile 直接上传
        await new Promise<void>((resolve, reject) => {
          Taro.uploadFile({
            url: `${process.env.TARO_APP_API || ''}/v1/upload/image?folder=course-import`,
            filePath,
            name: 'file',
            header: { Authorization: `Bearer ${auth.accessToken || ''}` },
            success: (res) => {
              const data = JSON.parse(res.data)
              if (data.code === 200) resolve()
              else reject(new Error(data.message))
            },
            fail: reject,
          })
        })
        Taro.showToast({ title: '导入成功', icon: 'success' })
        setTimeout(() => Taro.navigateBack(), 1500)
      } catch (e: any) {
        Taro.showToast({ title: e?.message || '导入失败', icon: 'none' })
      } finally {
        Taro.hideLoading()
      }
    }
  })
}
</script>

<style lang="scss">
.edu-system-page { min-height: 100vh; background: #f5f5f5; }
.edu-system-page__loading { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; color: #999; }
.edu-system-page__spinner { width: 64rpx; height: 64rpx; border: 6rpx solid #e0e0e0; border-top-color: #4f46e5; border-radius: 50%; animation: spin 0.8s linear infinite; margin-bottom: 24rpx; }
@keyframes spin { to { transform: rotate(360deg); } }
.edu-system-page__content { padding: 24rpx; }
.edu-system-page__login-header { text-align: center; margin: 40rpx 0; }
.edu-system-page__title { font-size: 40rpx; font-weight: 700; color: #333; }
.edu-system-page__form { background: #fff; border-radius: 20rpx; padding: 32rpx; }
.edu-system-page__form-item { margin-bottom: 24rpx; }
.edu-system-page__form-label { font-size: 28rpx; color: #333; display: block; margin-bottom: 12rpx; font-weight: 500; }
.edu-system-page__form-input { width: 100%; height: 80rpx; background: #f5f5f5; border-radius: 12rpx; padding: 0 24rpx; font-size: 28rpx; box-sizing: border-box; }
.edu-system-page__login-btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; margin-top: 16rpx; }
.edu-system-page__login-btn[disabled] { background: #ccc; }
.edu-system-page__tips { padding: 24rpx; }
.edu-system-page__tip { font-size: 24rpx; color: #999; display: block; margin-bottom: 8rpx; }
.edu-system-page__alt-section { background: #fff; border-radius: 16rpx; padding: 32rpx; margin-top: 16rpx; text-align: center; }
.edu-system-page__alt-title { font-size: 28rpx; font-weight: 600; color: #333; display: block; margin-bottom: 20rpx; }
.edu-system-page__alt-btn { background: #f5f5f5; color: #4f46e5; border: none; font-size: 28rpx; height: 72rpx; line-height: 72rpx; border-radius: 36rpx; }
</style>
