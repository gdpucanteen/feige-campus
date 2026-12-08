<template>
  <view class="lowcode-settings-card" :style="cardStyle">
    <text v-if="title" class="lowcode-settings-card__title" :style="titleStyle">{{ title }}</text>
    <text v-if="description" class="lowcode-settings-card__desc" :style="hintStyle">{{ description }}</text>

    <view v-if="showLanguage" class="lowcode-settings-card__group" :style="groupStyle">
      <text class="lowcode-settings-card__subtitle" :style="titleStyle">{{ t('mini.settings.languageTitle') }}</text>
      <text class="lowcode-settings-card__hint" :style="hintStyle">{{ t('mini.settings.languageHint') }}</text>
      <view
        v-for="option in LOCALE_OPTIONS"
        :key="option.value"
        class="lowcode-settings-card__row"
        :class="{ 'is-active': localeStore.current === option.value }"
        :style="rowStyle"
        @tap="localeStore.setLocale(option.value)"
      >
        <text class="lowcode-settings-card__label" :style="labelStyle">{{ option.label }}</text>
        <view v-if="localeStore.current === option.value" class="lowcode-settings-card__check" :style="checkStyle">✓</view>
      </view>
    </view>

    <view v-if="showTheme" class="lowcode-settings-card__group" :style="groupStyle">
      <view class="lowcode-settings-card__headline">
        <text class="lowcode-settings-card__subtitle" :style="titleStyle">{{ t('mini.settings.themeTitle') }}</text>
        <text class="lowcode-settings-card__hint" :style="hintStyle">{{ activeThemeLabel }}</text>
      </view>
      <text class="lowcode-settings-card__hint" :style="hintStyle">{{ t('mini.settings.themeHint') }}</text>
      <view class="lowcode-settings-card__theme-grid">
        <view
          v-for="option in THEME_OPTIONS"
          :key="option.value"
          class="lowcode-settings-card__theme"
          :class="{ 'is-active': mode === option.value }"
          :style="themeStyle"
          @tap="applyTheme(option.value)"
        >
          <view class="lowcode-settings-card__swatch" :class="`is-${option.value}`" />
          <text class="lowcode-settings-card__label" :style="labelStyle">{{ option.label }}</text>
          <view v-if="mode === option.value" class="lowcode-settings-card__check" :style="checkStyle">✓</view>
        </view>
      </view>
    </view>

    <view v-if="showFont" class="lowcode-settings-card__group" :style="groupStyle">
      <view class="lowcode-settings-card__headline">
        <text class="lowcode-settings-card__subtitle" :style="titleStyle">{{ t('mini.settings.fontTitle') }}</text>
        <text class="lowcode-settings-card__hint" :style="hintStyle">{{ activeFontLabel }}</text>
      </view>
      <text class="lowcode-settings-card__hint" :style="hintStyle">{{ t('mini.settings.fontHint') }}</text>
      <view class="lowcode-settings-card__font-grid">
        <view
          v-for="option in FONT_OPTIONS"
          :key="option.value"
          class="lowcode-settings-card__font"
          :class="{ 'is-active': fontScale === option.value }"
          :style="themeStyle"
          @tap="applyFontScale(option.value)"
        >
          <text class="lowcode-settings-card__font-sample" :style="{ fontSize: `${option.samplePx}px`, color: resolvedText }">
            {{ t('mini.settings.fontSample') }}
          </text>
          <text class="lowcode-settings-card__label" :style="labelStyle">{{ option.label }}</text>
          <view v-if="fontScale === option.value" class="lowcode-settings-card__check" :style="checkStyle">✓</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, onMounted, ref } from 'vue'
import { useMiniI18n } from '../../../i18n'
import type { FontScale, ThemeMode } from '../../../shared/theme'
import { useLocaleStore } from '../../../stores/locale'

const props = withDefaults(defineProps<{
  title?: string
  description?: string
  showLanguage?: boolean
  showTheme?: boolean
  showFont?: boolean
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
  showLanguage: true,
  showTheme: true,
  showFont: true,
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
const localeStore = useLocaleStore()
const mode = ref<ThemeMode>('system')
const fontScale = ref<FontScale>('md')
let themeApi: { mode: { value: ThemeMode }; setTheme: (value: ThemeMode) => void } | null = null
let fontApi: { fontScale: { value: FontScale }; setFontScale: (value: FontScale) => void } | null = null

async function ensurePreferenceApis(): Promise<void> {
  if (!themeApi || !fontApi) {
    const themeModule = await import('../../../shared/theme')
    themeApi = themeModule.useTheme()
    fontApi = themeModule.useFontScale()
  }
  mode.value = themeApi.mode.value
  fontScale.value = fontApi.fontScale.value
}

function applyTheme(value: ThemeMode): void {
  mode.value = value
  void ensurePreferenceApis().then(() => themeApi?.setTheme(value))
}

function applyFontScale(value: FontScale): void {
  fontScale.value = value
  void ensurePreferenceApis().then(() => fontApi?.setFontScale(value))
}

onMounted(() => {
  void ensurePreferenceApis()
})

const LOCALE_OPTIONS = [
  { value: 'zh-CN' as const, get label() { return t('mini.tpl.text') } },
  { value: 'zh-TW' as const, get label() { return t('mini.tpl.text-2') } },
  { value: 'en-US' as const, label: 'English' },
  { value: 'ja-JP' as const, get label() { return t('mini.tpl.text-3') } },
]
const THEME_OPTIONS: ReadonlyArray<{ value: ThemeMode; label: string }> = [
  { value: 'system', get label() { return t('mini.tpl.follow-system') } },
  { value: 'light', get label() { return t('mini.enums.data.light') } },
  { value: 'dark', get label() { return t('mini.enums.data.dark') } },
]
const FONT_OPTIONS: ReadonlyArray<{ value: FontScale; label: string; samplePx: number }> = [
  { value: 'sm', get label() { return t('mini.tpl.font-small') }, samplePx: 12 },
  { value: 'md', label: t('mini.tpl.standard'), samplePx: 14 },
  { value: 'lg', get label() { return t('mini.tpl.font-large') }, samplePx: 16 },
  { value: 'xl', label: t('mini.tpl.extra-large'), samplePx: 18 },
  { value: 'xxl', get label() { return t('mini.tpl.huge') }, samplePx: 20 },
]

const resolvedText = computed(() => props.textColor || 'var(--feige-text)')
const resolvedHint = computed(() => props.hintColor || 'var(--feige-text-tertiary)')
const resolvedAccent = computed(() => props.accentColor || 'var(--feige-primary)')

const cardStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.bgColor) style.backgroundColor = props.bgColor
  if (props.borderColor && props.borderWidth > 0) style.border = `${rpxLength(props.borderWidth)} solid ${props.borderColor}`
  if (props.radius > 0) style.borderRadius = `${rpxLength(props.radius)}`
  return style
})
const titleStyle = computed<Record<string, string>>(() => ({
  color: resolvedText.value,
}))
const hintStyle = computed<Record<string, string>>(() => ({
  color: resolvedHint.value,
}))
const labelStyle = computed<Record<string, string>>(() => ({
  color: resolvedText.value,
}))
const checkStyle = computed<Record<string, string>>(() => ({
  color: resolvedAccent.value,
}))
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
const themeStyle = computed<Record<string, string>>(() => ({}))

const activeThemeLabel = computed(() => THEME_OPTIONS.find((option) => option.value === mode.value)?.label ?? t('mini.tpl.follow-system'))
const activeFontLabel = computed(() => FONT_OPTIONS.find((option) => option.value === fontScale.value)?.label ?? t('mini.tpl.standard'))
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
.lowcode-settings-card__title {
  font-size: calc(28rpx * var(--feige-font-scale, 1));
  font-weight: 700;
  line-height: 1.4;
}
.lowcode-settings-card__desc,
.lowcode-settings-card__hint {
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  line-height: 1.5;
}
.lowcode-settings-card__group {
  display: flex;
  flex-direction: column;
  gap: 10rpx;
  padding-top: 20rpx;
  margin-top: 8rpx;
  border-top: 1rpx solid var(--feige-divider-color);
}
.lowcode-settings-card__group:first-child { border-top: none; padding-top: 0; margin-top: 0; }
.lowcode-settings-card__subtitle { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; }
.lowcode-settings-card__headline { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.lowcode-settings-card__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
  min-height: 76rpx;
  padding: 8rpx 12rpx;
  border-radius: var(--feige-radius-sm);
}
.lowcode-settings-card__row.is-active { background: var(--feige-primary-soft); }
.lowcode-settings-card__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); line-height: 1.45; }
.lowcode-settings-card__check { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.lowcode-settings-card__theme-grid,
.lowcode-settings-card__font-grid { display: flex; gap: 16rpx; flex-wrap: wrap; }
.lowcode-settings-card__theme,
.lowcode-settings-card__font {
  flex: 1 1 28%;
  min-width: 0;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 8rpx;
  padding: 14rpx;
  border-radius: var(--feige-radius-sm);
  background: var(--feige-surface-muted);
  position: relative;
}
.lowcode-settings-card__theme.is-active,
.lowcode-settings-card__font.is-active { outline: 2rpx solid var(--feige-primary); }
.lowcode-settings-card__swatch { height: 56rpx; border-radius: var(--feige-radius-sm); background: var(--feige-surface); border: 1rpx solid var(--feige-divider-color); }
.lowcode-settings-card__swatch.is-dark { background: var(--feige-text); }
.lowcode-settings-card__swatch.is-system { background: linear-gradient(100deg, var(--feige-surface) 50%, var(--feige-text) 50%); }
.lowcode-settings-card__font-sample { line-height: 1.25; }
</style>


