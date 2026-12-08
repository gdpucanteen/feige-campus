<template>
  <view class="lowcode-settings-card" :style="cardStyle">
    <text v-if="title" class="lowcode-settings-card__title" :style="titleStyle">{{ title }}</text>
    <text v-if="description" class="lowcode-settings-card__desc" :style="hintStyle">{{ description }}</text>

    <view v-if="showEntry" class="lowcode-settings-card__nav" :style="rowStyle" @tap="goNotificationSettings">
      <view class="lowcode-settings-card__nav-copy">
        <text class="lowcode-settings-card__label" :style="labelStyle">{{ t('mini.notif.entryTitle') }}</text>
        <text class="lowcode-settings-card__hint" :style="hintStyle">{{ t('mini.notif.entryHint') }}</text>
      </view>
      <text class="lowcode-settings-card__chevron" :style="hintStyle">›</text>
    </view>

    <view v-if="showKinds" class="lowcode-settings-card__group" :style="groupStyle">
      <text class="lowcode-settings-card__subtitle" :style="titleStyle">{{ t('mini.settings.notifPrefTitle') }}</text>
      <text class="lowcode-settings-card__hint" :style="hintStyle">{{ t('mini.settings.notifPrefHint') }}</text>
      <text v-if="state === 'loading'" class="lowcode-settings-card__hint" :style="hintStyle">{{ t('mini.tpl.loading-2') }}</text>
      <view v-else-if="state === 'error'" class="lowcode-settings-card__error" @tap="load">
        <text>{{ error }} {{ t('mini.tpl.tap-to-retry') }}</text>
      </view>
      <template v-else>
        <view
          v-for="kind in NOTIFICATION_KINDS"
          :key="kind.value"
          class="lowcode-settings-card__row"
          :style="rowStyle"
          @tap="toggleKind(kind.value)"
        >
          <text class="lowcode-settings-card__label" :style="labelStyle">{{ kind.label }}</text>
          <view class="lowcode-settings-card__track" :class="{ 'is-on': !mutedKinds.has(kind.value) }" :style="trackStyle">
            <view class="lowcode-settings-card__knob" :class="{ 'is-on': !mutedKinds.has(kind.value) }" />
          </view>
        </view>
      </template>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, onMounted, ref } from 'vue'
import { useMiniI18n } from '../../../i18n'
import { useLowcodePreviewMode } from '../preview-mode'
import type { NotificationPreferenceKind } from '../../../services/api/content'
import { taroRuntime } from './taro-lazy'

const props = withDefaults(defineProps<{
  title?: string
  description?: string
  showEntry?: boolean
  showKinds?: boolean
  bgColor?: string
  borderColor?: string
  borderWidth?: number
  radius?: number
  textColor?: string
  hintColor?: string
  accentColor?: string
  dividerColor?: string
  rowBgColor?: string
}>(), {
  title: '',
  description: '',
  showEntry: true,
  showKinds: true,
  bgColor: '',
  borderColor: '',
  borderWidth: 0,
  radius: 0,
  textColor: '',
  hintColor: '',
  accentColor: '',
  dividerColor: '',
  rowBgColor: '',
})

const { t } = useMiniI18n()
const previewMode = useLowcodePreviewMode()
const state = ref<'loading' | 'error' | 'ready'>('loading')
const error = ref('')
const mutedKinds = ref(new Set<NotificationPreferenceKind>())
let writeInFlight = false

const NOTIFICATION_KINDS: ReadonlyArray<{ value: NotificationPreferenceKind; label: string }> = [
  { value: 'COMMENT', get label() { return t('mini.enums.data.comment') } },
  { value: 'REPLY', label: t('mini.common.replyAction') },
  { value: 'LIKE', get label() { return t('mini.enums.data.like') } },
  { value: 'COLLECT', label: t('mini.common.favorite') },
  { value: 'REPOST', get label() { return t('mini.enums.data.repost') } },
  { value: 'FOLLOW', label: t('mini.common.followingLabel') },
  { value: 'MENTION', label: t('mini.tpl.mentions') },
]

const resolvedText = computed(() => props.textColor || 'var(--feige-text)')
const resolvedHint = computed(() => props.hintColor || 'var(--feige-text-tertiary)')

const cardStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.bgColor) style.backgroundColor = props.bgColor
  if (props.borderColor && props.borderWidth > 0) style.border = `${rpxLength(props.borderWidth)} solid ${props.borderColor}`
  if (props.radius > 0) style.borderRadius = `${rpxLength(props.radius)}`
  return style
})
const titleStyle = computed<Record<string, string>>(() => ({ color: resolvedText.value }))
const hintStyle = computed<Record<string, string>>(() => ({ color: resolvedHint.value }))
const labelStyle = computed<Record<string, string>>(() => ({ color: resolvedText.value }))
const groupStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.dividerColor) style.borderTopColor = props.dividerColor
  return style
})
const rowStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.rowBgColor) style.backgroundColor = props.rowBgColor
  return style
})
const trackStyle = computed<Record<string, string>>(() => ({}))

async function goNotificationSettings(): Promise<void> {
  const Taro = await taroRuntime()
  void Taro.navigateTo({ url: '/v2/pages/notification-settings/index' }).catch(() => undefined)
}

async function load(): Promise<void> {
  state.value = 'loading'
  error.value = ''
  // 编辑器画布没有登录态：直接呈现“全部开启”的本地构件，不请求、不显示 401 文案。
  if (previewMode.value) {
    mutedKinds.value = new Set()
    state.value = 'ready'
    return
  }
  try {
    const { getNotificationPreferences } = await import('../../../services/api/content')
    const preference = await getNotificationPreferences()
    mutedKinds.value = new Set(preference.mutedKinds)
    state.value = 'ready'
  } catch (cause) {
    const { errorTextOf } = await import('../../../pages/shared/page-utils')
    error.value = errorTextOf(cause, t('mini.tpl.failed-to-load-notification-preferences'))
    state.value = 'error'
  }
}

async function toggleKind(kind: NotificationPreferenceKind): Promise<void> {
  if (state.value !== 'ready') return
  if (previewMode.value) return
  const next = new Set(mutedKinds.value)
  if (next.has(kind)) next.delete(kind)
  else next.add(kind)
  mutedKinds.value = next
  if (writeInFlight) return
  writeInFlight = true
  try {
    const { updateNotificationPreferences } = await import('../../../services/api/content')
    for (;;) {
      const snapshot = [...mutedKinds.value]
      const saved = await updateNotificationPreferences({ mutedKinds: snapshot })
      const converged = saved.mutedKinds.length === mutedKinds.value.size
        && saved.mutedKinds.every((entry) => mutedKinds.value.has(entry))
      if (converged) {
        mutedKinds.value = new Set(saved.mutedKinds)
        break
      }
    }
  } catch (cause) {
    const [{ errorTextOf }, { getNotificationPreferences }] = await Promise.all([
      import('../../../pages/shared/page-utils'),
      import('../../../services/api/content'),
    ])
    const Taro = await taroRuntime()
    void Taro.showToast({ title: errorTextOf(cause, t('mini.tpl.save-failed-settings-did-not-apply')), icon: 'none' })
    try {
      const preference = await getNotificationPreferences()
      mutedKinds.value = new Set(preference.mutedKinds)
    } catch {
      // 重同步也失败：保留乐观态，下一次切换会带全量集合重写
    }
  } finally {
    writeInFlight = false
  }
}

onMounted(() => {
  void load()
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
.lowcode-settings-card__subtitle { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; }
.lowcode-settings-card__group { display: flex; flex-direction: column; gap: 10rpx; padding-top: 20rpx; margin-top: 8rpx; border-top: 1rpx solid var(--feige-divider-color); }
.lowcode-settings-card__nav { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; min-height: 84rpx; padding: 12rpx; border-radius: var(--feige-radius-sm); }
.lowcode-settings-card__nav-copy { display: flex; flex-direction: column; gap: 6rpx; min-width: 0; }
.lowcode-settings-card__chevron { font-size: calc(36rpx * var(--feige-font-scale, 1)); }
.lowcode-settings-card__row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; min-height: 76rpx; padding: 8rpx 12rpx; border-radius: var(--feige-radius-sm); }
.lowcode-settings-card__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); line-height: 1.45; }
.lowcode-settings-card__error { padding: 12rpx; color: var(--feige-danger-text); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
.lowcode-settings-card__track { position: relative; flex: none; width: 76rpx; height: 44rpx; border-radius: 22rpx; background: var(--feige-surface-muted); }
.lowcode-settings-card__track.is-on { background: var(--feige-primary); }
.lowcode-settings-card__knob { position: absolute; top: 4rpx; left: 4rpx; width: 36rpx; height: 36rpx; border-radius: 18rpx; background: var(--feige-on-cta); transition: transform 0.18s ease; }
.lowcode-settings-card__knob.is-on { transform: translateX(32rpx); }
</style>
