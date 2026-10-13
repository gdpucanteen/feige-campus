<template>
  <div class="v2-sh-settings">
    <el-card>
      <template #header>
        <div class="v2-sh-settings__bar">
          <span class="v2-sh-settings__title">{{ t('admin.v2.secondhandSettings.title') }}</span>
          <div>
            <el-tag class="v2-sh-settings__version">{{ t('admin.v2.secondhandSettings.currentVersion', { version }) }}</el-tag>
            <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
          </div>
        </div>
      </template>

      <el-alert
        class="v2-sh-settings__note"
        type="info"
        :closable="false"
        :title="t('admin.v2.secondhandSettings.note')"
      />

      <div v-if="phase === 'loading'" class="v2-sh-settings__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-settings__phase v2-sh-settings__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <h4>{{ t('admin.v2.secondhandSettings.quotaTitle') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelFreeQuota')">
            <el-input-number v-model="form.freeListingQuota" :min="0" :max="999" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintFreeQuota') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelFreeUnlimited')">
            <el-switch v-model="form.freeUnlimited" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMembershipTrigger')">
            <el-switch v-model="form.membershipTriggerEnabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintMembershipTrigger') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.membershipTitle') }}</h4>
        <el-table :data="form.plans" size="small">
          <el-table-column :label="t('admin.v2.secondhandSettings.colPlan')" width="140">
            <template #default="{ row }">
              <el-select v-model="row.planCode" size="small" style="width: 110px">
                <el-option v-for="code in PLAN_CODES" :key="code" :value="code" :label="t(PLAN_LABELS[code])" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.enabled')" width="80">
            <template #default="{ row }">
              <el-switch v-model="row.enabled" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colPriceMinor')" width="160">
            <template #default="{ row }">
              <el-input-number v-model="row.priceAmountMinor" :min="1" :max="9999999" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colBonusQuota')" width="150">
            <template #default="{ row }">
              <el-input-number v-model="row.bonusQuota" :min="0" :max="999" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colDurationDays')" width="150">
            <template #default="{ row }">
              <el-input-number v-model="row.durationDays" :min="1" :max="3650" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="removePlan($index)">{{ t('admin.v2.secondhandSettings.deleteBtn') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small" :disabled="form.plans.length >= 4" @click="addPlan">
          {{ t('admin.v2.secondhandSettings.addPlan') }}
        </el-button>

        <h4>{{ t('admin.v2.secondhandSettings.feeTitle') }}</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  :title="t('admin.v2.secondhandSettings.feeNote')" />
        <el-form label-width="210px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelBuyerServiceFee')">
            <el-input-number v-model="form.feePolicy.buyerServiceFeeBps" :min="0" :max="10000" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelSellerCommission')">
            <el-input-number v-model="form.feePolicy.sellerCommissionBps" :min="0" :max="10000" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMemberServiceFeeDiscount')">
            <el-input-number v-model="form.feePolicy.memberServiceFeeDiscountBps" :min="0" :max="10000" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintMemberServiceFee') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMemberCommissionDiscount')">
            <el-input-number v-model="form.feePolicy.memberCommissionDiscountBps" :min="0" :max="10000" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintMemberCommission') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.graduationTitle') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhandSettings.enabled')">
            <el-switch v-model="form.graduationEnabled" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelStartsAt')">
            <el-date-picker v-model="form.graduationStartsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelEndsAt')">
            <el-date-picker v-model="form.graduationEndsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelGraduationQuota')">
            <el-input-number v-model="form.graduationQuota" :min="0" :max="999" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintGraduationQuota') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelGraduationUnlimited')">
            <el-switch v-model="form.graduationUnlimited" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelGraduationTitle')">
            <el-input v-model="form.graduationTitle" maxlength="64" style="width: 320px" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelGraduationAnnouncement')">
            <el-input v-model="form.graduationAnnouncement" type="textarea" maxlength="500" :rows="3" style="width: 480px" />
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.reviewTitle') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelReviewEnabled')">
            <el-switch v-model="form.reviewEnabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintReviewEnabled') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.expiryTitle') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelOverQuotaStrategy')">
            <el-select v-model="form.overQuotaStrategy" style="width: 260px">
              <el-option value="KEEP_ALL" :label="t('admin.v2.secondhandSettings.strategyKeepAll')" />
              <el-option value="DELIST_OLDEST" :label="t('admin.v2.secondhandSettings.strategyDelistOldest')" />
            </el-select>
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintOverQuotaStrategy') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelKeepRecentN')">
            <el-input-number v-model="form.keepRecentN" :min="0" :max="99" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintKeepRecentN') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.templateTitle') }}</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  :title="t('admin.v2.secondhandSettings.templateNote')" />
        <el-table :data="form.templates" size="small">
          <el-table-column :label="t('admin.v2.secondhandSettings.colTemplateKey')" min-width="200">
            <template #default="{ row }">
              <el-input v-model="row.templateKey" size="small" maxlength="40" placeholder="secondhand.order.shipped" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colOverrideTitle')" min-width="220">
            <template #default="{ row }">
              <el-input v-model="row.title" size="small" maxlength="120" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colOverrideBody')" min-width="260">
            <template #default="{ row }">
              <el-input v-model="row.body" size="small" maxlength="300" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="form.templates.splice($index, 1)">{{ t('admin.v2.secondhandSettings.deleteBtn') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small" :disabled="form.templates.length >= 8"
                   @click="form.templates.push({ templateKey: 'secondhand.order.', title: '', body: '' })">
          {{ t('admin.v2.secondhandSettings.addTemplate') }}
        </el-button>

        <h4>{{ t('admin.v2.secondhandSettings.imTitle') }}</h4>
        <div class="v2-sh-settings__im-policy" role="status" :aria-label="t('admin.v2.secondhandSettings.imPolicyAria')">
          <el-tag type="info">{{ t('admin.v2.secondhandSettings.tagRetention') }}</el-tag>
          <el-tag type="success">{{ t('admin.v2.secondhandSettings.tagDestroy') }}</el-tag>
          <el-tag type="warning">{{ t('admin.v2.secondhandSettings.tagNoExport') }}</el-tag>
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.imPolicyHint') }}</span>
        </div>

        <h4>{{ t('admin.v2.secondhandSettings.saveTitle') }}</h4>
        <el-form label-width="190px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
            <el-input v-model="reason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                      :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
          </el-form-item>
        </el-form>
        <div class="v2-sh-settings__actions">
          <el-button type="primary" :disabled="busy" @click="save">{{ t('admin.v2.secondhandSettings.saveBtn') }}</el-button>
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
  MONTHLY: 'admin.v2.secondhandSettings.planMonthly', QUARTERLY: 'admin.v2.secondhandSettings.planQuarterly', SEMESTER: 'admin.v2.secondhandSettings.planSemester', YEARLY: 'admin.v2.secondhandSettings.planYearly',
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
    errorText.value = errorTextOf(cause, t('admin.v2.secondhandSettings.loadFailed'))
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
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'), t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  // 取消必须走 .catch(() => false)：裸 await 的话 ElMessageBox 取消即 reject，
  // 成为一个未处理的 Promise 拒绝（本仓范式见 security/roles 两页与 errand 的 boxConfirm）。
  const confirmed = await ElMessageBox.confirm(
    t('admin.v2.secondhandSettings.saveConfirm', { current: version.value, next: version.value + 1 }),
    t('admin.v2.secondhandSettings.saveConfirmTitle'), { type: 'warning' },
  ).then(() => true).catch(() => false)
  if (!confirmed) return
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
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.savedToast', { version: version.value }), t('admin.v2.secondhandSettings.savedTitle'))
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.saveFailedToast')), t('admin.v2.secondhandSettings.saveFailedTitle'))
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
