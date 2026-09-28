<template>
  <view class="v2-security">
    <view class="v2-security__card">
      <text class="v2-security__card-title">修改密码</text>
      <text class="v2-security__card-hint">改密后其它设备会被退出，当前设备继续登录</text>

      <view class="v2-security__field">
        <text class="v2-security__label">当前密码</text>
        <input
          v-model="form.currentPassword"
          class="v2-security__input"
          type="text"
          :password="true"
          placeholder="请输入当前密码"
          :disabled="submitting"
        >
      </view>

      <view class="v2-security__field">
        <text class="v2-security__label">新密码</text>
        <input
          v-model="form.newPassword"
          class="v2-security__input"
          type="text"
          :password="true"
          placeholder="至少 8 位，且不能与账号相同"
          :disabled="submitting"
        >
      </view>

      <text v-if="formError" class="v2-security__field-error">{{ formError }}</text>

      <button class="v2-security__submit" :disabled="!canSubmit || submitting" @tap="submit">
        {{ submitting ? '提交中…' : '确认修改' }}
      </button>

      <text v-if="errorText" class="v2-security__error">{{ errorText }}</text>
      <text v-if="lockRiskText" class="v2-security__hint">{{ lockRiskText }}</text>
      <text v-if="outcomeText" class="v2-security__done">{{ outcomeText }}</text>
    </view>

    <!-- 登录设备：本人全部设备会话（服务端连已撤销/已过期一起下发，用户要看得见"哪台被踢过"） -->
    <view class="v2-security__card">
      <text class="v2-security__card-title">登录设备</text>
      <text class="v2-security__card-hint">退出当前设备后需要重新登录；已退出/已过期的设备无需再操作</text>

      <text v-if="sessionsState === 'loading'" class="v2-security__card-hint">会话加载中…</text>
      <view v-else-if="sessionsState === 'error'" class="v2-security__field">
        <text class="v2-security__error">{{ sessionsError }}</text>
        <button class="v2-security__session-revoke" :disabled="revokingId !== ''" @tap="loadSessions">重试</button>
      </view>
      <text v-else-if="sessions.length === 0" class="v2-security__card-hint">暂无设备会话记录</text>

      <view v-else class="v2-security__sessions">
        <view v-for="session in sessions" :key="session.id" class="v2-security__session">
          <view class="v2-security__session-main">
            <text class="v2-security__session-name">
              {{ session.deviceName || '未命名设备' }}<text v-if="session.current">（当前设备）</text>
            </text>
            <text class="v2-security__session-meta">
              {{ sessionStatusLabel(session) }}<template v-if="session.createdAt"> · 登录于 {{ formatDateTime(session.createdAt) }}</template>
            </text>
          </view>
          <button
            v-if="session.status === 'ACTIVE'"
            class="v2-security__session-revoke"
            :disabled="revokingId !== ''"
            @tap="confirmRevoke(session)"
          >{{ revokingId === session.id ? '退出中…' : '退出该设备' }}</button>
        </view>
      </view>
      <text v-if="sessionActionError" class="v2-security__error">{{ sessionActionError }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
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
import { changePassword, listSessions, revokeSession } from '../../services/api/identity'
import { V2ApiError, apiClient, createTaroTokenStore } from '../../services/api/client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { errorTextOf, formatDateTime } from '../shared/page-utils'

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
  ACTIVE: '活跃中',
  REVOKED: '已退出',
  EXPIRED: '已过期',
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
    sessionsError.value = errorTextOf(cause, '设备会话加载失败，请稍后重试')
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
    title: '退出该设备',
    content: `确定要让「${session.deviceName || '未命名设备'}」退出登录吗？`,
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
    sessionActionError.value = errorTextOf(cause, '退出该设备失败，请稍后重试')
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
  if (!result.currentSessionKept) return '密码已修改，当前登录已失效，请重新登录'
  return result.revokedOtherSessions > 0
    ? `密码已修改，已退出其它 ${result.revokedOtherSessions} 台设备`
    : '密码已修改，其它设备本来就没有登录中的会话'
}

async function submit(): Promise<void> {
  if (submitting.value) return
  errorText.value = ''
  lockRiskText.value = ''
  outcomeText.value = ''
  if (!form.currentPassword || !form.newPassword) {
    formError.value = '当前密码与新密码都要填写'
    return
  }
  if (overLong(form.currentPassword) || overLong(form.newPassword)) {
    formError.value = `密码长度不得超过 ${PASSWORD_MAX_LENGTH} 位（服务端会直接拒绝，不会截断后保存）`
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
    errorText.value = errorTextOf(cause, '密码修改失败，请稍后重试')
    if (cause instanceof V2ApiError && cause.code === 'AUTH_INVALID_CREDENTIALS') {
      lockRiskText.value = '当前密码连续输错会触发账号锁定，稍后再试或走找回密码'
    }
  } finally {
    submitting.value = false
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
})

onMounted(() => {
  void loadSessions()
})
</script>

<style lang="scss">
.v2-security {
  min-height: 100vh;
  background: #f5f6fa;

  &__card {
    background: #fff;
    border-radius: 16rpx;
    margin: 24rpx;
    padding: 24rpx;
    display: flex;
    flex-direction: column;
    gap: 16rpx;
  }
  &__card-title { font-size: 30rpx; font-weight: 600; color: #1d2129; }
  &__card-hint { font-size: 22rpx; color: #86909c; }
  &__field { display: flex; flex-direction: column; gap: 8rpx; }
  &__label { font-size: 24rpx; color: #4e5969; }
  &__input {
    height: 80rpx;
    padding: 0 20rpx;
    border-radius: 12rpx;
    background: #f7f8fa;
    font-size: 28rpx;
    color: #1d2129;
  }
  &__field-error { font-size: 22rpx; color: #d03050; }
  &__submit {
    height: 88rpx;
    line-height: 88rpx;
    background: #4f46e5;
    color: #fff;
    border-radius: 16rpx;
    font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__error { font-size: 24rpx; color: #d03050; }
  &__hint { font-size: 22rpx; color: #ff7d00; }
  &__done { font-size: 24rpx; color: #00b42a; }
  &__sessions { display: flex; flex-direction: column; }
  &__session {
    display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
    padding: 16rpx 0;
    & + & { border-top: 2rpx solid #f0f1f5; }
  }
  &__session-main { display: flex; flex-direction: column; gap: 4rpx; min-width: 0; }
  &__session-name { font-size: 28rpx; color: #1d2129; }
  &__session-meta { font-size: 22rpx; color: #86909c; }
  &__session-revoke {
    flex-shrink: 0;
    height: 60rpx; line-height: 60rpx; padding: 0 24rpx;
    background: #fff; color: #d03050;
    border: 2rpx solid #d03050; border-radius: 12rpx; font-size: 24rpx;
    &[disabled] { opacity: 0.5; }
  }
}
</style>
