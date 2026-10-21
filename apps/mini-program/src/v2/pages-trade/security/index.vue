<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <view class="v2-security">
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <view class="v2-security__card">
      <text class="v2-security__card-title">
        <view class="feige-i feige-i-lock-indigo v2-security__card-title-icon" />
        <text>{{ t('mini.security.changePassword') }}</text>
      </text>
      <text class="v2-security__card-hint">{{ t('mini.security.changePasswordHint') }}</text>

      <view class="v2-security__field">
        <text class="v2-security__label">{{ t('mini.security.currentPassword') }}</text>
        <input
          v-model="form.currentPassword"
          class="v2-security__input"
          type="text"
          :password="true"
          :placeholder="t('mini.security.currentPasswordPlaceholder')"
          :disabled="submitting"
        >
      </view>

      <view class="v2-security__field">
        <text class="v2-security__label">{{ t('mini.security.newPassword') }}</text>
        <input
          v-model="form.newPassword"
          class="v2-security__input"
          type="text"
          :password="true"
          :placeholder="t('mini.security.newPasswordPlaceholder')"
          :disabled="submitting"
        >
      </view>

      <text v-if="formError" class="v2-security__field-error">{{ formError }}</text>

      <button class="v2-security__submit feige-press" :disabled="!canSubmit || submitting" @tap="submit">
        {{ submitting ? t('mini.tpl.submitting') : t('mini.tpl.confirm-change') }}
      </button>

      <text v-if="errorText" class="v2-security__error">{{ errorText }}</text>
      <text v-if="lockRiskText" class="v2-security__hint">{{ lockRiskText }}</text>
      <text v-if="outcomeText" class="v2-security__done">{{ outcomeText }}</text>
    </view>

    <!-- V72：密保问题（忘记密码自助找回的凭据；答案加密存储，登记后无人可读回） -->
    <view class="v2-security__card">
      <text class="v2-security__card-title">
        <view class="feige-i feige-i-lock-indigo v2-security__card-title-icon" />
        <text>{{ t('mini.security.securityQuestions') }}</text>
      </text>
      <text class="v2-security__card-hint">
        {{ t('mini.tpl.after-registering-reset-your-password-with-phone') }}
      </text>

      <text v-if="sqLoadError" class="v2-security__field-error">{{ sqLoadError }}</text>
      <text v-else class="v2-security__card-hint">
        {{ sqEnrolledKeys.length >= 2 ? t('mini.tpl.security-enrolled', { p1: sqEnrolledKeys.length }) : t('mini.tpl.not-registered-at-least-2-questions-required') }}
      </text>

      <view class="v2-security__field">
        <text class="v2-security__label">{{ t('mini.security.currentPasswordConfirm') }}</text>
        <input
          v-model="sqForm.currentPassword"
          class="v2-security__input"
          type="text"
          :password="true"
          :placeholder="t('mini.security.currentPasswordConfirmPlaceholder')"
          :disabled="sqBusy"
        >
      </view>

      <view
        v-for="(_, index) in sqRows"
        :key="index"
        class="v2-security__field"
      >
        <text class="v2-security__label">{{ t('mini.security.securityQuestions') }} {{ index + 1 }}</text>
        <picker
          mode="selector"
          :range="sqLabelsForRow(index)"
          :disabled="sqBusy"
          @change="onPickQuestion($event, index)"
        >
          <view class="v2-security__input v2-security__picker">
            <text :class="sqRows[index].key ? '' : 'v2-security__picker-placeholder'">
              {{ sqRows[index].label || t('mini.tpl.pick-a-question') }}
            </text>
          </view>
        </picker>
        <input
          v-model="sqRows[index].answer"
          class="v2-security__input"
          :placeholder="sqRows[index].key ? t('mini.tpl.enter-answer-case-insensitive') : t('mini.tpl.choose-a-question-first')"
          :disabled="sqBusy || !sqRows[index].key"
        >
      </view>

      <view class="v2-security__sq-actions">
        <button
          v-if="sqRows.length < 3"
          class="v2-security__sq-toggle feige-press"
          :disabled="sqBusy"
          @tap="addSqRow"
        >{{ t('mini.security.addQuestion') }}</button>
        <button
          v-if="sqRows.length > 2"
          class="v2-security__sq-toggle feige-press"
          :disabled="sqBusy"
          @tap="removeSqRow"
        >{{ t('mini.security.removeQuestion') }}</button>
      </view>

      <text v-if="sqError" class="v2-security__field-error">{{ sqError }}</text>

      <button class="v2-security__submit feige-press" :disabled="sqBusy" @tap="submitSq">
        {{ sqBusy ? t('mini.tpl.submitting') : t('mini.tpl.enroll-security-questions') }}
      </button>
    </view>

    <!-- 登录设备：本人全部设备会话（服务端连已撤销/已过期一起下发，用户要看得见"哪台被踢过"） -->
    <view class="v2-security__card">
      <text class="v2-security__card-title">
        <view class="feige-i feige-i-shield-indigo v2-security__card-title-icon" />
        <text>{{ t('mini.security.loginDevices') }}</text>
      </text>
      <text class="v2-security__card-hint">{{ t('mini.security.devicesHint') }}</text>

      <text v-if="sessionsState === 'loading'" class="v2-security__card-hint">{{ t('mini.security.sessionsLoading') }}</text>
      <view v-else-if="sessionsState === 'error'" class="v2-security__field">
        <text class="v2-security__error">{{ sessionsError }}</text>
        <button class="v2-security__session-revoke feige-press" :disabled="revokingId !== ''" @tap="loadSessions">{{ t('mini.tpl.retry') }}</button>
      </view>
      <text v-else-if="sessions.length === 0" class="v2-security__card-hint">{{ t('mini.security.noSessions') }}</text>

      <view v-else class="v2-security__sessions">
        <view v-for="session in sessions" :key="session.id" class="v2-security__session">
          <view class="v2-security__session-main">
            <text class="v2-security__session-name">
              {{ session.deviceName || t('mini.tpl.unnamed-device') }}<text v-if="session.current">{{ t('mini.tpl.current-device') }}</text>
            </text>
            <text class="v2-security__session-meta">
              {{ sessionStatusLabel(session) }}<template v-if="session.createdAt"> {{ t('mini.tpl.signed-in-at', { p1: formatDateTime(session.createdAt) }) }}</template>
            </text>
          </view>
          <button
            v-if="session.status === 'ACTIVE'"
            class="v2-security__session-revoke feige-press"
            :disabled="revokingId !== ''"
            @tap="confirmRevoke(session)"
          >{{ revokingId === session.id ? t('mini.tpl.signing-out-2') : t('mini.tpl.sign-out-this-device') }}</button>
        </view>
      </view>
      <text v-if="sessionActionError" class="v2-security__error">{{ sessionActionError }}</text>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：账号安全（本人改密，/api/v2/auth/password）+ 登录设备会话管理。
 *
 * 三条不能靠"提交成功"糊过去的口径，都来自契约与服务端事实：
 *  - `ChangePasswordResult` 明确回 `revokedOtherSessions` 与 `currentSessionKept`：
 *    页面按这两个数如实播报，而不是笼统一句"修改成功"；`currentSessionKept === false` 时
 *    当前 access/refresh 已随 passwordVersion 递增而失效，必须把用户送去重新登录，
 *    留在本页继续操作只会让下一个请求 401（那才是真的把用户困住）。
 *  - 服务端把"当前密码不正确"计入**登录失败预算**（IdentityApplicationService.changePassword 里显式 recordFailure），
 *    所以这条失败必须同时提示锁定风险——否则用户连点几次就把自己的号锁了。
 *  - 长度上限 72 写在契约里且服务端"超出即拒绝而不是静默截断"（BCrypt 边界），
 *    这一条挡在本地；至于"至少 8 位/不能等于账号"这类策略，服务端可能配得更严，
 *    页面不复制它的数字，只把服务端文案原样播出来（见 errorTextOf 的 envelope 分支）。
 *
 * 登录设备区块：GET /auth/sessions 下发本人全部会话（含已撤销/已过期，服务端刻意如此，
 * 用户要看得见"哪台被踢过"）；退出指定设备是按会话族吊销令牌（revokeDeviceSession），
 * 退当前设备时本地令牌即刻作废——与改密踢出当前会话同一口径：清令牌清缓存送回登录页。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import Taro from '@tarojs/taro'
import {
  changePassword,
  enrollSecurityQuestions,
  getSecurityQuestionStatus,
  listSessions,
  revokeSession,
} from '../../services/api/identity'
import { V2ApiError, apiClient, createTaroTokenStore } from '../../services/api/client'
import type { components } from '@api-schema'
import { errorTextOf, formatDateTime } from '../../pages/shared/page-utils'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type DeviceSession = components['schemas']['AuthSession']

/** 契约 `ChangePasswordRequest.newPassword/currentPassword` 的 maxLength。 */
const PASSWORD_MAX_LENGTH = 72

const form = reactive({ currentPassword: '', newPassword: '' })
const submitting = ref(false)
const formError = ref('')
const errorText = ref('')
const lockRiskText = ref('')
const outcomeText = ref('')

// ==================== 登录设备会话 ====================

const tokenStore = createTaroTokenStore()
const sessions = ref<DeviceSession[]>([])
const sessionsState = ref<'loading' | 'ready' | 'error'>('loading')
const sessionsError = ref('')
const revokingId = ref('')
const sessionActionError = ref('')

const SESSION_STATUS_LABELS: Record<string, string> = {
  get ACTIVE() { return t('mini.enums.data.active') },
  get REVOKED() { return t('mini.enums.data.signed-out') },
  get EXPIRED() { return t('mini.enums.data.expired') },
}

function sessionStatusLabel(session: DeviceSession): string {
  return SESSION_STATUS_LABELS[session.status] ?? session.status
}

async function loadSessions(): Promise<void> {
  sessionsState.value = 'loading'
  sessionsError.value = ''
  try {
    const page = await listSessions()
    sessions.value = page.items
    sessionsState.value = 'ready'
  } catch (cause) {
    sessionsError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-device-sessions-try-again-later'))
    sessionsState.value = 'error'
  }
}

/**
 * 退出指定设备（二次确认 → DELETE /api/v2/auth/sessions/{id}）。
 * 服务端按会话族吊销令牌：如果退的是当前设备，本地 access/refresh 已即刻作废
 * （下一次任何请求都会 AUTH_TOKEN_REVOKED → classifyUnauthorized 'clear'），
 * 与改密 currentSessionKept=false 同一处理——清缓存送回登录页，而不是困在原地吃 401。
 */
async function confirmRevoke(session: DeviceSession): Promise<void> {
  if (revokingId.value) return
  const confirmed = await Taro.showModal({
    get title() { return t('mini.enums.data.sign-out-this-device') },
    content: t('mini.tpl.sign-out-p1', { p1: (session.deviceName || t('mini.tpl.unnamed-device')) }),
  }).then((res) => Boolean(res?.confirm)).catch(() => false)
  if (!confirmed) return

  revokingId.value = session.id
  sessionActionError.value = ''
  try {
    await revokeSession(session.id)
    if (session.current) {
      tokenStore.clear()
      // 旧会话的读缓存整体失效，避免下个账号读到上一账号的数据
      apiClient.clearCache()
      await Taro.redirectTo({ url: '/v2/pages/auth/index' })
      return
    }
    await loadSessions()
  } catch (cause) {
    sessionActionError.value = errorTextOf(cause, t('mini.tpl.failed-to-sign-out-this-device-try-again-later'))
  } finally {
    revokingId.value = ''
  }
}

const canSubmit = computed(
  () => form.currentPassword.length > 0 && form.newPassword.length > 0
    && form.currentPassword.length <= PASSWORD_MAX_LENGTH && form.newPassword.length <= PASSWORD_MAX_LENGTH,
)

function overLong(value: string): boolean {
  return value.length > PASSWORD_MAX_LENGTH
}

function outcomeOf(result: { revokedOtherSessions: number; currentSessionKept: boolean }): string {
  if (!result.currentSessionKept) return t('mini.tpl.password-changed-current-session-expired-sign-in')
  return result.revokedOtherSessions > 0
    ? t('mini.tpl.password-changed-signed-out-p1-other-devices', { p1: (result.revokedOtherSessions) })
    : t('mini.tpl.password-changed-other-devices-had-no-active-ses')
}

async function submit(): Promise<void> {
  if (submitting.value) return
  errorText.value = ''
  lockRiskText.value = ''
  outcomeText.value = ''
  if (!form.currentPassword || !form.newPassword) {
    formError.value = t('mini.tpl.enter-both-current-and-new-passwords')
    return
  }
  if (overLong(form.currentPassword) || overLong(form.newPassword)) {
    formError.value = t('mini.tpl.password-cannot-exceed-p1-characters-server-reje', { p1: (PASSWORD_MAX_LENGTH) })
    return
  }
  formError.value = ''
  submitting.value = true
  try {
    const result = await changePassword({
      currentPassword: form.currentPassword,
      newPassword: form.newPassword,
    })
    // 成功后立刻把两份明文从表单里清掉：留在页面上就等于留在内存与快照里
    form.currentPassword = ''
    form.newPassword = ''
    outcomeText.value = outcomeOf(result)
    if (!result.currentSessionKept) {
      await Taro.redirectTo({ url: '/v2/pages/auth/index' })
    }
  } catch (cause) {
    errorText.value = errorTextOf(cause, t('mini.tpl.failed-to-change-password-try-again-later'))
    if (cause instanceof V2ApiError && cause.code === 'AUTH_INVALID_CREDENTIALS') {
      lockRiskText.value = t('mini.tpl.repeated-wrong-passwords-lock-the-account-try-la')
    }
  } finally {
    submitting.value = false
  }
}

// ==================== V72：密保问题登记 ====================

type SqOption = { key: string; label: string }

const sqCatalog = ref<SqOption[]>([])
const sqEnrolledKeys = ref<string[]>([])
const sqLoadError = ref('')
const sqBusy = ref(false)
const sqError = ref('')
const sqForm = reactive({ currentPassword: '' })
const sqRows = ref<Array<{ key: string; label: string; answer: string }>>([
  { key: '', label: '', answer: '' },
  { key: '', label: '', answer: '' },
])

async function loadSq(): Promise<void> {
  sqLoadError.value = ''
  try {
    const status = await getSecurityQuestionStatus()
    sqCatalog.value = status.catalog
    sqEnrolledKeys.value = [...status.enrolledKeys]
  } catch (cause) {
    sqLoadError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-security-questions-try-again-late'))
  }
}

/** 本行下拉可选项 = 目录 - 其它行已选的键（提交前就挡住"题目重复"）。 */
function sqLabelsForRow(rowIndex: number): string[] {
  const picked = new Set(sqRows.value.map((row, index) => (index === rowIndex ? '' : row.key)))
  return sqCatalog.value
    .filter(option => !picked.has(option.key))
    .map(option => option.label)
}

function onPickQuestion(event: { detail: { value: string | number } }, rowIndex: number): void {
  const labels = sqLabelsForRow(rowIndex)
  const label = labels[Number(event.detail.value)] ?? ''
  const option = sqCatalog.value.find(candidate => candidate.label === label)
  if (option) sqRows.value[rowIndex] = { key: option.key, label: option.label, answer: sqRows.value[rowIndex].answer }
}

function addSqRow(): void {
  sqRows.value = [...sqRows.value, { key: '', label: '', answer: '' }]
}

function removeSqRow(): void {
  sqRows.value = sqRows.value.slice(0, -1)
}

async function submitSq(): Promise<void> {
  if (sqBusy.value) return
  sqError.value = ''
  if (!sqForm.currentPassword) {
    sqError.value = t('mini.tpl.enter-current-password-to-register')
    return
  }
  if (sqRows.value.some(row => !row.key)) {
    sqError.value = t('mini.tpl.pick-a-question-for-every-row')
    return
  }
  if (sqRows.value.some(row => !row.answer.trim())) {
    sqError.value = t('mini.tpl.please-fill-in-every-answer')
    return
  }
  sqBusy.value = true
  try {
    await enrollSecurityQuestions({
      currentPassword: sqForm.currentPassword,
      answers: sqRows.value.map(row => ({ questionKey: row.key, answer: row.answer.trim() })),
    })
    sqForm.currentPassword = ''
    sqRows.value = sqRows.value.map(row => ({ key: row.key, label: row.label, answer: '' }))
    await Taro.showToast({ title: t('mini.tpl.security-questions-enrolled'), icon: 'success' })
    await loadSq()
  } catch (cause) {
    sqError.value = errorTextOf(cause, t('mini.tpl.failed-to-register-security-questions-try-again-'))
  } finally {
    sqBusy.value = false
  }
}

defineExpose({
  form,
  canSubmit,
  submitting,
  formError,
  errorText,
  lockRiskText,
  outcomeText,
  submit,
  sessions,
  sessionsState,
  sessionsError,
  revokingId,
  sessionActionError,
  loadSessions,
  confirmRevoke,
  sqCatalog,
  sqEnrolledKeys,
  sqRows,
  sqBusy,
  loadSq,
  submitSq,
  sqLabelsForRow,
  onPickQuestion,
})

onMounted(() => {
  void loadSessions()
  void loadSq()
})
</script>

<style lang="scss">
.v2-security {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__card {
    background: transparent;
    border: 0;
    border-radius: 0;
    box-shadow: none;
    margin-bottom: 32rpx;
    padding: 8rpx 0;
    display: flex;
    flex-direction: column;
    gap: 16rpx;
  }
  &__card-title { display: flex; align-items: center; gap: 12rpx; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__card-title-icon { width: 32rpx; height: 32rpx; }
  &__card-hint { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__field { display: flex; flex-direction: column; gap: 8rpx; }
  &__label { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__input {
    min-height: 80rpx;
    padding: 8rpx 0;
    border-radius: 0;
    background: transparent;
    border: 0;
    border-bottom: 1rpx solid var(--feige-hairline);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    color: var(--feige-text);
    box-sizing: border-box;
    display: flex; align-items: center;
    input {
      flex: 1; min-width: 0; height: 100%; padding: 0; margin: 0;
      background: transparent; border: 0; outline: none;
      font: inherit; color: var(--feige-text);
      &::placeholder { color: var(--feige-text-tertiary); }
    }
  }
  &__field-error { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__picker { display: flex; align-items: center; }
  &__picker-placeholder { color: var(--feige-text-tertiary); }
  &__sq-actions { display: flex; gap: 16rpx; }
  &__sq-toggle {
    width: auto; min-width: 0; height: 64rpx; line-height: 64rpx; padding: 0 30rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__submit {
    height: 84rpx;
    line-height: 84rpx;
    background: var(--feige-cta);
    color: #ffffff;
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    margin-top: 8rpx;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 0.45; background: var(--feige-cta); color: #ffffff; }
  }
  &__error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__hint { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-warning); line-height: 1.5; }
  &__done { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-success); }
  &__sessions { display: flex; flex-direction: column; }
  &__session {
    display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
    padding: 20rpx 0;
    & + & { border-top: 1rpx solid var(--feige-hairline); }
  }
  &__session-main { display: flex; flex-direction: column; gap: 6rpx; min-width: 0; }
  &__session-name { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__session-meta { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__session-revoke {
    flex-shrink: 0;
    margin: 0;
    /* Taro button-core 默认 width:100%——不重置会独占整行、把会话文字列挤成 0 宽竖排 */
    width: auto; min-width: 0;
    height: 60rpx; line-height: 60rpx; padding: 0 26rpx;
    background: var(--feige-danger-bg); color: var(--feige-danger);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
}
</style>
