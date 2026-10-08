<template>
  <div class="v2-login-page">
    <div class="v2-login-page__brand">
      <div class="v2-login-page__logo">
        <el-icon
          size="26"
          color="#fff"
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
        label-width="120px"
        @submit.prevent="signIn"
      >
        <el-form-item :label="t('admin.v2.login.labelIdentifier')">
          <el-input
            v-model="identifier"
            data-test="login-identifier"
            :placeholder="t('admin.v2.login.identifierPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.labelCredential')">
          <el-input
            v-model="credential"
            type="password"
            show-password
            data-test="login-credential"
            :placeholder="t('admin.v2.login.credentialPlaceholder')"
            @keyup.enter="signIn"
          />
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
        <el-form-item>
          <el-button
            type="primary"
            class="v2-login-page__submit"
            data-test="login-submit"
            :disabled="phase === 'submitting'"
            @click="signIn"
          >
            {{ t('admin.v2.login.signIn') }}
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>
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
 * 契约要点：
 *  - 登录请求体设备两件套由 `api/device.ts` 统一注入（客户端自己记，不交给表单）；
 *  - 登录是写操作 ⇒ 客户端补 Idempotency-Key，重试复用同键；
 *  - `POST /auth/logout` 只撤销**当前令牌所属会话**，不接受"替别人撤销"。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { HomeFilled } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { login, logout, me } from '../../api/auth'
import { createSessionTokenStore, type AuthTokens } from '../../api/client'
import { actorRoleText, maskedOrDash, verificationStatusText } from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'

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

const store = createSessionTokenStore()

function hasSession(): boolean {
  return store.getAccessToken() !== null
}

async function refresh(): Promise<void> {
  errorText.value = ''
  if (!hasSession()) {
    user.value = null
    phase.value = 'anonymous'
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
    ElMessage.warning(errorText.value)
  }
}

async function signIn(): Promise<void> {
  const id = identifier.value.trim()
  const secret = credential.value
  if (id === '' || secret === '') {
    ElMessage.warning('手机号/账号与口令都不能为空')
    return
  }
  phase.value = 'submitting'
  try {
    const tokens: AuthTokens = await login({
      identifier: id,
      credential: secret,
      ...(deviceName.value.trim() === '' ? {} : { deviceName: deviceName.value.trim() }),
    })
    store.saveTokens(tokens)
    identifier.value = ''
    credential.value = ''
    await refresh()
  } catch (cause) {
    phase.value = 'anonymous'
    ElMessage.error(describeActionFailure(cause))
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
    ElMessage.warning(`撤销会话未完成，本地令牌已清除：${describeActionFailure(cause)}`)
  } finally {
    // 服务端撤销失败也要清本地：留着一个服务端已不认的令牌只会让后续每个请求都 401
    store.clear()
    user.value = null
    phase.value = 'anonymous'
    signingOut.value = false
  }
}

function enterConsole(): void {
  void router.push('/v2/overview')
}

defineExpose({ phase, signingOut, errorText, user, identifier, credential, deviceName, refresh, signIn, signOut, hasSession, enterConsole })

onMounted(() => {
  void refresh()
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
    radial-gradient(1200px 500px at 15% -10%, rgba(var(--feige-primary-rgb), 0.14), transparent 60%),
    radial-gradient(1000px 480px at 110% 110%, rgba(var(--feige-primary-rgb), 0.10), transparent 55%),
    var(--feige-main-bg);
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
  background: linear-gradient(135deg, var(--feige-primary) 0%, var(--feige-primary-light) 100%);
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6px 16px rgba(var(--feige-primary-rgb), 0.32);
  flex-shrink: 0;
}

.v2-login-page__name {
  font-size: 22px;
  font-weight: 700;
  color: var(--feige-text-primary, #1f2329);
  letter-spacing: -0.3px;
}

.v2-login-page__panel {
  font-size: 13px;
  font-weight: 600;
  color: var(--feige-text-secondary, #646a73);
  border: 1px solid var(--feige-glass-border-subtle, rgba(0, 0, 0, 0.08));
  border-radius: 999px;
  padding: 4px 12px;
}

.v2-login-page__card {
  width: min(680px, 100%);
}

.v2-login-page__title {
  font-weight: 600;
}

.v2-login-page__note,
.v2-login-page__hint {
  margin: 0 0 16px;
  color: var(--feige-text-secondary, #646a73);
  font-size: 12px;
  line-height: 1.7;
}

.v2-login-page__phase {
  padding: 32px 0;
  text-align: center;
  color: var(--feige-text-secondary, #646a73);
}

.v2-login-page__alert {
  margin-bottom: 16px;
}

.v2-login-page__actions {
  display: flex;
  align-items: center;
  gap: var(--feige-space-3, 12px);
}

.v2-login-page__submit {
  min-width: 160px;
}
</style>
