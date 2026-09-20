<template>
  <view class="edu-system-page">
    <CustomNavBar :title="t('教务系统导入')" show-back />

    <view class="edu-system-page__content">
      <!-- 登录表单 -->
      <view class="edu-system-page__login-header">
        <text class="edu-system-page__title">{{ t('教务系统登录') }}</text>
        <text class="edu-system-page__subtitle">{{ t('广东药科大学 · 正方教务系统') }}</text>
      </view>
      <view class="edu-system-page__form">
        <view class="edu-system-page__form-item">
          <text class="edu-system-page__form-label">{{ t('学号') }}</text>
          <input v-model="loginForm.username" class="edu-system-page__form-input" :placeholder="t('请输入学号')" maxlength="20" />
        </view>
        <view class="edu-system-page__form-item">
          <text class="edu-system-page__form-label">{{ t('密码') }}</text>
          <input v-model="loginForm.password" type="password" class="edu-system-page__form-input" :placeholder="t('请输入教务系统密码')" maxlength="50" />
        </view>

        <!-- 验证码（后端探测到验证码时展示） -->
        <view v-if="captcha.hasCaptcha" class="edu-system-page__form-item">
          <text class="edu-system-page__form-label">{{ t('验证码') }}</text>
          <view class="edu-system-page__captcha-row">
            <input v-model="loginForm.captcha" class="edu-system-page__form-input edu-system-page__captcha-input" :placeholder="t('请输入验证码')" maxlength="6" />
            <image
              v-if="captcha.captchaBase64"
              class="edu-system-page__captcha-img"
              :src="captcha.captchaBase64"
              mode="aspectFit"
              @tap="loadCaptcha"
            />
            <view v-else class="edu-system-page__captcha-img edu-system-page__captcha-img--loading t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="loadCaptcha">
              <text>{{ t('点击获取') }}</text>
            </view>
          </view>
        </view>

        <button :disabled="!loginForm.username || !loginForm.password" :loading="loginLoading" class="edu-system-page__login-btn" @tap="handleLogin">
          {{ loginLoading ? t('导入中...') : t('登录并导入课表') }}
        </button>
      </view>

      <!-- 提示 -->
      <view class="edu-system-page__tips">
        <text class="edu-system-page__tip">• 使用教务系统的学号和密码登录</text>
        <text class="edu-system-page__tip">• 登录成功后自动获取本学期课表</text>
        <text class="edu-system-page__tip">• 密码仅用于本次登录，不会被保存</text>
        <text class="edu-system-page__tip">• 点击验证码图片可刷新</text>
      </view>

      <!-- Excel导入（备用方式） -->
      <view class="edu-system-page__alt-section">
        <text class="edu-system-page__alt-title">{{ t('其他导入方式') }}</text>
        <button class="edu-system-page__alt-btn" @tap="importExcel">Excel导入课表</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { reactive, ref, onMounted } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { eduSystemApi, type CaptchaResult } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { rsaEncrypt } from '@/utils/rsa'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loginLoading = ref(false)
const loginForm = reactive({ username: '', password: '', captcha: '' })
const captcha = reactive<CaptchaResult>({ sessionId: '', captchaBase64: null, hasCaptcha: false })

onMounted(() => { loadCaptcha() })

/** 获取教务系统登录验证码（同时建立会话） */
const loadCaptcha = async () => {
  try {
    const res = await eduSystemApi.getCaptcha()
    captcha.sessionId = res.sessionId
    captcha.hasCaptcha = res.hasCaptcha
    captcha.captchaBase64 = res.captchaBase64
    // 联调诊断：输出真实登录页结构，便于确认字段/加密模式是否正确
    console.warn('[edu-system] 登录页诊断', {
      finalLoginUrl: res.finalLoginUrl,
      formAction: res.formAction,
      inputFields: res.inputFields,
      hasExecution: res.hasExecution,
      rsaHint: res.rsaHint,
      hasCaptcha: res.hasCaptcha,
    })
  } catch {
    // 获取验证码失败不阻断（可能无验证码），登录时再处理
    captcha.hasCaptcha = false
  }
}

const handleLogin = async () => {
  if (!loginForm.username || !loginForm.password) return
  if (captcha.hasCaptcha && !loginForm.captcha) {
    Taro.showToast({ title: t('请输入验证码'), icon: 'none' })
    return
  }

  loginLoading.value = true
  Taro.showLoading({ title: t('正在导入课表...'), mask: true })
  try {
    // BUG-3修复: 后端 /v1/edu-system/login-import 对密码无条件执行 RSA 解密，
    // 明文提交必然返回"密码解密失败"。先取公钥再 RSA 加密后提交
    // （小程序端走 jsencrypt PKCS#1 真实加密，后端双格式解密兼容）。
    const encryptedPassword = await rsaEncrypt(loginForm.password)
    const courses = await eduSystemApi.loginImport({
      username: loginForm.username,
      password: encryptedPassword,
      captcha: loginForm.captcha || undefined,
      sessionId: captcha.sessionId,
    })
    Taro.hideLoading()
    Taro.showToast({ title: `成功导入${courses?.length || 0}门课程`, icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1500)
  } catch (e) {
    Taro.hideLoading()
    const msg = e instanceof Error ? e.message : t('导入失败，请检查账号密码')
    Taro.showToast({ title: msg, icon: 'none', duration: 2500 })
    // 登录失败后刷新验证码
    loginForm.captcha = ''
    if (captcha.hasCaptcha) loadCaptcha()
  } finally {
    loginLoading.value = false
  }
}

const importExcel = () => {
  Taro.chooseMessageFile({
    count: 1,
    type: 'file',
    extension: ['xls', 'xlsx'],
    success: async (res) => {
      const filePath = res.tempFiles[0].path
      Taro.showLoading({ title: t('导入中...') })
      try {
        // 闭环: 上传至课表导入专用端点 /v1/course/import/excel
        await new Promise<void>((resolve, reject) => {
          Taro.uploadFile({
            url: `${process.env.TARO_APP_API || ''}/v1/course/import/excel`,
            filePath,
            name: 'file',
            header: { Authorization: `Bearer ${auth.accessToken || ''}` },
            success: (r) => {
              const data = JSON.parse(r.data)
              if (data.code === 200) resolve()
              else reject(new Error(data.message))
            },
            fail: reject,
          })
        })
        Taro.showToast({ title: t('导入成功'), icon: 'success' })
        setTimeout(() => Taro.navigateBack(), 1500)
      } catch (e) {
        Taro.showToast({ title: e instanceof Error ? e.message : t('导入失败'), icon: 'none' })
      } finally {
        Taro.hideLoading()
      }
    }
  })
}
</script>

<style lang="scss">
.edu-system-page { min-height: 100vh; background: var(--bg-primary); }
.edu-system-page__content { padding: 24rpx; }
.edu-system-page__login-header { text-align: center; margin: 40rpx 0; }
.edu-system-page__title { font-size: var(--fs-40); font-weight: 700; color: var(--text-primary); display: block; }
.edu-system-page__subtitle { font-size: var(--fs-24); color: var(--text-tertiary); display: block; margin-top: 8rpx; }
.edu-system-page__form { background: var(--bg-card); border-radius: 20rpx; padding: 32rpx; }
.edu-system-page__form-item { margin-bottom: 24rpx; }
.edu-system-page__form-label { font-size: var(--fs-28); color: var(--text-primary); display: block; margin-bottom: 12rpx; font-weight: 500; }
.edu-system-page__form-input { width: 100%; height: 80rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-28); box-sizing: border-box; }
.edu-system-page__captcha-row { display: flex; align-items: center; gap: 16rpx; }
.edu-system-page__captcha-input { flex: 1; }
.edu-system-page__captcha-img { width: 200rpx; height: 80rpx; border-radius: 12rpx; background: var(--bg-primary); }
.edu-system-page__captcha-img--loading { display: flex; align-items: center; justify-content: center; font-size: var(--fs-24); color: var(--text-tertiary); }
.edu-system-page__login-btn { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; margin-top: 16rpx; }
.edu-system-page__login-btn[disabled] { background: #ccc; }
.edu-system-page__tips { padding: 24rpx; }
.edu-system-page__tip { font-size: var(--fs-24); color: var(--text-tertiary); display: block; margin-bottom: 8rpx; }
.edu-system-page__alt-section { background: var(--bg-card); border-radius: 16rpx; padding: 32rpx; margin-top: 16rpx; text-align: center; }
.edu-system-page__alt-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 20rpx; }
.edu-system-page__alt-btn { background: var(--bg-primary); color: var(--accent); border: none; font-size: var(--fs-28); height: 72rpx; line-height: 72rpx; border-radius: 36rpx; }
</style>
