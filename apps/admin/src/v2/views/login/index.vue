<template>
  <div class="v2-login-page">
    <div class="v2-login-page__brand">
      <div class="v2-login-page__logo">
        <el-icon
          size="26"
          class="v2-login-page__logo-glyph"
        >
          <HomeFilled />
        </el-icon>
      </div>
      <span class="v2-login-page__name">{{ t('admin.appName') }}</span>
      <span class="v2-login-page__panel">{{ t('admin.adminPanel') }}</span>
    </div>

    <el-card class="v2-login-page__card">
      <template #header>
        <span class="v2-login-page__title">{{ t('admin.v2.login.title') }}</span>
      </template>

      <div v-if="phase === 'loading'" class="v2-login-page__phase">{{ t('admin.v2.common.loading') }}</div>

      <template v-else-if="phase === 'authenticated' && user">
        <el-descriptions :column="1" border>
          <el-descriptions-item :label="t('admin.v2.login.colAccount')">{{ user.nickname }}（{{ user.userId }}）</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colPhone')">{{ maskedOrDash(user.phone) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colRole')">{{ actorRoleText(user.role) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colVerification')">{{ verificationStatusText(user.verification) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colTenant')">
            {{ user.tenantName ?? '—' }}（{{ t('admin.v2.common.tenantShort') }} {{ user.tenantId }}）
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.login.colPlatformView')">
            {{ user.crossTenantReadOnly ? t('admin.v2.login.crossTenantYes') : t('admin.v2.login.crossTenantNo') }}
          </el-descriptions-item>
        </el-descriptions>
        <p class="v2-login-page__hint">
          {{ t('admin.v2.login.roleHint') }}
        </p>
        <div class="v2-login-page__actions">
          <el-button
            type="primary"
            data-test="enter-console"
            @click="enterConsole"
          >
            {{ t('admin.v2.login.enterConsole') }}
          </el-button>
          <el-button
            type="danger"
            plain
            :disabled="signingOut"
            @click="signOut"
          >
            {{ t('admin.v2.login.signOut') }}
          </el-button>
        </div>
      </template>

      <el-form
        v-else
        label-width="128px"
        @submit.prevent="signIn"
      >
        <el-form-item :label="t('admin.v2.login.labelIdentifier')">
          <el-input
            v-model="identifier"
            data-test="login-identifier"
            autocomplete="username"
            :placeholder="t('admin.v2.login.identifierPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.labelCredential')">
          <el-input
            v-model="credential"
            type="password"
            show-password
            data-test="login-credential"
            autocomplete="current-password"
            :placeholder="t('admin.v2.login.credentialPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.captchaLabel')">
          <div class="v2-login-page__captcha">
            <el-input
              v-model="captchaCode"
              class="v2-login-page__captcha-input"
              maxlength="8"
              data-test="login-captcha"
              :placeholder="t('admin.v2.login.captchaPlaceholder')"
              @keyup.enter="signIn"
            />
            <button
              type="button"
              class="v2-login-page__captcha-image"
              data-test="login-captcha-image"
              :title="t('admin.v2.login.captchaRefreshTitle')"
              :aria-label="t('admin.v2.login.captchaRefreshTitle')"
              :disabled="captcha === null"
              @click="loadCaptcha"
            >
              <img
                v-if="captcha !== null"
                :src="captcha.imagePngDataUrl"
                alt="captcha"
              >
              <span
                v-else
                class="v2-login-page__captcha-loading"
              >…</span>
            </button>
          </div>
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.labelDevice')">
          <el-input
            v-model="deviceName"
            maxlength="64"
            :placeholder="t('admin.v2.login.devicePlaceholder')"
          />
        </el-form-item>
        <el-alert
          class="v2-login-page__alert"
          type="info"
          :closable="false"
          :title="t('admin.v2.login.deviceNotice')"
        />
        <el-alert
          v-if="lockSecondsLeft > 0"
          class="v2-login-page__alert"
          type="warning"
          :closable="false"
          data-test="login-locked-alert"
          :title="t('admin.v2.login.loginLockedCountdown', { seconds: lockSecondsLeft })"
        />
        <el-form-item class="v2-login-page__submit-row">
          <el-button
            type="primary"
            class="v2-login-page__submit"
            data-test="login-submit"
            :loading="phase === 'submitting'"
            :disabled="phase === 'submitting' || lockSecondsLeft > 0"
            @click="signIn"
          >
            {{ t('admin.v2.login.signIn') }}
          </el-button>
          <el-button
            link
            type="primary"
            class="v2-login-page__forgot"
            data-test="forgot-password"
            @click="openForgotDialog"
          >
            {{ t('admin.v2.login.forgotLink') }}
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- ── 忘记密码向导：身份核验 → 密保作答 → 完成 ────────────────── -->
    <el-dialog
      v-model="forgotVisible"
      :title="t('admin.v2.login.forgotTitle')"
      width="560px"
      :close-on-click-modal="false"
      @closed="resetForgotDialog"
    >
      <el-steps
        :active="forgotStep"
        align-center
        finish-status="success"
        class="v2-login-page__steps"
      >
        <el-step :title="t('admin.v2.login.forgotStepIdentity')" />
        <el-step :title="t('admin.v2.login.forgotStepAnswers')" />
        <el-step :title="t('admin.v2.login.forgotStepDone')" />
      </el-steps>

      <!-- 第 1 步：手机号 + 全名 + 图形验证码 -->
      <el-form
        v-if="forgotStep === 0"
        label-width="128px"
      >
        <el-form-item :label="t('admin.v2.login.forgotIdentifierLabel')">
          <el-input
            v-model="forgotIdentifier"
            data-test="forgot-identifier"
            :placeholder="t('admin.v2.login.forgotIdentifierPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.forgotFullNameLabel')">
          <el-input
            v-model="forgotFullName"
            data-test="forgot-full-name"
            :placeholder="t('admin.v2.login.forgotFullNamePlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.captchaLabel')">
          <div class="v2-login-page__captcha">
            <el-input
              v-model="forgotCaptchaCode"
              class="v2-login-page__captcha-input"
              maxlength="8"
              data-test="forgot-captcha"
              :placeholder="t('admin.v2.login.captchaPlaceholder')"
            />
            <button
              type="button"
              class="v2-login-page__captcha-image"
              :title="t('admin.v2.login.captchaRefreshTitle')"
              :disabled="forgotCaptcha === null"
              @click="loadForgotCaptcha"
            >
              <img
                v-if="forgotCaptcha !== null"
                :src="forgotCaptcha.imagePngDataUrl"
                alt="captcha"
              >
              <span
                v-else
                class="v2-login-page__captcha-loading"
              >…</span>
            </button>
          </div>
        </el-form-item>
      </el-form>

      <!-- 第 2 步：作答全部密保问题 + 设置新密码 -->
      <el-form
        v-else-if="forgotStep === 1"
        label-width="128px"
      >
        <p class="v2-login-page__hint">{{ t('admin.v2.login.forgotAnswersNote', { max: forgotChallenge?.maxAttempts ?? 5 }) }}</p>
        <el-form-item
          v-for="(question, index) in forgotChallenge?.questions ?? []"
          :key="question.key"
          :label="question.label"
        >
          <el-input
            v-model="forgotAnswers[index]"
            :data-test="`forgot-answer-${question.key}`"
            maxlength="64"
            :placeholder="t('admin.v2.login.forgotAnswerPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.forgotNewPasswordLabel')">
          <el-input
            v-model="forgotNewPassword"
            type="password"
            show-password
            data-test="forgot-new-password"
            :placeholder="t('admin.v2.login.credentialPlaceholder')"
          />
          <PasswordStrengthMeter v-model="forgotNewPassword" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.forgotConfirmPasswordLabel')">
          <el-input
            v-model="forgotConfirmPassword"
            type="password"
            show-password
            data-test="forgot-confirm-password"
            :placeholder="t('admin.v2.login.credentialPlaceholder')"
          />
        </el-form-item>
      </el-form>

      <!-- 第 3 步：完成 -->
      <el-result
        v-else
        icon="success"
        :title="t('admin.v2.login.forgotDoneTitle')"
        :sub-title="t('admin.v2.login.forgotDoneMessage', { revoked: forgotResult?.revokedSessions ?? 0 })"
      />

      <template #footer>
        <el-button
          data-test="forgot-cancel"
          @click="forgotVisible = false"
        >
          {{ t('admin.v2.login.forgotClose') }}
        </el-button>
        <el-button
          v-if="forgotStep === 0"
          type="primary"
          data-test="forgot-submit-identity"
          :loading="forgotBusy"
          @click="submitForgotIdentity"
        >
          {{ t('admin.v2.login.forgotSubmitIdentity') }}
        </el-button>
        <el-button
          v-if="forgotStep === 1"
          type="primary"
          data-test="forgot-submit-reset"
          :loading="forgotBusy"
          @click="submitForgotReset"
        >
          {{ t('admin.v2.login.forgotSubmitReset') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 管理端登录页（独立全屏入口，不在后台壳内）。
 *
 * 为什么需要这一页：V2 客户端把 accessToken 存在 sessionStorage 的 `v2_access_token`，
 * 与 V1 后台的 `admin_token` 完全分离。没有这一页，管理员进任何 V2 页面都会稳定 401，
 * 而 401 的刷新又需要一个 V2 refreshToken——死循环。
 *
 * 路由位置：/v2/session 是顶层独立路由（不在 Layout 内），匿名访问任何后台页都会被
 * 守卫弹到这里；登录成功后直接进运营概况（/v2/overview），已登录时本页提供身份展示
 * 与「进入运营后台」入口，不再让管理员停在登录页里找不到去路。
 *
 * V71 追加：
 *  - 图形验证码（GET /auth/captcha）：匿名签发，4 位、一次性（答错也作废），因此每次
 *    登录失败后都重新拉图并清空输入，绝不复用上一张图重试；
 *  - 忘记密码向导：手机号 + 全名 + 图形验证码 → 服务端返回该账号登记的密保问题 →
 *    全部答对 + 新口令 → 重置。未登记密保/账号或姓名不匹配等服务端拒绝原样透出，
 *    不在前端伪造"成功"。
 *
 * 契约要点：
 *  - 登录请求体设备两件套由 `api/device.ts` 统一注入（客户端自己记，不交给表单）；
 *  - 登录/挑战/重置都是写操作 ⇒ 客户端补 Idempotency-Key，重试复用同键；
 *  - `POST /auth/logout` 只撤销**当前令牌所属会话**，不接受"替别人撤销"。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { HomeFilled } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import {
  getCaptcha,
  login,
  logout,
  me,
  passwordResetChallenge,
  passwordResetConfirm,
  type AuthCaptchaIssue,
  type PasswordResetChallenge,
  type PasswordResetResult,
} from '../../api/auth'
import { createSessionTokenStore, V2ApiError, type AuthTokens } from '../../api/client'
import { reloadPermissions, resetPermissions } from '../../shared/permissions'
import { actorRoleText, maskedOrDash, verificationStatusText } from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import PasswordStrengthMeter from './PasswordStrengthMeter.vue'

type Phase = 'loading' | 'anonymous' | 'authenticated' | 'error' | 'submitting'

const { t } = useI18n()
const router = useRouter()

const phase = ref<Phase>('loading')
/** 退出是"在已登录视图里发生的动作"，不能挤占相位（模板分支会把按钮按住到看不见） */
const signingOut = ref(false)
const errorText = ref('')
const user = ref<Awaited<ReturnType<typeof me>> | null>(null)
const identifier = ref('')
const credential = ref('')
const deviceName = ref('')
const captcha = ref<AuthCaptchaIssue | null>(null)
const captchaCode = ref('')

const store = createSessionTokenStore()

// ── 登录锁定（LOGIN_LOCKED）─────────────────────────────────────
// 服务端在连续失败后短时间封禁该账号的登录尝试；前端收到该码就把登录按钮按住到倒计时归零，
// 避免管理员机械重试把封禁窗口越刷越长。倒计时优先取服务端 Retry-After / details.seconds，
// 缺省按产品口径 15 分钟兜底——不替服务端猜更短的解封时刻。
const DEFAULT_LOCK_SECONDS = 15 * 60
const lockSecondsLeft = ref(0)
let lockTimer: ReturnType<typeof setInterval> | undefined

function startLockCountdown(seconds: number): void {
  clearLockTimer()
  lockSecondsLeft.value = Math.max(0, Math.floor(seconds))
  lockTimer = setInterval(() => {
    lockSecondsLeft.value -= 1
    if (lockSecondsLeft.value <= 0) {
      lockSecondsLeft.value = 0
      clearLockTimer()
    }
  }, 1000)
}

function clearLockTimer(): void {
  if (lockTimer !== undefined) {
    clearInterval(lockTimer)
    lockTimer = undefined
  }
}

/** 从 $Error.details 里读锁定秒数（服务端可下发 lockSeconds / retryAfterSeconds）。 */
function readLockSeconds(cause: V2ApiError): number | undefined {
  const fromDetails = cause.details?.lockSeconds ?? cause.details?.retryAfterSeconds
  if (typeof fromDetails === 'number' && Number.isFinite(fromDetails) && fromDetails > 0) {
    return Math.floor(fromDetails)
  }
  return cause.retryAfterSeconds ?? undefined
}

function hasSession(): boolean {
  return store.getAccessToken() !== null
}

/** 拉一张新验证码：签发即计时，失败清空旧图让占位可见。 */
async function loadCaptcha(): Promise<void> {
  captchaCode.value = ''
  try {
    captcha.value = await getCaptcha()
  } catch {
    captcha.value = null
  }
}

async function refresh(): Promise<void> {
  errorText.value = ''
  if (!hasSession()) {
    user.value = null
    phase.value = 'anonymous'
    void loadCaptcha()
    return
  }
  phase.value = 'loading'
  try {
    user.value = await me({ skipCache: true })
    phase.value = 'authenticated'
  } catch (cause) {
    // 令牌过期且刷不动：本地清干净，回到表单，而不是让页面卡在"看起来已登录"
    store.clear()
    user.value = null
    errorText.value = describeLoadFailure(cause)
    phase.value = 'anonymous'
    void loadCaptcha()
    ElMessage.warning(errorText.value)
  }
}

async function signIn(): Promise<void> {
  // 函数内重入闸：Enter 键可以绕过禁用中的按钮（模板态挡不住键盘提交），锁定倒计时
  // 里的提交也不能只靠按钮 disabled 拦——两个条件都在这里再判一次。
  if (phase.value === 'submitting' || lockSecondsLeft.value > 0) return
  const id = identifier.value.trim()
  const secret = credential.value
  if (id === '' || secret === '') {
    ElMessage.warning(t('admin.v2.login.identifierCredentialRequired'))
    return
  }
  if (captchaCode.value.trim() === '') {
    ElMessage.warning(t('admin.v2.login.captchaRequired'))
    return
  }
  // 验证码对象没拉到（加载失败/还没回来）：空 captchaId 的登录必被服务端拒，
  // 还会白耗一次口令尝试预算——先让用户点刷新拿新码，不发这条注定失败的请求。
  if (captcha.value === null) {
    ElMessage.warning(t('admin.v2.login.captchaUnavailable'))
    return
  }
  phase.value = 'submitting'
  try {
    const tokens: AuthTokens = await login({
      identifier: id,
      credential: secret,
      captchaId: captcha.value?.captchaId ?? '',
      captchaCode: captcha.value === null ? '' : captchaCode.value.trim(),
      ...(deviceName.value.trim() === '' ? {} : { deviceName: deviceName.value.trim() }),
    })
    store.saveTokens(tokens)
    identifier.value = ''
    credential.value = ''
    captchaCode.value = ''
    await refresh()
    // 有效权限是同页签一份单例：换账号必须强刷。非 force 时模块已 loaded=true 会直接早退，
    // 进来的就还是**上一个账号**的菜单（服务端仍逐端点兜底，不构成越权，但后台看着是错人的界面）。
    // reloadPermissions 承诺永不 reject，所以放在 try 里也不会把已成功的登录打回表单。
    await reloadPermissions(true)
  } catch (cause) {
    phase.value = 'anonymous'
    // 验证码一次性：无论失败原因是什么，旧码都已作废，重拉一张再试。
    await loadCaptcha()
    if (cause instanceof V2ApiError && cause.code === 'LOGIN_LOCKED') {
      const seconds = readLockSeconds(cause) ?? DEFAULT_LOCK_SECONDS
      startLockCountdown(seconds)
      ElMessage.warning(t('admin.v2.login.loginLockedMessage', { minutes: Math.ceil(seconds / 60) }))
    } else {
      ElMessage.error(describeActionFailure(cause))
    }
    return
  }
  // 登录即进后台第一屏：登录页不该是终点。导航失败不影响已成功的会话
  // （测试/无 router 实例的环境里 useRouter() 可能是 undefined，不能让它把登录态打回表单）。
  if (user.value !== null) {
    void router?.push('/v2/overview')
  }
}

async function signOut(): Promise<void> {
  signingOut.value = true
  try {
    await logout({ scope: 'CURRENT_SESSION' })
  } catch (cause) {
    ElMessage.warning(t('admin.v2.login.revokeFailed', { text: describeActionFailure(cause) }))
  } finally {
    // 服务端撤销失败也要清本地：留着一个服务端已不认的令牌只会让后续每个请求都 401
    store.clear()
    // 与 layout 那条登出路径同一口径：权限键随令牌一起清，否则下一个账号复用本页登录
    // 会先看到上一个账号的菜单（这条是第二个出口，之前只清了令牌）。
    resetPermissions()
    user.value = null
    phase.value = 'anonymous'
    signingOut.value = false
    void loadCaptcha()
  }
}

// ── 忘记密码向导 ─────────────────────────────────────────────
const forgotVisible = ref(false)
const forgotStep = ref(0)
const forgotBusy = ref(false)
const forgotIdentifier = ref('')
const forgotFullName = ref('')
const forgotCaptcha = ref<AuthCaptchaIssue | null>(null)
const forgotCaptchaCode = ref('')
const forgotChallenge = ref<PasswordResetChallenge | null>(null)
const forgotAnswers = ref<string[]>([])
const forgotNewPassword = ref('')
const forgotConfirmPassword = ref('')
const forgotResult = ref<PasswordResetResult | null>(null)

async function loadForgotCaptcha(): Promise<void> {
  forgotCaptchaCode.value = ''
  try {
    forgotCaptcha.value = await getCaptcha()
  } catch {
    forgotCaptcha.value = null
  }
}

function openForgotDialog(): void {
  forgotVisible.value = true
  forgotStep.value = 0
  void loadForgotCaptcha()
}

function resetForgotDialog(): void {
  forgotStep.value = 0
  forgotBusy.value = false
  forgotIdentifier.value = ''
  forgotFullName.value = ''
  forgotCaptcha.value = null
  forgotCaptchaCode.value = ''
  forgotChallenge.value = null
  forgotAnswers.value = []
  forgotNewPassword.value = ''
  forgotConfirmPassword.value = ''
  forgotResult.value = null
}

async function submitForgotIdentity(): Promise<void> {
  if (forgotBusy.value) return
  const id = forgotIdentifier.value.trim()
  const name = forgotFullName.value.trim()
  if (id === '' || name === '') {
    ElMessage.warning(t('admin.v2.login.forgotIdentityRequired'))
    return
  }
  if (forgotCaptchaCode.value.trim() === '' || forgotCaptcha.value === null) {
    ElMessage.warning(t('admin.v2.login.captchaRequired'))
    return
  }
  forgotBusy.value = true
  try {
    forgotChallenge.value = await passwordResetChallenge({
      identifier: id,
      fullName: name,
      captchaId: forgotCaptcha.value.captchaId,
      captchaCode: forgotCaptchaCode.value.trim(),
    })
    forgotAnswers.value = new Array(forgotChallenge.value.questions.length).fill('')
    forgotStep.value = 1
  } catch (cause) {
    // 验证码已随本次尝试作废：重拉一张。
    await loadForgotCaptcha()
    ElMessage.error(describeActionFailure(cause))
  } finally {
    forgotBusy.value = false
  }
}

async function submitForgotReset(): Promise<void> {
  const challenge = forgotChallenge.value
  if (challenge === null || forgotBusy.value) return
  const answers = challenge.questions.map((question, index) => ({
    questionKey: question.key,
    answer: (forgotAnswers.value[index] ?? '').trim(),
  }))
  if (answers.some((answer) => answer.answer === '')) {
    ElMessage.warning(t('admin.v2.login.forgotAnswersIncomplete'))
    return
  }
  const next = forgotNewPassword.value
  if (next.length < 8 || next.length > 72) {
    ElMessage.warning(t('admin.v2.security.passwordLength'))
    return
  }
  if (next !== forgotConfirmPassword.value) {
    ElMessage.warning(t('admin.v2.login.forgotPasswordMismatch'))
    return
  }
  forgotBusy.value = true
  try {
    forgotResult.value = await passwordResetConfirm({
      challengeId: challenge.challengeId,
      answers,
      newPassword: next,
    })
    forgotNewPassword.value = ''
    forgotConfirmPassword.value = ''
    forgotStep.value = 2
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    forgotBusy.value = false
  }
}

function enterConsole(): void {
  void router.push('/v2/overview')
}

defineExpose({
  phase, signingOut, errorText, user, identifier, credential, deviceName,
  captcha, captchaCode, loadCaptcha, refresh, signIn, signOut, hasSession, enterConsole,
  forgotVisible, forgotStep, forgotIdentifier, forgotFullName, forgotCaptcha, forgotCaptchaCode,
  forgotChallenge, forgotAnswers, forgotNewPassword, forgotResult,
  openForgotDialog, submitForgotIdentity, submitForgotReset, loadForgotCaptcha,
  lockSecondsLeft,
})

onMounted(() => {
  void refresh()
})

onBeforeUnmount(() => {
  clearLockTimer()
})
</script>

<style scoped>
.v2-login-page {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--feige-space-5, 20px);
  padding: var(--feige-space-6, 24px) var(--feige-space-4, 16px);
  background:
    radial-gradient(900px 520px at 12% -6%, rgba(59, 111, 224, 0.18), transparent 62%),
    radial-gradient(720px 460px at 92% 108%, rgba(141, 178, 242, 0.22), transparent 66%),
    radial-gradient(rgba(59, 111, 224, 0.07) 1px, transparent 1px) 0 0 / 24px 24px,
    linear-gradient(135deg, #f8fbff 0%, #eef5ff 55%, #e7f0ff 100%);
  box-sizing: border-box;
}

.v2-login-page__brand {
  display: flex;
  align-items: center;
  gap: var(--feige-space-3, 12px);
}

.v2-login-page__logo {
  width: 44px;
  height: 44px;
  border-radius: var(--feige-radius-lg, 12px);
  background: linear-gradient(145deg, #6a93ea 0%, var(--feige-primary) 55%, #2f5bc0 100%);
  border: 1px solid rgba(47, 91, 192, 0.9);
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 8px 20px rgba(59, 111, 224, 0.32), inset 0 1px 0 rgba(255, 255, 255, 0.35);
  flex-shrink: 0;
}

.v2-login-page__logo-glyph {
  color: var(--feige-text-inverse);
}

.v2-login-page__name {
  font-size: 22px;
  font-weight: 700;
  color: var(--feige-text-primary, #182842);
  letter-spacing: -0.3px;
}

.v2-login-page__panel {
  font-size: 13px;
  font-weight: 600;
  color: var(--feige-text-secondary, #5a6e8a);
  border: 1px solid var(--feige-glass-border-subtle, #d9e4f2);
  border-radius: 999px;
  padding: 4px 12px;
}

.v2-login-page__card {
  width: min(680px, 100%);
  border: 1px solid rgba(185, 205, 230, 0.7);
  box-shadow: 0 24px 64px rgba(24, 40, 66, 0.12), 0 2px 6px rgba(24, 40, 66, 0.04);
}

.v2-login-page__card :deep(.el-card__header) {
  padding: 16px 20px;
  background: linear-gradient(90deg, #f1f7ff 0%, #fbfdff 72%);
  border-bottom: 1px solid var(--feige-divider-color);
}

.v2-login-page__title {
  font-size: 16px;
  font-weight: 650;
  letter-spacing: -0.01em;
  color: var(--feige-text-primary);
}

.v2-login-page__note,
.v2-login-page__hint {
  margin: 0 0 16px;
  color: var(--feige-text-secondary, #5a6e8a);
  font-size: 12px;
  line-height: 1.7;
}

.v2-login-page__phase {
  padding: 32px 0;
  text-align: center;
  color: var(--feige-text-secondary, #5a6e8a);
}

.v2-login-page__alert {
  margin-bottom: 16px;
}

.v2-login-page__actions {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: var(--feige-space-3, 12px);
  padding-top: 4px;
}

/* 提交按钮独占一行、与输入框同宽；忘记密码贴右侧单独一行，
   不再和按钮挤在同一行把整排推歪。 */
.v2-login-page__submit-row .el-form-item__content {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 6px;
}

.v2-login-page__submit {
  width: 100%;
  min-width: 0;
  height: 38px;
  font-size: 14px;
  font-weight: 600;
  letter-spacing: 0.06em;
}

.v2-login-page__forgot {
  align-self: flex-end;
  justify-content: flex-end;
  margin-left: auto;
  width: auto;
  height: 24px;
  padding: 0 2px;
  font-size: 13px;
}

.v2-login-page__captcha {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.v2-login-page__captcha-input {
  flex: 1;
}

.v2-login-page__captcha-image {
  width: 132px;
  height: 44px;
  padding: 0;
  border: 1px solid var(--feige-glass-border-subtle, #d9e4f2);
  border-radius: 6px;
  /* 亮色用浅灰承托 PNG 验证码；暗色改吃 --el-fill-color-light，
     否则暗色登录页上会浮一块 243,245,249 的白板（1440 暗色实测） */
  background: var(--el-fill-color-light, #ffffff);
  cursor: pointer;
  overflow: hidden;
  flex-shrink: 0;
}

.v2-login-page__captcha-image img {
  width: 100%;
  height: 100%;
  display: block;
  /* 验证码 PNG 由服务端生成，字形仍按原样校验；这里只去色，
     把蓝/紫噪点收成灰阶，不改变字符本身。 */
  filter: grayscale(1) contrast(1.08);
}

.v2-login-page__captcha-loading {
  color: var(--feige-text-secondary, #5a6e8a);
  font-size: 12px;
}

.v2-login-page__steps {
  margin-bottom: 20px;
}

html.dark .v2-login-page {
  background:
    radial-gradient(900px 520px at 12% -6%, rgba(126, 168, 255, 0.22), transparent 62%),
    radial-gradient(720px 460px at 92% 108%, rgba(91, 133, 214, 0.18), transparent 66%),
    radial-gradient(rgba(126, 168, 255, 0.06) 1px, transparent 1px) 0 0 / 24px 24px,
    linear-gradient(160deg, #081326 0%, #0b1b30 52%, #071120 100%);
}

html.dark .v2-login-page__card {
  border-color: var(--feige-border-color);
  box-shadow: 0 24px 64px rgba(3, 10, 22, 0.5), 0 2px 6px rgba(3, 10, 22, 0.3);
}

html.dark .v2-login-page__card :deep(.el-card__header) {
  background: linear-gradient(90deg, #16273f 0%, #121f33 72%);
}
</style>
