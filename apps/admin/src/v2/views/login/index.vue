<template>
  <div class="v2-login">
    <el-card class="v2-login__card">
      <template #header>
        <span class="v2-login__title">{{ t('admin.v2.login.title') }}</span>
      </template>

      <p class="v2-login__note">
        {{ t('admin.v2.login.note1') }}
        <code>v2_access_token / v2_refresh_token</code>{{ t('admin.v2.login.note2') }}
        <code>admin_token</code>{{ t('admin.v2.login.note3') }}
      </p>

      <div v-if="phase === 'loading'" class="v2-login__phase">{{ t('admin.v2.common.loading') }}</div>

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
        <p class="v2-login__hint">
          {{ t('admin.v2.login.roleHint') }}
        </p>
        <el-button type="danger" :disabled="signingOut" @click="signOut">{{ t('admin.v2.login.signOut') }}</el-button>
      </template>

      <el-form v-else label-width="120px">
        <el-form-item :label="t('admin.v2.login.labelIdentifier')">
          <el-input v-model="identifier" :placeholder="t('admin.v2.login.identifierPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.labelCredential')">
          <el-input v-model="credential" type="password" show-password :placeholder="t('admin.v2.login.credentialPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.login.labelDevice')">
          <el-input v-model="deviceName" maxlength="64" :placeholder="t('admin.v2.login.devicePlaceholder')" />
        </el-form-item>
        <el-alert
          class="v2-login__alert"
          type="info"
          :closable="false"
          :title="t('admin.v2.login.deviceNotice')"
        />
        <el-form-item>
          <el-button type="primary" :disabled="phase === 'submitting'" @click="signIn">{{ t('admin.v2.login.signIn') }}</el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：管理端 V2 会话入口（登录 / 查看当前身份 / 退出）。
 *
 * 为什么需要这一页：V2 客户端把 accessToken 存在 sessionStorage 的 `v2_access_token`，
 * 与 V1 后台的 `admin_token` 完全分离。没有这一页，管理员进任何 V2 页面都会稳定 401，
 * 而 401 的刷新又需要一个 V2 refreshToken——死循环。
 *
 * 契约要点：
 *  - 登录请求体设备两件套由 `api/device.ts` 统一注入（客户端自己记，不交给表单）；
 *  - 登录是写操作 ⇒ 客户端补 Idempotency-Key，重试复用同键；
 *  - `POST /auth/logout` 只撤销**当前令牌所属会话**，不接受"替别人撤销"。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { login, logout, me } from '../../api/auth'
import { createSessionTokenStore, type AuthTokens } from '../../api/client'
import { actorRoleText, maskedOrDash, verificationStatusText } from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'

type Phase = 'loading' | 'anonymous' | 'authenticated' | 'error' | 'submitting'

const { t } = useI18n()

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

defineExpose({ phase, signingOut, errorText, user, identifier, credential, deviceName, refresh, signIn, signOut, hasSession })

onMounted(() => {
  void refresh()
})
</script>

<style scoped>
.v2-login__card {
  max-width: 720px;
}
.v2-login__title {
  font-weight: 600;
}
.v2-login__note,
.v2-login__hint {
  margin: 0 0 16px;
  color: #646a73;
  font-size: 12px;
}
.v2-login__phase {
  padding: 32px 0;
  text-align: center;
  color: #646a73;
}
.v2-login__phase--error {
  color: #d03050;
}
.v2-login__alert {
  margin-bottom: 16px;
}
</style>
