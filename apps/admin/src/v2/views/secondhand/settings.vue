<template>
  <div class="v2-sh-settings">
    <el-card>
      <template #header>
        <div class="v2-sh-settings__bar">
          <span class="v2-sh-settings__title">{{ t('admin.v2.secondhand.settings.title') }}</span>
          <div>
            <el-tag class="v2-sh-settings__version">{{ t('admin.v2.errand.settings.colVersion') }} v{{ version }}</el-tag>
            <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
          </div>
        </div>
      </template>

      <el-alert
        class="v2-sh-settings__note"
        type="info"
        :closable="false"
        :title="t('admin.v2.secondhand.settings.note')"
      />

      <div v-if="phase === 'loading'" class="v2-sh-settings__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-settings__phase v2-sh-settings__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <h4>{{ t('admin.v2.secondhand.settings.hQuota') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhand.settings.freeListingQuota')">
            <el-input-number v-model="form.freeListingQuota" :min="0" :max="999" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhand.settings.freeQuotaHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.freeUnlimited')">
            <el-switch v-model="form.freeUnlimited" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.membershipTrigger')">
            <el-switch v-model="form.membershipTriggerEnabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhand.settings.membershipTriggerHint') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhand.settings.hPlans') }}</h4>
        <el-table :data="form.plans" size="small">
          <el-table-column :label="t('admin.v2.secondhand.settings.colPeriod')" width="140">
            <template #default="{ row }">
              <el-select v-model="row.planCode" size="small" style="width: 110px">
                <el-option v-for="code in PLAN_CODES" :key="code" :value="code" :label="PLAN_LABELS[code]" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhand.settings.colEnabled')" width="80">
            <template #default="{ row }">
              <el-switch v-model="row.enabled" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhand.settings.colPriceMinor')" width="160">
            <template #default="{ row }">
              <el-input-number v-model="row.priceAmountMinor" :min="1" :max="9999999" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhand.settings.colBonusQuota')" width="150">
            <template #default="{ row }">
              <el-input-number v-model="row.bonusQuota" :min="0" :max="999" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhand.settings.colDuration')" width="150">
            <template #default="{ row }">
              <el-input-number v-model="row.durationDays" :min="1" :max="3650" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="removePlan($index)">{{ t('admin.v2.secondhand.settings.remove') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small" :disabled="form.plans.length >= 4" @click="addPlan">
          {{ t('admin.v2.secondhand.settings.addPlan') }}
        </el-button>

        <h4>{{ t('admin.v2.secondhand.settings.hFees') }}</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  :title="t('admin.v2.secondhand.settings.feeNote')" />
        <el-form label-width="210px">
          <el-form-item :label="t('admin.v2.secondhand.settings.buyerFee')">
            <el-input-number v-model="form.feePolicy.buyerServiceFeeBps" :min="0" :max="10000" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.sellerFee')">
            <el-input-number v-model="form.feePolicy.sellerCommissionBps" :min="0" :max="10000" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.memberBuyerDiscount')">
            <el-input-number v-model="form.feePolicy.memberServiceFeeDiscountBps" :min="0" :max="10000" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhand.settings.memberBuyerDiscountHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.memberSellerDiscount')">
            <el-input-number v-model="form.feePolicy.memberCommissionDiscountBps" :min="0" :max="10000" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhand.settings.memberSellerDiscountHint') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhand.settings.hGraduation') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhand.settings.colEnabled')">
            <el-switch v-model="form.graduationEnabled" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.startTime')">
            <el-date-picker v-model="form.graduationStartsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.endTime')">
            <el-date-picker v-model="form.graduationEndsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.graduationQuota')">
            <el-input-number v-model="form.graduationQuota" :min="0" :max="999" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhand.settings.graduationQuotaHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.graduationUnlimited')">
            <el-switch v-model="form.graduationUnlimited" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.graduationTitle')">
            <el-input v-model="form.graduationTitle" maxlength="64" style="width: 320px" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.graduationAnnouncement')">
            <el-input v-model="form.graduationAnnouncement" type="textarea" maxlength="500" :rows="3" style="width: 480px" />
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhand.settings.hReview') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhand.settings.listingReview')">
            <el-switch v-model="form.reviewEnabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhand.settings.reviewHint') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhand.settings.hExpiry') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhand.settings.overQuotaStrategy')">
            <el-select v-model="form.overQuotaStrategy" style="width: 260px">
              <el-option value="KEEP_ALL" :label="t('admin.v2.secondhand.settings.strategyKeepAll')" />
              <el-option value="DELIST_OLDEST" :label="t('admin.v2.secondhand.settings.strategyDelistOldest')" />
            </el-select>
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhand.settings.strategyHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhand.settings.keepRecentN')">
            <el-input-number v-model="form.keepRecentN" :min="0" :max="99" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhand.settings.keepRecentHint') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhand.settings.hTemplates') }}</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  :title="t('admin.v2.secondhand.settings.templateNote')" />
        <el-table :data="form.templates" size="small">
          <el-table-column :label="t('admin.v2.secondhand.settings.colTemplateKey')" min-width="200">
            <template #default="{ row }">
              <el-input v-model="row.templateKey" size="small" maxlength="40" placeholder="secondhand.order.shipped" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhand.settings.colOverrideTitle')" min-width="220">
            <template #default="{ row }">
              <el-input v-model="row.title" size="small" maxlength="120" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhand.settings.colOverrideBody')" min-width="260">
            <template #default="{ row }">
              <el-input v-model="row.body" size="small" maxlength="300" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="form.templates.splice($index, 1)">{{ t('admin.v2.secondhand.settings.remove') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small" :disabled="form.templates.length >= 8"
                   @click="form.templates.push({ templateKey: 'secondhand.order.', title: '', body: '' })">
          {{ t('admin.v2.secondhand.settings.addOverride') }}
        </el-button>

        <h4>{{ t('admin.v2.secondhand.settings.hIm') }}</h4>
        <div class="v2-sh-settings__im-policy" role="status" :aria-label="t('admin.v2.secondhand.settings.imAriaLabel')">
          <el-tag type="info">{{ t('admin.v2.secondhand.settings.imRetain', { n: FIXED_IM_RETENTION.retentionDays }) }}</el-tag>
          <el-tag type="success">{{ t('admin.v2.secondhand.settings.imAutoDestroy') }}</el-tag>
          <el-tag type="warning">{{ t('admin.v2.secondhand.settings.imNoExport') }}</el-tag>
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhand.settings.imPolicyHint') }}</span>
        </div>

        <h4>{{ t('admin.v2.secondhand.settings.hSave') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhand.settings.reasonLabel')">
            <el-input v-model="reason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                      :placeholder="t('admin.v2.secondhand.settings.reasonPlaceholder')" />
          </el-form-item>
        </el-form>
        <div class="v2-sh-settings__actions">
          <el-button type="primary" :disabled="busy" @click="save">{{ t('admin.v2.secondhand.settings.save') }}</el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手闲置全局设置中心（GET/PUT /api/v2/admin/secondhand/settings）。
 * 乐观锁：保存带 expectedVersion（并发 409 时提示刷新）；每次成功保存版本 +1 并落操作审计，
 * 变更理由必填。会员周期/价格不在客户端写死——本页就是那个"配置"。
 *
 * i18n：模板文本/静态属性走 t()（admin.v2.secondhand.settings.* + admin.v2.common.*）；
 * 脚本侧动态提示（ElMessageBox）与域标签（PLAN_LABELS 等）沿用中文约定。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import { getSecondhandGlobalSettings, updateSecondhandGlobalSettings } from '@/v2/api/admin'
import type { SecondhandGlobalSettings, SecondhandGlobalSettingsUpdateRequest } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'

const { t } = useI18n()

/** 统一错误文案：信封 message 优先，兜底按错误类别。 */
function errorTextOf(cause: unknown, fallback: string): string {
  const presented = presentError(cause)
  return presented.text || fallback
}

type PlanRow = { planCode: string; enabled: boolean; priceAmountMinor: number; bonusQuota: number; durationDays: number }

const PLAN_CODES = ['MONTHLY', 'QUARTERLY', 'SEMESTER', 'YEARLY'] as const
const PLAN_LABELS: Record<string, string> = {
  MONTHLY: '月度', QUARTERLY: '季度', SEMESTER: '学期', YEARLY: '年度',
}

const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const version = ref(0)
const reason = ref('')

const FIXED_IM_RETENTION = Object.freeze({
  retentionDays: 90,
  destroyEnabled: true,
})

const form = ref({
  freeListingQuota: 4,
  freeUnlimited: false,
  membershipTriggerEnabled: true,
  plans: [] as PlanRow[],
  feePolicy: {
    buyerServiceFeeBps: 0,
    sellerCommissionBps: 0,
    memberServiceFeeDiscountBps: 0,
    memberCommissionDiscountBps: 0,
  },
  graduationEnabled: false,
  graduationStartsAt: '' as string | null,
  graduationEndsAt: '' as string | null,
  graduationQuota: 20,
  graduationUnlimited: false,
  graduationTitle: '',
  graduationAnnouncement: '',
  retentionDays: 90,
  destroyEnabled: true,
  reviewEnabled: false,
  overQuotaStrategy: 'KEEP_ALL',
  keepRecentN: 0,
  templates: [] as { templateKey: string; title: string; body?: string }[],
})

function applyView(view: SecondhandGlobalSettings): void {
  version.value = view.version
  form.value.freeListingQuota = view.quota.freeListingQuota
  form.value.freeUnlimited = view.quota.freeUnlimited
  form.value.membershipTriggerEnabled = view.quota.membershipTriggerEnabled
  form.value.plans = view.membership.plans.map((plan) => ({
    planCode: plan.planCode, enabled: plan.enabled, priceAmountMinor: plan.priceAmountMinor,
    bonusQuota: plan.bonusQuota, durationDays: plan.durationDays,
  }))
  form.value.feePolicy = { ...view.feePolicy }
  form.value.graduationEnabled = view.graduationSeason.enabled
  form.value.graduationStartsAt = view.graduationSeason.startsAt ?? null
  form.value.graduationEndsAt = view.graduationSeason.endsAt ?? null
  form.value.graduationQuota = view.graduationSeason.quota
  form.value.graduationUnlimited = view.graduationSeason.unlimited
  form.value.graduationTitle = view.graduationSeason.title
  form.value.graduationAnnouncement = view.graduationSeason.announcement
  form.value.retentionDays = FIXED_IM_RETENTION.retentionDays
  form.value.destroyEnabled = FIXED_IM_RETENTION.destroyEnabled
  form.value.reviewEnabled = view.moderation.reviewEnabled
  form.value.overQuotaStrategy = view.expiryHandling.overQuotaStrategy
  form.value.keepRecentN = view.expiryHandling.keepRecentN
  form.value.templates = (view.notificationTemplates ?? []).map((o) => ({ ...o }))
}

async function reload(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  try {
    applyView(await getSecondhandGlobalSettings())
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = errorTextOf(cause, '设置加载失败，请重试')
  }
}

function addPlan(): void {
  form.value.plans.push({ planCode: 'MONTHLY', enabled: true, priceAmountMinor: 800, bonusQuota: 10, durationDays: 30 })
}

function removePlan(index: number): void {
  form.value.plans.splice(index, 1)
}

async function save(): Promise<void> {
  if (busy.value) return
  if (reason.value.trim().length < 4) {
    await ElMessageBox.alert('请填写至少 4 个字的变更理由（随操作审计落库）。', '缺少变更理由')
    return
  }
  await ElMessageBox.confirm(
    `保存后配置版本将从 v${version.value} 变为 v${version.value + 1} 并立即生效；额度/收费口径的变更会直接影响学生发布与会员购买。确认保存？`,
    '确认变更', { type: 'warning' },
  )
  busy.value = true
  try {
    const body: SecondhandGlobalSettingsUpdateRequest = {
      expectedVersion: version.value,
      reason: reason.value.trim(),
      quota: {
        freeListingQuota: form.value.freeListingQuota,
        freeUnlimited: form.value.freeUnlimited,
        membershipTriggerEnabled: form.value.membershipTriggerEnabled,
      },
      membership: {
        plans: form.value.plans.map((plan) => ({
          planCode: plan.planCode as 'MONTHLY' | 'QUARTERLY' | 'SEMESTER' | 'YEARLY',
          enabled: plan.enabled,
          priceAmountMinor: plan.priceAmountMinor,
          currency: 'CNY',
          bonusQuota: plan.bonusQuota,
          durationDays: plan.durationDays,
        })),
      },
      feePolicy: { ...form.value.feePolicy },
      graduationSeason: {
        enabled: form.value.graduationEnabled,
        ...(form.value.graduationStartsAt ? { startsAt: form.value.graduationStartsAt } : {}),
        ...(form.value.graduationEndsAt ? { endsAt: form.value.graduationEndsAt } : {}),
        quota: form.value.graduationQuota,
        unlimited: form.value.graduationUnlimited,
        title: form.value.graduationTitle,
        announcement: form.value.graduationAnnouncement,
      },
      imRetention: { ...FIXED_IM_RETENTION },
      moderation: {
        reviewEnabled: form.value.reviewEnabled,
      },
      expiryHandling: {
        overQuotaStrategy: form.value.overQuotaStrategy as 'KEEP_ALL' | 'DELIST_OLDEST',
        keepRecentN: form.value.keepRecentN,
      },
      notificationTemplates: form.value.templates,
    }
    applyView(await updateSecondhandGlobalSettings(body))
    reason.value = ''
    await ElMessageBox.alert(`已保存，当前版本 v${version.value}。`, '保存成功')
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, '保存失败，请重试'), '保存失败')
  } finally {
    busy.value = false
  }
}

onMounted(() => { void reload() })

defineExpose({ phase, errorText, version, form, reason, reload, save, addPlan, removePlan })
</script>

<style scoped>
.v2-sh-settings__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.v2-sh-settings__title {
  font-weight: 600;
}
.v2-sh-settings__version {
  margin-right: 12px;
}
.v2-sh-settings__note {
  margin-bottom: 16px;
}
.v2-sh-settings__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-settings__phase--error {
  color: #c0392b;
}
.v2-sh-settings__im-policy {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  min-height: 32px;
}
.v2-sh-settings__hint {
  margin-left: 12px;
  color: #888;
  font-size: 12px;
}
.v2-sh-settings__add {
  margin-top: 8px;
}
.v2-sh-settings__actions {
  margin-top: 8px;
}
</style>
