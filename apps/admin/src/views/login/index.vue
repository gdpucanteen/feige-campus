<template>
  <div class="login-container">
    <div class="login-card">
      <div class="login-header">
        <el-icon
          size="48"
          color="#4f46e5"
        >
          <HomeFilled />
        </el-icon>
        <h1 class="login-title">{{ t('肥哥校园管理后台') }}</h1>
        <p class="login-subtitle">{{ t('请输入管理员账号密码登录') }}</p>
      </div>
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        @keyup.enter="handleLogin"
      >
        <el-form-item prop="username">
          <el-input
            v-model="form.username"
            :placeholder="t('用户名/手机号')"
            size="large"
            :prefix-icon="User"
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
          />
        </el-form-item>
        <el-button
          type="primary"
          size="large"
          class="login-btn"
          :loading="loading"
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
  }
})

const handleLogin = async () => {
  if (!formRef.value) return
  await formRef.value.validate(async (valid) => {
    if (!valid) return
    loading.value = true
    try {
      await authStore.login(form.username, form.password)
      ElMessage.success(t('登录成功'))
      router.push('/dashboard')
    } catch (e) { ElMessage.error((e as Error).message || t('登录失败'))
    } finally {
      loading.value = false
    }
  })
}
</script>

<style scoped>
.login-container {
  height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
}
.login-card {
  width: 400px;
  padding: 40px;
  background: #fff;
  border-radius: 16px;
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.15);
}
.login-header {
  text-align: center;
  margin-bottom: 32px;
}
.login-title {
  font-size: 24px;
  font-weight: 700;
  color: #1e1e2d;
  margin: 16px 0 8px;
}
.login-subtitle {
  color: #999;
  font-size: 14px;
}
.login-btn {
  width: 100%;
  margin-top: 8px;
}
</style>
