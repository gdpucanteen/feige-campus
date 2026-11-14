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
        <el-form label-width="208px">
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
          <el-table-column :label="t('admin.v2.secondhandSettings.colPriceMinor')" width="160" align="right">
            <template #default="{ row }">
              <el-input-number v-model="row.priceAmountMinor" :min="1" :max="9999999" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colBonusQuota')" width="150">
            <template #default="{ row }">
              <el-input-number v-model="row.bonusQuota" :min="0" :max="999" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colDurationDays')" width="150" align="right">
            <template #default="{ row }">
              <el-input-number v-model="row.durationDays" :min="1" :max="3650" size="small" />
            </template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="90">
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
        <el-form label-width="208px">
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
        <el-form label-width="208px">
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
        <el-form label-width="208px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelReviewEnabled')">
            <el-switch v-model="form.reviewEnabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintReviewEnabled') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.expiryTitle') }}</h4>
        <el-form label-width="208px">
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
        <div class="v2-sh-settings__hint v2-sh-settings__template-hint">
          {{ t('admin.v2.secondhandSettings.templateKeyHint') }}
        </div>
        <el-table :data="form.templates" size="small">
          <el-table-column :label="t('admin.v2.secondhandSettings.colTemplateKey')" min-width="240">
            <template #default="{ row, $index }">
              <el-select v-model="row.templateKey" size="small" filterable style="width: 100%"
                         :placeholder="t('admin.v2.secondhandSettings.colTemplateKey')">
                <el-option
                  v-for="key in TEMPLATE_KEYS"
                  :key="key"
                  :value="key"
                  :label="`${t(TEMPLATE_LABELS[key])}（${key}）`"
                  :disabled="templateKeyTaken(key, $index)"
                />
              </el-select>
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
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="form.templates.splice($index, 1)">{{ t('admin.v2.secondhandSettings.deleteBtn') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small" :disabled="form.templates.length >= 8"
                   @click="addTemplate">
          {{ t('admin.v2.secondhandSettings.addTemplate') }}
        </el-button>

        <h4>{{ t('admin.v2.secondhandSettings.imTitle') }}</h4>
        <div class="v2-sh-settings__im-policy" :aria-label="t('admin.v2.secondhandSettings.imPolicyAria')">
          <el-form label-width="208px">
            <el-form-item :label="t('admin.v2.secondhandSettings.imRetentionLabel')">
              <el-input-number v-model="form.retentionDays" :min="IM_RETENTION_MIN" :max="IM_RETENTION_MAX"
                               :step="1" class="v2-sh-settings__days" />
              <span class="v2-sh-settings__unit">{{ t('admin.v2.secondhandSettings.imRetentionUnit') }}</span>
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.imRetentionHint') }}</span>
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.imDestroyLabel')">
              <el-switch v-model="form.destroyEnabled" />
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.imDestroyHint') }}</span>
            </el-form-item>
          </el-form>
          <el-alert v-if="!form.destroyEnabled" type="warning" :closable="false" show-icon
                    :title="t('admin.v2.secondhandSettings.imDestroyOffWarning')" />
          <el-tag type="warning">{{ t('admin.v2.secondhandSettings.tagNoExport') }}</el-tag>
        </div>

        <h4>{{ t('admin.v2.secondhandSettings.saveTitle') }}</h4>
        <el-form label-width="208px">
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

    <el-card>
      <template #header>
        <div class="v2-sh-settings__head">
          <h3>{{ t('admin.v2.secondhandSettings.payoutHoldTitle') }}</h3>
          <el-tag v-if="!holdConfigured && !holdLoadFailed" type="info">
            {{ t('admin.v2.secondhandSettings.payoutHoldDefaultTag') }}
          </el-tag>
        </div>
      </template>
      <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                :title="t('admin.v2.secondhandSettings.payoutHoldNote')" />
      <!-- 读失败时页面上的默认值可能不是线上生效值：卡内显式告警，别让"系统默认"标签冒充现状 -->
      <el-alert v-if="holdLoadFailed" class="v2-sh-settings__note v2-sh-settings__load-warning"
                type="warning" :closable="false"
                :title="t('admin.v2.secondhandSettings.payoutHoldLoadFailed')" />
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.secondhandSettings.labelHoldDays')">
          <el-input-number v-model="holdDays" :min="0" :max="30" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintHoldDays') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
          <el-input v-model="holdReason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                    :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <div class="v2-sh-settings__actions">
        <el-button type="primary" :disabled="holdBusy" @click="saveHold">
          {{ t('admin.v2.secondhandSettings.saveBtn') }}
        </el-button>
      </div>
    </el-card>

    <el-card>
      <template #header>
        <div class="v2-sh-settings__head">
          <h3>{{ t('admin.v2.secondhandSettings.tradeTimingTitle') }}</h3>
          <el-tag v-if="!timingConfigured && !timingLoadFailed" type="info">
            {{ t('admin.v2.secondhandSettings.tradeTimingDefaultTag') }}
          </el-tag>
        </div>
      </template>
      <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                :title="t('admin.v2.secondhandSettings.tradeTimingNote')" />
      <!-- 同上：读不到时不能靠默认 24/2 冒充"默认配置" -->
      <el-alert v-if="timingLoadFailed" class="v2-sh-settings__note v2-sh-settings__load-warning"
                type="warning" :closable="false"
                :title="t('admin.v2.secondhandSettings.tradeTimingLoadFailed')" />
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.secondhandSettings.labelOfferTtlHours')">
          <el-input-number v-model="offerTtlHours" :min="1" :max="72" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintOfferTtlHours') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelAcceptedTtlHours')">
          <el-input-number v-model="acceptedTtlHours" :min="1" :max="24" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintAcceptedTtlHours') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
          <el-input v-model="timingReason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                    :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <div class="v2-sh-settings__actions">
        <el-button type="primary" :disabled="timingBusy" @click="saveTiming">
          {{ t('admin.v2.secondhandSettings.saveBtn') }}
        </el-button>
      </div>
    </el-card>

    <el-card>
      <template #header>
        <div class="v2-sh-settings__head">
          <h3>{{ t('admin.v2.secondhandSettings.tradeNodesTitle') }}</h3>
          <el-tag v-if="!nodeConfigured && !nodeLoadFailed" type="info">
            {{ t('admin.v2.secondhandSettings.tradeNodesDefaultTag') }}
          </el-tag>
        </div>
      </template>
      <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                :title="t('admin.v2.secondhandSettings.tradeNodesNote')" />
      <!-- 同议价时限：读不到时不能靠默认 7/48 冒充"默认配置" -->
      <el-alert v-if="nodeLoadFailed" class="v2-sh-settings__note v2-sh-settings__load-warning"
                type="warning" :closable="false"
                :title="t('admin.v2.secondhandSettings.tradeNodesLoadFailed')" />
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.secondhandSettings.labelAutoReleaseGraceDays')">
          <el-input-number v-model="autoReleaseGraceDays" :min="1" :max="30" />
          <span class="v2-sh-settings__hint">
            {{ t('admin.v2.secondhandSettings.hintAutoReleaseGraceDays') }}
          </span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelEvidenceHours')">
          <el-input-number v-model="evidenceHours" :min="1" :max="168" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintEvidenceHours') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
          <el-input v-model="nodeReason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                    :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <div class="v2-sh-settings__actions">
        <el-button type="primary" :disabled="nodeBusy" @click="saveNodes">
          {{ t('admin.v2.secondhandSettings.saveBtn') }}
        </el-button>
      </div>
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
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getSecondhandGlobalSettings, getSecondhandPayoutHoldSettings, getSecondhandTradeNodes,
  getSecondhandTradeTiming, updateSecondhandGlobalSettings, updateSecondhandPayoutHoldSettings,
  updateSecondhandTradeNodes, updateSecondhandTradeTiming,
} from '@/v2/api/admin'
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

/**
 * 通知模板键清单：与后端 {@code SecondhandNotificationKeys}（17 个真实会发送的二手模板）同源。
 * 以前这里是自由输入框——填错一个字符也能保存成功，但发送侧永远匹配不到，覆盖静默失效。
 * 现在只能从清单里选；服务端也会对未知键 400（双方各一道，防止绕过页面直接用 API）。
 */
const TEMPLATE_KEYS = [
  'secondhand.order.created', 'secondhand.order.paid', 'secondhand.order.shipped',
  'secondhand.order.completed', 'secondhand.order.closed',
  'secondhand.price.dropped', 'secondhand.want.price_dropped',
  'secondhand.refund.requested', 'secondhand.refund.approved', 'secondhand.refund.rejected',
  'secondhand.refund.withdrawn', 'secondhand.refund.final',
  'secondhand.escrow.released', 'secondhand.escrow.failed',
  'secondhand.arbitration.filed', 'secondhand.arbitration.ruled', 'secondhand.arbitration.executed',
] as const

const TEMPLATE_LABELS: Record<string, string> = {
  'secondhand.order.created': 'admin.v2.secondhandSettings.tplOrderCreated',
  'secondhand.order.paid': 'admin.v2.secondhandSettings.tplOrderPaid',
  'secondhand.order.shipped': 'admin.v2.secondhandSettings.tplOrderShipped',
  'secondhand.order.completed': 'admin.v2.secondhandSettings.tplOrderCompleted',
  'secondhand.order.closed': 'admin.v2.secondhandSettings.tplOrderClosed',
  'secondhand.price.dropped': 'admin.v2.secondhandSettings.tplPriceDropped',
  'secondhand.want.price_dropped': 'admin.v2.secondhandSettings.tplWantPriceDropped',
  'secondhand.refund.requested': 'admin.v2.secondhandSettings.tplRefundRequested',
  'secondhand.refund.approved': 'admin.v2.secondhandSettings.tplRefundApproved',
  'secondhand.refund.rejected': 'admin.v2.secondhandSettings.tplRefundRejected',
  'secondhand.refund.withdrawn': 'admin.v2.secondhandSettings.tplRefundWithdrawn',
  'secondhand.refund.final': 'admin.v2.secondhandSettings.tplRefundFinal',
  'secondhand.escrow.released': 'admin.v2.secondhandSettings.tplEscrowReleased',
  'secondhand.escrow.failed': 'admin.v2.secondhandSettings.tplEscrowFailed',
  'secondhand.arbitration.filed': 'admin.v2.secondhandSettings.tplArbitrationFiled',
  'secondhand.arbitration.ruled': 'admin.v2.secondhandSettings.tplArbitrationRuled',
  'secondhand.arbitration.executed': 'admin.v2.secondhandSettings.tplArbitrationExecuted',
}

const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const version = ref(0)
const reason = ref('')

/** 售后冻结天数（V173）：运营自己配，0 = 关闭冻结；configured=false 表示现在显示的是系统默认 1 天。 */
const holdDays = ref(1)
const holdConfigured = ref(false)
/** 同 timingLoadFailed：冻结天数读失败时不能挂着"系统默认"标签骗人。 */
const holdLoadFailed = ref(false)
const holdReason = ref('')
const holdBusy = ref(false)

/** 议价时限（V182）：还价有效期与接受后下单窗口，两个都是小时数。 */
const offerTtlHours = ref(24)
const acceptedTtlHours = ref(2)
const timingConfigured = ref(false)
/** 读失败标记：页面上显示的数字这时只是代码默认值，不是线上生效值，必须显式说明。 */
const timingLoadFailed = ref(false)
const timingReason = ref('')
const timingBusy = ref(false)

/** 交易节点时限（V183）：兜底放款等待（天）与仲裁举证窗（小时）。 */
const autoReleaseGraceDays = ref(7)
const evidenceHours = ref(48)
const nodeConfigured = ref(false)
/** 读失败标记：这时页面数字只是代码默认值，不是线上生效值。 */
const nodeLoadFailed = ref(false)
const nodeReason = ref('')
const nodeBusy = ref(false)


/**
 * IM 保留天数的可配置边界：与契约（1~365）和服务端领域校验同源。
 * 页面不做"取整到 90"的隐藏动作——管理员填多少就发多少，服务端按该校当前值算销毁 cutoff。
 */
const IM_RETENTION_MIN = 1
const IM_RETENTION_MAX = 365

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
  form.value.retentionDays = view.imRetention.retentionDays
  form.value.destroyEnabled = view.imRetention.destroyEnabled
  form.value.reviewEnabled = view.moderation.reviewEnabled
  form.value.overQuotaStrategy = view.expiryHandling.overQuotaStrategy
  form.value.keepRecentN = view.expiryHandling.keepRecentN
  form.value.templates = (view.notificationTemplates ?? []).map((o) => ({ ...o }))
}

async function reload(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  holdLoadFailed.value = false
  timingLoadFailed.value = false
  nodeLoadFailed.value = false
  try {
    applyView(await getSecondhandGlobalSettings())
    await loadHold()
    await loadTiming()
    await loadNodes()
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = errorTextOf(cause, t('admin.v2.secondhandSettings.loadFailed'))
  }
}

/** 读售后冻结天数：读失败不改默认值（fail-closed：读不到就保持"未配置"，保存时服务端再校验）。 */
async function loadHold(): Promise<void> {
  try {
    const hold = await getSecondhandPayoutHoldSettings()
    holdDays.value = hold.holdDays
    holdConfigured.value = hold.configured
    holdLoadFailed.value = false
  } catch {
    // 不把错误塞进页面级 errorText（那只在 phase=error 时渲染），改用卡内告警
    holdConfigured.value = false
    holdLoadFailed.value = true
  }
}

/** 保存售后冻结天数：理由必填（与服务端同门槛 4 字），只影响之后确认收货的单。 */
async function saveHold(): Promise<void> {
  if (holdBusy.value) return
  if (holdReason.value.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'),
      t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  const days = holdDays.value
  if (!Number.isInteger(days) || days < 0 || days > 30) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.holdDaysInvalid'),
      t('admin.v2.secondhandSettings.holdDaysInvalidTitle'))
    return
  }
  holdBusy.value = true
  try {
    const saved = await updateSecondhandPayoutHoldSettings({ holdDays: days, reason: holdReason.value.trim() })
    holdDays.value = saved.holdDays
    holdConfigured.value = saved.configured
    holdReason.value = ''
    ElMessage.success(t('admin.v2.secondhandSettings.payoutHoldSaved'))
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.payoutHoldSaveFailed')),
      t('admin.v2.secondhandSettings.payoutHoldSaveFailedTitle'))
  } finally {
    holdBusy.value = false
  }
}

/** 读议价时限：读失败不改默认值（fail-closed：读不到就保持"未配置"，保存时服务端再校验）。 */
async function loadTiming(): Promise<void> {
  try {
    const timing = await getSecondhandTradeTiming()
    offerTtlHours.value = timing.offerTtlHours
    acceptedTtlHours.value = timing.acceptedTtlHours
    timingConfigured.value = timing.configured
    timingLoadFailed.value = false
  } catch {
    timingConfigured.value = false
    timingLoadFailed.value = true
  }
}

/** 保存议价时限：理由必填（与服务端同门槛 4 字），只影响之后发出的报价。 */
async function saveTiming(): Promise<void> {
  if (timingBusy.value) return
  if (timingReason.value.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'),
      t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  const offerHours = offerTtlHours.value
  const acceptedHours = acceptedTtlHours.value
  if (!Number.isInteger(offerHours) || offerHours < 1 || offerHours > 72
      || !Number.isInteger(acceptedHours) || acceptedHours < 1 || acceptedHours > 24) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.tradeTimingInvalid'),
      t('admin.v2.secondhandSettings.tradeTimingInvalidTitle'))
    return
  }
  timingBusy.value = true
  try {
    const saved = await updateSecondhandTradeTiming({
      offerTtlHours: offerHours, acceptedTtlHours: acceptedHours, reason: timingReason.value.trim(),
    })
    offerTtlHours.value = saved.offerTtlHours
    acceptedTtlHours.value = saved.acceptedTtlHours
    timingConfigured.value = saved.configured
    timingReason.value = ''
    ElMessage.success(t('admin.v2.secondhandSettings.tradeTimingSaved'))
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.tradeTimingSaveFailed')),
      t('admin.v2.secondhandSettings.tradeTimingSaveFailedTitle'))
  } finally {
    timingBusy.value = false
  }
}

/** 读交易节点时限：读失败不改默认值（fail-closed：读不到就保持"未配置"，保存时服务端再校验）。 */
async function loadNodes(): Promise<void> {
  try {
    const nodes = await getSecondhandTradeNodes()
    autoReleaseGraceDays.value = nodes.autoReleaseGraceDays
    evidenceHours.value = nodes.evidenceHours
    nodeConfigured.value = nodes.configured
    nodeLoadFailed.value = false
  } catch {
    nodeConfigured.value = false
    nodeLoadFailed.value = true
  }
}

/** 保存交易节点时限：理由必填（与服务端同门槛 4 字）；只影响之后到期的判定与新立案件。 */
async function saveNodes(): Promise<void> {
  if (nodeBusy.value) return
  if (nodeReason.value.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'),
      t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  const graceDays = autoReleaseGraceDays.value
  const hours = evidenceHours.value
  if (!Number.isInteger(graceDays) || graceDays < 1 || graceDays > 30
      || !Number.isInteger(hours) || hours < 1 || hours > 168) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.tradeNodesInvalid'),
      t('admin.v2.secondhandSettings.tradeNodesInvalidTitle'))
    return
  }
  nodeBusy.value = true
  try {
    const saved = await updateSecondhandTradeNodes({
      autoReleaseGraceDays: graceDays, evidenceHours: hours, reason: nodeReason.value.trim(),
    })
    autoReleaseGraceDays.value = saved.autoReleaseGraceDays
    evidenceHours.value = saved.evidenceHours
    nodeConfigured.value = saved.configured
    nodeReason.value = ''
    ElMessage.success(t('admin.v2.secondhandSettings.tradeNodesSaved'))
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.tradeNodesSaveFailed')),
      t('admin.v2.secondhandSettings.tradeNodesSaveFailedTitle'))
  } finally {
    nodeBusy.value = false
  }
}

function addPlan(): void {
  form.value.plans.push({ planCode: 'MONTHLY', enabled: true, priceAmountMinor: 800, bonusQuota: 10, durationDays: 30 })
}

function removePlan(index: number): void {
  form.value.plans.splice(index, 1)
}

/** 该键是否已被别的行占用：下拉里置灰，避免选到重复键（服务端也会拒）。 */
function templateKeyTaken(key: string, index: number): boolean {
  return form.value.templates.some((row, i) => i !== index && row.templateKey === key)
}

/** 新增覆盖默认落在第一个还没用过的真实模板键上，而不是过去那个永远匹配不到的 `secondhand.order.`。 */
function addTemplate(): void {
  const unused = TEMPLATE_KEYS.find((key) => !form.value.templates.some((row) => row.templateKey === key))
  form.value.templates.push({ templateKey: unused ?? TEMPLATE_KEYS[0], title: '', body: '' })
}

async function save(): Promise<void> {
  if (busy.value) return
  if (reason.value.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'), t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  const days = form.value.retentionDays
  if (!Number.isInteger(days) || days < IM_RETENTION_MIN || days > IM_RETENTION_MAX) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.imRetentionInvalid', { min: IM_RETENTION_MIN, max: IM_RETENTION_MAX }),
      t('admin.v2.secondhandSettings.imRetentionInvalidTitle'))
    return
  }
  // 模板键必须在真实发送清单里，否则保存成功也不会被任何通知读到——本地先拦，服务端再拦一道。
  const unknownKeys = form.value.templates
    .map((row) => row.templateKey)
    .filter((key) => !(TEMPLATE_KEYS as readonly string[]).includes(key))
  if (unknownKeys.length > 0) {
    await ElMessageBox.alert(
      t('admin.v2.secondhandSettings.templateKeyUnknown', { keys: unknownKeys.join('、') }),
      t('admin.v2.secondhandSettings.templateKeyUnknownTitle'))
    return
  }
  // 关掉"到期销毁"是明确的合规决定，不是顺手一点的开关：二次确认把后果讲清楚再落库。
  if (!form.value.destroyEnabled) {
    const acknowledged = await ElMessageBox.confirm(
      t('admin.v2.secondhandSettings.imDestroyOffConfirm'), t('admin.v2.secondhandSettings.imDestroyOffConfirmTitle'),
      { type: 'warning' },
    ).then(() => true).catch(() => false)
    if (!acknowledged) return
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
      imRetention: { retentionDays: days, destroyEnabled: form.value.destroyEnabled },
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

defineExpose({ phase, errorText, version, form, reason, reload, save, addPlan, removePlan, addTemplate,
  templateKeyTaken, holdDays, holdConfigured, holdLoadFailed, holdReason, saveHold,
  offerTtlHours, acceptedTtlHours, timingConfigured, timingLoadFailed, timingReason, saveTiming,
  autoReleaseGraceDays, evidenceHours, nodeConfigured, nodeLoadFailed, nodeReason, saveNodes })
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
  color: var(--feige-danger-text);
}
.v2-sh-settings__im-policy {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
}
.v2-sh-settings__days {
  width: 140px;
}
.v2-sh-settings__unit {
  margin-left: 8px;
  color: var(--feige-text-secondary);
}
.v2-sh-settings__hint {
  margin-left: 12px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-sh-settings__template-hint {
  margin: 0 0 8px;
}
.v2-sh-settings__add {
  margin-top: 8px;
}
.v2-sh-settings__actions {
  margin-top: 8px;
}
</style>
