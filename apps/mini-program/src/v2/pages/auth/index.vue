<template>
  <view class="v2-auth">
    <view v-if="state === 'loading'" class="v2-auth__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-auth__phase v2-auth__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-auth__retry" :disabled="isSubmitting" @tap="loadSession">重试</button>
    </view>

    <!-- 未登录（empty）：登录表单。submitting 也停在本面板（按钮已 disabled），
         不能落进已登录分支——否则登录期间会闪现一张 currentUser 为空的"已登录"空壳卡片。 -->
    <view v-else-if="state === 'empty' || state === 'submitting'" class="v2-auth__panel">
      <text class="v2-auth__title">登录肥哥校园</text>
      <input v-model="identifier" class="v2-auth__input" placeholder="手机号 / 账号" />
      <input v-model="credential" class="v2-auth__input" :password="true" placeholder="登录口令" />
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

      <!--
        一次性材料上传槽：主路径 = 提交受理响应直接携带 uploadUrl；PENDING 期间槽位缺失或
        已过期（uploadExpiresAt 已过）时，可通过重签端点（POST /verifications/{id}/evidence-upload-url）
        重新获取，不再"离开本页就永远失去上传入口"。服务端签发的是 S3 预签名 PUT（仅 host 参与
        签名），客户端把图片字节直传过去即可；重签 503（对象存储未装配）走 errorTextOf 如实提示。
      -->
      <view v-if="showMaterialCard" class="v2-auth__card v2-auth__card--verify">
        <text class="v2-auth__section">{{ slotUsable ? uploadWindowLabel : slotMissingLabel }}</text>
        <button
          v-if="slotUsable"
          class="v2-auth__ghost"
          :disabled="materialState === 'uploading'"
          @tap="chooseAndUploadMaterial"
        >{{ materialButtonLabel }}</button>
        <button
          v-else
          class="v2-auth__ghost"
          :disabled="reissuing"
          @tap="handleReissueUploadUrl"
        >{{ reissuing ? '获取中…' : '重新获取上传链接' }}</button>
        <text v-if="reissueError" class="v2-auth__error">{{ reissueError }}</text>
        <text v-if="materialState === 'failed'" class="v2-auth__error">{{ materialError }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：登录 + 学生认证状态/提交入口。
 * 只依赖 v2 身份接口与 v2 client（不 import V1 页面/服务）。
 * 租户上下文由服务端从 access token 得出，本页绝不提交 schoolId。
 * 认证材料：提交受理响应可能带一次性上传槽（S3 预签名 PUT，仅 host 参与签名），
 * 页面负责选图并把字节直传过去；槽位缺失/过期时通过重签端点重新获取（PENDING 期间），
 * 失效（403/410）与 503（对象存储未装配）都如实告知，不伪装成功。
 */
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError, apiClient, createTaroTokenStore, type AuthTokens } from '../../services/api/client'
import { IDENTITY_PATHS, login, logout, me, myVerification, reissueVerificationEvidenceUploadUrl, submitVerification } from '../../services/api/identity'
import type { CurrentUser, StudentVerification } from '../../services/api/identity'
import { guessMimeType, putBytesToUploadUrl, readFileBytes } from '../../services/api/media'
import { errorTextOf, formatDateTime, type PagePhase } from '../shared/page-utils'

const tokenStore = createTaroTokenStore()
const state = ref<PagePhase>('loading')
const errorText = ref('')
const currentUser = ref<CurrentUser | null>(null)
const verification = ref<StudentVerification | null>(null)

const identifier = ref('')
const credential = ref('')

const verifying = ref(false)
const verifyFeedback = ref('')
const verifyOk = ref(false)
const verifyForm = ref({ studentNumber: '' })

/** 材料直传四态：待上传 / 上传中 / 已上传 / 失败（失败可重选重传，槽位失效除外）。 */
type MaterialPhase = 'idle' | 'uploading' | 'done' | 'failed'
const materialState = ref<MaterialPhase>('idle')
const materialError = ref('')

/** 重签拿到的新上传槽：优先于 verification 里可能残留的旧槽（重签的一定更新）。 */
const reissuedSlot = ref<{ uploadUrl: string; uploadExpiresAt?: string } | null>(null)
const reissuing = ref(false)
const reissueError = ref('')

/** 当前生效槽位：重签结果优先，否则回落到提交响应里下发的一次性槽。 */
const activeSlot = computed<{ uploadUrl: string; uploadExpiresAt?: string } | null>(() => {
  if (reissuedSlot.value?.uploadUrl) return reissuedSlot.value
  const current = verification.value
  return current?.uploadUrl ? { uploadUrl: current.uploadUrl, uploadExpiresAt: current.uploadExpiresAt } : null
})

/** 槽位过期判定只依据服务端下发的 uploadExpiresAt，客户端不发明时效。 */
const slotExpired = computed(() => {
  const expiresAt = activeSlot.value?.uploadExpiresAt
  if (!expiresAt) return false
  const parsed = Date.parse(expiresAt)
  return Number.isFinite(parsed) && parsed < Date.now()
})

/** 服务端只在"新建且需要材料"的受理响应里下发 uploadUrl；离开本页再回来就没有了。 */
const pendingUploadUrl = computed(() => activeSlot.value?.uploadUrl ?? '')

const verificationStatus = computed(() => verification.value?.status ?? currentUser.value?.verification ?? '')
const isPendingVerification = computed(() => verificationStatus.value === 'PENDING')

/** PENDING 期间材料卡片常驻：有可用槽位 → 直传；没有/过期 → 重签入口。 */
const showMaterialCard = computed(() => isPendingVerification.value && materialState.value !== 'done')
const slotUsable = computed(() => activeSlot.value !== null && !slotExpired.value)
const slotMissingLabel = computed(() => (slotExpired.value ? '上传链接已过期，可重新获取' : '尚未获取到材料上传链接，可重新获取'))

const uploadWindowLabel = computed(() => {
  const expiresAt = activeSlot.value?.uploadExpiresAt
  return expiresAt ? `选择并上传证明材料（有效期至 ${formatDateTime(expiresAt)}）` : '选择并上传证明材料'
})

const materialButtonLabel = computed(() => {
  if (materialState.value === 'uploading') return '上传中…'
  return materialState.value === 'failed' ? '重新选择并上传' : '选择图片并上传'
})

/**
 * 直传失败时的诚实文案：上传槽是短时效一次性资源，403/410 意味着链接已失效或被拒；
 * PENDING 期间可通过"重新获取上传链接"重签新槽位，不必等审核出结果。
 */
function materialUploadErrorText(cause: unknown): string {
  const raw = cause instanceof Error ? cause.message : String(cause)
  if (/HTTP\s*(403|404|410)/.test(raw)) {
    return `${raw}。上传链接已失效：可重新获取上传链接后重试`
  }
  return raw || '材料上传失败，请重试'
}

/**
 * 重签上传槽（POST /verifications/{id}/evidence-upload-url）：本人 PENDING 认证可重复调用；
 * 503（对象存储未装配 CAPABILITY_NOT_CONFIGURED）等失败走 errorTextOf 如实提示，不伪装成功。
 */
async function handleReissueUploadUrl(): Promise<void> {
  const verificationId = verification.value?.id
  if (!verificationId || reissuing.value) return
  reissuing.value = true
  reissueError.value = ''
  try {
    reissuedSlot.value = await reissueVerificationEvidenceUploadUrl(verificationId, { skipRetry: true })
    // 新槽位到手：重置上传四态，复用既有"选图直传"卡片流程
    materialState.value = 'idle'
    materialError.value = ''
  } catch (cause) {
    reissueError.value = errorTextOf(cause, '获取上传链接失败，请稍后重试')
  } finally {
    reissuing.value = false
  }
}

/**
 * 选图并把字节直传到服务端签发的一次性上传槽。
 * 服务端事实（S3VerificationEvidenceAdapter.stage → S3BlobStorageAdapter.signPut）：
 * 预签名 PUT，仅 host 参与签名（UNSIGNED-PAYLOAD），Content-Type 头不必签名，裸 PUT 字节即可。
 */
async function chooseAndUploadMaterial(): Promise<void> {
  const uploadUrl = pendingUploadUrl.value
  if (!uploadUrl || materialState.value === 'uploading') return
  materialError.value = ''

  let filePath = ''
  try {
    const chosen = await Taro.chooseMedia({ count: 1, mediaType: ['image'] })
    filePath = chosen.tempFiles?.[0]?.tempFilePath ?? ''
  } catch {
    return // 用户取消选图：不是失败，保持当前状态
  }
  if (!filePath) return

  materialState.value = 'uploading'
  try {
    const bytes = await readFileBytes(filePath)
    await putBytesToUploadUrl(uploadUrl, bytes, guessMimeType(filePath))
    materialState.value = 'done'
    verifyOk.value = true
    verifyFeedback.value = '材料已上传，等待学校审核'
  } catch (cause) {
    materialState.value = 'failed'
    materialError.value = materialUploadErrorText(cause)
  }
}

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
  // 新一次受理会换新的上传槽：上一轮的重签槽与材料状态随之作废
  reissuedSlot.value = null
  materialState.value = 'idle'
  materialError.value = ''
  try {
    verification.value = await submitVerification({
      studentNumber: verifyForm.value.studentNumber.trim(),
      verificationType: VERIFICATION_TYPES[verificationTypeIndex.value],
    }, { skipRetry: true })
    verifyOk.value = true
    // 材料改为"申请后由服务端签发一次性上传槽"：拿到 uploadUrl 才提示去上传，否则只说在审。
    verifyFeedback.value = verification.value?.uploadUrl
      ? '已受理，请在有效期内选择图片并上传证明材料'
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
    // 栈下层页面（profile 等）还带着已登录的旧 UI：reLaunch 清掉整个页面栈，
    // 避免用户返回时看到"已退出但页面还是旧账号"的残留态。
    void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => undefined)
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
  materialState,
  materialError,
  pendingUploadUrl,
  reissuedSlot,
  activeSlot,
  slotExpired,
  slotUsable,
  isPendingVerification,
  showMaterialCard,
  reissuing,
  reissueError,
  handleReissueUploadUrl,
  loadSession,
  handleLogin,
  handleVerify,
  chooseAndUploadMaterial,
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
