<template>
  <view class="v2-notif-settings">
    <view v-if="state === 'loading'" class="v2-notif-settings__phase">
      <view class="feige-spinner" />
      <text>{{ t('mini.tpl.loading-2') }}</text>
    </view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-notif-settings__body">
      <!-- 5 个总开关 -->
      <view class="v2-notif-settings__card">
        <view
          v-for="toggle in TOGGLES"
          :key="toggle.key"
          class="v2-notif-settings__switch-row feige-press"
          @tap="() => (form[toggle.key] = !form[toggle.key])"
        >
          <view class="v2-notif-settings__option-main">
            <text class="v2-notif-settings__option-label">{{ toggle.label }}</text>
          </view>
          <view class="v2-notif-settings__switch" :class="{ 'v2-notif-settings__switch--on': form[toggle.key] }">
            <view class="v2-notif-settings__switch-knob" />
          </view>
        </view>
      </view>

      <!-- 免打扰时段 -->
      <view class="v2-notif-settings__card">
        <view class="v2-notif-settings__card-heading">
          <view class="v2-notif-settings__option-main">
            <text class="v2-notif-settings__card-title">{{ t('mini.notif.quietHoursTitle') }}</text>
            <text class="v2-notif-settings__option-hint">{{ t('mini.notif.quietHoursHint') }}</text>
          </view>
        </view>
        <view class="v2-notif-settings__time-row">
          <picker mode="time" :value="form.quietStart" @change="onStartChange">
            <view class="v2-notif-settings__time-field">{{ form.quietStart }}</view>
          </picker>
          <text class="v2-notif-settings__time-sep">~</text>
          <picker mode="time" :value="form.quietEnd" @change="onEndChange">
            <view class="v2-notif-settings__time-field">{{ form.quietEnd }}</view>
          </picker>
        </view>
      </view>

      <button class="v2-notif-settings__save feige-press" :disabled="phase === 'submitting'" @tap="save">
        {{ phase === 'submitting' ? t('mini.tpl.saving') : t('mini.tpl.save-settings') }}
      </button>
      <text v-if="saveError" class="v2-notif-settings__save-error">{{ saveError }}</text>
      <text v-else-if="savedAt" class="v2-notif-settings__saved">{{ t('mini.tpl.saved-2') }} {{ formatDateTime(savedAt) }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 用户侧通知设置页（GET/PUT /api/v2/users/notification-settings）。
 * 5 个总开关 + 免打扰时段；全量提交，服务端读-合并-写。
 */
import { onMounted, reactive, ref } from 'vue'
import Taro from '@tarojs/taro'
import { getUserNotificationSettings, updateUserNotificationSettings } from '../../services/api/content'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

type NotifForm = {
  commentEnabled: boolean
  likeEnabled: boolean
  messageEnabled: boolean
  followEnabled: boolean
  announcementEnabled: boolean
  quietStart: string
  quietEnd: string
}

const TOGGLES = [
  { key: 'commentEnabled', get label() { return t('mini.notif.commentEnabled') } },
  { key: 'likeEnabled', get label() { return t('mini.notif.likeEnabled') } },
  { key: 'messageEnabled', get label() { return t('mini.notif.messageEnabled') } },
  { key: 'followEnabled', get label() { return t('mini.notif.followEnabled') } },
  { key: 'announcementEnabled', get label() { return t('mini.notif.announcementEnabled') } },
] as const

const state = ref<PagePhase>('loading')
const phase = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const saveError = ref('')
const savedAt = ref('')

const form = reactive<NotifForm>({
  commentEnabled: true,
  likeEnabled: true,
  messageEnabled: true,
  followEnabled: true,
  announcementEnabled: true,
  quietStart: '22:00',
  quietEnd: '08:00',
})

function onStartChange(e: { detail: { value: string } }): void {
  form.quietStart = e.detail.value
}

function onEndChange(e: { detail: { value: string } }): void {
  form.quietEnd = e.detail.value
}

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    const settings = await getUserNotificationSettings()
    form.commentEnabled = settings.commentEnabled
    form.likeEnabled = settings.likeEnabled
    form.messageEnabled = settings.messageEnabled
    form.followEnabled = settings.followEnabled
    form.announcementEnabled = settings.announcementEnabled
    form.quietStart = settings.quietStart || '00:00'
    form.quietEnd = settings.quietEnd || '00:00'
    state.value = 'success'
  } catch (cause) {
    const info = describePageError(cause, t('mini.tpl.failed-to-load-notification-preferences'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function save(): Promise<void> {
  if (phase.value === 'submitting') return
  phase.value = 'submitting'
  saveError.value = ''
  try {
    const saved = await updateUserNotificationSettings({ ...form })
    savedAt.value = new Date().toISOString()
    form.commentEnabled = saved.commentEnabled
    form.likeEnabled = saved.likeEnabled
    form.messageEnabled = saved.messageEnabled
    form.followEnabled = saved.followEnabled
    form.announcementEnabled = saved.announcementEnabled
    form.quietStart = saved.quietStart
    form.quietEnd = saved.quietEnd
    phase.value = 'success'
  } catch (cause) {
    saveError.value = errorTextOf(cause, t('mini.tpl.save-failed-settings-did-not-apply-you-can-retry'))
    phase.value = 'success'
  }
}

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-notif-settings {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));

  &__phase { padding: 160rpx 0; text-align: center; color: var(--feige-text-secondary); }
  &__body { padding: 24rpx 28rpx 0; display: flex; flex-direction: column; gap: 32rpx; }
  &__card {
    background: transparent;
    border: 0;
    border-radius: 0;
    box-shadow: none;
    padding: 8rpx 0;
    display: flex;
    flex-direction: column;
    gap: 8rpx;
  }
  &__card-heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
  &__card-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); margin-bottom: 8rpx; }
  &__option-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__option-label { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__option-hint { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__switch-row {
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 18rpx 0;
    border-bottom: 1rpx solid var(--feige-hairline);
    &:last-child { border-bottom: none; }
  }
  &__switch {
    width: 88rpx;
    height: 50rpx;
    border-radius: var(--feige-radius-full);
    background: var(--feige-border-strong);
    padding: 4rpx;
    box-sizing: border-box;
    flex-shrink: 0;
    transition: background-color 180ms ease;
  }
  &__switch--on { background: var(--feige-cta); }
  &__switch-knob {
    width: 42rpx;
    height: 42rpx;
    border-radius: 50%;
    background: #ffffff;
    box-shadow: 0 2rpx 6rpx rgba(0, 0, 0, 0.2);
    transition: transform 180ms var(--feige-ease, ease);
  }
  &__switch--on &__switch-knob { transform: translateX(38rpx); }
  &__time-row { display: flex; align-items: center; gap: 16rpx; padding: 18rpx 0; }
  &__time-field {
    padding: 12rpx 24rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
    color: var(--feige-text);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
  }
  &__time-sep { color: var(--feige-text-secondary); font-size: calc(28rpx * var(--feige-font-scale, 1)); }
  &__save {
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
  &__save-error { text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__saved { text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
}
</style>
