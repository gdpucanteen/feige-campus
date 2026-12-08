<template>
  <view class="lowcode-settings-card" :style="cardStyle">
    <text v-if="title" class="lowcode-settings-card__title" :style="titleStyle">{{ title }}</text>
    <text v-if="description" class="lowcode-settings-card__desc" :style="hintStyle">{{ description }}</text>

    <text v-if="state === 'loading'" class="lowcode-settings-card__hint" :style="hintStyle">{{ t('mini.common.loading') }}</text>
    <text v-else-if="state === 'error'" class="lowcode-settings-card__error" @tap="load">
      {{ error }} {{ t('mini.tpl.tap-to-retry') }}
    </text>
    <template v-else>
      <view
        v-for="doc in requiredConsents"
        :key="doc.docKey"
        class="lowcode-settings-card__row"
        :style="rowStyle"
      >
        <view class="lowcode-settings-card__copy">
          <text class="lowcode-settings-card__label" :style="labelStyle">{{ doc.name }}</text>
          <text class="lowcode-settings-card__hint" :style="hintStyle">
            {{ t('mini.settings.consentVersion', { version: doc.version, status: isConsented(doc) ? t('mini.settings.consentAgreed') : t('mini.settings.consentNotAgreed') }) }}
          </text>
        </view>
        <view
          v-if="!isConsented(doc)"
          class="lowcode-settings-card__action"
          :class="{ 'is-busy': busyDoc === doc.docKey }"
          :style="actionStyle"
          @tap="agree(doc)"
        >
          <text>{{ busyDoc === doc.docKey ? t('mini.tpl.saving') : t('mini.settings.consentAction') }}</text>
        </view>
        <text v-else class="lowcode-settings-card__check" :style="checkStyle">✓</text>
      </view>

      <view v-if="showHistory" class="lowcode-settings-card__group" :style="groupStyle">
        <text v-if="myConsents.length === 0" class="lowcode-settings-card__hint" :style="hintStyle">{{ t('mini.settings.consentEmpty') }}</text>
        <view
          v-for="record in myConsents"
          :key="`${record.docKey}@${record.version}`"
          class="lowcode-settings-card__row"
          :style="rowStyle"
        >
          <view class="lowcode-settings-card__copy">
            <text class="lowcode-settings-card__label" :style="labelStyle">{{ recordDocName(record) }} · {{ record.version }}</text>
            <text class="lowcode-settings-card__hint" :style="hintStyle">{{ formatDateTime(record.consentedAt) }}</text>
          </view>
        </view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, onMounted, ref } from 'vue'
import { useMiniI18n } from '../../../i18n'
import { useLowcodePreviewMode } from '../preview-mode'
import type { ConsentRecord, ConsentRequiredDocument } from '../../../services/api/identity'
import { taroRuntime } from './taro-lazy'

const props = withDefaults(defineProps<{
  title?: string
  description?: string
  showHistory?: boolean
  bgColor?: string
  borderColor?: string
  borderWidth?: number
  radius?: number
  textColor?: string
  hintColor?: string
  accentColor?: string
  dividerColor?: string
  rowBgColor?: string
  actionBgColor?: string
  actionTextColor?: string
}>(), {
  title: '',
  description: '',
  showHistory: true,
  bgColor: '',
  borderColor: '',
  borderWidth: 0,
  radius: 0,
  textColor: '',
  hintColor: '',
  accentColor: '',
  dividerColor: '',
  rowBgColor: '',
  actionBgColor: '',
  actionTextColor: '',
})

const { t } = useMiniI18n()
const previewMode = useLowcodePreviewMode()
const state = ref<'loading' | 'error' | 'ready'>('loading')
const error = ref('')
const myConsents = ref<ConsentRecord[]>([])
const requiredConsents = ref<ConsentRequiredDocument[]>([])
const busyDoc = ref('')

function formatDateTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (input: number): string => String(input).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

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
const titleStyle = computed<Record<string, string>>(() => ({ color: resolvedText.value }))
const hintStyle = computed<Record<string, string>>(() => ({ color: resolvedHint.value }))
const labelStyle = computed<Record<string, string>>(() => ({ color: resolvedText.value }))
const rowStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.rowBgColor) style.backgroundColor = props.rowBgColor
  return style
})
const groupStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = {}
  if (props.dividerColor) style.borderTopColor = props.dividerColor
  return style
})
const actionStyle = computed<Record<string, string>>(() => {
  const style: Record<string, string> = { color: resolvedAccent.value }
  if (props.actionBgColor) style.backgroundColor = props.actionBgColor
  if (props.actionTextColor) style.color = props.actionTextColor
  return style
})
const checkStyle = computed<Record<string, string>>(() => ({ color: resolvedAccent.value }))

function consentedVersionOf(docKey: string): string | null {
  return myConsents.value.find((record) => record.docKey === docKey)?.version ?? null
}

/** 历史记录按 docKey 回 join 当前应同意清单取文档名；已下线/不在清单的旧记录回落 docKey（CG-04，不直出内部编码给用户）。 */
function recordDocName(record: ConsentRecord): string {
  return requiredConsents.value.find((doc) => doc.docKey === record.docKey)?.name ?? record.docKey
}

function isConsented(doc: ConsentRequiredDocument): boolean {
  return consentedVersionOf(doc.docKey) === doc.version
}

async function load(): Promise<void> {
  state.value = 'loading'
  error.value = ''
  if (previewMode.value) {
    // 编辑器画布不取账号级协议事实：空态是契约允许的展示，不显示 401 红字。
    myConsents.value = []
    requiredConsents.value = []
    state.value = 'ready'
    return
  }
  try {
    const [{ listMyConsents, listConsentsRequired }] = await Promise.all([
      import('../../../services/api/identity'),
    ])
    const [records, required] = await Promise.all([listMyConsents(), listConsentsRequired()])
    myConsents.value = records
    requiredConsents.value = required
    state.value = 'ready'
  } catch (cause) {
    const { errorTextOf } = await import('../../../pages/shared/page-utils')
    error.value = errorTextOf(cause, t('mini.settings.consentError'))
    state.value = 'error'
  }
}

async function agree(doc: ConsentRequiredDocument): Promise<void> {
  if (busyDoc.value !== '') return
  busyDoc.value = doc.docKey
  try {
    const { recordConsent } = await import('../../../services/api/identity')
    await recordConsent({ docKey: doc.docKey, version: doc.version })
    const Taro = await taroRuntime()
    void Taro.showToast({ title: t('mini.settings.consentSaved'), icon: 'success' })
    await load()
  } catch (cause) {
    const [{ errorTextOf }] = await Promise.all([import('../../../pages/shared/page-utils')])
    const Taro = await taroRuntime()
    void Taro.showToast({ title: errorTextOf(cause, t('mini.settings.consentError')), icon: 'none' })
  } finally {
    busyDoc.value = ''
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
.lowcode-settings-card__row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; min-height: 76rpx; padding: 10rpx 12rpx; border-radius: var(--feige-radius-sm); }
.lowcode-settings-card__group { display: flex; flex-direction: column; gap: 10rpx; padding-top: 20rpx; margin-top: 8rpx; border-top: 1rpx solid var(--feige-divider-color); }
.lowcode-settings-card__copy { display: flex; flex-direction: column; gap: 6rpx; min-width: 0; }
.lowcode-settings-card__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); line-height: 1.45; }
.lowcode-settings-card__check { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; }
.lowcode-settings-card__action { flex: none; padding: 8rpx 16rpx; border-radius: 999rpx; background: var(--feige-primary-soft); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
.lowcode-settings-card__action.is-busy { opacity: 0.6; }
.lowcode-settings-card__error { padding: 12rpx; color: var(--feige-danger-text); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
</style>
