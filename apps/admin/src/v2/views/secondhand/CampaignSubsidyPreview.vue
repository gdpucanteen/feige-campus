<template>
  <el-form-item>
    <el-button v-if="!opened" data-test="open-subsidy-preview" @click="opened = true">
      {{ t('admin.v2.secondhandCampaigns.previewSubsidy') }}
    </el-button>
    <div v-else class="campaign-subsidy-preview">
      <p>{{ t('admin.v2.secondhandCampaigns.previewSubsidyNote') }}</p>
      <el-empty v-if="!feePolicy.channelFeeRules.length"
                :description="t('admin.v2.secondhandCampaigns.previewNeedsChannel')" :image-size="48" />
      <template v-else>
        <el-form-item :label="t('admin.v2.secondhandSettings.channelFeeChannel')">
          <el-select :model-value="selectedChannel" style="width: 180px" @update:model-value="channel = $event">
            <el-option v-for="rule in feePolicy.channelFeeRules" :key="rule.channel" :label="rule.channel"
                       :value="rule.channel" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.channelFeePreviewItem')">
          <el-input-number v-model="itemAmountMinor" data-test="subsidy-preview-item" :min="1" :max="limit" :precision="0" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.channelFeePreviewErrand')">
          <el-input-number v-model="errandFeeMinor" :min="0" :max="limit" :precision="0" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.channelFeePreviewMember')">
          <el-switch v-model="member" />
        </el-form-item>
        <el-button :disabled="!body" :loading="busy" data-test="run-subsidy-preview" @click="calculate">
          {{ t('admin.v2.secondhandCampaigns.previewSubsidy') }}
        </el-button>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <el-descriptions v-if="result" :column="2" border data-test="subsidy-preview-result">
          <el-descriptions-item v-for="row in amounts" :key="row.label" :label="row.label">
            {{ formatMoneyMinor(row.amount, 'CNY') }}
          </el-descriptions-item>
        </el-descriptions>
        <template v-if="result">
          <el-alert v-for="warning in warnings" :key="warning" :title="warning" type="warning" :closable="false" />
        </template>
      </template>
    </div>
  </el-form-item>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  previewSecondhandChannelFee, type SecondhandChannelFeePreview, type SecondhandChannelFeePreviewRequest,
} from '@/v2/api/admin'
import type { SecondhandCampaignConfig } from '@/v2/api/secondhandCampaigns'
import { presentError } from '@/v2/views/shared/errors'
import { formatMoneyMinor } from '@/v2/views/shared/format'

const props = defineProps<{
  campaignKey: string
  subsidy: NonNullable<SecondhandCampaignConfig['subsidy']>
  feePolicy: SecondhandChannelFeePreviewRequest['feePolicy']
}>()
const { t } = useI18n()
const limit = Number.MAX_SAFE_INTEGER
const opened = ref(false)
const channel = ref<SecondhandChannelFeePreviewRequest['channel']>()
const itemAmountMinor = ref<number>()
const errandFeeMinor = ref<number | undefined>(0)
const member = ref(false)
const busy = ref(false)
const error = ref('')
const result = ref<SecondhandChannelFeePreview['campaignSubsidy']>()
let generation = 0
const selectedChannel = computed(() => channel.value ?? props.feePolicy.channelFeeRules[0]?.channel)

const body = computed<SecondhandChannelFeePreviewRequest | undefined>(() => {
  const item = itemAmountMinor.value
  const errand = errandFeeMinor.value
  const selected = selectedChannel.value
  if (!/^[a-z][a-z0-9-]{0,31}$/.test(props.campaignKey) || !selected
    || !props.feePolicy.channelFeeRules.some(rule => rule.channel === selected)
    || item == null || item < 1 || !Number.isSafeInteger(item)
    || errand == null || errand < 0 || !Number.isSafeInteger(errand)) return
  return {
    currency: 'CNY', member: member.value, channel: selected,
    itemAmountMinor: item, errandFeeMinor: errand,
    feePolicy: {
      ...props.feePolicy,
      channelFeeRules: props.feePolicy.channelFeeRules.map(row => ({ ...row })),
    },
    campaignSubsidy: { campaignKey: props.campaignKey, rule: { ...props.subsidy } },
  }
})

watch(() => JSON.stringify(body.value), () => {
  generation++
  busy.value = false
  result.value = undefined
  error.value = ''
}, { flush: 'sync' })

const amounts = computed(() => {
  const value = result.value
  if (!value) return []
  return [
    { label: t('admin.v2.secondhandCampaigns.previewDiscount'), amount: value.discountMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewBuyer'), amount: value.buyerChargeMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewSeller'), amount: value.sellerReceivesMinor },
    { label: t('admin.v2.secondhandCampaigns.previewPlatformNet'), amount: value.platformNetMinor },
    { label: t('admin.v2.secondhandCampaigns.previewRevenue'), amount: value.confirmedRevenueAvailableMinor },
    { label: t('admin.v2.secondhandCampaigns.previewRemaining'), amount: value.remainingBudgetMinor },
  ]
})
const warnings = computed(() => {
  const value = result.value
  if (!value) return []
  const messages: string[] = []
  if (value.belowMinimumMargin) messages.push(t('admin.v2.secondhandCampaigns.previewMarginWarning', {
    amount: formatMoneyMinor(value.minimumPlatformMarginMinor, 'CNY'),
  }))
  if (value.confirmedRevenueShortfallMinor > 0) messages.push(t('admin.v2.secondhandCampaigns.previewRevenueWarning', {
    amount: formatMoneyMinor(value.confirmedRevenueShortfallMinor, 'CNY'),
  }))
  if (value.orderBudgetShortfallMinor > 0) messages.push(t('admin.v2.secondhandCampaigns.previewBudgetWarning', {
    amount: formatMoneyMinor(value.orderBudgetShortfallMinor, 'CNY'),
  }))
  if (value.committedBudgetShortfallMinor > 0) messages.push(t('admin.v2.secondhandCampaigns.previewCommittedWarning', {
    amount: formatMoneyMinor(value.committedBudgetShortfallMinor, 'CNY'),
  }))
  return messages
})

async function calculate(): Promise<void> {
  const input = body.value
  if (!input || busy.value) return
  const request = ++generation
  busy.value = true
  error.value = ''
  result.value = undefined
  try {
    const response = await previewSecondhandChannelFee(input)
    if (request === generation) {
      result.value = response.campaignSubsidy
      if (!result.value) error.value = t('admin.v2.secondhandSettings.channelFeePreviewFailed')
    }
  } catch (cause) {
    if (request === generation) error.value = presentError(cause).text
  } finally {
    if (request === generation) busy.value = false
  }
}
</script>

<style scoped>
.campaign-subsidy-preview { display: grid; width: 100%; gap: 12px; }
.campaign-subsidy-preview p { margin: 0; color: var(--el-text-color-secondary); }
.campaign-subsidy-preview .el-button { justify-self: start; }
</style>
