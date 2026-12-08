<template>
  <view v-if="identityMatches" class="order-handoff">
    <button class="order-handoff__button" :disabled="busy" @tap="togglePanel">
      {{ t('mini.secondhandHandoff.title') }}
    </button>
    <view v-if="open" class="order-handoff__content">
      <text v-if="busy && !handoff">{{ t('mini.common.loading') }}</text>
      <text v-if="message" role="status">{{ message }}</text>
      <text v-if="handoff?.status === 'VERIFIED'">
        {{ t('mini.secondhandHandoff.verifiedAt', { time: formatDateTime(handoff.verifiedAt ?? '') }) }}
      </text>
      <text v-else-if="handoff?.status === 'UNAVAILABLE'">{{ t('mini.secondhandHandoff.unavailable') }}</text>
      <template v-else-if="handoff">
        <text v-if="handoff.status === 'LOCKED'">{{ t('mini.secondhandHandoff.locked') }}</text>
        <text v-else-if="visibleStatus === 'EXPIRED'">{{ t('mini.secondhandHandoff.expired') }}</text>
        <template v-if="buyer">
          <text v-if="visibleStatus === 'ACTIVE' && handoff.code" class="order-handoff__code">{{ handoff.code }}</text>
          <text v-if="visibleStatus === 'ACTIVE' && handoff.expiresAt">
            {{ t('mini.secondhandHandoff.expiresAt', { time: formatDateTime(handoff.expiresAt) }) }}
          </text>
          <text>{{ t('mini.secondhandHandoff.buyerHint') }}</text>
          <image v-if="qrDataUrl" class="order-handoff__qr" :src="qrDataUrl" mode="widthFix" />
          <text v-else-if="qrError" role="status">{{ t('mini.secondhandHandoff.qrUnavailable') }}</text>
          <button class="order-handoff__button" :disabled="busy" @tap="emit('rejection')">
            {{ t('mini.secondhandHandoff.rejectForSupport') }}
          </button>
          <button class="order-handoff__button" :disabled="busy" @tap="issueCode">
            {{ visibleStatus === 'ACTIVE' ? t('mini.secondhandHandoff.replace') : t('mini.secondhandHandoff.issue') }}
          </button>
          <button v-if="visibleStatus === 'ACTIVE'" class="order-handoff__button" :disabled="busy" @tap="revokeCode">
            {{ t('mini.secondhandHandoff.revoke') }}
          </button>
        </template>
        <template v-else-if="visibleStatus === 'ACTIVE'">
          <button class="order-handoff__button" :disabled="busy" @tap="scanCode">
            {{ t('mini.secondhandHandoff.scan') }}
          </button>
          <input :value="typedCode" class="order-handoff__input" type="number" maxlength="8"
            placeholder-class="feige-ph" cursor-spacing="20"
            :placeholder="t('mini.secondhandHandoff.enterCode')" @input="readCode" />
          <button class="order-handoff__button" :disabled="busy || !/^[0-9]{8}$/.test(typedCode)" @tap="verifyCode">
            {{ t('mini.secondhandHandoff.verify') }}
          </button>
        </template>
        <text v-else-if="handoff.status === 'NOT_ISSUED' || handoff.status === 'REVOKED'">
          {{ t('mini.secondhandHandoff.sellerHint') }}
        </text>
      </template>
      <button v-if="handoff?.status !== 'VERIFIED' && !busy" class="order-handoff__button" @tap="load">
        {{ t('mini.secondhandHandoff.refresh') }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'
import { computed, onUnmounted, ref, watch } from 'vue'
import { useMiniI18n } from '../../i18n'
import { formatDateTime } from '../../pages/shared/page-utils'
import { currentIdentityGeneration, onTokensLifecycle, V2ApiError } from '../../services/api/client'
import {
  getSecondhandHandoff, issueSecondhandHandoff, revokeSecondhandHandoff, verifySecondhandHandoff,
  type SecondhandHandoff,
} from '../../services/api/secondhand-handoff'

const props = defineProps<{ orderId: string; buyer: boolean; phase: string }>()
const emit = defineEmits<{ verified: []; rejection: [] }>()
const { t } = useMiniI18n()
const open = ref(false)
const busy = ref(false)
const handoff = ref<SecondhandHandoff>()
const typedCode = ref('')
const message = ref('')
const qrDataUrl = ref('')
const qrError = ref(false)
const locallyExpired = ref(false)
const initialIdentity = currentIdentityGeneration()
const identityMatches = ref(true)
let requestNumber = 0
let qrRequestNumber = 0
let expiryTimer: ReturnType<typeof setTimeout> | undefined
const visibleStatus = computed(() => locallyExpired.value && handoff.value?.status === 'ACTIVE'
  ? 'EXPIRED' : handoff.value?.status)

function resetPanel(): void {
  requestNumber++
  handoff.value = undefined
  message.value = ''
  qrDataUrl.value = ''
  qrError.value = false
  qrRequestNumber++
  typedCode.value = ''
  busy.value = false
}

const stopIdentity = onTokensLifecycle(() => {
  if (currentIdentityGeneration() === initialIdentity) return
  identityMatches.value = false
  resetPanel()
  open.value = false
})

watch(() => [props.orderId, props.buyer, props.phase], () => {
  resetPanel()
  if (open.value) void load()
})

watch(() => handoff.value?.expiresAt, (expiresAt) => {
  if (expiryTimer) clearTimeout(expiryTimer)
  locallyExpired.value = false
  if (!expiresAt) return
  const delay = Date.parse(expiresAt) - Date.now()
  if (delay <= 0) locallyExpired.value = true
  else if (Number.isFinite(delay)) expiryTimer = setTimeout(() => { locallyExpired.value = true }, delay)
})

watch(() => [props.orderId, props.buyer, handoff.value?.code] as const, async ([orderId, buyer, code]) => {
  const request = ++qrRequestNumber
  qrDataUrl.value = ''
  qrError.value = false
  if (!buyer || !code || !/^[0-9]{8}$/.test(code)) return
  try {
    const { default: QRCode } = await import('qrcode')
    const dataUrl = await QRCode.toDataURL(JSON.stringify({ orderId, code }), { margin: 2, width: 240 })
    if (request === qrRequestNumber && props.orderId === orderId && props.buyer && handoff.value?.code === code) {
      qrDataUrl.value = dataUrl
    }
  } catch {
    if (request === qrRequestNumber) qrError.value = true
  }
})

onUnmounted(() => {
  requestNumber++
  qrRequestNumber++
  if (expiryTimer) clearTimeout(expiryTimer)
  stopIdentity()
})

function togglePanel(): void {
  open.value = !open.value
  if (open.value) void load()
  else resetPanel()
}

function readCode(event: Event): void {
  const detail = (event as CustomEvent<{ value?: string }>).detail
  const value = detail?.value ?? (event.target as HTMLInputElement | null)?.value ?? ''
  typedCode.value = value.replace(/[^0-9]/g, '').slice(0, 8)
}

type RequestScope = { assertCurrent(): void }
type Operation = (orderId: string, scope: RequestScope) => Promise<SecondhandHandoff>

async function request(operation: Operation, isVerification = false): Promise<void> {
  if (busy.value || currentIdentityGeneration() !== initialIdentity) return
  const orderId = props.orderId
  const number = ++requestNumber
  const current = () => number === requestNumber && currentIdentityGeneration() === initialIdentity
  const assertCurrent = () => { if (!current()) throw new Error('handoff session changed') }
  busy.value = true
  message.value = ''
  try {
    const next = await operation(orderId, { assertCurrent })
    if (!current()) return
    handoff.value = next
    if (!isVerification) return
    typedCode.value = ''
    if (next.status === 'VERIFIED') emit('verified')
    if (next.status === 'ACTIVE') {
      message.value = t('mini.secondhandHandoff.invalid', { count: next.remainingAttempts })
    }
  } catch (error) {
    if (!current()) return
    handoff.value = undefined
    typedCode.value = ''
    message.value = error instanceof V2ApiError && error.httpStatus === 429
      ? t('mini.secondhandHandoff.cooldown') : t('mini.secondhandHandoff.retry')
  } finally {
    if (current()) busy.value = false
  }
}

async function load(): Promise<void> {
  await request(getSecondhandHandoff)
}

async function issueCode(): Promise<void> {
  const version = handoff.value?.version
  const orderId = props.orderId
  if (version === undefined || busy.value) return
  const decision = await Taro.showModal({
    title: t('mini.secondhandHandoff.issue'),
    content: t('mini.secondhandHandoff.inspectFirst'),
  }).catch(() => null)
  if (!decision?.confirm || props.orderId !== orderId || handoff.value?.version !== version) return
  await request((id, scope) => issueSecondhandHandoff(id, version, scope))
}

async function revokeCode(): Promise<void> {
  const version = handoff.value?.version
  if (version === undefined) return
  await request((id, scope) => revokeSecondhandHandoff(id, version, scope))
}

async function verifyCode(): Promise<void> {
  const version = handoff.value?.version
  const code = typedCode.value
  if (version === undefined || !/^[0-9]{8}$/.test(code)) return
  await verifyCandidate(version, code)
}

async function scanCode(): Promise<void> {
  if (busy.value || currentIdentityGeneration() !== initialIdentity) return
  const orderId = props.orderId
  const version = handoff.value?.version
  if (version === undefined) return
  try {
    const scanned = await Taro.scanCode({ onlyFromCamera: true, scanType: ['qrCode'] })
    if (props.orderId !== orderId || currentIdentityGeneration() !== initialIdentity
        || handoff.value?.version !== version || handoff.value.status !== 'ACTIVE') return
    const payload: unknown = JSON.parse(scanned.result)
    if (!payload || typeof payload !== 'object') throw new Error('Invalid handoff QR')
    const value = payload as { orderId?: unknown; code?: unknown }
    if (value.orderId !== orderId || typeof value.code !== 'string' || !/^[0-9]{8}$/.test(value.code)) {
      throw new Error('Invalid handoff QR')
    }
    await verifyCandidate(version, value.code)
  } catch (error) {
    if (props.orderId !== orderId || currentIdentityGeneration() !== initialIdentity) return
    if (error instanceof Error && /cancel/i.test(error.message)) return
    message.value = error instanceof SyntaxError || error instanceof Error && error.message === 'Invalid handoff QR'
      ? t('mini.secondhandHandoff.invalidQr') : t('mini.secondhandHandoff.scanRetry')
  }
}

async function verifyCandidate(version: number, code: string): Promise<void> {
  typedCode.value = ''
  await request((id, scope) => verifySecondhandHandoff(id, version, code, scope), true)
}
</script>

<style scoped>
.order-handoff { margin: 20rpx 0 }
.order-handoff__content { display: flex; flex-direction: column; gap: 12rpx; margin-top: 12rpx }
.order-handoff__button, .order-handoff__input {
  padding: 16rpx 20rpx;
  min-height: 72rpx;
  border: 1rpx solid var(--feige-border);
  border-radius: 20rpx;
  font-size: calc(28rpx * var(--feige-font-scale, 1));
  line-height: 1.4;
}
.order-handoff__button { margin: 0; color: var(--feige-text); background: var(--feige-surface) }
.order-handoff__code { font-size: calc(48rpx * var(--feige-font-scale, 1)); font-weight: 700;
  font-variant-numeric: tabular-nums; letter-spacing: 0.16em; overflow-wrap: anywhere; }
.order-handoff__qr { width: 320rpx; height: 320rpx; align-self: center; }
</style>
