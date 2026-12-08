<template>
  <el-card class="v2-sh-errand-pricing" data-test="secondhand-errand-pricing">
    <template #header>
      <div class="v2-sh-errand-pricing__bar">
        <span class="v2-sh-errand-pricing__title">{{ t('admin.v2.errandConfig.shPricingTitle') }}</span>
        <span>{{ t('admin.v2.errandConfig.shPricingRevision', { n: pricing?.revision ?? 0 }) }}</span>
      </div>
    </template>

    <p class="v2-sh-errand-pricing__note">{{ t('admin.v2.errandConfig.shPricingNote') }}</p>
    <div v-if="loading" class="v2-sh-errand-pricing__phase">{{ t('admin.v2.common.loading') }}</div>
    <div v-else>
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.errandConfig.shPricingEnabled')">
          <el-switch v-model="form.enabled" />
          <div class="v2-sh-errand-pricing__hint">{{ t('admin.v2.errandConfig.shPricingEnabledHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.shPricingBearer')">
          <el-radio-group v-model="form.defaultFeeBearer">
            <el-radio value="SELLER">{{ t('admin.v2.errandConfig.shPricingBearerSeller') }}</el-radio>
            <el-radio value="BUYER">{{ t('admin.v2.errandConfig.shPricingBearerBuyer') }}</el-radio>
          </el-radio-group>
          <div class="v2-sh-errand-pricing__hint">{{ t('admin.v2.errandConfig.shPricingBearerHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.shPricingTiers')">
          <div class="v2-sh-errand-pricing__tiers">
            <div v-for="(tier, index) in form.tiers" :key="index" class="v2-sh-errand-pricing__tier-row">
              <span>{{ t('admin.v2.errandConfig.shPricingTierNo', { n: index + 1 }) }}</span>
              <el-input-number v-model="tier.maxWeightGrams" :min="1" :max="1000000" :step="500" />
              <span>{{ t('admin.v2.errandConfig.shPricingTierUnitGrams') }}</span>
              <el-input-number v-model="tier.feeYuan" :min="0.01" :max="200" :precision="2" :step="1" />
              <span>{{ t('admin.v2.errandConfig.shPricingTierUnitYuan') }}</span>
              <el-button link type="danger" @click="removeTier(index)">
                {{ t('admin.v2.errandConfig.shPricingTierRemove') }}
              </el-button>
            </div>
            <el-button link type="primary" :disabled="form.tiers.length >= 8" @click="addTier">
              {{ t('admin.v2.errandConfig.shPricingTierAdd') }}
            </el-button>
            <div class="v2-sh-errand-pricing__hint">{{ t('admin.v2.errandConfig.shPricingTiersHint') }}</div>
          </div>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="saving" :disabled="!pricing" @click="save">
            {{ t('admin.v2.errandConfig.shPricingSave') }}
          </el-button>
          <el-button :disabled="saving" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
          <span v-if="error" class="v2-sh-errand-pricing__error">{{ error }}</span>
        </el-form-item>
      </el-form>
    </div>
  </el-card>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import { V2ApiError } from '@/v2/api/client'
import { getSecondhandErrandPricing, saveSecondhandErrandPricing } from '@/v2/api/admin'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import type { components } from '@api-schema'

type Pricing = components['schemas']['AdminSecondhandErrandPricingConfig']

const { t } = useI18n()
const pricing = ref<Pricing | null>(null)
const form = ref({ enabled: true, defaultFeeBearer: 'SELLER' as 'SELLER' | 'BUYER',
  tiers: [] as Array<{ maxWeightGrams: number; feeYuan: number }> })
const loading = ref(true)
const saving = ref(false)
const error = ref('')

async function reload(): Promise<void> {
  loading.value = true
  try {
    const view = await getSecondhandErrandPricing()
    pricing.value = view
    form.value = {
      enabled: view.enabled,
      defaultFeeBearer: view.defaultFeeBearer === 'BUYER' ? 'BUYER' : 'SELLER',
      tiers: (view.tiers ?? []).map((tier) => ({ maxWeightGrams: tier.maxWeightGrams, feeYuan: tier.feeMinor / 100 })),
    }
    error.value = ''
  } catch (cause) {
    pricing.value = null
    error.value = describeLoadFailure(cause)
  } finally {
    loading.value = false
  }
}

function addTier(): void {
  const last = form.value.tiers[form.value.tiers.length - 1]
  form.value.tiers = [...form.value.tiers, {
    maxWeightGrams: Math.min(1_000_000, (last?.maxWeightGrams ?? 0) + 1_000),
    feeYuan: last?.feeYuan ?? 3,
  }]
}

function removeTier(index: number): void {
  form.value.tiers = form.value.tiers.filter((_, i) => i !== index)
}

async function save(): Promise<void> {
  if (saving.value || !pricing.value) return
  const tiers = [...form.value.tiers].sort((a, b) => a.maxWeightGrams - b.maxWeightGrams)
  if (form.value.enabled && tiers.length === 0) {
    await ElMessageBox.alert(t('admin.v2.errandConfig.shPricingTierRequired'),
      t('admin.v2.errandConfig.shPricingNotSaved'))
    return
  }
  if (tiers.length !== form.value.tiers.length
      || tiers.some((tier, i) => tier.maxWeightGrams !== form.value.tiers[i]?.maxWeightGrams)) {
    await ElMessageBox.alert(t('admin.v2.errandConfig.shPricingTierUnordered'),
      t('admin.v2.errandConfig.shPricingNotSaved'))
    return
  }
  saving.value = true
  try {
    await saveSecondhandErrandPricing({
      tiers: tiers.map((tier) => ({ maxWeightGrams: Math.round(tier.maxWeightGrams), feeMinor: Math.round(tier.feeYuan * 100) })),
      enabled: form.value.enabled,
      expectedRevision: pricing.value?.revision ?? 0,
      defaultFeeBearer: form.value.defaultFeeBearer,
    })
    await reload()
  } catch (cause) {
    error.value = describeActionFailure(cause)
    await ElMessageBox.alert(error.value, t('admin.v2.errandConfig.shPricingNotSaved'))
    if (cause instanceof V2ApiError && cause.httpStatus === 409) await reload()
  } finally {
    saving.value = false
  }
}

onMounted(() => { void reload() })
defineExpose({ pricing, form, loading, saving, error, reload, addTier, removeTier, save })
</script>

<style scoped>
.v2-sh-errand-pricing__bar { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.v2-sh-errand-pricing__title { font-weight: 600; }
.v2-sh-errand-pricing__note { color: var(--el-text-color-secondary); margin: 0 0 12px; }
.v2-sh-errand-pricing__phase { padding: 24px 0; text-align: center; }
.v2-sh-errand-pricing__error { color: var(--el-color-danger); margin-left: 12px; }
.v2-sh-errand-pricing__hint { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.5; margin-top: 4px; }
.v2-sh-errand-pricing__tiers { display: flex; flex-direction: column; gap: 8px; }
.v2-sh-errand-pricing__tier-row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
</style>
