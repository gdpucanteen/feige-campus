<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <view class="v2-switch feige-page">
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <feige-loading v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="loadCurrent" />

    <FeigeEmpty
      v-else-if="state === 'empty'"
      icon="feige-i-building-gray"
      :title="t('mini.schoolSwitch.notLoggedIn')"
      :copy="t('mini.schoolSwitch.notLoggedInCopy')"
    />

    <view v-else class="v2-switch__panel">
      <view class="v2-switch__section">
        <text class="v2-switch__label">{{ t('mini.schoolSwitch.currentSchool') }}</text>
        <text class="v2-switch__value">{{ currentUser?.tenantName ?? t('mini.tpl.unnamed-campus') }}</text>
        <text class="v2-switch__meta">{{ t('mini.tpl.tenant-id') }}{{ currentUser?.tenantId }}</text>
      </view>

      <view class="v2-switch__section">
        <text class="v2-switch__label">{{ t('mini.schoolSwitch.switchTo') }}</text>
        <view class="v2-switch__field">
          <input v-model="targetTenantId" placeholder-class="feige-ph" cursor-spacing="20" class="v2-switch__input" :placeholder="t('mini.schoolSwitch.targetPlaceholder')" />
        </view>
        <!-- 切校只提交 targetTenantId 意图；租户上下文由服务端重签的 token 决定 -->
        <button
          class="v2-switch__primary feige-press"
          :disabled="state === 'submitting' || !targetTenantId.trim()"
          @tap="handleSwitch"
        >{{ state === 'submitting' ? t('mini.tpl.switching') : t('mini.tpl.confirm-switch') }}</button>
        <text v-if="feedback" :class="switchOk ? 'v2-switch__ok' : 'v2-switch__error'">{{ feedback }}</text>
        <text class="v2-switch__hint">{{ t('mini.schoolSwitch.switchHint') }}</text>
      </view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：学校切换。
 * 契约：POST /api/v2/auth/schools/switch 只提交 targetTenantId；
 * 成功后服务端重签 token（租户变化），api 模块负责整体清缓存，本页负责重拉 me() 展示新事实。
 */
import { onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { V2ApiError } from '../../services/api/client'
import { me, switchSchool } from '../../services/api/identity'
import type { CurrentUser } from '../../services/api/identity'
import { errorTextOf, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import { applyRestrictionFromProfile } from '../shared/account-restriction'
import { resetAdminMode } from '../shared/admin-mode'
import { useSessionStore } from '../../stores/session'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeLoading from '../shared/FeigeLoading.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.profile.switchSchool')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const currentUser = ref<CurrentUser | null>(null)
const targetTenantId = ref('')
const feedback = ref('')
const switchOk = ref(false)

async function loadCurrent(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    currentUser.value = await me()
    applyRestrictionFromProfile(currentUser.value)
    state.value = currentUser.value ? 'success' : 'empty'
  } catch (cause) {
    const info = describePageError(cause)
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function handleSwitch(): Promise<void> {
  const target = targetTenantId.value.trim()
  if (!target || state.value === 'submitting') return
  // M2：切校会整体清缓存并 reLaunch 重置页面栈，先二次确认避免误触
  const confirmed = await Taro.showModal({
    get title() { return t('mini.enums.data.switch-campus') },
    get content() { return t('mini.enums.data.the-current-page-data-will-refresh-switch-to-thi') },
  }).then((res) => res.confirm).catch(() => false)
  if (!confirmed) return
  state.value = 'submitting'
  feedback.value = ''
  try {
    await switchSchool({ targetTenantId: target }, { skipRetry: true })
  } catch (cause) {
    switchOk.value = false
    feedback.value = cause instanceof V2ApiError
      && (cause.code === 'TENANT_SWITCH_NOT_ALLOWED' || cause.code === 'ACCESS_DENIED')
      ? t('mini.tpl.this-account-cannot-switch-to-that-campus')
      : errorTextOf(cause, t('mini.tpl.switch-failed-try-again-later'))
    state.value = 'success'
    return
  }
  // switchSchool 成功即服务端已换租户；me() 只影响展示。即使资料刷新失败也必须 reLaunch，
  // 否则常驻 tab 仍渲染旧校本地状态（P2-37）。
  switchOk.value = true
  try {
    currentUser.value = await me()
    applyRestrictionFromProfile(currentUser.value)
    // 切校后内存 viewer/租户缓存键必须随新校事实重置，避免残留旧校昵称/租户；能力缓存一并清掉，不带上一身份的管理 UI。
    useSessionStore().markViewer({
      id: currentUser.value.userId,
      tenantId: currentUser.value.tenantId,
      nickname: currentUser.value.nickname,
    })
    resetAdminMode()
    feedback.value = t('mini.tpl.switched-refreshing-campus-info')
  } catch (cause) {
    feedback.value = errorTextOf(cause, t('mini.tpl.switched-refreshing-campus-info'))
  }
  state.value = 'success'
  feigeToast(t('mini.tpl.campus-switched'), { icon: 'success' })
  void Taro.reLaunch({ url: '/v2/pages/feed/index' }).catch(() => undefined)
}

defineExpose({
  state,
  errorText,
  currentUser,
  targetTenantId,
  feedback,
  switchOk,
  loadCurrent,
  handleSwitch,
})

onMounted(() => {
  void loadCurrent()
})
</script>

<style lang="scss">
.v2-switch {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  padding: 28rpx;
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__panel { display: flex; flex-direction: column; gap: 40rpx; }
  &__section {
    display: flex; flex-direction: column; gap: 14rpx;
    padding: 4rpx 0;
  }
  &__label { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__value { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__field {
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    padding: 8rpx 0;
  }
  &__input {
    height: 80rpx; padding: 0; box-sizing: border-box;
    display: flex; align-items: center;
    background: transparent;
    border: 0;
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    input {
      flex: 1; min-width: 0; height: 100%; padding: 0; margin: 0;
      background: transparent; border: 0; outline: none;
      font: inherit; color: var(--feige-text);
      &::placeholder { color: var(--feige-text-tertiary); }
    }
  }
  &__primary {
    height: 84rpx; line-height: 84rpx; background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    margin-top: 8rpx;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  }
  &__error { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__ok { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-success-text); }
  &__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
}
</style>
