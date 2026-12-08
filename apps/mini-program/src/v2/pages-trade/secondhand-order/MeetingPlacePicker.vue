<template>
  <view v-if="identityMatches" class="meeting-picker">
    <button v-if="!directory && !busy" class="meeting-picker__button" :disabled="disabled" @tap="loadPlaces">{{ t('mini.secondhandMeeting.choose') }}</button>
    <text v-if="busy">{{ t('mini.common.loading') }}</text>
    <text v-if="error">{{ t('mini.secondhandMeeting.retry') }}</text>
    <text v-if="directory && !directory.places.length">{{ t('mini.secondhandMeeting.empty') }}</text>
    <picker v-if="directory?.places.length" :range="placeLabels" :disabled="disabled || busy" @change="selectPlace">
      <view class="meeting-picker__button" role="button">{{ placeIndex === undefined ? t('mini.secondhandMeeting.place') : placeLabels[placeIndex] }}</view>
    </picker>
    <text v-if="placeIndex !== undefined">{{ directory?.places[placeIndex]?.location }}</text>
    <picker v-if="slots?.slots.length" :range="slotLabels" :disabled="disabled || busy" @change="selectSlot">
      <view class="meeting-picker__button" role="button">{{ selectedLabel || t('mini.secondhandMeeting.time') }}</view>
    </picker>
    <text v-if="slots && !slots.slots.length">{{ t('mini.secondhandMeeting.slotsEmpty') }}</text>
    <button v-if="directory" class="meeting-picker__button" :disabled="disabled || busy" @tap="clearSelection">{{ t('mini.secondhandMeeting.clear') }}</button>
  </view>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue'
import { useMiniI18n } from '../../i18n'
import { currentIdentityGeneration, onTokensLifecycle } from '../../services/api/client'
import {
  listSecondhandMeetingPlaces, listSecondhandMeetingSlots,
  type SecondhandMeetingDirectory, type SecondhandMeetingSelection, type SecondhandMeetingSlots,
} from '../../services/api/secondhand-meeting'

defineProps<{ disabled: boolean }>()
const selection = defineModel<SecondhandMeetingSelection>()
const { t } = useMiniI18n()
const directory = ref<SecondhandMeetingDirectory>()
const slots = ref<SecondhandMeetingSlots>()
const placeIndex = ref<number>()
const busy = ref(false)
const error = ref(false)
const identity = currentIdentityGeneration()
const identityMatches = ref(true)
let requestId = 0
const placeLabels = computed(() => directory.value?.places.map(place => `${place.campus} · ${place.name}`) ?? [])
const slotLabels = computed(() => slots.value?.slots.map(slot => slot.localLabel) ?? [])
const selectedLabel = computed(() => slots.value?.slots.find(slot => slot.at === selection.value?.at)?.localLabel)

const stop = onTokensLifecycle(() => {
  if (currentIdentityGeneration() === identity) return
  identityMatches.value = false
  clearSelection()
})
onUnmounted(() => { requestId++; stop() })

function clearSelection(): void {
  requestId++
  selection.value = undefined
  directory.value = undefined
  slots.value = undefined
  placeIndex.value = undefined
  busy.value = false
  error.value = false
}

async function loadPlaces(): Promise<void> {
  const number = ++requestId
  const current = () => number === requestId && currentIdentityGeneration() === identity
  error.value = false
  busy.value = true
  try {
    const result = await listSecondhandMeetingPlaces({ assertCurrent: () => {
      if (!current()) throw new Error('meeting picker session changed')
    } })
    if (current()) directory.value = result
  } catch {
    if (current()) error.value = true
  } finally {
    if (current()) busy.value = false
  }
}

function pickerIndex(event: Event): number {
  return Number((event as CustomEvent<{ value?: string | number }>).detail?.value)
}

async function selectPlace(event: Event): Promise<void> {
  const index = pickerIndex(event)
  const place = directory.value?.places[index]
  if (!place) return
  const number = ++requestId
  const current = () => number === requestId && currentIdentityGeneration() === identity
  placeIndex.value = index
  slots.value = undefined
  selection.value = undefined
  error.value = false
  busy.value = true
  try {
    const result = await listSecondhandMeetingSlots(place.code, { assertCurrent: () => {
      if (!current()) throw new Error('meeting picker session changed')
    } })
    if (current() && result.policyVersion !== directory.value?.policyVersion) {
      clearSelection()
      error.value = true
    } else if (current()) {
      slots.value = result
    }
  } catch {
    if (current()) error.value = true
  } finally {
    if (current()) busy.value = false
  }
}

function selectSlot(event: Event): void {
  const place = placeIndex.value === undefined ? undefined : directory.value?.places[placeIndex.value]
  const slot = slots.value?.slots[pickerIndex(event)]
  if (place && slot && slots.value) selection.value = { placeCode: place.code, policyVersion: slots.value.policyVersion, at: slot.at }
}
</script>

<style scoped>
.meeting-picker { display: grid; gap: 12rpx; margin: 14rpx 0; }
.meeting-picker__button { margin: 0; padding: 16rpx; border: 1rpx solid var(--feige-border); border-radius: 16rpx;
  color: var(--feige-text); background: var(--feige-surface);
  font-size: calc(28rpx * var(--feige-font-scale, 1)); line-height: 1.4; }
</style>
