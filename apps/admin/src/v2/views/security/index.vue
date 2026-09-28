<template>
  <div class="v2-security">
    <!-- ── 改密 ─────────────────────────────────────────────── -->
    <el-card class="v2-security__card">
      <template #header>
        <span class="v2-security__title">{{ t('admin.v2.security.passwordTitle') }}</span>
      </template>
      <p class="v2-security__note">{{ t('admin.v2.security.passwordNote') }}</p>
      <el-form label-width="220px" class="v2-security__form">
        <el-form-item :label="t('admin.v2.security.labelCurrentPassword')">
          <el-input
            v-model="currentPassword"
            type="password"
            show-password
            autocomplete="current-password"
            :placeholder="t('admin.v2.security.passwordPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.security.labelNewPassword')">
          <el-input
            v-model="newPassword"
            type="password"
            show-password
            autocomplete="new-password"
            :placeholder="t('admin.v2.security.passwordPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.security.labelConfirmPassword')">
          <el-input
            v-model="confirmPassword"
            type="password"
            show-password
            autocomplete="new-password"
            :placeholder="t('admin.v2.security.passwordPlaceholder')"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="changing" @click="onChangePassword">
            {{ t('admin.v2.security.passwordChangeButton') }}
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- ── MFA（TOTP）──────────────────────────────────────── -->
    <el-card class="v2-security__card">
      <template #header>
        <span class="v2-security__title">{{ t('admin.v2.security.mfaTitle') }}</span>
      </template>
      <p class="v2-security__note">{{ t('admin.v2.security.mfaNote') }}</p>

      <template v-if="mfaChallenge === null">
        <el-button type="primary" :loading="mfaEnrolling" @click="onEnrollMfa">
          {{ t('admin.v2.security.mfaStartButton') }}
        </el-button>
        <p v-if="mfaError !== ''" class="v2-security__error">{{ mfaError }}</p>
      </template>

      <template v-else>
        <el-descriptions :column="1" border class="v2-security__meta">
          <el-descriptions-item :label="t('admin.v2.security.mfaProvisioningLabel')">
            <code class="v2-security__code">{{ mfaChallenge.provisioningUri ?? t('admin.v2.common.notIssued') }}</code>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.security.mfaExpiresLabel')">
            {{ mfaChallenge.expiresAt ? formatRfc3339(mfaChallenge.expiresAt) : t('admin.v2.common.notIssued') }}
          </el-descriptions-item>
        </el-descriptions>
        <p class="v2-security__note">{{ t('admin.v2.security.mfaProvisioningNote') }}</p>

        <el-form label-width="220px" class="v2-security__form">
          <el-form-item :label="t('admin.v2.security.mfaCodeLabel')">
            <el-input
              v-model="mfaCode"
              class="v2-security__code-input"
              maxlength="16"
              :placeholder="t('admin.v2.security.mfaCodePlaceholder')"
            />
          </el-form-item>
          <el-form-item>
            <el-button :disabled="mfaVerifying" @click="onDiscardMfa">{{ t('admin.v2.security.mfaDiscardButton') }}</el-button>
            <el-button type="primary" :loading="mfaVerifying" @click="onVerifyMfa">
              {{ t('admin.v2.security.mfaVerifyButton') }}
            </el-button>
          </el-form-item>
        </el-form>
        <p class="v2-security__note">{{ t('admin.v2.security.mfaCodeHint') }}</p>
        <p v-if="mfaError !== ''" class="v2-security__error">{{ mfaError }}</p>
      </template>

      <template v-if="mfaResult !== null">
        <el-alert
          class="v2-security__alert"
          :type="mfaResult.verified ? 'success' : 'error'"
          :closable="false"
          :title="mfaResult.verified ? t('admin.v2.security.mfaVerified') : t('admin.v2.security.mfaNotVerified')"
        />
        <template v-if="mfaResult.verified && (mfaResult.recoveryCodes?.length ?? 0) > 0">
          <p class="v2-security__note">{{ t('admin.v2.security.recoveryCodesLabel') }}</p>
          <ul class="v2-security__recovery">
            <li
              v-for="code in mfaResult.recoveryCodes"
              :key="code"
            >
              <code>{{ code }}</code>
            </li>
          </ul>
        </template>
      </template>
    </el-card>

    <!-- ── 设备会话 ─────────────────────────────────────────── -->
    <el-card class="v2-security__card">
      <template #header>
        <div class="v2-security__bar">
          <span class="v2-security__title">{{ t('admin.v2.security.sessionsTitle') }}</span>
          <el-button :disabled="sessions.busy.value" @click="sessions.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <div v-if="sessions.phase.value === 'loading'" class="v2-security__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="sessions.phase.value === 'error'" class="v2-security__phase v2-security__phase--error">
        <p>{{ sessions.errorText.value }}</p>
        <el-button @click="sessions.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="sessions.phase.value === 'empty'" :description="t('admin.v2.security.sessionsEmpty')" />

      <template v-else>
        <el-table :data="sessions.rows.value" class="v2-security__table">
          <el-table-column :label="t('admin.v2.security.colDevice')" min-width="140">
            <template #default="{ row }">
              <span v-if="asSession(row).deviceName">{{ asSession(row).deviceName }}</span>
              <span v-else class="v2-security__absent">{{ t('admin.v2.common.notIssued') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.colClientVersion')" min-width="110">
            <template #default="{ row }">{{ maskedOrDash(asSession(row).clientVersion) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.colIp')" min-width="130">
            <template #default="{ row }">{{ maskedOrDash(asSession(row).ipMasked) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.colStatus')" width="100">
            <template #default="{ row }">
              <el-tag :type="sessionStatusTag(asSession(row).status)">{{ sessionStatusText(asSession(row).status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.colCurrent')" width="90">
            <template #default="{ row }">
              <el-tag v-if="asSession(row).current" type="primary">{{ t('admin.v2.security.currentTag') }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.colCreatedAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asSession(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.colLastSeen')" min-width="140">
            <template #default="{ row }">
              <span v-if="asSession(row).lastSeenAt">{{ formatRfc3339(asSession(row).lastSeenAt) }}</span>
              <span v-else class="v2-security__absent">{{ t('admin.v2.common.notIssued') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="110" fixed="right">
            <template #default="{ row }">
              <el-button
                size="small"
                type="danger"
                :disabled="sessions.busy.value"
                @click="onRevoke(asSession(row))"
              >{{ t('admin.v2.security.revokeButton') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="sessions.hasMore.value" class="v2-security__more">
          <el-button :loading="sessions.loadingMore.value" @click="sessions.loadMore()">
            {{ t('admin.v2.common.loadMore') }}
          </el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：账号安全（改密 / MFA 绑定 / 设备会话）。
 *
 * 契约事实（packages/api-contract/openapi.yaml）：
 *  - POST /api/v2/auth/password（ChangePasswordRequest：currentPassword/newPassword，8..72）；
 *    结果 ChangePasswordResult 里的 passwordVersion / revokedOtherSessions / currentSessionKept
 *    三样都如实展示——尤其"其它会话被撤了几条"是管理员必须知道的事实。
 *  - MFA 只装配 TOTP：SMS 在服务端一律 503 CAPABILITY_NOT_CONFIGURED（无出站短信通道），
 *    本页因此只提供 TOTP 入口并在页首说明，不渲染一个必 503 的 SMS 按钮。
 *    enrollMfa 返回 MfaEnrollChallenge（provisioningUri 仅绑定期有效）；verifyMfa 确认后
 *    verified=true，recoveryCodes 若下发则**仅本次**展示。
 *  - 会话列表 GET /api/v2/auth/sessions（游标分页），撤销 DELETE /api/v2/auth/sessions/{id}；
 *    撤销当前会话会被登出——确认弹窗里如实说明，不替管理员做决定。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  changePassword,
  enrollMfa,
  listSessions,
  revokeSession,
  verifyMfa,
  type AuthSession,
  type ChangePasswordResult,
  type MfaEnrollChallenge,
  type MfaVerifyResult,
} from '../../api/auth'
import { describeActionFailure } from '../shared/errors'
import { formatRfc3339, maskedOrDash, type TagType } from '../shared/format'
import { useCursorList } from '../shared/useCursorList'

const { t } = useI18n()

/** 契约 MfaVerifyRequest.code 的 pattern：^[0-9A-Za-z\-]{4,16}$（照契约抄，不自造值域）。 */
const MFA_CODE_PATTERN = /^[0-9A-Za-z-]{4,16}$/

// ── 改密 ─────────────────────────────────────────────────────
const currentPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const changing = ref(false)

async function changePasswordAction(): Promise<void> {
  if (changing.value) return
  const current = currentPassword.value
  const next = newPassword.value
  // 契约 minLength 8 / maxLength 72（BCrypt 72 字节边界）：这条闸在发请求前把住。
  if (next.length < 8 || next.length > 72) {
    ElMessage.warning(t('admin.v2.security.passwordLength'))
    return
  }
  if (next !== confirmPassword.value) {
    ElMessage.warning(t('admin.v2.security.passwordMismatch'))
    return
  }
  changing.value = true
  try {
    const result: ChangePasswordResult = await changePassword({ currentPassword: current, newPassword: next })
    ElMessage.success(`${t('admin.v2.security.changeSuccess', { version: result.passwordVersion })}，${t('admin.v2.security.changeEffect', {
      revoked: result.revokedOtherSessions,
      kept: result.currentSessionKept ? t('admin.v2.security.keptTrue') : t('admin.v2.security.keptFalse'),
    })}`)
    currentPassword.value = ''
    newPassword.value = ''
    confirmPassword.value = ''
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    changing.value = false
  }
}

function onChangePassword(): void {
  void changePasswordAction()
}

// ── MFA（TOTP）───────────────────────────────────────────────
const mfaChallenge = ref<MfaEnrollChallenge | null>(null)
const mfaResult = ref<MfaVerifyResult | null>(null)
const mfaCode = ref('')
const mfaEnrolling = ref(false)
const mfaVerifying = ref(false)
const mfaError = ref('')

async function enrollMfaAction(): Promise<void> {
  if (mfaEnrolling.value) return
  mfaEnrolling.value = true
  mfaError.value = ''
  mfaResult.value = null
  try {
    // 503 CAPABILITY_NOT_CONFIGURED 会在这里如实落地（describeActionFailure 的 capability 分支）。
    mfaChallenge.value = await enrollMfa({ method: 'TOTP' })
  } catch (cause) {
    mfaError.value = describeActionFailure(cause)
  } finally {
    mfaEnrolling.value = false
  }
}

function onEnrollMfa(): void {
  void enrollMfaAction()
}

async function verifyMfaAction(): Promise<void> {
  const challenge = mfaChallenge.value
  if (challenge === null || mfaVerifying.value) return
  const code = mfaCode.value.trim()
  if (!MFA_CODE_PATTERN.test(code)) {
    ElMessage.warning(t('admin.v2.security.mfaCodeHint'))
    return
  }
  mfaVerifying.value = true
  mfaError.value = ''
  try {
    const result = await verifyMfa({ method: 'TOTP', challengeId: challenge.challengeId, code })
    mfaResult.value = result
    if (result.verified) {
      // 绑定成功：挑战使命完成，收起挑战面；恢复码（若下发）只展示这一次。
      mfaChallenge.value = null
      mfaCode.value = ''
    }
  } catch (cause) {
    mfaError.value = describeActionFailure(cause)
  } finally {
    mfaVerifying.value = false
  }
}

function onVerifyMfa(): void {
  void verifyMfaAction()
}

function onDiscardMfa(): void {
  mfaChallenge.value = null
  mfaCode.value = ''
  mfaError.value = ''
}

// ── 设备会话 ─────────────────────────────────────────────────
const sessions = useCursorList<AuthSession, Record<string, never>>({
  fetchPage: (query) => listSessions(query).then((page) => ({
    items: page.items,
    nextCursor: page.nextCursor ?? null,
    hasMore: page.hasMore,
  })),
  filter: () => ({}),
})

/** el-table 的插槽作用域把行标成 DefaultRow（Element Plus 不泛型化插槽），在这一处收窄。 */
function asSession(row: unknown): AuthSession {
  return row as AuthSession
}

function sessionStatusText(status: AuthSession['status']): string {
  return t(`admin.v2.security.status_${status}`)
}

function sessionStatusTag(status: AuthSession['status']): TagType {
  return status === 'ACTIVE' ? 'success' : 'info'
}

async function revoke(session: AuthSession): Promise<void> {
  if (sessions.busy.value) return
  const warning = session.current
    ? `${t('admin.v2.security.revokeConfirmText')} ${t('admin.v2.security.revokeCurrentWarning')}`
    : t('admin.v2.security.revokeConfirmText')
  const confirmed = await ElMessageBox.confirm(warning, t('admin.v2.security.revokeConfirmTitle'), {
    type: 'warning',
    confirmButtonText: t('admin.v2.security.revokeButton'),
    cancelButtonText: t('admin.v2.common.cancel'),
  }).then(() => true).catch(() => false)
  if (!confirmed) return

  const result = await sessions.runAction(() => revokeSession(session.id))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  ElMessage.success(t('admin.v2.security.revokeSuccess'))
  await sessions.reload()
}

function onRevoke(session: AuthSession): void {
  void revoke(session)
}

defineExpose({
  currentPassword, newPassword, confirmPassword, changing,
  mfaChallenge, mfaResult, mfaCode, mfaEnrolling, mfaVerifying, mfaError,
  sessions, MFA_CODE_PATTERN,
  changePasswordAction, enrollMfaAction, verifyMfaAction, onDiscardMfa, revoke,
})

onMounted(() => {
  void sessions.reload()
})
</script>

<style scoped>
.v2-security__card {
  margin-bottom: 16px;
}
.v2-security__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-security__title {
  font-weight: 600;
}
.v2-security__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-security__error {
  margin: 8px 0 0;
  color: #d03050;
  font-size: 12px;
}
.v2-security__form {
  max-width: 560px;
}
.v2-security__code-input {
  width: 200px;
}
.v2-security__code {
  word-break: break-all;
}
.v2-security__meta {
  margin-bottom: 8px;
}
.v2-security__alert {
  margin-top: 12px;
}
.v2-security__recovery {
  margin: 4px 0 0;
  padding-left: 20px;
  color: #1f2329;
  font-size: 13px;
}
.v2-security__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-security__phase--error {
  color: #d03050;
}
.v2-security__table {
  width: 100%;
}
.v2-security__absent {
  color: #a8abb2;
  font-size: 12px;
}
.v2-security__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
</style>
