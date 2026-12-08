<template>
  <view class="lowcode-settings-card" :style="cardStyle">
    <text v-if="title" class="lowcode-settings-card__title" :style="titleStyle">{{ title }}</text>
    <text v-if="description" class="lowcode-settings-card__desc" :style="hintStyle">{{ description }}</text>

    <template v-if="showAgreements">
      <view class="lowcode-settings-card__row" :style="rowStyle" @tap="openAgreement('USER_AGREEMENT')">
        <text class="lowcode-settings-card__label" :style="labelStyle">{{ t('mini.settings.userAgreement') }}</text>
        <text class="lowcode-settings-card__chevron" :style="hintStyle">›</text>
      </view>
      <view class="lowcode-settings-card__row" :style="rowStyle" @tap="openAgreement('PRIVACY_POLICY')">
        <text class="lowcode-settings-card__label" :style="labelStyle">{{ t('mini.settings.privacyPolicy') }}</text>
        <text class="lowcode-settings-card__chevron" :style="hintStyle">›</text>
      </view>
    </template>

    <view v-if="showDeleteAccount" class="lowcode-settings-card__row" :style="rowStyle" @tap="handleDeleteAccount">
      <view class="lowcode-settings-card__copy">
        <text class="lowcode-settings-card__label" :style="dangerStyle">{{ t('mini.settings.deleteAccount') }}</text>
        <text class="lowcode-settings-card__hint" :style="hintStyle">{{ t('mini.settings.deleteAccountHint') }}</text>
      </view>
      <text class="lowcode-settings-card__chevron" :style="hintStyle">›</text>
    </view>

    <view v-if="showLogout" class="lowcode-settings-card__logout-zone" :style="dividerStyle">
      <button
        v-if="authenticated"
        class="lowcode-settings-card__button"
        :style="logoutStyle"
        :disabled="loggingOut"
        @tap="handleLogout"
      >
        {{ loggingOut ? t('mini.tpl.signing-out') : t('mini.tpl.sign-out') }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, onMounted, ref } from 'vue'
import { useMiniI18n } from '../../../i18n'
import { taroRuntime } from './taro-lazy'

const props = withDefaults(defineProps<{
  title?: string
  description?: string
  showAgreements?: boolean
  showDeleteAccount?: boolean
  showLogout?: boolean
  bgColor?: string
  borderColor?: string
  borderWidth?: number
  radius?: number
  textColor?: string
  hintColor?: string
  dangerColor?: string
  dividerColor?: string
  rowBgColor?: string
  buttonBgColor?: string
  buttonTextColor?: string
}>(), {
  title: '',
  description: '',
  showAgreements: true,
  showDeleteAccount: true,
  showLogout: true,
  bgColor: '',
  borderColor: '',
  borderWidth: 0,
  radius: 0,
  textColor: '',
  hintColor: '',
  dangerColor: '',
  dividerColor: '',
  rowBgColor: '',
  buttonBgColor: '',
  buttonTextColor: '',
})

const { t } = useMiniI18n()
const authenticated = ref(false)
const deleting = ref(false)
const loggingOut = ref(false)

async function clearAuthAndExit(): Promise<void> {
  const [{ apiClient, createTaroTokenStore }, { useSessionStore }, { markLoggedOut }] = await Promise.all([
    import('../../../services/api/client'),
    import('../../../stores/session'),
    import('../../../services/auth/silent-login'),
  ])
  // 与 settings/auth 登出口径一致：先置登出抑制标志，防止 auth 页 onMounted 无感微信重登把已撤销会话签回。
  markLoggedOut()
  createTaroTokenStore().clear()
  useSessionStore().reset()
  apiClient.clearCache()
  const Taro = await taroRuntime()
  void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => undefined)
}

const resolvedText = computed(() => props.textColor || 'var(--feige-text)')
const resolvedHint = computed(() => props.hintColor || 'var(--feige-text-tertiary)')
const resolvedDanger = computed(() => props.dangerColor || 'var(--feige-danger-text)')

const cardStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.bgColor) style.backgroundColor = props.bgColor
  if (props.borderColor && props.borderWidth > 0) style.border = `${rpxLength(props.borderWidth)} solid ${props.borderColor}`
  if (props.radius > 0) style.borderRadius = `${rpxLength(props.radius)}`
  return style
})
const titleStyle = computed<Record<string, string>>(() => ({ color: resolvedText.value }))
const hintStyle = computed<Record<string, string>>(() => ({ color: resolvedHint.value }))
const dangerStyle = computed<Record<string, string>>(() => ({ color: resolvedDanger.value }))
const labelStyle = computed<Record<string, string>>(() => ({ color: resolvedText.value }))
const rowStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.rowBgColor) style.backgroundColor = props.rowBgColor
  return style
})
const dividerStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.dividerColor) style.borderTopColor = props.dividerColor
  return style
})
const logoutStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.buttonBgColor) style.backgroundColor = props.buttonBgColor
  if (props.buttonTextColor) style.color = props.buttonTextColor
  return style
})

async function openAgreement(docKey: 'USER_AGREEMENT' | 'PRIVACY_POLICY'): Promise<void> {
  const Taro = await taroRuntime()
  void Taro.navigateTo({ url: `/v2/pages/agreement/index?docKey=${docKey}` }).catch(() => undefined)
}

async function handleDeleteAccount(): Promise<void> {
  if (deleting.value) return
  const Taro = await taroRuntime()
  const warned = await Taro.showModal({
    title: t('mini.settings.deleteAccount'),
    content: t('mini.settings.deleteAccountWarn'),
    confirmText: t('mini.settings.deleteAccountContinue'),
    cancelText: t('mini.settings.deleteAccountReconsider'),
    confirmColor: '#ed4956',
  }).catch(() => ({ confirm: false }))
  if (!warned.confirm) return
  const confirmed = await Taro.showModal({
    title: t('mini.settings.deleteAccountFinalTitle'),
    content: t('mini.settings.deleteAccountFinalContent'),
    confirmText: t('mini.settings.deleteAccountConfirm'),
    cancelText: t('mini.settings.deleteAccountCancel'),
    confirmColor: '#ed4956',
  }).catch(() => ({ confirm: false }))
  if (!confirmed.confirm) return
  deleting.value = true
  try {
    const { deleteAccount } = await import('../../../services/api/identity')
    await deleteAccount('用户主动在设置页申请注销')
    await Taro.showToast({ title: t('mini.settings.deleteAccountSuccess'), icon: 'success' }).catch(() => undefined)
  } catch (cause) {
    deleting.value = false
    await Taro.showModal({
      title: t('mini.settings.deleteAccountFailedTitle'),
      content: cause instanceof Error ? cause.message : t('mini.settings.deleteAccountFailedFallback'),
      showCancel: false,
      confirmText: t('mini.settings.gotIt'),
    }).catch(() => undefined)
    return
  }
  void clearAuthAndExit()
}

async function handleLogout(): Promise<void> {
  if (loggingOut.value) return
  const Taro = await taroRuntime()
  const confirmed = await Taro.showModal({
    title: t('mini.enums.data.sign-out'),
    content: t('mini.enums.data.you-will-need-to-sign-in-again-sign-out'),
    confirmText: t('mini.enums.data.exit'),
    confirmColor: '#ed4956',
  }).catch(() => ({ confirm: false }))
  if (!confirmed.confirm) return
  loggingOut.value = true
  try {
    const { logout } = await import('../../../services/api/identity')
    await logout({ scope: 'CURRENT_SESSION' }, { skipRetry: true }).catch(() => undefined)
  } finally {
    void clearAuthAndExit()
  }
}

onMounted(async () => {
  const { useSessionStore } = await import('../../../stores/session')
  const sessionStore = useSessionStore()
  sessionStore.syncFromStorage()
  authenticated.value = sessionStore.authenticated
})
</script>

<style scoped>
.lowcode-settings-card {
  display: flex;
  flex-direction: column;
  gap: 12rpx;
  padding: var(--feige-card-pad);
  margin-bottom: 24rpx;
  background: var(--feige-surface);
  border-radius: var(--feige-radius-md);
  box-sizing: border-box;
}
.lowcode-settings-card__title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; line-height: 1.4; }
.lowcode-settings-card__desc,
.lowcode-settings-card__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 1.5; }
.lowcode-settings-card__row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; min-height: 76rpx; padding: 10rpx 12rpx; border-radius: var(--feige-radius-sm); }
.lowcode-settings-card__copy { display: flex; flex-direction: column; gap: 6rpx; min-width: 0; }
.lowcode-settings-card__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); line-height: 1.45; }
.lowcode-settings-card__chevron { font-size: calc(36rpx * var(--feige-font-scale, 1)); }
.lowcode-settings-card__logout-zone { margin-top: 12rpx; padding-top: 20rpx; border-top: 1rpx solid var(--feige-divider-color); }
.lowcode-settings-card__button { width: 100%; height: 88rpx; line-height: 88rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface-muted); color: var(--feige-danger-text); font-size: calc(28rpx * var(--feige-font-scale, 1)); }
.lowcode-settings-card__button::after { border: 0; }
</style>
