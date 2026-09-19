<template>
  <view class="v2-auth">
    <view v-if="state === 'loading'" class="v2-auth__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-auth__phase v2-auth__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-auth__retry" :disabled="isSubmitting" @tap="loadSession">重试</button>
    </view>

    <!-- 未登录（empty）：登录表单 -->
    <view v-else-if="state === 'empty'" class="v2-auth__panel">
      <text class="v2-auth__title">登录肥哥校园</text>
      <input v-model="identifier" class="v2-auth__input" placeholder="手机号 / 账号" />
      <input v-model="credential" class="v2-auth__input" password placeholder="登录口令" />
      <view class="v2-auth__row" @tap="trustDevice = !trustDevice">
        <text>{{ trustDevice ? '☑' : '☐' }} 信任本设备</text>
      </view>
      <button
        class="v2-auth__primary"
        :disabled="isSubmitting || !canLogin"
        @tap="handleLogin"
      >{{ isSubmitting ? '登录中…' : '登录' }}</button>
      <text v-if="errorText" class="v2-auth__error">{{ errorText }}</text>
    </view>

    <!-- 已登录（success）：身份 + 认证状态 -->
    <view v-else class="v2-auth__panel">
      <view class="v2-auth__card">
        <text class="v2-auth__nickname">{{ currentUser?.nickname }}</text>
        <text class="v2-auth__meta">租户 {{ currentUser?.tenantName ?? currentUser?.tenantId }}</text>
        <text class="v2-auth__meta">认证状态：{{ verificationLabel }}</text>
      </view>

      <button class="v2-auth__ghost" :disabled="verifying" @tap="handleLogout">退出登录</button>

      <!-- 认证提交入口：仅未认证/被拒/过期可见 -->
      <view v-if="showVerifyEntry" class="v2-auth__card v2-auth__card--verify">
        <text class="v2-auth__section">提交学生认证</text>
        <input v-model="verifyForm.studentNumber" class="v2-auth__input" placeholder="学号" />
        <picker :range="verificationTypeLabels" :value="verificationTypeIndex" @change="onVerificationTypeChange">
          <view class="v2-auth__input v2-auth__input--picker">材料类型：{{ verificationTypeLabels[verificationTypeIndex] }}</view>
        </picker>
        <button
          class="v2-auth__primary"
          :disabled="verifying || !canSubmitVerify"
          @tap="handleVerify"
        >{{ verifying ? '提交中…' : '提交认证' }}</button>
        <text v-if="verifyFeedback" :class="verifyOk ? 'v2-auth__ok' : 'v2-auth__error'">{{ verifyFeedback }}</text>
      </view>
      <view v-else-if="verification" class="v2-auth__card">
        <text class="v2-auth__meta">{{ verificationLabel }}（{{ verification.studentNumberMasked ?? '' }}）</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：登录 + 学生认证状态/提交入口。
 * 只依赖 v2 身份接口与 v2 client（不 import V1 页面/服务）。
 * 租户上下文由服务端从 access token 得出，本页绝不提交 schoolId。
 */
import { computed, onMounted, ref } from 'vue'
import { V2ApiError, apiClient, createTaroTokenStore, type AuthTokens } from '../../services/api/client'
import { IDENTITY_PATHS, login, logout, me, myVerification, submitVerification } from '../../services/api/identity'
import type { CurrentUser, StudentVerification } from '../../services/api/identity'
import { errorTextOf, type PagePhase } from '../shared/page-utils'

const tokenStore = createTaroTokenStore()
const state = ref<PagePhase>('loading')
const errorText = ref('')
const currentUser = ref<CurrentUser | null>(null)
const verification = ref<StudentVerification | null>(null)

const identifier = ref('')
const credential = ref('')
const trustDevice = ref(false)

const verifying = ref(false)
const verifyFeedback = ref('')
const verifyOk = ref(false)
const verifyForm = ref({ studentNumber: '' })

/** 材料类型只有两种可自助提交（契约同名枚举）：学校代码不再由页面提交——提交到哪所学校由令牌决定。 */
const VERIFICATION_TYPES = ['STUDENT_CARD', 'ENROLLMENT_PROOF'] as const
const verificationTypeLabels = ['学生证照片', '在读证明']
const verificationTypeIndex = ref(0)

function onVerificationTypeChange(event: { detail?: { value?: number | string } }): void {
  const raw = Number(event?.detail?.value ?? 0)
  verificationTypeIndex.value = Number.isNaN(raw) ? 0 : Math.min(Math.max(raw, 0), VERIFICATION_TYPES.length - 1)
}

const canLogin = computed(() => identifier.value.trim().length > 0 && credential.value.length > 0)
/** 模板分支内的 state 已被 vue-tsc 收窄，提交中判定统一走该计算属性避免无交叠比较。 */
const isSubmitting = computed(() => state.value === 'submitting')
const canSubmitVerify = computed(() => verifyForm.value.studentNumber.trim().length >= 4)

const verificationLabel = computed(() => {
  const status = verification.value?.status ?? currentUser.value?.verification
  const labels: Record<string, string> = {
    UNVERIFIED: '未认证',
    PENDING: '审核中',
    VERIFIED: '已认证',
    REJECTED: '已驳回',
    EXPIRED: '已过期',
    REVOKED: '已撤销',
  }
  return status ? (labels[status] ?? status) : '未知'
})

/** 服务端认证状态未达标时才展示提交入口（按钮可用性来自服务端字段，不来自本地猜测）。 */
const showVerifyEntry = computed(() => {
  const status = verification.value?.status ?? currentUser.value?.verification ?? 'UNVERIFIED'
  return status !== 'VERIFIED' && status !== 'PENDING'
})

async function loadSession(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    currentUser.value = await me()
    try {
      verification.value = await myVerification()
    } catch {
      verification.value = null
    }
    state.value = 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause)
    state.value = 'error'
  }
}

async function handleLogin(): Promise<void> {
  if (!canLogin.value || state.value === 'submitting') return
  state.value = 'submitting'
  errorText.value = ''
  try {
    const tokens: AuthTokens = await login({
      identifier: identifier.value.trim(),
      credential: credential.value,
      trustDevice: trustDevice.value,
    }, { skipRetry: true })
    tokenStore.saveTokens(tokens)
    await loadSession()
  } catch (cause) {
    errorText.value = errorTextOf(cause, '登录失败，请检查账号与口令')
    state.value = 'empty'
  }
}

async function handleVerify(): Promise<void> {
  if (!canSubmitVerify.value || verifying.value) return
  verifying.value = true
  verifyFeedback.value = ''
  try {
    verification.value = await submitVerification({
      studentNumber: verifyForm.value.studentNumber.trim(),
      verificationType: VERIFICATION_TYPES[verificationTypeIndex.value],
    }, { skipRetry: true })
    verifyOk.value = true
    // 材料改为"申请后由服务端签发一次性上传槽"：拿到 uploadUrl 才提示去上传，否则只说在审。
    verifyFeedback.value = verification.value?.uploadUrl
      ? '已受理，请在有效期内上传证明材料'
      : '已提交，等待学校审核'
  } catch (cause) {
    verifyOk.value = false
    verifyFeedback.value = cause instanceof V2ApiError && cause.code === 'STUDENT_VERIFICATION_DUPLICATE'
      ? '已存在待审核/已通过的认证，请勿重复提交'
      : errorTextOf(cause, '提交失败，请稍后重试')
  } finally {
    verifying.value = false
  }
}

async function handleLogout(): Promise<void> {
  try {
    await logout({ scope: 'CURRENT_SESSION' }, { skipRetry: true }).catch(() => undefined)
  } finally {
    tokenStore.clear()
    // 退出后旧租户读缓存整体失效，避免下个账号读到上一账号的数据
    apiClient.clearCache()
    currentUser.value = null
    verification.value = null
    state.value = 'empty'
  }
}

/** 供测试与页面栈外部观察五态。 */
defineExpose({
  state,
  errorText,
  currentUser,
  verification,
  verificationLabel,
  showVerifyEntry,
  verifying,
  verifyFeedback,
  loadSession,
  handleLogin,
  handleVerify,
  handleLogout,
  IDENTITY_PATHS,
})

onMounted(() => {
  if (tokenStore.getAccessToken()) void loadSession()
  else state.value = 'empty'
})
</script>

<style lang="scss">
.v2-auth {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase { padding: 120rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__panel { display: flex; flex-direction: column; gap: 24rpx; }
  &__title { font-size: 40rpx; font-weight: 700; text-align: center; color: #1f2329; }
  &__card {
    background: #fff; border-radius: 16rpx; padding: 32rpx;
    display: flex; flex-direction: column; gap: 16rpx;
    &--verify { border: 2rpx solid #e5e6eb; }
  }
  &__nickname { font-size: 34rpx; font-weight: 600; color: #1f2329; }
  &__meta { font-size: 26rpx; color: #646a73; }
  &__section { font-size: 30rpx; font-weight: 600; color: #1f2329; }
  &__input {
    height: 80rpx; padding: 0 24rpx; background: #fff;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__row { font-size: 26rpx; color: #4f46e5; }
  &__primary {
    height: 84rpx; line-height: 84rpx; background: #4f46e5; color: #fff;
    border-radius: 12rpx; font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__ghost {
    height: 80rpx; line-height: 80rpx; background: #fff; color: #646a73;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx;
  }
  &__error { font-size: 26rpx; color: #d03050; }
  &__ok { font-size: 26rpx; color: #18a058; }
  &__retry { margin-top: 16rpx; }
}
</style>
