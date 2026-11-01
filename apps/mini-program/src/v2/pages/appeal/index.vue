<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-appeal feige-page">
    <view v-if="receipt" class="v2-appeal__card">
      <text class="v2-appeal__title">{{ t('mini.appeal.submittedTitle') }}</text>
      <view class="v2-appeal__row">
        <text class="v2-appeal__label">{{ t('mini.appeal.ticketNo') }}</text>
        <text class="v2-appeal__value">{{ receipt.ticketId }}</text>
      </view>
      <text class="v2-appeal__note">{{ t('mini.appeal.receiptNote') }}</text>
      <button class="v2-appeal__primary feige-press" @tap="backToLogin">{{ t('mini.appeal.backToLogin') }}</button>
    </view>

    <view v-else class="v2-appeal__card">
      <text class="v2-appeal__title">{{ t('mini.appeal.title') }}</text>
      <text class="v2-appeal__intro">{{ t('mini.appeal.intro') }}</text>

      <text class="v2-appeal__label">{{ t('mini.appeal.schoolLabel') }}</text>
      <view v-if="campusState === 'loading'" class="v2-appeal__note">{{ t('mini.common.loading') }}</view>
      <view v-else-if="campusState === 'error'" class="v2-appeal__row">
        <text class="v2-appeal__error">{{ campusError }}</text>
        <text class="v2-appeal__retry feige-press" @tap="loadCampuses">{{ t('mini.appeal.retry') }}</text>
      </view>
      <view v-else-if="campusState === 'empty'" class="v2-appeal__row">
        <text class="v2-appeal__error">{{ campusError }}</text>
        <text class="v2-appeal__retry feige-press" @tap="loadCampuses">{{ t('mini.appeal.retry') }}</text>
      </view>
      <picker
        v-else
        mode="selector"
        :range="campusNames"
        :value="campusIndex"
        @change="onCampusChange"
      >
        <view class="v2-appeal__picker">{{ selectedCampus?.name ?? t('mini.appeal.selectSchool') }}</view>
      </picker>

      <text class="v2-appeal__label">{{ t('mini.appeal.identifierLabel') }}</text>
      <input
        v-model="identifier"
        class="v2-appeal__input"
        :placeholder="t('mini.appeal.identifierPlaceholder')"
        maxlength="64"
      />

      <text class="v2-appeal__label">{{ t('mini.appeal.detailLabel') }}</text>
      <textarea
        v-model="detail"
        class="v2-appeal__textarea"
        :placeholder="t('mini.appeal.detailPlaceholder')"
        :maxlength="DETAIL_MAX"
      />
      <text class="v2-appeal__counter">{{ detail.length }}/{{ DETAIL_MAX }}</text>

      <text v-if="submitError" class="v2-appeal__error">{{ submitError }}</text>
      <button
        class="v2-appeal__primary feige-press"
        :disabled="submitting || !canSubmit"
        @tap="submit"
      >{{ submitting ? t('mini.common.submitting') : t('mini.appeal.submit') }}</button>

      <text class="v2-appeal__note">{{ t('mini.appeal.privacyNote') }}</text>
      <button class="v2-appeal__ghost feige-press" @tap="openHelp">{{ t('mini.appeal.helpLink') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 账号封禁申诉页（M2 残余）：公开页面，登录页在 ACCOUNT_DISABLED 时跳入。
 *
 * 契约事实（POST /api/v2/account-appeals，公开）：
 *  - 学校从公开目录选（homeSchoolId 只是路由属性，不用于鉴权）；服务端校验 ACTIVE。
 *  - identifier 是登录标识（手机号/学号），与说明一起加密落 feedback_ticket(kind=APPEAL)。
 *  - 回执只有工单号/状态/时间：不查也不回传"该标识是否存在账号"，页面不编造进度。
 *  - 匿名请求不带 Authorization；写失败如实提示，不静默重试。
 */
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import {
  listPublicCampuses,
  submitAccountAppeal,
  type AccountAppealReceipt,
  type CampusPublicItem,
} from '../../services/api/campus'
import { errorTextOf, type PagePhase } from '../shared/page-utils'

const { t } = useMiniI18n()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const DETAIL_MAX = 2000
const IDENTIFIER_PATTERN = /^[0-9A-Za-z@._+-]{5,64}$/

const campusState = ref<PagePhase>('loading')
const campusError = ref('')
const campuses = ref<CampusPublicItem[]>([])
const campusIndex = ref(0)
const identifier = ref('')
const detail = ref('')
const submitting = ref(false)
const submitError = ref('')
const receipt = ref<AccountAppealReceipt | null>(null)

const campusNames = computed(() => campuses.value.map((campus) => campus.name))
const selectedCampus = computed<CampusPublicItem | null>(() => campuses.value[campusIndex.value] ?? null)
const canSubmit = computed(() => selectedCampus.value !== null
  && IDENTIFIER_PATTERN.test(identifier.value.trim())
  && detail.value.trim().length >= 10)

function onCampusChange(event: { detail: { value: string | number } }): void {
  const index = Number(event.detail.value)
  campusIndex.value = Number.isInteger(index) && index >= 0 && index < campuses.value.length ? index : 0
}

async function loadCampuses(): Promise<void> {
  campusState.value = 'loading'
  campusError.value = ''
  try {
    const response = await listPublicCampuses()
    campuses.value = response.items
    campusState.value = response.items.length > 0 ? 'success' : 'empty'
    if (response.items.length === 0) {
      campusError.value = t('mini.appeal.noCampus')
    }
  } catch (cause) {
    campusError.value = errorTextOf(cause, t('mini.appeal.campusLoadFailed'))
    campusState.value = 'error'
  }
}

async function submit(): Promise<void> {
  if (submitting.value || !canSubmit.value) return
  const campus = selectedCampus.value
  if (!campus) return
  submitting.value = true
  submitError.value = ''
  try {
    receipt.value = await submitAccountAppeal({
      homeSchoolId: String(campus.tenantId),
      identifier: identifier.value.trim(),
      detail: detail.value.trim(),
    })
  } catch (cause) {
    submitError.value = errorTextOf(cause, t('mini.appeal.submitFailed'))
  } finally {
    submitting.value = false
  }
}

function backToLogin(): void {
  void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => {
    void Taro.navigateBack()
  })
}

function openHelp(): void {
  void Taro.navigateTo({ url: '/v2/pages/help/index' })
}

onMounted(() => {
  // 登录页把上次输入的标识带过来；只接受契约字符集，不合法就留空。
  const query = Taro.useRouter().params ?? {}
  const prefill = typeof query.identifier === 'string' ? query.identifier.trim() : ''
  identifier.value = IDENTIFIER_PATTERN.test(prefill) ? prefill : ''
  void loadCampuses()
})

defineExpose({
  campusState,
  campusError,
  campuses,
  campusIndex,
  campusNames,
  selectedCampus,
  identifier,
  detail,
  canSubmit,
  submitting,
  submitError,
  receipt,
  onCampusChange,
  loadCampuses,
  submit,
  backToLogin,
  openHelp,
})
</script>

<style lang="scss">
.v2-appeal {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 28rpx;
  box-sizing: border-box;

  &__card {
    background: var(--feige-surface); border-radius: var(--feige-radius-lg);
    padding: 30rpx 26rpx; display: flex; flex-direction: column; gap: 14rpx;
  }
  &__title { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; }
  &__intro { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.65; }
  &__label { margin-top: 8rpx; font-size: calc(25rpx * var(--feige-font-scale, 1)); font-weight: 600; }
  &__picker, &__input, &__textarea {
    width: 100%; box-sizing: border-box; padding: 0 22rpx;
    border-radius: var(--feige-radius-md); background: var(--feige-surface-muted);
    font-size: calc(26rpx * var(--feige-font-scale, 1));
  }
  &__picker { height: 84rpx; line-height: 84rpx; }
  &__input { height: 84rpx; }
  &__textarea { min-height: 200rpx; padding: 18rpx 22rpx; }
  &__counter { align-self: flex-end; font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__row { display: flex; flex-direction: column; gap: 8rpx; }
  &__error { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__retry { align-self: flex-start; color: var(--feige-primary); font-weight: 600; }
  &__note { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__primary {
    margin-top: 12rpx; height: 88rpx; line-height: 88rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-primary); color: var(--feige-accent-contrast);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
  }
  &__ghost {
    height: 76rpx; line-height: 76rpx; border-radius: var(--feige-radius-full);
    background: transparent; color: var(--feige-text-secondary);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    &::after { border: 1rpx solid var(--feige-border); border-radius: var(--feige-radius-full); }
  }
}
</style>
