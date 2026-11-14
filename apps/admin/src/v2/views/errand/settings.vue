<template>
  <div class="v2-errand-config">
    <el-card>
      <template #header>
        <div class="v2-errand-config__bar">
          <span class="v2-errand-config__title">{{ t('admin.v2.errandConfig.title') }}</span>
          <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-errand-config__note">
        {{ t('admin.v2.errandConfig.note') }}
      </p>
      <p class="v2-errand-config__note">
        {{ t('admin.v2.errandConfig.effectTimingNote') }}
      </p>

      <div v-if="phase === 'loading'" class="v2-errand-config__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-errand-config__phase v2-errand-config__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <h4>{{ t('admin.v2.errandConfig.publishedTitle') }}</h4>
        <el-descriptions v-if="published" :column="3" border>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descVersion')">v{{ published.version }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descPublishedAt')">{{ published.publishedAt || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descChecksum')">{{ published.checksum || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descPickupEvidence')">
            {{ evidenceText(published.payload.pickupEvidenceReq, published.payload.pickupEvidenceMin,
              published.payload.pickupEvidenceMax) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descDeliveryEvidence')">
            {{ evidenceText(published.payload.deliveryEvidenceReq, published.payload.deliveryEvidenceMin,
              published.payload.deliveryEvidenceMax) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descPhoneWindow')">
            {{ published.payload.phoneVisibleMinutes }} {{ t('admin.v2.errandConfig.unitMinutes') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descAutoComplete')">{{ published.payload.autoCompleteHours }} {{ t('admin.v2.errandConfig.unitHours') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descReceiptMaxAttempts')">
            {{ published.payload.receiptCodeMaxAttempts }} {{ t('admin.v2.errandConfig.unitTimes') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descPostSaleWindow')">{{ published.payload.postSaleWindowDays }} {{ t('admin.v2.errandConfig.unitDays') }}
            {{ t('admin.v2.errandConfig.evidenceRetentionInline', { n: published.payload.evidenceRetentionDays }) }}
            {{ published.payload.riskExempt ? t('admin.v2.errandConfig.riskExemptYes') : t('admin.v2.errandConfig.riskExemptNo') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descFeeBounds')">
            {{ t('admin.v2.errandConfig.feeBoundsInline', {
              minYuan: (published.payload.minFeeMinor / 100).toFixed(2),
              maxYuan: (published.payload.maxFeeMinor / 100).toFixed(2) }) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descQuote')">
            {{ t('admin.v2.errandConfig.quoteInline', {
              baseYuan: (published.payload.quoteBaseFeeMinor / 100).toFixed(2),
              perKmYuan: (published.payload.quotePerKmFeeMinor / 100).toFixed(2) }) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descWindows')">
            {{ t('admin.v2.errandConfig.windowsInline', {
              accept: published.payload.acceptWindowMinutes,
              pickup: published.payload.pickupWindowMinutes,
              delivery: published.payload.deliveryWindowMinutes }) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descCommission')">
            {{ t('admin.v2.errandConfig.commissionInline', { pct: bpsPercent(published.payload.platformCommissionBps) }) }}
            {{ published.payload.riderDefaultEnabled
              ? t('admin.v2.errandConfig.riderDefaultInline', { pct: bpsPercent(published.payload.riderDefaultBps) })
              : t('admin.v2.errandConfig.riderDefaultOff') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descRiderLimits')">
            {{ t('admin.v2.errandConfig.riderLimitsInline', {
              quota: published.payload.riderDailyQuota, meters: published.payload.riderMaxDistanceMeters }) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descReceiptOps')">
            {{ t('admin.v2.errandConfig.receiptOpsInline', {
              lock: published.payload.receiptCodeLockMinutes,
              cooldown: published.payload.receiptRegenerateCooldownSeconds }) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descLocationOps')">
            {{ t('admin.v2.errandConfig.locationOpsInline', {
              stale: published.payload.locationStaleMinutes, jump: published.payload.locationJumpMeters }) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errandConfig.descLimits')">
            {{ published.payload.urgeMaxPerOrder > 0
              ? t('admin.v2.errandConfig.urgeLimitInline', { n: published.payload.urgeMaxPerOrder })
              : t('admin.v2.errandConfig.urgeUnlimited') }}
            {{ published.payload.itemValueCeilingMinor > 0
              ? t('admin.v2.errandConfig.itemValueInline', { yuan: (published.payload.itemValueCeilingMinor / 100).toFixed(0) })
              : t('admin.v2.errandConfig.itemValueClosed') }}
          </el-descriptions-item>
        </el-descriptions>
        <el-empty v-else :description="t('admin.v2.errandConfig.noPublished')" />

        <h4>{{ t('admin.v2.errandConfig.scheduledTitle') }}</h4>
        <el-table v-if="scheduled.length" :data="scheduled">
          <el-table-column :label="t('admin.v2.errandConfig.colVersion')" width="80">
            <template #default="{ row }">v{{ row.version }}</template>
          </el-table-column>
          <el-table-column prop="changeReason" :label="t('admin.v2.errandConfig.colChangeReason')" min-width="180" />
          <el-table-column :label="t('admin.v2.errandConfig.colEffectiveAt')" min-width="160">
            <template #default="{ row }">{{ row.effectiveAt || '—' }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="120">
            <template #default="{ row }">
              <el-button size="small" @click="cancelScheduled(row as ConfigView)">{{ t('admin.v2.errandConfig.cancelScheduled') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else :description="t('admin.v2.errandConfig.noScheduled')" />

        <h4>{{ t('admin.v2.errandConfig.draftsTitle') }}</h4>
        <el-table v-if="drafts.length" :data="drafts">
          <el-table-column :label="t('admin.v2.errandConfig.colVersion')" width="80">
            <template #default>{{ t('admin.v2.errandConfig.draftBadge') }}</template>
          </el-table-column>
          <el-table-column prop="changeReason" :label="t('admin.v2.errandConfig.colChangeReason')" min-width="180" />
          <el-table-column :label="t('admin.v2.errandConfig.colCreatedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="120">
            <template #default="{ row }">
              <el-button size="small" type="primary" @click="openPublish(row as ConfigView)">{{ t('admin.v2.errandConfig.publish') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else :description="t('admin.v2.errandConfig.noDrafts')" />

        <h4>{{ t('admin.v2.errandConfig.historyTitle') }}</h4>
        <el-table v-if="history.length" :data="history">
          <el-table-column :label="t('admin.v2.errandConfig.colVersion')" width="80">
            <template #default="{ row }">v{{ row.version }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="110">
            <template #default="{ row }">
              <el-tag :type="row.status === 'PUBLISHED' ? 'success' : 'info'">{{ configStatusText(row.status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="changeReason" :label="t('admin.v2.errandConfig.colChangeReason')" min-width="180" />
          <el-table-column :label="t('admin.v2.errandConfig.colPublishedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(row.publishedAt) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="120">
            <template #default="{ row }">
              <el-button size="small" :disabled="row.status !== 'PUBLISHED' && row.status !== 'SUPERSEDED'"
                         @click="openRollback(row as ConfigView)">{{ t('admin.v2.errandConfig.rollbackTo') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else :description="t('admin.v2.errandConfig.noHistory')" />

        <div class="v2-errand-config__actions">
          <el-button type="primary" @click="openDraft">{{ t('admin.v2.errandConfig.newDraft') }}</el-button>
        </div>
      </template>
    </el-card>

    <!-- 新建草稿：以当前生效版本为底稿（整存整取，避免没改的格被打回缺省）+ 理由；依赖违规 422 时按服务端 message 提示 -->
    <el-dialog v-model="draftOpen" :title="t('admin.v2.errandConfig.draftDialogTitle')" width="720px">
      <el-alert v-if="draftBaseVersion !== null" class="v2-errand-config__base" type="info" :closable="false"
                show-icon :title="t('admin.v2.errandConfig.draftBasedOn', { version: draftBaseVersion })" />
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.errandConfig.labelPickupEvidence')">
          <el-select v-model="draftForm.pickupEvidenceReq" style="width: 140px">
            <el-option v-for="value in EVIDENCE_REQ_OPTIONS" :key="value" :value="value" :label="value" />
          </el-select>
          <el-input-number v-model="draftForm.pickupEvidenceMin" :min="0" :max="9" />
          <el-input-number v-model="draftForm.pickupEvidenceMax" :min="0" :max="9" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelDeliveryEvidence')">
          <el-select v-model="draftForm.deliveryEvidenceReq" style="width: 140px">
            <el-option v-for="value in EVIDENCE_REQ_OPTIONS" :key="value" :value="value" :label="value" />
          </el-select>
          <el-input-number v-model="draftForm.deliveryEvidenceMin" :min="0" :max="9" />
          <el-input-number v-model="draftForm.deliveryEvidenceMax" :min="0" :max="9" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelPhoneWindow')">
          <el-input-number v-model="draftForm.phoneVisibleMinutes" :min="0" :max="1440" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelAutoComplete')">
          <el-input-number v-model="draftForm.autoCompleteHours" :min="1" :max="720" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelReceiptMax')">
          <el-input-number v-model="draftForm.receiptCodeMaxAttempts" :min="3" :max="10" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelEvidenceRetention')">
          <el-input-number v-model="draftForm.evidenceRetentionDays" :min="1" :max="3650" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelPostSaleWindow')">
          <el-input-number v-model="draftForm.postSaleWindowDays" :min="0" :max="30" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelRiskExempt')">
          <el-switch v-model="draftForm.riskExempt" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelFeeBounds')">
          <el-input-number v-model="minFeeYuan" :min="0.01" :max="100000" :precision="2" :step="1" />
          <span class="v2-errand-config__fee-sep">~</span>
          <el-input-number v-model="maxFeeYuan" :min="0.01" :max="100000" :precision="2" :step="10" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelQuoteBase')">
          <el-input-number v-model="quoteBaseYuan" :min="0" :max="100000" :precision="2" :step="1" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelQuotePerKm')">
          <el-input-number v-model="quotePerKmYuan" :min="0" :max="100000" :precision="2" :step="0.5" />
        </el-form-item>

        <el-divider content-position="left">{{ t('admin.v2.errandConfig.groupWindows') }}</el-divider>
        <el-form-item :label="t('admin.v2.errandConfig.labelAcceptWindow')">
          <el-input-number v-model="draftForm.acceptWindowMinutes" :min="30" :max="2880" :step="30" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelPickupWindow')">
          <el-input-number v-model="draftForm.pickupWindowMinutes" :min="15" :max="2880" :step="15" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelDeliveryWindow')">
          <el-input-number v-model="draftForm.deliveryWindowMinutes" :min="30" :max="5760" :step="30" />
        </el-form-item>

        <el-divider content-position="left">{{ t('admin.v2.errandConfig.groupMoney') }}</el-divider>
        <el-form-item :label="t('admin.v2.errandConfig.labelCommission')">
          <el-input-number v-model="commissionPercent" :min="0" :max="10" :precision="2" :step="0.5" />
          <div class="v2-errand-config__hint">{{ t('admin.v2.errandConfig.hintCommission') }}</div>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelRiderDefaultEnabled')">
          <el-switch v-model="draftForm.riderDefaultEnabled" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelRiderDefault')">
          <el-input-number v-model="riderDefaultPercent" :min="0" :max="10" :precision="2" :step="0.5"
                           :disabled="!draftForm.riderDefaultEnabled" />
        </el-form-item>

        <el-divider content-position="left">{{ t('admin.v2.errandConfig.groupRider') }}</el-divider>
        <el-form-item :label="t('admin.v2.errandConfig.labelRiderQuota')">
          <el-input-number v-model="draftForm.riderDailyQuota" :min="1" :max="100" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelRiderDistance')">
          <el-input-number v-model="draftForm.riderMaxDistanceMeters" :min="100" :max="50000" :step="500" />
        </el-form-item>

        <el-divider content-position="left">{{ t('admin.v2.errandConfig.groupReceipt') }}</el-divider>
        <el-form-item :label="t('admin.v2.errandConfig.labelReceiptLock')">
          <el-input-number v-model="draftForm.receiptCodeLockMinutes" :min="5" :max="240" :step="5" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelReceiptCooldown')">
          <el-input-number v-model="draftForm.receiptRegenerateCooldownSeconds" :min="30" :max="3600" :step="30" />
        </el-form-item>

        <el-divider content-position="left">{{ t('admin.v2.errandConfig.groupLocation') }}</el-divider>
        <el-form-item :label="t('admin.v2.errandConfig.labelLocationStale')">
          <el-input-number v-model="draftForm.locationStaleMinutes" :min="1" :max="30" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelLocationJump')">
          <el-input-number v-model="draftForm.locationJumpMeters" :min="50" :max="1000" :step="50" />
        </el-form-item>

        <el-divider content-position="left">{{ t('admin.v2.errandConfig.groupLimits') }}</el-divider>
        <el-form-item :label="t('admin.v2.errandConfig.labelUrgeCooldown')">
          <el-input-number v-model="draftForm.urgeCooldownMinutes" :min="0" :max="1440" :step="5" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelUrgeMax')">
          <el-input-number v-model="draftForm.urgeMaxPerOrder" :min="0" :max="20" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelItemValueCeiling')">
          <el-input-number v-model="itemValueCeilingYuan" :min="0" :max="100000" :precision="0" :step="500" />
          <div class="v2-errand-config__hint">{{ t('admin.v2.errandConfig.hintItemValueCeiling') }}</div>
        </el-form-item>

        <el-divider />
        <el-form-item :label="t('admin.v2.errandConfig.labelChangeReason')">
          <el-input v-model="draftForm.changeReason" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="draftOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="submitting" @click="submitDraft">{{ t('admin.v2.errandConfig.saveDraft') }}</el-button>
      </template>
    </el-dialog>

    <!-- 发布 / 回滚：approvalId + 二次确认；发布可选立即或定时生效；回滚另收一条独立理由（写入审计） -->
    <el-dialog v-model="approvalOpen" :title="approvalTitle" width="480px">
      <p>{{ approvalHint }}</p>
      <el-form label-width="96px">
        <el-form-item v-if="rollbackMode" :label="t('admin.v2.errandConfig.labelRollbackReason')" required>
          <el-input v-model="approvalReasonInput" type="textarea" :rows="2" maxlength="500"
                    show-word-limit :placeholder="t('admin.v2.errandConfig.rollbackReasonPlaceholder')" />
        </el-form-item>
        <el-form-item v-if="!rollbackMode" :label="t('admin.v2.errandConfig.labelEffectMode')">
          <el-radio-group v-model="effectMode">
            <el-radio value="immediate">{{ t('admin.v2.errandConfig.effectImmediate') }}</el-radio>
            <el-radio value="scheduled">{{ t('admin.v2.errandConfig.effectScheduled') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="!rollbackMode && effectMode === 'scheduled'"
                      :label="t('admin.v2.errandConfig.labelEffectiveAt')" required>
          <el-date-picker v-model="effectiveAtDate" type="datetime"
                          :shortcuts="effectiveShortcuts"
                          :placeholder="t('admin.v2.errandConfig.effectiveAtPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.labelApprovalId')">
          <el-input v-model="approvalIdInput" :placeholder="t('admin.v2.errandConfig.approvalIdPlaceholder')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="approvalOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="submitting" @click="submitApproval">{{ t('admin.v2.errandConfig.confirm') }}</el-button>
      </template>
    </el-dialog>

    <!-- V164 二手闲置跑腿计价：按重量档位预设价，呼叫直接用；佣金已含在价里，不再分摊 -->
    <el-card class="v2-errand-config__fee-sharing">
      <template #header>
        <div class="v2-errand-config__bar">
          <span class="v2-errand-config__title">{{ t('admin.v2.errandConfig.shPricingTitle') }}</span>
          <span class="v2-errand-config__note-inline">
            {{ t('admin.v2.errandConfig.shPricingRevision', { n: shPricing?.revision ?? 0 }) }}
          </span>
        </div>
      </template>

      <p class="v2-errand-config__note">{{ t('admin.v2.errandConfig.shPricingNote') }}</p>

      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.errandConfig.shPricingEnabled')">
          <el-switch v-model="shPricingForm.enabled" />
          <div class="v2-errand-config__hint">{{ t('admin.v2.errandConfig.shPricingEnabledHint') }}</div>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandConfig.shPricingBearer')">
          <el-radio-group v-model="shPricingForm.defaultFeeBearer">
            <el-radio value="SELLER">{{ t('admin.v2.errandConfig.shPricingBearerSeller') }}</el-radio>
            <el-radio value="BUYER">{{ t('admin.v2.errandConfig.shPricingBearerBuyer') }}</el-radio>
          </el-radio-group>
          <div class="v2-errand-config__hint">{{ t('admin.v2.errandConfig.shPricingBearerHint') }}</div>
        </el-form-item>

        <!-- 档位表：一行一档，重量上限按克填（克是唯一单位，避免 kg/g 换算出小数误差） -->
        <el-form-item :label="t('admin.v2.errandConfig.shPricingTiers')">
          <div class="v2-errand-config__tiers">
            <div v-for="(tier, index) in shPricingForm.tiers" :key="index" class="v2-errand-config__tier-row">
              <span class="v2-errand-config__preview-label">
                {{ t('admin.v2.errandConfig.shPricingTierNo', { n: index + 1 }) }}
              </span>
              <el-input-number v-model="tier.maxWeightGrams" :min="1" :max="1000000" :step="500" />
              <span class="v2-errand-config__preview-label">{{ t('admin.v2.errandConfig.shPricingTierUnitGrams') }}</span>
              <el-input-number v-model="tier.feeYuan" :min="0.01" :max="200" :precision="2" :step="1" />
              <span class="v2-errand-config__preview-label">{{ t('admin.v2.errandConfig.shPricingTierUnitYuan') }}</span>
              <el-button link type="danger" @click="removeTier(index)">
                {{ t('admin.v2.errandConfig.shPricingTierRemove') }}
              </el-button>
            </div>
            <el-button link type="primary" :disabled="shPricingForm.tiers.length >= 8" @click="addTier">
              {{ t('admin.v2.errandConfig.shPricingTierAdd') }}
            </el-button>
            <div class="v2-errand-config__hint">{{ t('admin.v2.errandConfig.shPricingTiersHint') }}</div>
          </div>
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :loading="shPricingSaving" @click="saveShPricing">
            {{ t('admin.v2.errandConfig.shPricingSave') }}
          </el-button>
          <span v-if="shPricingError" class="v2-errand-config__phase--error">{{ shPricingError }}</span>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import {
  cancelScheduledErrandConfig,
  createErrandConfigDraft,
  getErrandConfig,
  getSecondhandErrandPricing,
  publishErrandConfig,
  rollbackErrandConfig,
  saveSecondhandErrandPricing,
} from '@/v2/api/admin'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
// 试算结果按分回、按元展示：与页面其余金额同一套格式化，避免两处小数位不一致
import { isUuidV7, formatRfc3339 } from '../shared/format'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type EvidenceReq = Schemas['ErrandFulfillmentConfigPayload']['pickupEvidenceReq']
type ConfigView = Schemas['ErrandFulfillmentConfigView']
type ConfigBoard = Schemas['ErrandConfigBoard']

const EVIDENCE_REQ_OPTIONS = ['REQUIRED', 'OPTIONAL', 'DISABLED'] as const

const { t } = useI18n()

/** 配置版本状态中文映射（2026-10-24）：此前英文枚举直出（PUBLISHED/SUPERSEDED），用户看不懂。 */
function configStatusText(status: string): string {
  if (status === 'DRAFT') return t('admin.v2.errandSettings.statusDraft')
  if (status === 'PUBLISHED') return t('admin.v2.errandSettings.statusPublished')
  if (status === 'SUPERSEDED') return t('admin.v2.errandSettings.statusSuperseded')
  return status
}

const phase = ref<'loading' | 'error' | 'ready'>('loading')
const errorText = ref('')
const busy = computed(() => phase.value === 'loading' || submitting.value)
const submitting = ref(false)

const published = ref<ConfigView | null>(null)
const scheduled = ref<ConfigView[]>([])
const drafts = ref<ConfigView[]>([])
const history = ref<ConfigView[]>([])

/**
 * V164 二手闲置跑腿价目表：表单里金额按元、重量按克（克是唯一单位，避免 kg/g 换算出小数误差）。
 * 档位顺序由页面维护为"按重量升序"，服务端仍会再校验一次递增（填错必须 400 让人看见）。
 */
const shPricing = ref<Schemas['AdminSecondhandErrandPricingConfig'] | null>(null)
const shPricingForm = ref({
  enabled: true,
  defaultFeeBearer: 'SELLER' as 'SELLER' | 'BUYER',
  tiers: [] as Array<{ maxWeightGrams: number; feeYuan: number }>,
})
const shPricingSaving = ref(false)
const shPricingError = ref('')

const draftOpen = ref(false)

/** 内置缺省底稿（V147 运营参数 = 上线前的硬编码口径，与后端 ErrandOperationSettings.DEFAULTS 逐字一致）。 */
function defaultDraftForm() {
  return {
    pickupEvidenceReq: 'REQUIRED' as EvidenceReq,
    pickupEvidenceMin: 1,
    pickupEvidenceMax: 3,
    deliveryEvidenceReq: 'REQUIRED' as EvidenceReq,
    deliveryEvidenceMin: 1,
    deliveryEvidenceMax: 3,
    phoneVisibleMinutes: 30,
    autoCompleteHours: 48,
    receiptCodeMaxAttempts: 5,
    evidenceRetentionDays: 180,
    postSaleWindowDays: 7,
    riskExempt: false,
    minFeeMinor: 200,
    maxFeeMinor: 10000000,
    currency: 'CNY' as const,
    quoteBaseFeeMinor: 300,
    quotePerKmFeeMinor: 100,
    urgeCooldownMinutes: 30,
    acceptWindowMinutes: 120,
    pickupWindowMinutes: 120,
    deliveryWindowMinutes: 240,
    platformCommissionBps: 300,
    riderDefaultBps: 100,
    riderDefaultEnabled: true,
    riderDailyQuota: 20,
    riderMaxDistanceMeters: 5000,
    receiptCodeLockMinutes: 30,
    receiptRegenerateCooldownSeconds: 120,
    locationStaleMinutes: 3,
    locationJumpMeters: 150,
    urgeMaxPerOrder: 0,
    itemValueCeilingMinor: 500000,
    changeReason: '',
  }
}

const draftForm = ref(defaultDraftForm())

/**
 * 新建草稿以当前生效版本为底稿：配置整存整取（32 格一起发布），从内置缺省起稿会把
 * 管理员没动的格悄悄打回缺省。无发布行（本校从未发布）退回内置缺省。理由清空——
 * 每一版的理由都必须是操作者本次的真实输入。
 */
const draftBaseVersion = ref<number | null>(null)
function openDraft() {
  const base = published.value
  if (base) {
    Object.assign(draftForm.value, base.payload, { changeReason: '' })
    draftBaseVersion.value = base.version
  } else {
    Object.assign(draftForm.value, defaultDraftForm())
    draftBaseVersion.value = null
  }
  draftOpen.value = true
}

// 抽成/违约比例按百分比展示（管理员口径），提交前折回万分点（契约口径：300 = 3%）。
const commissionPercent = computed({
  get: () => draftForm.value.platformCommissionBps / 100,
  set: (v: number | null) => { draftForm.value.platformCommissionBps = Math.round((v ?? 0) * 100) },
})
const riderDefaultPercent = computed({
  get: () => draftForm.value.riderDefaultBps / 100,
  set: (v: number | null) => { draftForm.value.riderDefaultBps = Math.round((v ?? 0) * 100) },
})
// 价值声明上限按整元展示，提交前折回分（0 = 本校不收价值声明）。
const itemValueCeilingYuan = computed({
  get: () => draftForm.value.itemValueCeilingMinor / 100,
  set: (v: number | null) => { draftForm.value.itemValueCeilingMinor = Math.round((v ?? 0) * 100) },
})

/** 万分点 → 百分比文本（300 → "3"、250 → "2.5"），只给看板展示用。 */
function bpsPercent(bps: number): string {
  return (bps / 100).toFixed(2).replace(/\.?0+$/, '')
}

// 费用区间表单用元展示（管理员口径），提交前折回分（Money 最小单位，与契约一致）。
const minFeeYuan = computed({
  get: () => draftForm.value.minFeeMinor / 100,
  set: (v: number | null) => { draftForm.value.minFeeMinor = Math.round((v ?? 0) * 100) },
})
const maxFeeYuan = computed({
  get: () => draftForm.value.maxFeeMinor / 100,
  set: (v: number | null) => { draftForm.value.maxFeeMinor = Math.round((v ?? 0) * 100) },
})
const quoteBaseYuan = computed({
  get: () => draftForm.value.quoteBaseFeeMinor / 100,
  set: (v: number | null) => { draftForm.value.quoteBaseFeeMinor = Math.round((v ?? 0) * 100) },
})
const quotePerKmYuan = computed({
  get: () => draftForm.value.quotePerKmFeeMinor / 100,
  set: (v: number | null) => { draftForm.value.quotePerKmFeeMinor = Math.round((v ?? 0) * 100) },
})

// 发布生效方式（V98）：立即 / 定时（到点由服务端调度器切换，此处只负责把未来时刻交给契约）。
const effectMode = ref<'immediate' | 'scheduled'>('immediate')
const effectiveAtDate = ref<Date | null>(null)
const effectiveShortcuts = [
  { text: t('admin.v2.errandSettings.shortcutPlus1Hour'), value: () => new Date(Date.now() + 60 * 60 * 1000) },
  { text: t('admin.v2.errandSettings.shortcutPlus24Hours'), value: () => new Date(Date.now() + 24 * 60 * 60 * 1000) },
  { text: t('admin.v2.errandSettings.shortcutPlus7Days'), value: () => new Date(Date.now() + 7 * 24 * 60 * 60 * 1000) },
]

const approvalOpen = ref(false)
const approvalTitle = ref('')
const approvalHint = ref('')
const approvalIdInput = ref('')
// 回滚专用理由：与「新建草稿」的 draftForm.changeReason 彼此独立。
// 早期实现直接在回滚时取 draftForm.changeReason，一旦为空就退兜底串「回滚到 vN」：
// 既会污染审计（把草稿的动机记到回滚流水上），又会在理由 <2 字时被服务端
// ErrandConfigRollbackRequest.changeReason @NotBlank @Size(min=2,max=500) 判 400。
const approvalReasonInput = ref('')
const pendingPublishDraftId = ref<string | null>(null)
const pendingRollbackVersion = ref<number | null>(null)
const rollbackMode = computed(() => pendingRollbackVersion.value !== null)

function evidenceText(req: string, min: number, max: number): string {
  return req === 'DISABLED' ? t('admin.v2.errandSettings.disabled') : t('admin.v2.errandSettings.evidenceRange', { req: req, min: min, max: max })
}

async function reload() {
  phase.value = 'loading'
  try {
    const board: ConfigBoard = await getErrandConfig()
    published.value = board.published ?? null
    scheduled.value = board.scheduled ?? []
    drafts.value = board.drafts ?? []
    history.value = board.history ?? []
    phase.value = 'ready'
  } catch (error) {
    // 走 describeLoadFailure：带上契约 code 与 traceId，别把 Error.message 原文直接甩给管理员
    // （P2-19：原先 `error instanceof Error ? error.message : String(error)`，丢了 code/trace，
    // 422 依赖违规时管理员拿着一句中文无法与日志对不上）
    errorText.value = describeLoadFailure(error)
    phase.value = 'error'
  }
  // V164：价目表独立读取，失败不拖垮配置中心（两者存储与版本链完全独立）。
  await reloadShPricing()
}

/**
 * 价目表读取（缺行 = 缺省价目表：≤1kg ¥3 / ≤3kg ¥5 / ≤5kg ¥8、默认卖家承担、超重转人工；
 * 不要把 revision=0 显示成"未启用"）。
 */
async function reloadShPricing() {
  try {
    const view = await getSecondhandErrandPricing()
    shPricing.value = view
    shPricingForm.value = {
      enabled: view.enabled,
      defaultFeeBearer: view.defaultFeeBearer === 'BUYER' ? 'BUYER' : 'SELLER',
      tiers: (view.tiers ?? []).map((tier) => ({
        maxWeightGrams: tier.maxWeightGrams,
        feeYuan: tier.feeMinor / 100,
      })),
    }
    shPricingError.value = ''
  } catch (error) {
    shPricingError.value = describeLoadFailure(error)
  }
}

/** 加一档：默认接在当前最重档之上 +1kg，价格沿用上一档（少改一个字就少一次填错）。 */
function addTier() {
  const tiers = shPricingForm.value.tiers
  const last = tiers[tiers.length - 1]
  shPricingForm.value.tiers = [
    ...tiers,
    {
      maxWeightGrams: Math.min(1_000_000, (last?.maxWeightGrams ?? 0) + 1_000),
      feeYuan: last?.feeYuan ?? 3,
    },
  ]
}

function removeTier(index: number) {
  shPricingForm.value.tiers = shPricingForm.value.tiers.filter((_, i) => i !== index)
}

/**
 * 保存：整份覆盖（档位全量替换），revision +1；保存后立刻重读，界面显示的是服务端事实。
 *
 * <p>页面只做两件本地预检：至少一档、档位按重量升序（顺序错了服务端也 400，这里先说人话）；
 * 金额/档数/重量的取值域交给服务端领域构造，不在前端截断——运营填错必须看见失败。
 */
async function saveShPricing() {
  const tiers = [...shPricingForm.value.tiers].sort((a, b) => a.maxWeightGrams - b.maxWeightGrams)
  if (shPricingForm.value.enabled && tiers.length === 0) {
    ElMessageBox.alert(t('admin.v2.errandConfig.shPricingTierRequired'),
      t('admin.v2.errandConfig.shPricingNotSaved'))
    return
  }
  if (tiers.length !== shPricingForm.value.tiers.length
      || tiers.some((tier, i) => tier.maxWeightGrams !== shPricingForm.value.tiers[i]?.maxWeightGrams)) {
    ElMessageBox.alert(t('admin.v2.errandConfig.shPricingTierUnordered'),
      t('admin.v2.errandConfig.shPricingNotSaved'))
    return
  }
  shPricingSaving.value = true
  try {
    await saveSecondhandErrandPricing({
      tiers: tiers.map((tier) => ({
        maxWeightGrams: Math.round(tier.maxWeightGrams),
        feeMinor: Math.round(tier.feeYuan * 100),
      })),
      enabled: shPricingForm.value.enabled,
      defaultFeeBearer: shPricingForm.value.defaultFeeBearer,
    })
    await reloadShPricing()
  } catch (error) {
    ElMessageBox.alert(describeActionFailure(error), t('admin.v2.errandConfig.shPricingNotSaved'))
  } finally {
    shPricingSaving.value = false
  }
}

onMounted(reload)

async function submitDraft() {
  if (draftForm.value.changeReason.trim().length < 2) {
    ElMessageBox.alert(t('admin.v2.errandSettings.reasonTooShort'), t('admin.v2.errandSettings.validationTitle'))
    return
  }
  submitting.value = true
  try {
    await createErrandConfigDraft({ ...draftForm.value, changeReason: draftForm.value.changeReason.trim() })
    draftOpen.value = false
    await reload()
  } catch (error) {
    ElMessageBox.alert(describeActionFailure(error), t('admin.v2.errandSettings.draftNotSaved'))
  } finally {
    submitting.value = false
  }
}

function openPublish(row: ConfigView) {
  pendingPublishDraftId.value = row.id
  pendingRollbackVersion.value = null
  approvalTitle.value = t('admin.v2.errandSettings.publishTitle')
  approvalHint.value = t('admin.v2.errandSettings.publishMessage')
  approvalIdInput.value = ''
  approvalReasonInput.value = ''
  effectMode.value = 'immediate'
  effectiveAtDate.value = null
  approvalOpen.value = true
}

function openRollback(row: ConfigView) {
  pendingPublishDraftId.value = null
  pendingRollbackVersion.value = row.version
  approvalTitle.value = t('admin.v2.errandSettings.rollbackTo', { version: row.version })
  approvalHint.value =
    t('admin.v2.errandSettings.rollbackMessage')
  approvalIdInput.value = ''
  approvalReasonInput.value = ''
  approvalOpen.value = true
}

/** 撤销待生效行：确认后调契约端点；当前发布不受影响。 */
async function cancelScheduled(row: ConfigView) {
  try {
    await ElMessageBox.confirm(t('admin.v2.errandConfig.cancelScheduledConfirm'),
      t('admin.v2.errandConfig.cancelScheduled'))
  } catch {
    return
  }
  submitting.value = true
  try {
    await cancelScheduledErrandConfig(row.id)
    await reload()
  } catch (error) {
    ElMessageBox.alert(describeActionFailure(error), t('admin.v2.errandSettings.opIncomplete'))
  } finally {
    submitting.value = false
  }
}

async function submitApproval() {
  // P2-21：契约 approvalId 是 UuidV7（`PublicId` 同形），原先只查 `length < 8`
  // ⇒ 形状非法的串照样发出去，换回服务端 400。仓里已有 `isUuidV7`
  // （shared/format，audit-logs / zones / sla-tasks 四页在用），这里复用同一把尺。
  const approvalId = approvalIdInput.value.trim()
  if (!isUuidV7(approvalId)) {
    ElMessageBox.alert(t('admin.v2.errandSettings.approvalIdRequired'), t('admin.v2.errandSettings.approvalMissing'))
    return
  }
  const reason = approvalReasonInput.value.trim()
  if (rollbackMode.value && reason.length < 2) {
    ElMessageBox.alert(t('admin.v2.errandSettings.rollbackReasonRequired'), t('admin.v2.errandSettings.rollbackReasonMissing'))
    return
  }
  // 定时生效（V98）：时刻必填且必须在未来（服务端同样校验，前端先拦省一次 422）
  let effectiveAt: string | undefined
  if (!rollbackMode.value && effectMode.value === 'scheduled') {
    if (!effectiveAtDate.value) {
      ElMessageBox.alert(t('admin.v2.errandConfig.effectiveAtRequired'), t('admin.v2.errandSettings.approvalMissing'))
      return
    }
    const iso = effectiveAtDate.value.toISOString()
    if (new Date(iso).getTime() <= Date.now()) {
      ElMessageBox.alert(t('admin.v2.errandConfig.effectiveAtMustBeFuture'), t('admin.v2.errandSettings.approvalMissing'))
      return
    }
    effectiveAt = iso
  }
  submitting.value = true
  try {
    if (pendingPublishDraftId.value) {
      await publishErrandConfig(pendingPublishDraftId.value,
        effectiveAt === undefined ? { approvalId } : { approvalId, effectiveAt })
    } else if (pendingRollbackVersion.value !== null) {
      // 不造兜底理由：审计字段必须来自操作者本次的真实输入
      await rollbackErrandConfig({
        toVersion: pendingRollbackVersion.value,
        changeReason: reason.slice(0, 500),
        approvalId,
      })
    }
    approvalOpen.value = false
    await reload()
  } catch (error) {
    ElMessageBox.alert(describeActionFailure(error), t('admin.v2.errandSettings.opIncomplete'))
  } finally {
    submitting.value = false
  }
}

defineExpose({
  phase, published, scheduled, drafts, history, draftForm, approvalOpen, approvalTitle,
  approvalIdInput, approvalReasonInput, rollbackMode, pendingPublishDraftId, pendingRollbackVersion,
  submitting, effectMode, effectiveAtDate, minFeeYuan, maxFeeYuan, quoteBaseYuan, quotePerKmYuan,
  draftOpen, draftBaseVersion, commissionPercent, riderDefaultPercent, itemValueCeilingYuan,
  reload, submitDraft, openDraft, openPublish, openRollback, submitApproval, cancelScheduled, evidenceText,
  bpsPercent,
})
</script>

<style scoped>
.v2-errand-config__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.v2-errand-config__title {
  font-weight: 600;
}
.v2-errand-config__note {
  color: var(--el-text-color-secondary);
  margin: 0 0 12px;
}
.v2-errand-config__phase {
  padding: 24px 0;
  text-align: center;
}
.v2-errand-config__phase--error {
  color: var(--el-color-danger);
}
.v2-errand-config__actions {
  margin-top: 16px;
}
.v2-errand-config__fee-sep {
  margin: 0 8px;
  color: var(--el-text-color-secondary);
}
.v2-errand-config__hint {
  width: 100%;
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary);
}
.v2-errand-config__base {
  margin-bottom: 16px;
}
h4 {
  margin: 16px 0 8px;
}
</style>
