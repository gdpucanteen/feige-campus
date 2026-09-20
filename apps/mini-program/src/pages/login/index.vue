<template>
  <view class="login-page">
    <CustomNavBar :title="t('登录')" show-back />
    <view class="login-page__hero animate-rise">
      <view class="login-page__mark"><text class="login-page__mark-text">肥</text></view>
      <text class="login-page__title">{{ t('肥哥校园') }}</text>
      <text class="login-page__subtitle">{{ t('让校园生活更精彩') }}</text>
    </view>

    <!-- 小程序: 微信一键登录 -->
    <view v-if="isMiniProgram" class="login-page__actions">
      <button class="login-page__btn login-page__btn--primary t-press" hover-class="h-solid" :hover-stay-time="90" :loading="loading" @tap="handleWxLogin">{{ t('微信一键登录') }}</button>
    </view>

    <!-- H5: 手机号 + 验证码登录 -->
    <view v-else class="login-page__actions">
      <view class="login-page__form">
        <input
          v-model="phoneNumber"
          class="login-page__input"
          type="number"
          :placeholder="t('请输入手机号')"
          maxlength="11"
        />
        <view class="login-page__code-row">
          <input
            v-model="smsCode"
            class="login-page__input login-page__input--code"
            type="number"
            :placeholder="t('验证码')"
            maxlength="6"
          />
          <view
            class="login-page__send-btn t-press"
            :class="{ 'login-page__send-btn--disabled': countdown > 0 || !canSendCode }"
            hover-class="h-pill" :hover-start-time="0" :hover-stay-time="80"
            @tap="handleSendCode"
          >
            <text class="num">{{ countdown > 0 ? `${countdown}s` : t('发送验证码') }}</text>
          </view>
        </view>
        <!-- P2-7: 邀请码（选填） -->
        <input
          v-model="inviteCode"
          class="login-page__input"
          :placeholder="t('邀请码（选填）')"
          :maxlength="40"
        />
        <button
          class="login-page__btn login-page__btn--primary t-press"
          hover-class="h-solid" :hover-stay-time="90"
          :loading="loading"
          :disabled="!canLogin"
          @tap="handlePhoneLogin"
        >{{ t('登录') }}</button>
      </view>
    </view>

    <!-- P1: 协议勾选 -->
    <view class="login-page__agreement-row">
      <view class="login-page__checkbox t-press" :class="{ 'login-page__checkbox--checked': agreed }" hover-class="h-icon" :hover-stay-time="60" @tap="agreed = !agreed">
        <view class="fi fi--xs fi-check" />
      </view>
      <text class="login-page__agreement-text t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="agreed = !agreed">{{ t('我已阅读并同意') }}</text>
      <text class="login-page__agreement-link t-press" hover-class="h-dim" :hover-stay-time="60" @tap.stop="showAgreement">{{ t('《用户协议》') }}</text>
      <text class="login-page__agreement-text">{{ t('和') }}</text>
      <text class="login-page__agreement-link t-press" hover-class="h-dim" :hover-stay-time="60" @tap.stop="showPrivacy">{{ t('《隐私政策》') }}</text>
    </view>

    <view class="login-page__footer">
      <text class="login-page__agreement">{{ t('登录即代表同意《用户协议》和《隐私政策》') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * T5.5 修复: h5 端登录链路断裂
 *
 * 根因: Taro.login() 是微信小程序 API，H5 环境不可用
 * 修复:
 *  - 小程序环境: 保持 Taro.login() + wxLogin 流程
 *  - H5 环境: 使用手机号 + 短信验证码登录（phoneLogin 接口）
 *  - H5 微信浏览器环境: 支持 WeChat OAuth 网页授权回调
 */
import { ref, computed, onUnmounted } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { authApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { changeLocale, type AppLocale } from '@feige/i18n'

const { t } = useI18n()
const loading = ref(false)
const auth = useAuthStore()

// P1: 协议勾选
const agreed = ref(false)
const showAgreement = () => Taro.showModal({ title: t('用户协议'), content: t('肥哥校园用户协议\n\n1. 用户应遵守相关法律法规\n2. 禁止发布违规内容\n3. 平台有权管理用户内容'), showCancel: false })
const showPrivacy = () => Taro.showModal({ title: t('隐私政策'), content: t('肥哥校园隐私政策\n\n1. 我们重视您的隐私\n2. 仅收集必要信息\n3. 不会向第三方分享'), showCancel: false })

// P1: 登录前校验协议
const checkAgreement = (): boolean => {
  if (!agreed.value) {
    Taro.showToast({ title: t('请先同意用户协议和隐私政策'), icon: 'none' })
    return false
  }
  return true
}

/** 环境检测 */
const env = Taro.getEnv()
const isMiniProgram = env === Taro.ENV_TYPE.WEAPP

/** H5 手机登录表单状态 */
const phoneNumber = ref('')
const smsCode = ref('')
// P2-7: 邀请码（分享链路参数自动填充，H5 也可手动输入）
const router = Taro.useRouter()
const inviteCode = ref(String(router.params?.inviteCode || ''))
const countdown = ref(0)
let countdownTimer: ReturnType<typeof setInterval> | null = null

/** 手机号格式校验 */
const isPhoneValid = computed(() => /^1[3-9]\d{9}$/.test(phoneNumber.value))
const canSendCode = computed(() => isPhoneValid.value && countdown.value === 0)
const canLogin = computed(() => isPhoneValid.value && smsCode.value.length === 6)

interface WxLoginResult {
  userId: string
  nickname: string
  avatarUrl: string | null
  accessToken: string
  refreshToken: string
  schoolId?: number
  locale?: AppLocale | null
}

const applyLoginLocale = async (locale?: AppLocale | null) => {
  if (locale) await changeLocale(locale)
}

/** 小程序微信登录 */
const handleWxLogin = async () => {
  if (!checkAgreement()) return
  loading.value = true
  try {
    const { code } = await Taro.login()
    // P2-7: 分享链路携带的邀请码
    const inviteCode = (router?.params?.inviteCode as string) || ''
    const result = await authApi.wxLogin(code, undefined, inviteCode || undefined) as WxLoginResult
    auth.login({
      user: { id: result.userId, nickname: result.nickname || t('校园用户'), avatarUrl: result.avatarUrl, gender: 0, score: 0 },
      accessToken: result.accessToken, refreshToken: result.refreshToken,
      schoolId: result.schoolId || 1,
    })
    await applyLoginLocale(result.locale)
    Taro.showToast({ title: t('登录成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch (err) {
    const errorMsg = err instanceof Error ? err.message : t('登录失败')
    Taro.showToast({ title: errorMsg, icon: 'none' })
  } finally {
    loading.value = false
  }
}

/** H5: 发送短信验证码 */
const handleSendCode = async () => {
  if (!checkAgreement()) return
  if (!canSendCode.value) return
  try {
    // 获取 RSA 公钥并加密手机号
    const publicKey = await authApi.getPublicKey() as string
    const encryptedPhone = await rsaEncrypt(phoneNumber.value, publicKey)
    await authApi.sendSmsCode(encryptedPhone)
    Taro.showToast({ title: t('验证码已发送'), icon: 'none' })
    // 启动倒计时
    countdown.value = 60
    countdownTimer = setInterval(() => {
      countdown.value--
      if (countdown.value <= 0 && countdownTimer) {
        clearInterval(countdownTimer)
        countdownTimer = null
      }
    }, 1000)
  } catch (err) {
    const errorMsg = err instanceof Error ? err.message : t('发送失败')
    Taro.showToast({ title: errorMsg, icon: 'none' })
  }
}

/** H5: 手机号 + 验证码登录 */
const handlePhoneLogin = async () => {
  if (!checkAgreement()) return
  if (!canLogin.value) return
  loading.value = true
  try {
    const publicKey = await authApi.getPublicKey() as string
    const encryptedPhone = await rsaEncrypt(phoneNumber.value, publicKey)
    const result = await authApi.phoneLogin(encryptedPhone, smsCode.value, inviteCode.value || undefined) as WxLoginResult
    auth.login({
      user: { id: result.userId, nickname: result.nickname || t('校园用户'), avatarUrl: result.avatarUrl, gender: 0, score: 0 },
      accessToken: result.accessToken, refreshToken: result.refreshToken,
      schoolId: result.schoolId || 1,
    })
    await applyLoginLocale(result.locale)
    Taro.showToast({ title: t('登录成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch (err) {
    const errorMsg = err instanceof Error ? err.message : t('登录失败')
    Taro.showToast({ title: errorMsg, icon: 'none' })
  } finally {
    loading.value = false
  }
}

/**
 * RSA 加密（H5 环境使用 Web Crypto API）
 * 将 PEM 格式公钥转为 CryptoKey，然后 RSA-OAEP 加密
 */
async function rsaEncrypt(plainText: string, publicKeyBase64: string): Promise<string> {
  // 将 base64 公钥转为 ArrayBuffer
  const binaryString = atob(publicKeyBase64)
  const bytes = new Uint8Array(binaryString.length)
  for (let i = 0; i < binaryString.length; i++) {
    bytes[i] = binaryString.charCodeAt(i)
  }

  // 导入公钥 (SPKI 格式)
  const cryptoKey = await crypto.subtle.importKey(
    'spki',
    bytes.buffer,
    { name: 'RSA-OAEP', hash: 'SHA-256' },
    false,
    ['encrypt']
  )

  // 加密
  const encoded = new TextEncoder().encode(plainText)
  const encrypted = await crypto.subtle.encrypt(
    { name: 'RSA-OAEP' },
    cryptoKey,
    encoded
  )

  // 转为 base64
  const encryptedBytes = new Uint8Array(encrypted)
  let result = ''
  for (let i = 0; i < encryptedBytes.length; i++) {
    result += String.fromCharCode(encryptedBytes[i])
  }
  return btoa(result)
}

/** H5: 检查 URL 中是否有微信 OAuth 回调 code */
useLoad(() => {
  if (!isMiniProgram) {
    // H5 微信 OAuth 回调: URL 中会携带 code 参数
    const urlParams = new URLSearchParams(window.location.search)
    const wxCode = urlParams.get('code')
    if (wxCode) {
      handleWxOAuthCallback(wxCode)
    }
  }
})

/** H5 微信 OAuth 回调处理 */
const handleWxOAuthCallback = async (code: string) => {
  loading.value = true
  try {
    const result = await authApi.wxLogin(code) as WxLoginResult
    auth.login({
      user: { id: result.userId, nickname: result.nickname || t('校园用户'), avatarUrl: result.avatarUrl, gender: 0, score: 0 },
      accessToken: result.accessToken, refreshToken: result.refreshToken,
      schoolId: result.schoolId || 1,
    })
    await applyLoginLocale(result.locale)
    Taro.showToast({ title: t('登录成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch (err) {
    const errorMsg = err instanceof Error ? err.message : t('登录失败')
    Taro.showToast({ title: errorMsg, icon: 'none' })
  } finally {
    loading.value = false
  }
}

onUnmounted(() => {
  if (countdownTimer) clearInterval(countdownTimer)
})
</script>

<style lang="scss">
/* 只写一份亮色：暗色由 app.scss 令牌双通道自动切换。
   原先这里另有一块 @media (prefers-color-scheme: dark) 硬编码 #121212/#1e1e1e，
   手动暗色（系统仍为亮色）时整块不生效 —— 登录页会是白底黑字反色失效。 */
.login-page {
  min-height: 100vh;
  padding-bottom: calc(var(--safe-bottom) + 48rpx);
  background: var(--bg-primary);

  &__hero { display: flex; flex-direction: column; align-items: center; padding: 104rpx 0 76rpx; }

  /* 品牌字标代替 emoji：跨机型一致，且是整页唯一的强调面 */
  &__mark {
    width: 140rpx; height: 140rpx; border-radius: 44rpx;
    display: flex; align-items: center; justify-content: center;
    background: var(--gradient-accent);
    box-shadow: 0 10rpx 30rpx -8rpx var(--accent-glow), inset 0 1rpx 0 var(--glass-highlight);
  }
  &__mark-text { font-size: var(--fs-68); font-weight: 700; color: var(--accent-contrast); letter-spacing: -2rpx; }

  &__title {
    font-size: var(--font-2xl); font-weight: 700; color: var(--text-primary);
    letter-spacing: -1.6rpx; margin-top: 32rpx;
  }
  &__subtitle { font-size: var(--font-md); color: var(--text-tertiary); margin-top: 10rpx; letter-spacing: 0.4rpx; }

  &__actions { padding: 0 48rpx; }
  &__form { display: flex; flex-direction: column; gap: 20rpx; }

  /* iOS 内嵌分组输入框：填充底 + 无描边，聚焦时才浮出卡片底与焦点环 */
  &__input {
    width: 100%; height: 96rpx; padding: 0 28rpx;
    background: var(--bg-fill);
    border: none; border-radius: var(--radius-lg);
    font-size: var(--font-lg); color: var(--text-primary);
    box-sizing: border-box;
    transition: background-color var(--dur-normal) var(--ease-default),
                box-shadow var(--dur-normal) var(--ease-default);
    &::placeholder { color: var(--text-disabled); }
    &:focus {
      background: var(--bg-card);
      box-shadow: 0 0 0 2rpx var(--accent-bg), inset 0 0 0 1rpx rgba(var(--accent-rgb), 0.4);
    }
    &--code { flex: 1; }
  }
  &__code-row { display: flex; gap: 16rpx; align-items: center; }

  &__send-btn {
    height: 96rpx; padding: 0 30rpx;
    display: flex; align-items: center; justify-content: center;
    background: var(--accent-bg); color: var(--accent);
    border-radius: var(--radius-lg);
    font-size: var(--font-sm); font-weight: 600; white-space: nowrap;
    transition: background-color var(--dur-fast) var(--ease-default);
    &--disabled { background: var(--bg-fill); color: var(--text-disabled); }
  }

  &__btn {
    width: 100%; height: 96rpx; margin-top: 12rpx;
    border-radius: var(--radius-full);
    font-size: var(--font-lg); font-weight: 600; letter-spacing: -0.4rpx;
    display: flex; align-items: center; justify-content: center;
    border: none; &::after { border: none; }
  }
  &__btn--primary {
    background: var(--gradient-accent);
    color: var(--accent-contrast);
    box-shadow: 0 8rpx 24rpx -8rpx var(--accent-glow);
    &[disabled] { opacity: 0.42; box-shadow: none; }
  }

  &__footer { padding: 48rpx 48rpx 0; text-align: center; }
  &__agreement { font-size: var(--font-sm); color: var(--text-disabled); line-height: 1.6; }

  &__agreement-row { display: flex; align-items: center; justify-content: center; padding: 36rpx 48rpx 0; flex-wrap: wrap; gap: 6rpx; }
  &__checkbox {
    width: 40rpx; height: 40rpx; border-radius: 50%; flex-shrink: 0;
    display: flex; align-items: center; justify-content: center;
    border: 2rpx solid var(--border-dark); color: transparent;
    transition: background-color var(--dur-fast) var(--ease-default),
                border-color var(--dur-fast) var(--ease-default),
                color var(--dur-fast) var(--ease-default);
  }
  &__checkbox--checked { background: var(--accent); border-color: var(--accent); color: var(--accent-contrast); }
  &__agreement-text { font-size: var(--font-sm); color: var(--text-tertiary); }
  &__agreement-link { font-size: var(--font-sm); color: var(--accent); padding: 4rpx 2rpx; }
}
</style>
