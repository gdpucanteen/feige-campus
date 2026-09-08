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
        <h1 class="login-title">{{ t('肥哥校园管理后台') }}</h1>
        <p class="login-subtitle">{{ t('请输入管理员账号密码登录') }}</p>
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
            :placeholder="t('用户名/手机号')"
            size="large"
            :prefix-icon="User"
            class="login-input"
          />
        </el-form-item>
        <el-form-item prop="password">
          <el-input
            v-model="form.password"
            type="password"
            :placeholder="t('密码')"
            size="large"
            :prefix-icon="Lock"
            show-password
            class="login-input"
          />
        </el-form-item>
        <el-button
          type="primary"
          size="large"
          class="login-btn"
          :loading="loading"
          :disabled="!keyLoaded"
          @click="handleLogin"
        >{{ t('登 录') }}</el-button>
      </el-form>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { HomeFilled, User, Lock } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const router = useRouter()
const authStore = useAuthStore()
const formRef = ref<FormInstance>()
const loading = ref(false)
const keyLoaded = ref(false) // ADMIN-LOGIN-02修复: 公钥加载完成前禁用登录按钮

const form = reactive({
  username: '',
  password: '',
})

const rules: FormRules = {
  username: [{ required: true, message: t('请输入用户名'), trigger: 'blur' }],
  password: [{ required: true, message: t('请输入密码'), trigger: 'blur' }],
}

onMounted(async () => {
  await authStore.loadPublicKey()
  if (!authStore.publicKey) {
    ElMessage.warning(t('无法获取公钥，请检查后端服务'))
  } else {
    keyLoaded.value = true
  }
})

const handleLogin = async () => {
  // BUG-22修复: 回车键不经过按钮 :loading 防重，需自行拦截并发提交
  if (loading.value) return
  if (!formRef.value) return
  // ADMIN-LOGIN-01修复: 使用 Promise 模式而非 async 回调，确保异常能被 try-catch 捕获
  try {
    await formRef.value.validate()
  } catch {
    return // 校验不通过
  }
  loading.value = true
  try {
    await authStore.login(form.username, form.password)
    ElMessage.success(t('登录成功'))
    router.push('/dashboard')
  } catch (e) { ElMessage.error((e as Error).message || t('登录失败'))
  } finally {
    loading.value = false
  }
}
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
  margin-bottom: var(--feige-space-8);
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

/* ─── 登录按钮 ──────────────────────────────────────── */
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
</style>
