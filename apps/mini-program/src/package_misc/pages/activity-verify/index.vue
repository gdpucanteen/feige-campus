<template>
  <view class="verify-page">
    <CustomNavBar :title="t('签到核销')" show-back />

    <view v-if="loading" class="verify-page__loading">
      <text>{{ t('加载中...') }}</text>
    </view>

    <view v-else class="verify-page__content">
      <!-- 活动信息 -->
      <view class="verify-page__activity">
        <text class="verify-page__activity-title">{{ activityTitle || t('活动签到核销') }}</text>
        <text class="verify-page__activity-count">
          {{ t('已核销') }} <text class="verify-page__activity-count-num">{{ checkedInCount ?? 0 }}</text> {{ t('人') }}
        </text>
      </view>

      <!-- 核销码输入 -->
      <view class="verify-page__form">
        <text class="verify-page__form-tip">{{ t('请输入报名用户出示的 6 位签到码') }}</text>
        <input
          v-model="code"
          class="verify-page__code-input"
          type="number"
          maxlength="6"
          :focus="codeFocus"
          :placeholder="t('6 位签到码')"
        />
        <button
          class="verify-page__submit-btn"
          :loading="verifying"
          :disabled="code.length !== 6 || verifying"
          @tap="handleVerify"
        >{{ t('核销签到') }}</button>
      </view>

      <!-- 最近一次核销结果 -->
      <view v-if="lastResult" class="verify-page__result" :class="{ 'verify-page__result--error': lastError }">
        <text class="verify-page__result-title">
          {{ lastError ? t('核销失败') : t('核销成功') }}
        </text>
        <template v-if="!lastError">
          <text class="verify-page__result-row">{{ t('用户') }}：{{ lastResult.name || lastResult.userId }}</text>
          <text v-if="lastResult.checkedInTime" class="verify-page__result-row">
            {{ t('核销时间') }}：{{ lastResult.checkedInTime.slice(0, 16).replace('T', ' ') }}
          </text>
          <text class="verify-page__result-row">
            {{ t('本活动已核销') }}：{{ lastResult.checkedInCount }} {{ t('人') }}
          </text>
        </template>
        <text v-else class="verify-page__result-row">{{ lastError }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, nextTick } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { activityApi, type ActivityVerifyResult } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(true)
const verifying = ref(false)
const activityId = ref('')
const activityTitle = ref('')
const code = ref('')
const checkedInCount = ref<number | null>(null)
// V5-R2-F7: 输入框焦点控制 — 核销成功清空后重新聚焦，连续核销免再点输入框
const codeFocus = ref(false)
const lastResult = ref<ActivityVerifyResult | null>(null)
const lastError = ref('')

useLoad(async (options) => {
  activityId.value = options?.activityId || options?.id || ''
  if (!activityId.value) {
    Taro.showToast({ title: t('缺少活动ID'), icon: 'none' })
    loading.value = false
    return
  }
  try {
    const detail = await activityApi.detail(activityId.value)
    activityTitle.value = detail?.title || detail?.content || ''
  } catch {
    // 详情拉取失败不阻断核销（如活动已结束仍可能需补核销）
  } finally {
    loading.value = false
  }
})

const handleVerify = async () => {
  // 仅保留数字，防非数字输入
  const digits = code.value.replace(/\D/g, '').slice(0, 6)
  if (digits.length !== 6 || verifying.value) return
  verifying.value = true
  lastError.value = ''
  try {
    const res = await activityApi.verify(activityId.value, digits)
    lastResult.value = res
    checkedInCount.value = res?.checkedInCount ?? checkedInCount.value
    Taro.showToast({ title: t('核销成功'), icon: 'success' })
    code.value = '' // 清空便于连续核销下一位
    // V5-R2-F7: 重新聚焦输入框（false→true 翻转触发 focus 属性生效）
    codeFocus.value = false
    nextTick(() => { codeFocus.value = true })
  } catch (e: unknown) {
    lastResult.value = null
    lastError.value = (e as Error)?.message || t('核销失败')
    Taro.showToast({ title: lastError.value, icon: 'none' })
  } finally {
    verifying.value = false
  }
}
</script>

<style lang="scss">
.verify-page {
  min-height: 100vh; background: var(--bg-primary);
  &__loading { display: flex; justify-content: center; padding: 120rpx 0; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__content { padding: 16rpx; }
  &__activity { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; display: flex; flex-direction: column; gap: 8rpx; }
  &__activity-title { font-size: var(--fs-32); font-weight: 700; color: var(--text-primary); }
  &__activity-count { font-size: var(--fs-26); color: var(--text-tertiary); }
  &__activity-count-num { color: var(--accent); font-weight: 700; font-size: var(--fs-32); }
  &__form { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; display: flex; flex-direction: column; align-items: center; gap: 20rpx; }
  &__form-tip { font-size: var(--fs-26); color: var(--text-secondary); }
  &__code-input { width: 80%; height: 96rpx; background: var(--bg-primary); border-radius: 16rpx; text-align: center; font-size: var(--fs-48); font-weight: 700; letter-spacing: 12rpx; color: var(--text-primary); }
  &__submit-btn { width: 80%; height: 88rpx; border-radius: 44rpx; background: var(--accent); color: #fff; font-size: var(--fs-32); border: none; }
  &__result { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; display: flex; flex-direction: column; gap: 12rpx; border: 1rpx solid var(--success-bg); }
  &__result--error { border-color: var(--danger-bg); }
  &__result-title { font-size: var(--fs-30); font-weight: 700; color: var(--success); }
  &__result--error &__result-title { color: var(--danger); }
  &__result-row { font-size: var(--fs-26); color: var(--text-secondary); }
}
</style>
