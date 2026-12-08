<template>
  <el-drawer
    :model-value="modelValue"
    append-to-body
    size="760px"
    :title="t('admin.v2.orders.finance.title')"
    @close="reset"
    @update:model-value="updateVisibility"
  >
    <div v-if="modelValue" data-test="errand-finance-drawer" class="errand-finance">
      <el-tag type="warning" data-test="finance-errand-badge">{{ t('admin.v2.orders.finance.errandBadge') }}</el-tag>
      <p class="errand-finance__order">{{ summary?.orderNo }} <span>{{ orderId }}</span></p>
      <p v-if="!permitted" class="errand-finance__error" data-test="finance-permission-error" role="alert">
        {{ t('admin.v2.orders.finance.permissionUnavailable') }}
      </p>
      <template v-else>

      <section class="errand-finance__section" aria-labelledby="finance-summary-title">
        <h3 id="finance-summary-title">{{ t('admin.v2.orders.finance.summary') }}</h3>
        <p v-if="summaryLoading" class="errand-finance__note">{{ t('admin.v2.orders.finance.loading') }}</p>
        <div v-if="summaryError" class="errand-finance__error" role="alert">
          {{ summaryError }}
          <el-button size="small" data-test="finance-retry-summary" @click="loadSummary">{{ t('admin.v2.orders.finance.retry') }}</el-button>
        </div>
        <dl v-if="summary" class="errand-finance__summary">
          <template v-for="item in summaryRows" :key="item.key">
            <dt>{{ t(`admin.v2.orders.finance.fields.${item.key}`) }}</dt>
            <dd>{{ item.value }}</dd>
          </template>
        </dl>
        <p class="errand-finance__note">{{ t('admin.v2.orders.finance.paidRegisteredNote') }}</p>
        <p class="errand-finance__note">{{ t('admin.v2.orders.finance.noInferenceNote') }}</p>
      </section>

      <section class="errand-finance__section" aria-labelledby="finance-facts-title">
        <h3 id="finance-facts-title">{{ t('admin.v2.orders.finance.facts') }}</h3>
        <div class="errand-finance__kinds">
          <el-button
            v-for="kind in kinds"
            :key="kind"
            size="small"
            :type="selectedKind === kind ? 'primary' : 'default'"
            :aria-pressed="selectedKind === kind"
            :data-test="`finance-kind-${kind}`"
            @click="selectKind(kind)"
          >{{ t(`admin.v2.orders.finance.kinds.${kind}`) }}</el-button>
        </div>
        <p v-if="factsLoading" class="errand-finance__note">{{ t('admin.v2.orders.finance.loading') }}</p>
        <div v-if="factsError" class="errand-finance__error" role="alert">
          {{ factsError }}
          <el-button size="small" data-test="finance-retry-facts" @click="loadFacts(hasMore && !!nextCursor)">{{ t('admin.v2.orders.finance.retry') }}</el-button>
        </div>
        <el-empty v-if="!factsLoading && !factsError && facts.length === 0" data-test="finance-empty"
                  :description="t('admin.v2.orders.finance.empty')" />
        <article v-for="fact in facts" :key="`${fact.factType}:${fact.factId}`" class="errand-finance__fact">
          <dl>
            <template v-for="field in factFields(fact)" :key="field.key">
              <dt>{{ t(`admin.v2.orders.finance.factFields.${field.key}`) }}</dt>
              <dd>{{ field.value }}</dd>
            </template>
          </dl>
          <div v-if="selectedKind === 'AUDIT' && fact.factType === 'AUDIT'" class="errand-finance__audit">
            <el-button size="small" :loading="auditLoading[fact.factId]" :data-test="`finance-read-audit-${fact.factId}`" @click="readAudit(fact.factId)">
              {{ t('admin.v2.orders.finance.readAudit') }}
            </el-button>
            <p v-if="auditErrors[fact.factId]" class="errand-finance__error" role="alert">{{ auditErrors[fact.factId] }}</p>
            <el-button v-if="auditErrors[fact.factId]" size="small"
                       :data-test="`finance-retry-audit-${fact.factId}`" @click="readAudit(fact.factId)">
              {{ t('admin.v2.orders.finance.retry') }}
            </el-button>
            <dl v-if="auditResults[fact.factId]">
              <dt>{{ t('admin.v2.orders.finance.factFields.action') }}</dt>
              <dd>{{ readable('actions', auditResults[fact.factId].action) }}</dd>
              <dt>{{ t('admin.v2.orders.finance.factFields.occurredAt') }}</dt>
              <dd>{{ auditResults[fact.factId].occurredAt }}</dd>
              <dt>{{ t('admin.v2.orders.finance.outcome') }}</dt>
              <dd>{{ auditResults[fact.factId].outcome ? readable('outcomes', auditResults[fact.factId].outcome) : t('admin.v2.orders.finance.auditOutcomeMissing') }}</dd>
            </dl>
          </div>
        </article>
        <el-button v-if="hasMore && nextCursor" size="small" :loading="factsLoading"
                   data-test="finance-load-more" @click="loadFacts(true)">
          {{ t('admin.v2.orders.finance.loadMore') }}
        </el-button>
      </section>
      </template>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { getAdminErrandFinance, getAdminErrandFinanceAction, listAdminErrandFinanceFacts,
  type AdminErrandFinanceAction, type AdminErrandFinanceFact, type AdminErrandFinanceSummary } from '../../api/admin'
import { formatMoneyMinor } from '../shared/format'
import { describeActionFailure } from '../shared/errors'

const props = defineProps<{ modelValue: boolean; orderId: string; permitted: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const { t, te } = useI18n()
const kinds = ['PAYMENTS', 'REFUNDS', 'SETTLEMENTS', 'LEDGER', 'RIDERS', 'AUDIT'] as const
type FinanceKind = typeof kinds[number]

const summary = ref<AdminErrandFinanceSummary | null>(null)
const summaryLoading = ref(false)
const summaryError = ref('')
const selectedKind = ref<FinanceKind>('PAYMENTS')
const facts = ref<AdminErrandFinanceFact[]>([])
const factsLoading = ref(false)
const factsError = ref('')
const nextCursor = ref<string | null>(null)
const hasMore = ref(false)
const auditResults = ref<Record<string, AdminErrandFinanceAction>>({})
const auditErrors = ref<Record<string, string>>({})
const auditLoading = ref<Record<string, boolean>>({})
let generation = 0
let factsGeneration = 0

function money(minor: number | undefined, currency: string | undefined): string {
  return minor === null || minor === undefined || currency === null || currency === undefined
    ? t('admin.v2.orders.finance.unknown') : formatMoneyMinor(minor, currency)
}

function readable(group: string, value: string | undefined): string {
  if (!value) return t('admin.v2.orders.finance.unknown')
  const key = `admin.v2.orders.finance.values.${group}.${value}`
  const label = te(key) ? t(key) : t('admin.v2.orders.finance.unmapped')
  return `${label} (${value})`
}

const summaryRows = computed(() => {
  const current = summary.value
  if (!current) return []
  return [
    { key: 'version', value: String(current.version) },
    { key: 'serverNow', value: current.serverNow },
    { key: 'orderState', value: readable('states', current.orderState) },
    { key: 'paymentState', value: readable('states', current.paymentState) },
    { key: 'settlementState', value: readable('states', current.settlementState) },
    { key: 'fee', value: money(current.feeMinor, current.currency) },
    { key: 'paidMinor', value: money(current.paidMinor, current.currency) },
    { key: 'refundedMinor', value: money(current.refundedMinor, current.currency) },
    { key: 'fundingPath', value: readable('fundingPaths', current.fundingPath) },
    { key: 'sourceKind', value: readable('sourceKinds', current.sourceKind) },
    { key: 'sourceOrderId', value: current.sourceOrderId ?? t('admin.v2.orders.finance.unknown') },
    { key: 'pricingRevision', value: current.pricingRevision === undefined ? t('admin.v2.orders.finance.unknown') : String(current.pricingRevision) },
    { key: 'sourceFeeShare', value: current.sourceFeeShare ? formatMoneyMinor(current.sourceFeeShare.minor, current.sourceFeeShare.currency) : t('admin.v2.orders.finance.unknown') },
    { key: 'currentRiderId', value: current.currentRiderId ?? t('admin.v2.orders.finance.unknown') },
    { key: 'riderIncomeDue', value: current.riderIncomeDue ? formatMoneyMinor(current.riderIncomeDue.minor, current.riderIncomeDue.currency) : t('admin.v2.orders.finance.unknown') },
    { key: 'riderDebitAssessed', value: current.riderDebitAssessed ? formatMoneyMinor(current.riderDebitAssessed.minor, current.riderDebitAssessed.currency) : t('admin.v2.orders.finance.unknown') },
    { key: 'walletRefundPosted', value: formatMoneyMinor(current.walletRefundPosted.minor, current.walletRefundPosted.currency) },
    { key: 'riderIncomePosted', value: formatMoneyMinor(current.riderIncomePosted.minor, current.riderIncomePosted.currency) },
    { key: 'compensationPosted', value: formatMoneyMinor(current.compensationPosted.minor, current.compensationPosted.currency) },
    { key: 'riderDebitPosted', value: formatMoneyMinor(current.riderDebitPosted.minor, current.riderDebitPosted.currency) },
    { key: 'sellerRecoveryStatus', value: readable('sellerRecovery', current.sellerRecoveryStatus) },
    { key: 'withdrawalAttribution', value: readable('withdrawalAttribution', current.withdrawalAttribution) },
    { key: 'riderHistoryCoverage', value: readable('riderHistoryCoverage', current.riderHistoryCoverage) },
  ]
})

function factFields(fact: AdminErrandFinanceFact): Array<{ key: string; value: string }> {
  const fields: Array<[string, string | undefined]> = [
    ['factType', readable('factTypes', fact.factType)], ['factId', fact.factId], ['scope', readable('scopes', fact.scope)],
    ['state', fact.state ? readable('states', fact.state) : undefined],
    ['occurredAt', fact.occurredAt],
    [fact.factType === 'PAYMENT' ? 'ticketAmount' : 'amount', fact.amountMinor === null || fact.amountMinor === undefined ? undefined : money(fact.amountMinor, fact.currency)],
    ['referenceId', fact.referenceId], ['businessEventId', fact.businessEventId],
    ['category', fact.category ? readable('categories', fact.category) : undefined], ['relatedRiderId', fact.relatedRiderId],
    ['channelReceiptId', fact.channelReceiptId], ['confirmedAt', fact.confirmedAt],
    ['paymentRefunded', fact.paymentRefunded ? formatMoneyMinor(fact.paymentRefunded.minor, fact.paymentRefunded.currency) : undefined],
    ['balanceSlot', fact.balanceSlot ? readable('balanceSlots', fact.balanceSlot) : undefined],
    ['compensationCaseId', fact.compensationCaseId],
    ['compensationCaseState', fact.compensationCaseState ? readable('states', fact.compensationCaseState) : undefined],
    ['domainReceipt', fact.domainReceipt ? readable('domainReceipts', fact.domainReceipt) : undefined],
  ]
  return fields.flatMap(([key, value]) => value === null || value === undefined ? [] : [{ key, value }])
}

async function loadSummary(): Promise<void> {
  if (!props.modelValue || !props.permitted || summaryLoading.value) return
  const requestGeneration = generation
  summaryLoading.value = true
  summaryError.value = ''
  try {
    const result = await getAdminErrandFinance(props.orderId)
    if (requestGeneration !== generation) return
    summary.value = result
  } catch (cause) {
    if (requestGeneration !== generation) return
    summaryError.value = describeActionFailure(cause)
  } finally {
    if (requestGeneration === generation) summaryLoading.value = false
  }
}

async function loadFacts(append = false): Promise<void> {
  if (!props.modelValue || !props.permitted || factsLoading.value) return
  const cursor = append ? nextCursor.value : null
  if (append && (!hasMore.value || !cursor)) return
  const requestGeneration = factsGeneration
  factsLoading.value = true
  factsError.value = ''
  try {
    const page = await listAdminErrandFinanceFacts(props.orderId, {
      kind: selectedKind.value, ...(cursor ? { cursor } : {}), limit: 20,
    })
    if (requestGeneration !== factsGeneration) return
    facts.value = append ? [...facts.value, ...page.items] : page.items
    nextCursor.value = page.nextCursor ?? null
    hasMore.value = page.hasMore
  } catch (cause) {
    if (requestGeneration !== factsGeneration) return
    factsError.value = describeActionFailure(cause)
  } finally {
    if (requestGeneration === factsGeneration) factsLoading.value = false
  }
}

function selectKind(kind: FinanceKind): void {
  if (selectedKind.value === kind) return
  selectedKind.value = kind
  resetFacts()
  void loadFacts()
}

async function readAudit(auditLogId: string): Promise<void> {
  if (!props.modelValue || !props.permitted || selectedKind.value !== 'AUDIT' || auditLoading.value[auditLogId]) return
  const requestGeneration = factsGeneration
  auditLoading.value[auditLogId] = true
  auditErrors.value[auditLogId] = ''
  try {
    const result = await getAdminErrandFinanceAction(props.orderId, auditLogId)
    if (requestGeneration !== factsGeneration) return
    auditResults.value[auditLogId] = result
  } catch (cause) {
    if (requestGeneration !== factsGeneration) return
    auditErrors.value[auditLogId] = describeActionFailure(cause)
  } finally {
    if (requestGeneration === factsGeneration) auditLoading.value[auditLogId] = false
  }
}

function resetFacts(): void {
  factsGeneration += 1
  facts.value = []
  factsLoading.value = false
  factsError.value = ''
  nextCursor.value = null
  hasMore.value = false
  auditResults.value = {}
  auditErrors.value = {}
  auditLoading.value = {}
}

function reset(): void {
  generation += 1
  summary.value = null
  summaryLoading.value = false
  summaryError.value = ''
  selectedKind.value = 'PAYMENTS'
  resetFacts()
}

function updateVisibility(opened: boolean): void {
  if (!opened) reset()
  emit('update:modelValue', opened)
}

watch(() => [props.modelValue, props.orderId, props.permitted] as const, ([opened]) => {
  reset()
  if (opened && props.permitted) {
    void loadSummary()
    void loadFacts()
  }
}, { immediate: true })
onBeforeUnmount(reset)
</script>

<style scoped>
.errand-finance { display: grid; gap: 16px; color: var(--el-text-color-primary); }
.errand-finance__order { display: flex; gap: 12px; flex-wrap: wrap; font-weight: 600; }
.errand-finance__order span { color: var(--el-text-color-secondary); font-weight: 400; }
.errand-finance__section { border-top: 1px solid var(--el-border-color-lighter); padding-top: 12px; }
.errand-finance__section h3 { margin: 0 0 12px; }
.errand-finance__summary, .errand-finance__fact dl, .errand-finance__audit dl {
  display: grid; grid-template-columns: minmax(140px, 1fr) 2fr; gap: 8px 16px; margin: 0;
}
.errand-finance__summary dt, .errand-finance__fact dt, .errand-finance__audit dt { color: var(--el-text-color-secondary); }
.errand-finance__summary dd, .errand-finance__fact dd, .errand-finance__audit dd { margin: 0; overflow-wrap: anywhere; }
.errand-finance__note { color: var(--el-text-color-secondary); margin: 8px 0; }
.errand-finance__error { color: var(--el-color-danger); margin: 8px 0; }
.errand-finance__kinds { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 12px; }
.errand-finance__fact { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 12px; margin: 10px 0; }
.errand-finance__audit { margin-top: 10px; }
</style>
