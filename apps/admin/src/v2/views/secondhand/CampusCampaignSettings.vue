<template>
  <section class="campus-campaigns" data-test="campus-campaign-settings">
    <h4>{{ t('admin.v2.secondhandCampaigns.title') }}</h4>
    <p class="campus-campaigns__hint">{{ t('admin.v2.secondhandCampaigns.scheduleHint') }}</p>
    <el-card v-for="(campaign, index) in campaigns" :key="index" shadow="never" class="campus-campaigns__card">
      <template #header>
        <div class="campus-campaigns__row">
          <strong>{{ campaign.title || t('admin.v2.secondhandCampaigns.untitled') }}</strong>
          <el-button type="danger" text :disabled="disabled" data-test="remove-campaign" @click="campaigns.splice(index, 1)">
            {{ t('admin.v2.secondhandCampaigns.remove') }}
          </el-button>
        </div>
      </template>
      <el-form label-width="208px" :disabled="disabled">
        <el-form-item :label="t('admin.v2.secondhandCampaigns.key')">
          <el-input v-model="campaign.key" maxlength="32" style="width: 280px" />
          <p class="campus-campaigns__hint">{{ t('admin.v2.secondhandCampaigns.keyHint') }}</p>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCampaigns.campaignTitle')">
          <el-input v-model="campaign.title" maxlength="64" style="width: 360px" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.enabled')">
          <el-switch v-model="campaign.enabled" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCampaigns.position')">
          <el-select v-model="campaign.position" style="width: 280px">
            <el-option value="MARKET_HOME" :label="t('admin.v2.secondhandCampaigns.marketHome')" />
            <el-option value="LOWCODE_ENTRY" :label="t('admin.v2.secondhandCampaigns.lowcodeEntry')" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelStartsAt')">
          <el-date-picker v-model="campaign.startsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelEndsAt')">
          <el-date-picker v-model="campaign.endsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCampaigns.categories')">
          <el-select v-model="campaign.categoryCodes" multiple filterable :multiple-limit="20" style="width: 360px"
                     :placeholder="t('admin.v2.secondhandCampaigns.allCategories')">
            <el-option v-for="category in categoryOptions(campaign)" :key="category.code" :value="category.code" :label="category.label" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCampaigns.itemKind')">
          <el-select v-model="campaign.itemKind" style="width: 280px">
            <el-option value="ALL" :label="t('admin.v2.secondhandCampaigns.allItems')" />
            <el-option value="PAID" :label="t('admin.v2.secondhandCampaigns.paidItems')" />
            <el-option value="FREE_GIFT" :label="t('admin.v2.secondhandCampaigns.giftItems')" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="campuses?.length || campaign.campusId" :label="t('admin.v2.secondhandCampuses.title')">
          <el-select :model-value="campaign.campusId" filterable clearable style="width: 280px"
                     :placeholder="t('admin.v2.secondhandCampuses.all')"
                     @update:model-value="campaign.campusId = $event || undefined">
            <el-option v-for="campus in campaignCampusOptions(campaign.campusId)" :key="campus.id"
                       :value="campus.id" :label="campus.name" :disabled="!campus.enabled" />
          </el-select>
        </el-form-item>
        <el-divider content-position="left">{{ t('admin.v2.secondhandCampaigns.subsidyTitle') }}</el-divider>
        <el-form-item :label="t('admin.v2.secondhandCampaigns.subsidyEnabled')">
          <el-switch v-model="subsidyOf(campaign).enabled" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCampaigns.subsidyBudgetMinor')">
          <el-input-number v-model="subsidyOf(campaign).totalBudgetMinor" :min="0" :max="9007199254740991" :step="100" />
        </el-form-item>
        <template v-if="subsidyOf(campaign).enabled">
          <el-form-item :label="t('admin.v2.secondhandCampaigns.subsidyDiscountType')">
            <el-select v-model="subsidyOf(campaign).discountType" style="width: 220px">
              <el-option value="FIXED" :label="t('admin.v2.secondhandCampaigns.subsidyFixed')" />
              <el-option value="PERCENT_BPS" :label="t('admin.v2.secondhandCampaigns.subsidyPercent')" />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandCampaigns.subsidyDiscountValue')">
            <el-input-number v-model="subsidyOf(campaign).discountValue" :min="1"
                             :max="subsidyOf(campaign).discountType === 'PERCENT_BPS' ? 10000 : 9007199254740991" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandCampaigns.subsidyPerOrderCapMinor')">
            <el-input-number v-model="subsidyOf(campaign).perOrderCapMinor" :min="1" :max="9007199254740991" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandCampaigns.subsidyPerBuyerCapMinor')">
            <el-input-number v-model="subsidyOf(campaign).perBuyerCapMinor" :min="1" :max="9007199254740991" />
          </el-form-item>
          <CampaignSubsidyPreview v-if="feePolicy" :campaign-key="campaign.key"
                                  :subsidy="subsidyOf(campaign)" :fee-policy="feePolicy" />
        </template>
        <el-form-item :label="t('admin.v2.secondhandCampaigns.listings')">
          <el-button :disabled="campaign.listingIds.length >= 30" data-test="open-campaign-picker" @click="openPicker(campaign)">
            {{ t('admin.v2.secondhandCampaigns.addListing') }}
          </el-button>
          <ol v-if="campaign.listingIds.length" class="campus-campaigns__list">
            <li v-for="(id, itemIndex) in campaign.listingIds" :key="id">
              <strong v-if="knownTitles[id]">{{ knownTitles[id] }} </strong>
              <code>{{ id }}</code>
              <el-tag v-if="excludedFromPreview(campaign, id)" type="warning" data-test="campaign-excluded">
                {{ t('admin.v2.secondhandCampaigns.excludedListing') }}
              </el-tag>
              <el-button text :disabled="itemIndex === 0" data-test="campaign-move-up" @click="move(campaign, itemIndex, -1)">{{ t('admin.v2.secondhandCampaigns.moveUp') }}</el-button>
              <el-button text :disabled="itemIndex === campaign.listingIds.length - 1" data-test="campaign-move-down" @click="move(campaign, itemIndex, 1)">{{ t('admin.v2.secondhandCampaigns.moveDown') }}</el-button>
              <el-button text type="danger" @click="campaign.listingIds.splice(itemIndex, 1)">{{ t('admin.v2.secondhandCampaigns.removeListing') }}</el-button>
            </li>
          </ol>
        </el-form-item>
        <el-form-item v-if="campaign.position === 'LOWCODE_ENTRY' && campaign.key" :label="t('admin.v2.secondhandCampaigns.pageRoute')">
          <code>/v2/pages-trade/secondhand-campaign/index?campaignKey={{ campaign.key }}</code>
        </el-form-item>
      </el-form>
      <div v-if="budgetByCampaign[campaign.key]" class="campus-campaigns__budget" data-test="subsidy-budget-summary">
        <el-tag type="info">{{ t('admin.v2.secondhandCampaigns.budgetAllocatedMinor', {
          amount: budgetByCampaign[campaign.key]?.allocatedMinor,
        }) }}</el-tag>
        <el-tag>{{ t('admin.v2.secondhandCampaigns.budgetAvailableMinor', {
          amount: budgetByCampaign[campaign.key]?.availableMinor,
        }) }}</el-tag>
        <el-tag type="info">{{ t('admin.v2.secondhandCampaigns.budgetReservedMinor', {
          amount: budgetByCampaign[campaign.key]?.reservedMinor,
        }) }}</el-tag>
        <el-tag type="success">{{ t('admin.v2.secondhandCampaigns.budgetRedeemedMinor', {
          amount: budgetByCampaign[campaign.key]?.redeemedMinor,
        }) }}</el-tag>
        <el-tag type="success">{{ t('admin.v2.secondhandCampaigns.budgetDisbursedMinor', {
          amount: budgetByCampaign[campaign.key]?.disbursedMinor,
        }) }}</el-tag>
        <el-tag type="warning">{{ t('admin.v2.secondhandCampaigns.budgetPendingMinor', {
          amount: budgetByCampaign[campaign.key]?.pendingRestorationMinor,
        }) }}</el-tag>
      </div>
    </el-card>
    <el-button :disabled="disabled || campaigns.length >= 20" @click="addCampaign">
      {{ t('admin.v2.secondhandCampaigns.add') }}
    </el-button>
    <el-form v-if="campaigns.length" inline class="campus-campaigns__preview" :disabled="disabled">
      <el-form-item :label="t('admin.v2.secondhandCampaigns.previewAt')">
        <el-date-picker v-model="previewAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
      </el-form-item>
      <el-form-item>
        <el-button :disabled="!previewAt" :loading="previewing" data-test="preview-campaigns" @click="preview">
          {{ t('admin.v2.secondhandCampaigns.preview') }}
        </el-button>
      </el-form-item>
    </el-form>
    <el-alert v-if="previewError" type="error" :closable="false" :title="previewError" />
    <div v-if="visiblePreview">
      <p class="campus-campaigns__hint">{{ t('admin.v2.secondhandCampaigns.previewHint') }}</p>
      <el-empty v-if="!visiblePreview.length" :description="t('admin.v2.secondhandCampaigns.noScheduled')" :image-size="58" />
      <article v-for="page in visiblePreview" :key="page.campaign.key">
        <h5>{{ page.campaign.title }}</h5>
        <p v-if="!page.items.length">{{ t('admin.v2.secondhandCampaigns.noListings') }}</p>
        <ol v-else>
          <li v-for="item in page.items" :key="item.listingId">{{ item.title }} <code>{{ item.listingId }}</code></li>
        </ol>
      </article>
    </div>
    <el-dialog v-model="pickerOpen" :title="t('admin.v2.secondhandCampaigns.addListing')" width="720px" destroy-on-close @closed="pickerFocus.restore()">
      <el-form inline @submit.prevent="searchPicker">
        <el-form-item :label="t('admin.v2.secondhandCampaigns.listingKeyword')">
          <el-input v-model="pickerKeyword" maxlength="64" clearable @keyup.enter="searchPicker" />
        </el-form-item>
        <el-form-item>
          <el-button :loading="pickerLoading" @click="searchPicker">{{ t('admin.v2.secondhandCampaigns.searchListings') }}</el-button>
        </el-form-item>
      </el-form>
      <el-alert v-if="pickerError" type="error" :closable="false" :title="pickerError" />
      <el-empty v-else-if="!pickerLoading && !pickerItems.length && !pickerCursor"
                :description="t('admin.v2.secondhandCampaigns.noListings')" :image-size="58" />
      <ul v-if="pickerItems.length" class="campus-campaigns__list">
        <li v-for="item in pickerItems" :key="item.id" class="campus-campaigns__candidate">
          <strong>{{ item.title }}</strong> <span v-if="item.category">{{ item.category }}</span>
          <el-button text :disabled="pickerCampaign?.listingIds.includes(item.id) || (pickerCampaign?.listingIds.length ?? 30) >= 30"
                     data-test="add-campaign-listing" @click="addListing(item)">
            {{ pickerCampaign?.listingIds.includes(item.id) ? t('admin.v2.secondhandCampaigns.selectedListing') : t('admin.v2.secondhandCampaigns.selectListing') }}
          </el-button>
        </li>
      </ul>
      <el-button v-if="pickerCursor" :loading="pickerLoading" @click="loadPickerPage(pickerCursor)">
        {{ t('admin.v2.secondhandCampaigns.moreListings') }}
      </el-button>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import type { AdminCatalogItem } from '@/v2/api/admin'
import type { SecondhandChannelFeePreviewRequest } from '@/v2/api/admin'
import type { SecondhandCampus } from '@/v2/api/secondhandCampuses'
import {
  listCampaignListingCandidates, previewSecondhandCampaigns, type CampaignListingCandidate,
  type SecondhandCampaign, type SecondhandCampaignConfig, type SecondhandCampaignSubsidyBudgetSummary,
} from '@/v2/api/secondhandCampaigns'
import { presentError } from '@/v2/views/shared/errors'
import { useDialogFocusReturn } from '@/v2/shared/dialog-focus'
import CampaignSubsidyPreview from './CampaignSubsidyPreview.vue'

const campaigns = defineModel<SecondhandCampaignConfig[]>({ required: true })
const props = defineProps<{
  categories: AdminCatalogItem[]
  campuses?: SecondhandCampus[]
  disabled: boolean
  budgetSummaries?: SecondhandCampaignSubsidyBudgetSummary[]
  feePolicy?: SecondhandChannelFeePreviewRequest['feePolicy']
}>()
const { t } = useI18n()
const previewAt = ref<string | null>(new Date().toISOString())
const budgetByCampaign = computed(() => Object.fromEntries(
  (props.budgetSummaries ?? []).map(row => [row.campaignKey, row]),
))
const previewing = ref(false)
const previewError = ref('')
const previewResult = ref<{ input: string; pages: SecondhandCampaign[] }>()
const previewInput = computed(() => JSON.stringify({ at: previewAt.value, campaigns: campaigns.value }))
const visiblePreview = computed(() => previewResult.value?.input === previewInput.value ? previewResult.value.pages : undefined)
const knownTitles = ref<Record<string, string>>({})
const pickerOpen = ref(false)
const pickerFocus = useDialogFocusReturn()
const pickerCampaign = ref<SecondhandCampaignConfig>()
const pickerKeyword = ref('')
const pickerQuery = ref('')
const pickerItems = ref<CampaignListingCandidate[]>([])
const pickerCursor = ref<string>()
const pickerLoading = ref(false)
const pickerError = ref('')
let pickerGeneration = 0

watch(previewInput, () => { previewError.value = '' })
watch(() => campaigns.value, () => {
  pickerOpen.value = false
  knownTitles.value = {}
  previewResult.value = undefined
})
watch(pickerOpen, open => {
  if (!open) {
    pickerGeneration++
    pickerLoading.value = false
    pickerCampaign.value = undefined
  }
})
watch(() => props.disabled, disabled => { if (disabled) pickerOpen.value = false })

function openPicker(campaign: SecondhandCampaignConfig): void {
  pickerFocus.remember()
  pickerCampaign.value = campaign
  pickerKeyword.value = ''
  pickerOpen.value = true
  void searchPicker()
}

async function searchPicker(): Promise<void> {
  pickerQuery.value = pickerKeyword.value.trim()
  pickerCursor.value = undefined
  pickerItems.value = []
  await loadPickerPage()
}

async function loadPickerPage(cursor?: string): Promise<void> {
  const request = ++pickerGeneration
  pickerError.value = ''
  pickerLoading.value = true
  try {
    const response = await listCampaignListingCandidates({ cursor, keyword: pickerQuery.value || undefined,
      campusId: pickerCampaign.value?.campusId, limit: 20 })
    if (request !== pickerGeneration || !pickerOpen.value) return
    const existing = new Set(pickerItems.value.map(row => row.id))
    pickerItems.value.push(...response.items.filter(item => !item.anonymous && !item.takedownAt
      && (item.stockRemaining ?? 1) > 0 && !existing.has(item.id)))
    pickerCursor.value = response.hasMore ? response.nextCursor ?? undefined : undefined
  } catch (cause) {
    if (request === pickerGeneration) pickerError.value = presentError(cause).text || t('admin.v2.secondhandCampaigns.listingSearchFailed')
  } finally {
    if (request === pickerGeneration) pickerLoading.value = false
  }
}

function addListing(item: CampaignListingCandidate): void {
  const campaign = pickerCampaign.value
  if (!campaign || campaign.listingIds.length >= 30 || campaign.listingIds.includes(item.id)) return
  campaign.listingIds.push(item.id)
  knownTitles.value[item.id] = item.title
}

function subsidyOf(campaign: SecondhandCampaignConfig): NonNullable<SecondhandCampaignConfig['subsidy']> {
  campaign.subsidy ??= {
    currency: 'CNY',
    enabled: false,
    totalBudgetMinor: 0,
    discountType: 'FIXED',
    discountValue: 0,
    perOrderCapMinor: 0,
    perBuyerCapMinor: 0,
  }
  return campaign.subsidy
}

function excludedFromPreview(campaign: SecondhandCampaignConfig, listingId: string): boolean {
  const page = visiblePreview.value?.find(entry => entry.campaign.key === campaign.key)
  return !!page && !page.items.some(item => item.listingId === listingId)
}

function categoryOptions(campaign: SecondhandCampaignConfig) {
  const categories = props.categories.filter(category => category.enabled || campaign.categoryCodes.includes(category.code))
    .map(category => ({ code: category.code, label: category.name }))
  for (const code of campaign.categoryCodes) {
    if (!categories.some(category => category.code === code)) categories.push({ code, label: code })
  }
  return categories
}

function campaignCampusOptions(selected?: string): SecondhandCampus[] {
  const options = props.campuses?.filter(campus => campus.enabled || campus.id === selected) ?? []
  if (selected && !options.some(campus => campus.id === selected)) {
    options.push({ id: selected, name: selected, enabled: false })
  }
  return options
}

function addCampaign(): void {
  const now = Date.now()
  campaigns.value.push({ key: '', title: '', position: 'MARKET_HOME', enabled: false, categoryCodes: [],
    itemKind: 'ALL', listingIds: [], startsAt: new Date(now).toISOString(), endsAt: new Date(now + 86400000).toISOString() })
}

function move(campaign: SecondhandCampaignConfig, index: number, delta: number): void {
  const to = index + delta
  const current = campaign.listingIds[index]
  const other = campaign.listingIds[to]
  if (!current || !other) return
  campaign.listingIds.splice(Math.min(index, to), 2, ...(delta > 0 ? [other, current] : [current, other]))
}

async function preview(): Promise<void> {
  if (!previewAt.value || previewing.value) return
  const input = previewInput.value
  const snapshot = campaigns.value.map(campaign => ({ ...campaign,
    categoryCodes: [...campaign.categoryCodes], listingIds: [...campaign.listingIds] }))
  previewResult.value = undefined
  previewError.value = ''
  previewing.value = true
  try {
    const pages = await previewSecondhandCampaigns({ at: previewAt.value, campaigns: snapshot })
    if (input === previewInput.value) {
      previewResult.value = { input, pages }
      pages.flatMap(page => page.items).forEach(item => { knownTitles.value[item.listingId] = item.title })
    }
  } catch (cause) {
    if (input === previewInput.value) previewError.value = presentError(cause).text || t('admin.v2.secondhandCampaigns.previewFailed')
  } finally {
    previewing.value = false
  }
}
</script>

<style scoped>
.campus-campaigns__card { margin: 0 0 12px; }
.campus-campaigns__row { display: flex; justify-content: space-between; align-items: center; }
.campus-campaigns__hint { color: var(--el-text-color-secondary); font-size: 13px; margin: 0 0 12px; }
.campus-campaigns__list { flex: 0 0 100%; margin: 8px 0 0; padding-inline-start: 24px; }
.campus-campaigns__candidate { padding: 6px 0; }
.campus-campaigns__preview { margin-top: 16px; }
</style>
