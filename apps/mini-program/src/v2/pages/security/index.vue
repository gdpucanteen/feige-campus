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
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：账号安全（本人改密，/api/v2/auth/password）。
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
 */
import { computed, reactive, ref } from 'vue'
import Taro from '@tarojs/taro'
import { changePassword } from '../../services/api/identity'
import { V2ApiError } from '../../services/api/client'
import { errorTextOf } from '../shared/page-utils'

/** 契约 `ChangePasswordRequest.newPassword/currentPassword` 的 maxLength。 */
const PASSWORD_MAX_LENGTH = 72

const form = reactive({ currentPassword: '', newPassword: '' })
const submitting = ref(false)
const formError = ref('')
const errorText = ref('')
const lockRiskText = ref('')
const outcomeText = ref('')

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
}
</style>
