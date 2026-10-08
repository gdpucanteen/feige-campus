<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-auth">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="loadSession" />

    <!-- 未登录（empty）：登录/注册表单。submitting 也停在本面板（按钮已 disabled），
         不能落进已登录分支——否则登录期间会闪现一张 currentUser 为空的"已登录"空壳卡片。 -->
    <view v-else-if="state === 'empty' || state === 'submitting'" class="v2-auth__panel">
      <view class="v2-auth__brand">
        <view class="v2-auth__brand-mark">
          <view class="feige-i feige-i-send-white v2-auth__brand-glyph" />
        </view>
        <text class="v2-auth__title">{{ mode === 'login' ? '登录肥哥校园' : '注册肥哥校园' }}</text>
        <text class="v2-auth__subtitle">和同校同学分享校园生活</text>
      </view>
      <view class="feige-card v2-auth__form-card">
        <view class="v2-auth__mode-tabs">
          <text
            class="v2-auth__mode-tab"
            :class="{ 'v2-auth__mode-tab--active': mode === 'login' }"
            @tap="mode = 'login'"
          >登录</text>
          <text
            class="v2-auth__mode-tab"
            :class="{ 'v2-auth__mode-tab--active': mode === 'register' }"
            @tap="mode = 'register'"
          >注册</text>
        </view>
        <input
          v-if="mode === 'login'"
          v-model="identifier"
          class="v2-auth__input"
          placeholder="手机号 / 账号"
        />
        <input
          v-if="mode === 'login'"
          v-model="credential"
          class="v2-auth__input"
          :password="true"
          placeholder="登录口令"
        />
        <button
          v-if="mode === 'login'"
          class="v2-auth__primary"
          :disabled="isSubmitting || !canLogin"
          @tap="handleLogin"
        >{{ isSubmitting ? '登录中…' : '登录' }}</button>
        <!-- 微信手机号授权（V56，weapp 专用）：无感登陆遇到新客（NEED_PHONE）时显示 -->
        <button
          v-if="feigeWeappRuntime && wechatNeedPhone"
          class="v2-auth__wechat-btn"
          :disabled="wechatBusy"
          open-type="getPhoneNumber"
          @getphonenumber="onWechatPhone"
        >{{ wechatBusy ? '授权中…' : '微信手机号快捷注册/登录' }}</button>
        <input
          v-if="mode === 'register'"
          v-model="regForm.phone"
          class="v2-auth__input"
          type="number"
          :maxlength="15"
          placeholder="手机号（11 位）"
        />
        <input
          v-if="mode === 'register'"
          v-model="regForm.nickname"
          class="v2-auth__input"
          :maxlength="32"
          placeholder="昵称"
        />
        <input
          v-if="mode === 'register'"
          v-model="regForm.credential"
          class="v2-auth__input"
          :password="true"
          placeholder="设置登录口令（至少 8 位）"
        />
        <input
          v-if="mode === 'register'"
          v-model="regForm.homeSchoolId"
          class="v2-auth__input"
          type="number"
          placeholder="学校编号（向学校管理员索取）"
        />
        <button
          v-if="mode === 'register'"
          class="v2-auth__primary"
          :disabled="registering || !canRegister"
          @tap="handleRegister"
        >{{ registering ? '注册中…' : '注册' }}</button>
        <text v-if="errorText" class="v2-auth__error">{{ errorText }}</text>
        <text v-if="registerFeedback" :class="registerOk ? 'v2-auth__ok' : 'v2-auth__error'">{{ registerFeedback }}</text>
      </view>
    </view>

    <!-- 已登录（success）：身份 + 认证状态 -->
    <view v-else class="v2-auth__panel">
      <view class="feige-card v2-auth__card v2-auth__card--me">
        <view class="feige-avatar feige-avatar--lg v2-auth__me-avatar">
          <text>{{ (currentUser?.nickname || '同').slice(0, 1) }}</text>
        </view>
        <view class="v2-auth__me-main">
          <text class="v2-auth__nickname">{{ currentUser?.nickname }}</text>
          <text class="v2-auth__meta">租户 {{ currentUser?.tenantName ?? currentUser?.tenantId }}</text>
          <text class="v2-auth__meta">认证状态：{{ verificationLabel }}</text>
        </view>
      </view>

      <button class="feige-button feige-button--plain v2-auth__ghost" :disabled="verifying" @tap="handleLogout">退出登录</button>

      <!-- 认证提交入口：仅未认证/被拒/过期可见 -->
      <view v-if="showVerifyEntry" class="feige-card v2-auth__card v2-auth__card--verify">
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
      <view v-else-if="verification" class="feige-card v2-auth__card">
        <text class="v2-auth__meta">{{ verificationLabel }}（{{ verification.studentNumberMasked ?? '' }}）</text>
      </view>

      <!--
        一次性材料上传槽：主路径 = 提交受理响应直接携带 uploadUrl；PENDING 期间槽位缺失或
        已过期（uploadExpiresAt 已过）时，可通过重签端点（POST /verifications/{id}/evidence-upload-url）
        重新获取，不再"离开本页就永远失去上传入口"。服务端签发的是 S3 预签名 PUT（仅 host 参与
        签名），客户端把图片字节直传过去即可；重签 503（对象存储未装配）走 errorTextOf 如实提示。
      -->
      <view v-if="showMaterialCard" class="feige-card v2-auth__card v2-auth__card--verify">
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
import { useFontScale } from '../../shared/theme'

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
import { wechatSession } from '../../services/api/identity'
import { V2ApiError, apiClient, createTaroTokenStore, type AuthTokens } from '../../services/api/client'
import { IDENTITY_PATHS, login, logout, me, myVerification, register, reissueVerificationEvidenceUploadUrl, submitVerification } from '../../services/api/identity'
import type { CurrentUser, StudentVerification } from '../../services/api/identity'
import { guessMimeType, putBytesToUploadUrl, readFileBytes } from '../../services/api/media'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const tokenStore = createTaroTokenStore()
const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const currentUser = ref<CurrentUser | null>(null)
const verification = ref<StudentVerification | null>(null)

const identifier = ref('')
const credential = ref('')

// 注册模式：契约 AuthRegisterRequest = phone/nickname/credential/homeSchoolId（注册只建档不发令牌）。
// 学校没有公开列表端点，编号向学校管理员索取；错号服务端 422 如实回显。
const mode = ref<'login' | 'register'>('login')
const regForm = ref({ phone: '', nickname: '', credential: '', homeSchoolId: '' })
const registering = ref(false)
const registerFeedback = ref('')
const registerOk = ref(false)

const canRegister = computed(() =>
  /^\+?[0-9]{11,15}$/.test(regForm.value.phone.trim())
  && regForm.value.nickname.trim().length > 0
  && regForm.value.credential.length >= 8
  && /^[0-9]{1,19}$/.test(regForm.value.homeSchoolId.trim()),
)

async function handleRegister(): Promise<void> {
  if (!canRegister.value || registering.value) return
  registering.value = true
  registerFeedback.value = ''
  errorText.value = ''
  try {
    await register({
      phone: regForm.value.phone.trim(),
      nickname: regForm.value.nickname.trim(),
      credential: regForm.value.credential,
      homeSchoolId: regForm.value.homeSchoolId.trim(),
    }, { skipRetry: true })
    registerOk.value = true
    registerFeedback.value = '注册成功，请登录'
    identifier.value = regForm.value.phone.trim()
    credential.value = ''
    regForm.value = { phone: '', nickname: '', credential: '', homeSchoolId: '' }
    mode.value = 'login'
  } catch (cause) {
    registerOk.value = false
    registerFeedback.value = errorTextOf(cause, '注册失败，请稍后重试')
  } finally {
    registering.value = false
  }
}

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

  let filePath: string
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
    const info = describePageError(cause)
    if (info.kind === 'auth') {
      // 本地挂着已失效的令牌：清掉直接回登录表单，而不是停在报错页
      tokenStore.clear()
      state.value = 'empty'
      return
    }
    errorText.value = info.text
    errorKind.value = info.kind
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

// ---------- 微信无感登陆（V56，weapp 专用；H5 无 wx 对象不走此分支） ----------

const wechatNeedPhone = ref(false)
const wechatBusy = ref(false)

/** 静默尝试：wx.login → wechatSession。新客 409 NEED_PHONE → 停表单并亮出手机号授权按钮；其余失败静默回落。 */
async function silentWechatLogin(): Promise<void> {
  try {
    const loginResult = await Taro.login()
    const tokens: AuthTokens = await wechatSession(loginResult.code, undefined, { skipRetry: true })
    tokenStore.saveTokens(tokens)
    await loadSession()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.code === 'AUTH_WECHAT_NEED_PHONE') {
      wechatNeedPhone.value = true
    }
    // 其余失败静默：账密表单始终可用，不因微信侧故障阻塞登录
  }
}

/** 微信手机号授权回调：fresh wx.login（旧 code 已消费）+ phoneCode 重发 session。 */
async function onWechatPhone(e: { detail?: { code?: string } }): Promise<void> {
  const phoneCode = e.detail?.code
  if (!phoneCode || wechatBusy.value) return
  wechatBusy.value = true
  errorText.value = ''
  try {
    const loginResult = await Taro.login()
    const tokens: AuthTokens = await wechatSession(loginResult.code, phoneCode, { skipRetry: true })
    tokenStore.saveTokens(tokens)
    await loadSession()
  } catch (cause) {
    errorText.value = errorTextOf(cause, '微信手机号授权失败，可改用账号密码登录')
    state.value = 'empty'
  } finally {
    wechatBusy.value = false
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
  wechatNeedPhone,
  silentWechatLogin,
  onWechatPhone,
  verification,
  verificationLabel,
  showVerifyEntry,
  verifying,
  verifyFeedback,
  mode,
  regForm,
  registering,
  registerFeedback,
  registerOk,
  canRegister,
  handleRegister,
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
  else {
    state.value = 'empty'
    // 微信无感登陆（V56，weapp 专用）：静默尝试，失败静默回落账密表单
    if (feigeWeappRuntime) void silentWechatLogin()
  }
})
</script>

<style lang="scss">
.v2-auth {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 28rpx;
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__panel { display: flex; flex-direction: column; gap: 24rpx; }
  &__brand {
    display: flex; flex-direction: column; align-items: center; gap: 14rpx;
    padding: 60rpx 0 40rpx;
  }
  &__brand-mark {
    width: 128rpx; height: 128rpx; border-radius: 40rpx;
    background: var(--feige-primary-grad);
    display: flex; align-items: center; justify-content: center;
    box-shadow: 0 16rpx 36rpx rgba(79, 70, 229, 0.32);
    margin-bottom: 10rpx;
  }
  &__brand-glyph { width: 60rpx; height: 60rpx; }
  &__title { font-size: calc(42rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__subtitle { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__form-card {
    padding: 36rpx 32rpx;
    display: flex; flex-direction: column; gap: 22rpx;
  }
  &__mode-tabs {
    display: flex; gap: 6rpx; padding: 6rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
  }
  &__mode-tab {
    flex: 1; text-align: center; padding: 14rpx 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    color: var(--feige-text-secondary);
    &--active { background: var(--feige-surface); color: var(--feige-primary); box-shadow: 0 2rpx 8rpx rgba(16, 24, 40, 0.08); }
  }
  &__card {
    padding: 32rpx;
    display: flex; flex-direction: column; gap: 16rpx;
    &--verify { border: 1rpx solid var(--feige-border); }
  }
  &__card--me { flex-direction: row; align-items: center; gap: 22rpx; }
  &__me-main { display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
  &__nickname { font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__meta { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__section { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__input {
    height: 88rpx; padding: 0 28rpx; box-sizing: border-box;
    /* H5：taro-input-core 是 46px 高盒，行高只有一半会让文字贴顶——flex 垂直居中并穿透内层 input */
    display: flex; align-items: center;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    input {
      flex: 1; min-width: 0; height: 100%; padding: 0; margin: 0;
      background: transparent; border: 0; outline: none;
      font: inherit; color: var(--feige-text);
      &::placeholder { color: var(--feige-text-tertiary); }
    }
  }
  &__input--picker { line-height: 88rpx; }
  &__primary {
    height: 88rpx; line-height: 88rpx; background: var(--feige-text); color: var(--feige-bg);
    border: 0; border-radius: var(--feige-radius-md); font-size: calc(29rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
  /* 微信手机号授权按钮（V56，weapp NEED_PHONE 分支） */
  &__wechat-btn {
    height: 88rpx; line-height: 88rpx; background: #07c160; color: #fff;
    border: 0; border-radius: var(--feige-radius-md); font-size: calc(29rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__ghost {
    height: 84rpx; line-height: 84rpx; background: var(--feige-surface); color: var(--feige-text-secondary);
    border: 1rpx solid var(--feige-border); border-radius: var(--feige-radius-md); font-size: calc(28rpx * var(--feige-font-scale, 1));
    box-shadow: none;
  }
  &__error { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__ok { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-success); }
}
</style>
