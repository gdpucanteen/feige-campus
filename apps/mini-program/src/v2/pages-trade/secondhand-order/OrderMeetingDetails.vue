<template>
  <view v-if="detail?.current" class="order-meeting">
    <text>{{ t('mini.secondhandMeeting.appointment') }}</text>
    <text>{{ detail.current.campus }} · {{ detail.current.placeName }} · {{ detail.current.location }}</text>
    <text>{{ localTime }} · {{ detail.current.timeZone }}</text>
    <text v-if="!detail.available">{{ t('mini.secondhandMeeting.unavailable') }}</text>
    <view v-for="change in detail.events" :key="change.eventId" class="order-meeting__change">
      <text>{{ change.action === 'BASELINE' ? t('mini.secondhandMeeting.original')
        : change.action === 'PROPOSE' ? t('mini.secondhandMeeting.proposed')
          : change.action === 'ACCEPT' ? t('mini.secondhandMeeting.accepted')
            : change.action === 'REJECT' ? t('mini.secondhandMeeting.rejected')
              : change.action === 'WITHDRAW' ? t('mini.secondhandMeeting.withdrawn')
                : change.action === 'EXPIRE' ? t('mini.secondhandMeeting.expired') : t('mini.secondhandMeeting.proposed') }}</text>
      <template v-if="change.intent">
        <text>{{ change.intent.campus }} · {{ change.intent.name }} · {{ change.intent.location }}</text>
        <text>{{ formatChangeTime(change.intent.at, change.intent.timeZone) }} · {{ change.intent.timeZone }}</text>
      </template>
      <view v-if="detail.canReschedule && isCurrentProposal(change) && change.actorId !== myUserId" class="order-meeting__actions">
        <button v-if="!change.intent?.privateLocation || privateReschedulingAllowed" :disabled="busy"
          @tap="respond(change.version, 'ACCEPT')">{{ t('mini.secondhandMeeting.accept') }}</button>
        <button :disabled="busy" @tap="respond(change.version, 'REJECT')">{{ t('mini.secondhandMeeting.reject') }}</button>
      </view>
      <view v-else-if="detail.canReschedule && isCurrentProposal(change) && change.actorId === myUserId" class="order-meeting__actions">
        <button :disabled="busy" @tap="respond(change.version, 'WITHDRAW')">{{ t('mini.secondhandMeeting.withdraw') }}</button>
      </view>
    </view>
    <button v-if="detail.canReschedule && !hasPendingProposal" :disabled="busy" @tap="showProposalForm = !showProposalForm">
      {{ t('mini.secondhandMeeting.change') }}
    </button>
    <text v-if="error">{{ error }}</text>
    <view v-if="showProposalForm" class="order-meeting__proposal">
      <MeetingPlacePicker v-model="proposalSelection" :disabled="busy" />
      <template v-if="privateReschedulingAllowed && !proposalSelection">
        <textarea v-model="privateCampus" maxlength="36" placeholder-class="feige-ph"
          cursor-spacing="20" :placeholder="t('mini.secondhandMeeting.privateCampus')" />
        <input v-model="privateName" maxlength="64" placeholder-class="feige-ph"
          cursor-spacing="20" :placeholder="t('mini.secondhandMeeting.privateName')" />
        <textarea v-model="privateLocation" maxlength="200" placeholder-class="feige-ph"
          cursor-spacing="20" :placeholder="t('mini.secondhandMeeting.privateLocation')" />
        <picker mode="date" :value="proposalDate" :start="minDate" :end="maxDate" @change="setDate">
          <view>{{ proposalDate || t('mini.secondhandMeeting.date') }}</view>
        </picker>
        <picker mode="time" :value="proposalTime" @change="setTime">
          <view>{{ proposalTime }}</view>
        </picker>
      </template>
      <text v-if="!privateReschedulingAllowed">{{ t('mini.secondhandMeeting.publicReschedulingOnly') }}</text>
      <button :disabled="busy || !canSubmit" @tap="propose">{{ t('mini.secondhandMeeting.propose') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useMiniI18n } from '../../i18n'
import { currentIdentityGeneration, generateIdempotencyKey, onTokensLifecycle } from '../../services/api/client'
import {
  decideSecondhandMeetingChange, getSecondhandMeetingNegotiations, proposeSecondhandMeetingChange,
  type SecondhandMeetingNegotiationHistory,
} from '../../services/api/secondhand-meeting-negotiations'
import { me } from '../../services/api/identity'
import MeetingPlacePicker from './MeetingPlacePicker.vue'

const props = defineProps<{ orderId: string }>()
const { t } = useMiniI18n()
const detail = ref<SecondhandMeetingNegotiationHistory>()
const localTime = computed(() => {
  const current = detail.value?.current
  return current ? formatChangeTime(current.at, current.timeZone) : ''
})
const hasPendingProposal = computed(() => detail.value?.events.at(-1)?.status === 'PENDING')
const privateReschedulingAllowed = computed(() => detail.value?.privateReschedulingAllowed !== false)
const busy = ref(false)
const error = ref('')
const showProposalForm = ref(false)
const proposalSelection = ref<import('../../services/api/secondhand-meeting').SecondhandMeetingSelection>()
const privateCampus = ref('')
const privateName = ref('')
const privateLocation = ref('')
const myUserId = ref('')
const now = new Date()
const minDate = now.toISOString().slice(0, 10)
const maxDate = new Date(now.getTime() + 14 * 86400000).toISOString().slice(0, 10)
const proposalDate = ref(minDate)
const proposalTime = ref('12:00')
const privateProposalAt = computed(() => {
  const [year = 0, month = 1, day = 1] = proposalDate.value.split('-').map(Number)
  const [hour = 0, minute = 0] = proposalTime.value.split(':').map(Number)
  const local = new Date(year, month - 1, day, hour, minute, 0, 0)
  return local.toISOString()
})
const proposalAt = computed(() => proposalSelection.value?.at ?? privateProposalAt.value)
const canSubmit = computed(() => Boolean(detail.value?.canReschedule && proposalAt.value
  && (proposalSelection.value || privateReschedulingAllowed.value
    && privateCampus.value.trim() && privateName.value.trim() && privateLocation.value.trim())))
const currentGeneration = currentIdentityGeneration()
let active = true
const current = () => active && currentIdentityGeneration() === currentGeneration
let historyRequest = 0

function scope() {
  return { assertCurrent: () => { if (!current()) throw new Error('meeting negotiation session changed') } }
}

function isCurrentProposal(change: SecondhandMeetingNegotiationHistory['events'][number]): boolean {
  return change.status === 'PENDING' && change.version === detail.value?.revision
}

async function load(): Promise<void> {
  const request = ++historyRequest
  busy.value = true
  error.value = ''
  try {
    const [response, account] = await Promise.all([
      getSecondhandMeetingNegotiations(props.orderId, scope()), me({ skipCache: true, ...scope() }),
    ])
    if (!current() || request !== historyRequest) return
    detail.value = response
    myUserId.value = account.userId
  } catch {
    if (current() && request === historyRequest) error.value = t('mini.secondhandMeeting.failed')
  } finally {
    if (current() && request === historyRequest) busy.value = false
  }
}

async function propose(): Promise<void> {
  const history = detail.value
  if (!history || !canSubmit.value || busy.value) return
  busy.value = true
  error.value = ''
  const idempotencyKey = generateIdempotencyKey()
  try {
    const result = await proposeSecondhandMeetingChange(props.orderId, {
      expectedRevision: history.revision,
      ...(proposalSelection.value ? { placeCode: proposalSelection.value.placeCode,
        policyVersion: proposalSelection.value.policyVersion } : {
        privateCampus: privateCampus.value.trim(), privateName: privateName.value.trim(),
        privateLocation: privateLocation.value.trim(), privateTimeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
      }),
      at: proposalAt.value,
    }, { ...scope(), idempotencyKey })
    if (!current()) return
    detail.value = result
    showProposalForm.value = false
    clearForm()
  } catch {
    if (current()) {
      await load()
      if (current()) error.value = t('mini.secondhandMeeting.failed')
    }
  } finally {
    if (current()) busy.value = false
  }
}

async function respond(expectedRevision: number, decision: 'ACCEPT' | 'REJECT' | 'WITHDRAW'): Promise<void> {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const result = await decideSecondhandMeetingChange(props.orderId, { expectedRevision, decision }, {
      ...scope(), idempotencyKey: generateIdempotencyKey(),
    })
    if (current()) detail.value = result
  } catch {
    if (current()) {
      await load()
      if (current()) error.value = t('mini.secondhandMeeting.failed')
    }
  } finally {
    if (current()) busy.value = false
  }
}

function clearForm(): void {
  proposalSelection.value = undefined
  privateCampus.value = ''
  privateName.value = ''
  privateLocation.value = ''
  proposalDate.value = minDate
  proposalTime.value = '12:00'
}

function setDate(event: Event): void {
  proposalDate.value = String((event as CustomEvent<{ value?: string }>).detail?.value ?? '')
}

function setTime(event: Event): void {
  proposalTime.value = String((event as CustomEvent<{ value?: string }>).detail?.value ?? '12:00')
}

function formatChangeTime(at: string, zone: string): string {
  try {
    return new Intl.DateTimeFormat(undefined, { timeZone: zone, dateStyle: 'short', timeStyle: 'short' })
      .format(new Date(at))
  } catch {
    return at
  }
}

onMounted(() => { void load() })
const stop = onTokensLifecycle(() => {
  if (current()) return
  active = false
  historyRequest++
  detail.value = undefined
  myUserId.value = ''
  clearForm()
})
onUnmounted(() => { active = false; historyRequest++; stop() })
</script>

<style scoped>
.order-meeting, .order-meeting__change, .order-meeting__proposal { display: grid; gap: 10rpx; margin: 12rpx 0; }
.order-meeting__actions { display: flex; gap: 12rpx; }
</style>
