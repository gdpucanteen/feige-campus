<template>
  <!-- weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（与 settings / subscribe-manage 同接线） -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-notif-settings">
    <feige-loading v-if="state === 'loading'" :text="t('mini.tpl.loading-2')" />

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

      <!-- 免打扰时段：契约 "00:00"=关闭（UserNotificationSettings.quietStart）；关闭态如实展示说明文案，
           不再把 00:00~00:00 伪装成"全天时段" -->
      <view class="v2-notif-settings__card">
        <view class="v2-notif-settings__card-heading">
          <view class="v2-notif-settings__option-main">
            <text class="v2-notif-settings__card-title">{{ t('mini.notif.quietHoursTitle') }}</text>
            <text class="v2-notif-settings__option-hint">{{ t('mini.notif.quietHoursHint') }}</text>
          </view>
        </view>
        <view class="v2-notif-settings__time-row">
          <picker mode="time" :value="form.quietStart" @change="onStartChange">
            <view class="v2-notif-settings__time-field" :class="{ 'v2-notif-settings__time-field--unset': quietFieldOff(form.quietStart) }">{{ quietFieldText(form.quietStart) }}</view>
          </picker>
          <text class="v2-notif-settings__time-sep">~</text>
          <picker mode="time" :value="form.quietEnd" @change="onEndChange">
            <view class="v2-notif-settings__time-field" :class="{ 'v2-notif-settings__time-field--unset': quietFieldOff(form.quietEnd) }">{{ quietFieldText(form.quietEnd) }}</view>
          </picker>
        </view>
        <text v-if="quietClosed" class="v2-notif-settings__quiet-closed">{{ t('mini.notif.quietHoursClosedHint') }}</text>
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
 * 免打扰契约事实：quietStart/quietEnd 同为 "00:00" 表示关闭；空串 = 未设置，同样按关闭态展示，
 * 页面不得把 00:00~00:00 当成真实时段展示（见下方 quietClosed）。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { getUserNotificationSettings, updateUserNotificationSettings } from '../../services/api/content'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeLoading from '../shared/FeigeLoading.vue'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

const { t } = useMiniI18n()
usePageTitle('mini.notif.entryTitle')
// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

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
// 与 settings 页同口径（settings/index.vue:295）：提交态复用同一 PagePhase（save 写 state='submitting'），
// phase 只是模板可读的派生别名，不再维护第二份会漂移的 PagePhase ref
const phase = computed(() => state.value)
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

// ---------- 免打扰关闭态（契约：00:00=关闭） ----------

/** 契约的"关闭"值；空串（服务端未设置）与之同义，都按关闭态展示。 */
const QUIET_OFF_VALUE = '00:00'
/** 关闭/未设置时字段里的占位符（非文案，无 i18n 键），避免把 00:00 当真实时刻展示。 */
const QUIET_UNSET_TEXT = '--:--'

/** 单个边界是否为"关闭值"：空串或 00:00。单边 00:00（另一边有值）是跨零点区间的真实边界，不算关闭。 */
function isQuietOffValue(value: string): boolean {
  return value === '' || value === QUIET_OFF_VALUE
}

/** 免打扰是否处于关闭态：起止同时为关闭值（含未设置的空串）。 */
const quietClosed = computed(() => isQuietOffValue(form.quietStart) && isQuietOffValue(form.quietEnd))

/** 字段是否按"未设置"占位展示：空串，或关闭态下的 00:00（此时它是"关闭"语义而非时刻）。 */
function quietFieldOff(value: string): boolean {
  return value === '' || (quietClosed.value && value === QUIET_OFF_VALUE)
}

function quietFieldText(value: string): string {
  return quietFieldOff(value) ? QUIET_UNSET_TEXT : value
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
    // 未设置的空串保持空（展示为关闭态占位符），不再把缺省伪装成 00:00 时段
    form.quietStart = settings.quietStart || ''
    form.quietEnd = settings.quietEnd || ''
    state.value = 'success'
  } catch (cause) {
    const info = describePageError(cause, t('mini.tpl.failed-to-load-notification-preferences'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function save(): Promise<void> {
  if (state.value === 'submitting') return
  state.value = 'submitting'
  saveError.value = ''
  try {
    const saved = await updateUserNotificationSettings({ ...form })
    savedAt.value = new Date().toISOString()
    form.commentEnabled = saved.commentEnabled
    form.likeEnabled = saved.likeEnabled
    form.messageEnabled = saved.messageEnabled
    form.followEnabled = saved.followEnabled
    form.announcementEnabled = saved.announcementEnabled
    // 回填服务端原值（可能是 "00:00"=关闭 或空串），不在此处加工，展示态由 quietClosed/quietFieldText 统一判定
    form.quietStart = saved.quietStart
    form.quietEnd = saved.quietEnd
    state.value = 'success'
  } catch (cause) {
    saveError.value = errorTextOf(cause, t('mini.tpl.save-failed-settings-did-not-apply-you-can-retry'))
    state.value = 'success'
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

  &__body { padding: 24rpx 28rpx 0; display: flex; flex-direction: column; gap: 32rpx; }
  &__card {
    // 真实卡片视觉：底色+圆角+边框全部走设计令牌（与 appeal/help 等页的 surface 卡同族），
    // 不再是"透明容器"——两组内容（总开关/免打扰时段）各自成卡
    background: var(--feige-surface);
    border: 1PX solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    padding: 8rpx 24rpx;
    display: flex;
    flex-direction: column;
    gap: 8rpx;
  }
  &__card-heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
  &__card-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); margin-bottom: 8rpx; }
  &__option-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__option-label { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__option-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__switch-row {
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 18rpx 0;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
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
    background: var(--feige-switch-knob);
    box-shadow: 0 2rpx 6rpx rgba(0, 0, 0, 0.2);
    transition: transform 180ms var(--feige-ease, ease);
  }
  &__switch--on &__switch-knob { transform: translateX(38rpx); }
  &__time-row { display: flex; align-items: center; gap: 16rpx; padding: 18rpx 0; }
  &__time-field {
    padding: 12rpx 24rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-field-bg);
    color: var(--feige-text);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
  }
  // 关闭/未设置占位：视觉上明确"没有在计时段"，与真实时刻区分
  &__time-field--unset { color: var(--feige-text-tertiary); }
  &__time-sep { color: var(--feige-text-secondary); font-size: calc(28rpx * var(--feige-font-scale, 1)); }
  // 免打扰关闭说明：替代 00:00~00:00 的误导展示，说明如何开启
  &__quiet-closed { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; padding: 4rpx 0 8rpx; }
  &__save {
    height: 84rpx;
    line-height: 84rpx;
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    margin-top: 8rpx;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  }
  &__save-error { text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__saved { text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
}
</style>
