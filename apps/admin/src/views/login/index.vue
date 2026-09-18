<template>
  <div class="login-container">
    <!-- 装饰光斑 -->
    <div class="login-orb login-orb--primary" />
    <div class="login-orb login-orb--secondary" />
    <div class="login-orb login-orb--tertiary" />

    <div class="login-card">
      <div class="login-header">
        <div class="login-logo">
          <el-icon
            size="36"
            color="#fff"
          >
            <HomeFilled />
          </el-icon>
        </div>
        <h1 class="login-title">{{ t('admin.login.title') }}</h1>
        <p class="login-subtitle">{{ t('admin.login.subtitle') }}</p>
      </div>
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        class="login-form"
        @keyup.enter="handleLogin"
      >
        <el-form-item prop="username">
          <el-input
            v-model="form.username"
            :placeholder="t('admin.login.usernameOrPhone')"
            size="large"
            :prefix-icon="User"
            class="login-input"
            autocomplete="username"
          />
        </el-form-item>
        <el-form-item prop="password">
          <el-input
            v-model="form.password"
            type="password"
            :placeholder="t('admin.login.password')"
            size="large"
            :prefix-icon="Lock"
            show-password
            class="login-input"
            autocomplete="current-password"
          />
        </el-form-item>
        <!-- V58: 图形验证码 -->
        <el-form-item prop="captchaCode">
          <div class="captcha-row">
            <el-input
              v-model="form.captchaCode"
              :placeholder="t('admin.login.graphCaptcha')"
              size="large"
              :prefix-icon="Key"
              class="login-input captcha-row__input"
              maxlength="4"
              autocomplete="off"
            />
            <img
              v-if="captchaImage"
              :src="captchaImage"
              class="captcha-row__img"
              :title="t('admin.login.clickRefresh')"
              alt="captcha"
              @click="refreshCaptcha(true)"
            >
            <div
              v-else
              class="captcha-row__img captcha-row__img--loading"
              :title="t('admin.login.clickRefresh')"
              @click="refreshCaptcha(true)"
            >
              <el-icon><Refresh /></el-icon>
            </div>
          </div>
        </el-form-item>
        <el-button
          type="primary"
          size="large"
          class="login-btn"
          :loading="loading"
          :disabled="!keyLoaded"
          @click="handleLogin"
        >{{ t('admin.login.submitLogin') }}</el-button>

        <!-- V58: 忘记密码入口 -->
        <div class="login-foot">
          <el-link
            :underline="false"
            class="login-foot__forgot"
            @click="openForgot"
          >{{ t('admin.login.forgotPassword') }}</el-link>
        </div>
      </el-form>
    </div>

    <!-- V58: 忘记密码三步对话框 -->
    <el-dialog
      v-model="forgotVisible"
      :title="t('admin.login.resetPassword')"
      width="420px"
      append-to-body
      :close-on-click-modal="false"
      class="forgot-dialog"
      @closed="resetForgot"
    >
      <el-steps
        :active="forgotStep"
        align-center
        finish-status="success"
        class="forgot-steps"
      >
        <el-step :title="t('admin.login.stepAccount')" />
        <el-step :title="t('admin.login.stepReset')" />
      </el-steps>

      <!-- 步骤1: 账号 + 图形验证码 -->
      <el-form
        v-if="forgotStep === 0"
        label-position="top"
        @keyup.enter="handleVerifyIdentity"
      >
        <el-form-item :label="t('admin.login.account')">
          <el-input
            v-model="forgotForm.username"
            :placeholder="t('admin.login.usernameOrPhone')"
            :prefix-icon="User"
            autocomplete="username"
          />
        </el-form-item>
        <el-form-item :label="t('admin.login.graphCaptcha')">
          <div class="captcha-row">
            <el-input
              v-model="forgotForm.captchaCode"
              :placeholder="t('admin.login.graphCaptcha')"
              :prefix-icon="Key"
              maxlength="4"
              autocomplete="off"
            />
            <img
              v-if="forgotCaptchaImage"
              :src="forgotCaptchaImage"
              class="captcha-row__img"
              :title="t('admin.login.clickRefresh')"
              alt="captcha"
              @click="refreshForgotCaptcha"
            >
            <div
              v-else
              class="captcha-row__img captcha-row__img--loading"
              :title="t('admin.login.clickRefresh')"
              @click="refreshForgotCaptcha"
            >
              <el-icon><Refresh /></el-icon>
            </div>
          </div>
        </el-form-item>
      </el-form>

      <!-- 步骤2: 密保答案 + 新密码 -->
      <el-form
        v-else
        label-position="top"
        @keyup.enter="handleResetPassword"
      >
        <el-form-item :label="forgotQuestions.question1 || t('密保问题1')">
          <el-input
            v-model="forgotForm.answer1"
            :placeholder="t('请输入密保答案')"
            autocomplete="off"
          />
        </el-form-item>
        <el-form-item :label="forgotQuestions.question2 || t('密保问题2')">
          <el-input
            v-model="forgotForm.answer2"
            :placeholder="t('请输入密保答案')"
            autocomplete="off"
          />
        </el-form-item>
        <el-form-item :label="t('admin.login.newPassword')">
          <el-input
            v-model="forgotForm.newPassword"
            type="password"
            :placeholder="t('admin.login.newPasswordPlaceholder')"
            show-password
            autocomplete="new-password"
          />
        </el-form-item>
        <el-form-item :label="t('admin.login.confirmPassword')">
          <el-input
            v-model="forgotForm.confirmPassword"
            type="password"
            :placeholder="t('admin.login.confirmPasswordPlaceholder')"
            show-password
            autocomplete="new-password"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="forgotVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button
          v-if="forgotStep === 0"
          type="primary"
          :loading="forgotLoading"
          @click="handleVerifyIdentity"
        >{{ t('admin.login.next') }}</el-button>
        <el-button
          v-else
          type="primary"
          :loading="forgotLoading"
          @click="handleResetPassword"
        >{{ t('admin.login.resetPassword') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { HomeFilled, User, Lock, Key, Refresh } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores'
import { authApi } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const router = useRouter()
const authStore = useAuthStore()
const formRef = ref<FormInstance>()
const loading = ref(false)
// ADMIN-LOGIN-02修复: 公钥加载完成前禁用登录按钮
const keyLoaded = ref(false)

const form = reactive({
  username: '',
  password: '',
  captchaCode: '',
})

const rules: FormRules = {
  username: [{ required: true, message: t('admin.login.usernamePlaceholder'), trigger: 'blur' }],
  password: [{ required: true, message: t('admin.login.passwordPlaceholder'), trigger: 'blur' }],
  captchaCode: [{ required: true, message: t('admin.login.enterCaptcha'), trigger: 'blur' }],
}

// ─── V58: 图形验证码 ───────────────────────────────────────
const captchaImage = ref('')
let captchaKey = ''

// 竞态守卫: 只应用最新一次请求的响应，防止快速刷新时图与 key 错位
let captchaSeq = 0
const refreshCaptcha = async (clearInput = true) => {
  const seq = ++captchaSeq
  try {
    const res = await authApi.getAdminCaptcha()
    if (seq !== captchaSeq) return
    captchaKey = res.captchaKey
    captchaImage.value = res.image
    if (clearInput) form.captchaCode = ''
  } catch (e) {
    ;(window as unknown as { __capErr?: string }).__capErr = String((e as Error)?.stack || e)
    console.error('获取图形验证码失败:', e)
  }
}

let captchaTimer: ReturnType<typeof setInterval> | null = null
// bfcache 恢复（浏览器前进/后退）时旧验证码可能已被消费/过期，重新拉取
const onPageShow = (e: PageTransitionEvent) => {
  if (e.persisted) void refreshCaptcha()
}

onMounted(() => {
  void refreshCaptcha()
  window.addEventListener('pageshow', onPageShow)
  // 2分钟定时轮换（后端TTL 3分钟）。用户已输入时不轮换 — 不抢输入；
  // 停留超时后提交失败会走失败分支自动换新码
  captchaTimer = setInterval(() => {
    if (!form.captchaCode.trim()) void refreshCaptcha(false)
  }, 120_000)
})
onUnmounted(() => {
  window.removeEventListener('pageshow', onPageShow)
  if (captchaTimer) { clearInterval(captchaTimer); captchaTimer = null }
})

// ─── 登录 ──────────────────────────────────────────────────
const handleLogin = async () => {
  // BUG-22修复: 回车键不经过按钮 :loading 防重，需自行拦截并发提交
  if (loading.value) return
  if (!keyLoaded.value) {
    ElMessage.warning(t('admin.login.publicKeyMissing'))
    return
  }
  // V58: 图形验证码 UX 前置校验（真实校验在服务端，验证码一次性消费）
  if (captchaImage.value && !form.captchaCode.trim()) {
    ElMessage.warning(t('admin.login.enterCaptcha'))
    return
  }
  if (!formRef.value) return
  // ADMIN-LOGIN-01修复: 使用 Promise 模式而非 async 回调，确保异常能被 try-catch 捕获
  try {
    await formRef.value.validate()
  } catch {
    return // 校验不通过
  }
  loading.value = true
  try {
    // V58: 验证码仅在获取到时携带（兼容既有调用方与测试）
    if (captchaKey && form.captchaCode) {
      await authStore.login(form.username, form.password, captchaKey, form.captchaCode)
    } else {
      await authStore.login(form.username, form.password)
    }
    ElMessage.success(t('admin.login.loginSuccess'))
    router.push('/dashboard')
  } catch (e) {
    ElMessage.error((e as Error).message || t('admin.login.loginFailed'))
    // 验证码一次性消费 — 任何失败后都必须换新码
    void refreshCaptcha()
  } finally {
    loading.value = false
  }
}

// ─── V61: 忘记密码（两步: 账号+图形验证码 → 密保答案+新密码，免短信） ──
const forgotVisible = ref(false)
const forgotStep = ref(0)
const forgotLoading = ref(false)

const forgotForm = reactive({
  username: '',
  captchaCode: '',
  answer1: '',
  answer2: '',
  newPassword: '',
  confirmPassword: '',
})
let forgotCaptchaKey = ''
const forgotCaptchaImage = ref('')
const forgotQuestions = ref({ question1: '', question2: '' })

const refreshForgotCaptcha = async () => {
  try {
    const res = await authApi.getAdminCaptcha()
    forgotCaptchaKey = res.captchaKey
    forgotCaptchaImage.value = res.image
    forgotForm.captchaCode = ''
  } catch (e) {
    console.error('获取图形验证码失败:', e)
  }
}

const openForgot = () => {
  forgotForm.username = form.username
  forgotVisible.value = true
  void refreshForgotCaptcha()
}

const resetForgot = () => {
  forgotStep.value = 0
  forgotLoading.value = false
  forgotForm.captchaCode = ''
  forgotForm.answer1 = ''
  forgotForm.answer2 = ''
  forgotForm.newPassword = ''
  forgotForm.confirmPassword = ''
  forgotQuestions.value = { question1: '', question2: '' }
  forgotCaptchaImage.value = ''
}

// 步骤1 → 2: 图形验证码 + 账号校验 → 返回密保问题
const handleVerifyIdentity = async () => {
  if (!forgotForm.username.trim()) { ElMessage.warning(t('admin.login.usernamePlaceholder')); return }
  if (!forgotForm.captchaCode.trim()) { ElMessage.warning(t('admin.login.enterCaptcha')); return }
  forgotLoading.value = true
  try {
    const res = await authApi.verifyForgotPassword(forgotForm.username, forgotCaptchaKey, forgotForm.captchaCode)
    if (!res.question1 || !res.question2) {
      ElMessage.warning(t('admin.login.noSecurityQuestions'))
      void refreshForgotCaptcha()
      return
    }
    forgotQuestions.value = { question1: res.question1, question2: res.question2 }
    forgotStep.value = 1
  } catch (e) {
    ElMessage.error((e as Error).message || t('common.operationFailed'))
    void refreshForgotCaptcha()
  } finally {
    forgotLoading.value = false
  }
}

// 步骤2: 密保答案 + 新密码重置
const handleResetPassword = async () => {
  if (!forgotForm.answer1.trim() || !forgotForm.answer2.trim()) {
    ElMessage.warning(t('请输入密保答案'))
    return
  }
  if (!forgotForm.newPassword || forgotForm.newPassword.length < 8 || forgotForm.newPassword.length > 64) {
    ElMessage.warning(t('admin.login.passwordLength'))
    return
  }
  if (forgotForm.newPassword !== forgotForm.confirmPassword) {
    ElMessage.warning(t('admin.login.passwordMismatch'))
    return
  }
  forgotLoading.value = true
  try {
    const { JSEncrypt } = await import('jsencrypt')
    const encrypt = new JSEncrypt()
    encrypt.setPublicKey(authStore.publicKey)
    const encryptedNewPassword = encrypt.encrypt(forgotForm.newPassword)
    if (!encryptedNewPassword) throw new Error('密码加密失败')
    await authApi.resetForgotPassword(forgotForm.username, forgotForm.answer1, forgotForm.answer2, encryptedNewPassword)
    ElMessage.success(t('admin.login.resetSuccess'))
    form.username = forgotForm.username
    form.password = ''
    forgotVisible.value = false
    void refreshCaptcha()
  } catch (e) {
    ElMessage.error((e as Error).message || t('common.operationFailed'))
  } finally {
    forgotLoading.value = false
  }
}

onMounted(async () => {
  await authStore.loadPublicKey()
  if (authStore.publicKey) {
    keyLoaded.value = true
  } else {
    ElMessage.warning(t('admin.login.publicKeyMissing'))
  }
})
</script>

<style scoped>
.login-container {
  height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #0f0f1a;
  overflow: hidden;
  position: relative;
}

/* ─── 动态光斑装饰 ─────────────────────────────────── */
.login-orb {
  position: absolute;
  border-radius: 50%;
  filter: blur(80px);
  opacity: 0.5;
  animation: float 8s ease-in-out infinite;
}

.login-orb--primary {
  width: 400px;
  height: 400px;
  background: var(--feige-primary);
  top: -10%;
  right: -5%;
  animation-delay: 0s;
}

.login-orb--secondary {
  width: 300px;
  height: 300px;
  background: var(--feige-primary-lighter);
  bottom: -8%;
  left: -5%;
  animation-delay: -3s;
}

.login-orb--tertiary {
  width: 200px;
  height: 200px;
  background: var(--feige-info);
  top: 50%;
  left: 40%;
  opacity: 0.3;
  animation-delay: -5s;
}

@keyframes float {
  0%, 100% { transform: translateY(0) scale(1); }
  50% { transform: translateY(-20px) scale(1.05); }
}

/* ─── 毛玻璃登录卡片 ──────────────────────────────── */
.login-card {
  width: 420px;
  padding: var(--feige-space-10);
  background: rgba(255, 255, 255, 0.06);
  backdrop-filter: blur(40px) saturate(150%);
  -webkit-backdrop-filter: blur(40px) saturate(150%);
  border-radius: var(--feige-radius-3xl);
  border: 1px solid rgba(255, 255, 255, 0.10);
  box-shadow:
    0 0 0 1px rgba(255, 255, 255, 0.05),
    0 24px 48px -12px rgba(0, 0, 0, 0.50),
    0 0 80px -20px rgba(var(--feige-primary-rgb), 0.20);
  position: relative;
  z-index: 1;
  animation: card-enter 0.7s cubic-bezier(0.34, 1.56, 0.64, 1) both;
}

@keyframes card-enter {
  from {
    opacity: 0;
    transform: translateY(30px) scale(0.95);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

/* ─── 登录头部 ──────────────────────────────────────── */
.login-header {
  text-align: center;
  margin-bottom: var(--feige-space-6);
}

.login-logo {
  width: 64px;
  height: 64px;
  border-radius: var(--feige-radius-xl);
  background: linear-gradient(135deg, var(--feige-primary) 0%, var(--feige-primary-light) 100%);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-shadow:
    0 8px 24px -4px rgba(var(--feige-primary-rgb), 0.40),
    0 0 40px -8px rgba(var(--feige-primary-rgb), 0.30);
  margin-bottom: var(--feige-space-5);
}

.login-title {
  font-size: 24px;
  font-weight: 700;
  background: linear-gradient(135deg, #ffffff 0%, rgba(255, 255, 255, 0.70) 100%);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
  margin: 0 0 var(--feige-space-2);
  letter-spacing: -0.5px;
}

.login-subtitle {
  color: rgba(255, 255, 255, 0.40);
  font-size: 14px;
  margin: 0;
}

/* ─── 表单 ──────────────────────────────────────────── */
.login-form :deep(.el-form-item) {
  margin-bottom: var(--feige-space-5);
}

.login-input :deep(.el-input__wrapper) {
  background: rgba(255, 255, 255, 0.06) !important;
  box-shadow: 0 0 0 1px rgba(255, 255, 255, 0.12) !important;
  border-radius: var(--feige-radius-lg) !important;
  height: 48px;
  transition: all 0.3s var(--feige-ease-default);
}

.login-input :deep(.el-input__wrapper:hover) {
  box-shadow: 0 0 0 1px rgba(255, 255, 255, 0.20) !important;
  background: rgba(255, 255, 255, 0.08) !important;
}

.login-input :deep(.el-input__wrapper.is-focus) {
  box-shadow:
    0 0 0 1px var(--feige-primary),
    0 0 0 4px rgba(var(--feige-primary-rgb), 0.15) !important;
  background: rgba(255, 255, 255, 0.08) !important;
}

.login-input :deep(.el-input__inner) {
  color: #ffffff;
  font-size: 15px;
}

.login-input :deep(.el-input__inner::placeholder) {
  color: rgba(255, 255, 255, 0.30);
}

.login-input :deep(.el-input__prefix .el-icon) {
  color: rgba(255, 255, 255, 0.35);
}

.login-input :deep(.el-input__suffix .el-icon) {
  color: rgba(255, 255, 255, 0.35);
}

/* ─── 图形验证码行 ─────────────────────────────────── */
.captcha-row {
  display: flex;
  gap: var(--feige-space-3);
  width: 100%;
  align-items: center;
}

.captcha-row__input {
  flex: 1;
}

.captcha-row__img {
  width: 128px;
  height: 48px;
  border-radius: var(--feige-radius-lg);
  cursor: pointer;
  flex-shrink: 0;
  border: 1px solid rgba(255, 255, 255, 0.12);
  transition: transform var(--feige-duration-fast) var(--feige-ease-default);
}

.captcha-row__img:hover {
  transform: scale(1.03);
}

.captcha-row__img--loading {
  display: flex;
  align-items: center;
  justify-content: center;
  color: rgba(255, 255, 255, 0.35);
  background: rgba(255, 255, 255, 0.06);
}

/* ─── 登录按钮 / 底部 ──────────────────────────────── */
.login-btn {
  width: 100%;
  height: 48px;
  margin-top: var(--feige-space-2);
  font-size: 16px;
  font-weight: 600;
  border-radius: var(--feige-radius-lg);
  background: linear-gradient(135deg, var(--feige-primary) 0%, var(--feige-primary-light) 100%);
  border: none;
  box-shadow: 0 4px 16px rgba(var(--feige-primary-rgb), 0.40);
  transition: all var(--feige-duration-normal) var(--feige-ease-default);
  letter-spacing: 2px;
}

.login-btn:hover {
  background: linear-gradient(135deg, var(--feige-primary-light) 0%, var(--feige-primary-lighter) 100%);
  box-shadow: 0 8px 24px rgba(var(--feige-primary-rgb), 0.50);
  transform: translateY(-1px);
}

.login-btn:active {
  transform: translateY(0) scale(0.98);
  box-shadow: 0 2px 8px rgba(var(--feige-primary-rgb), 0.30);
}

.login-foot {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--feige-space-4);
}

.login-foot__forgot {
  color: rgba(255, 255, 255, 0.45);
  font-size: 13px;
}

.login-foot__forgot:hover {
  color: var(--feige-primary-lighter);
}

/* ─── 忘记密码对话框 ──────────────────────────────── */
.forgot-steps {
  margin-bottom: var(--feige-space-6);
}

.forgot-hint {
  font-size: 13px;
  color: var(--feige-text-secondary);
  margin: 0 0 var(--feige-space-4);
  line-height: 1.6;
}

.sms-row {
  display: flex;
  gap: var(--feige-space-3);
  width: 100%;
}
</style>
