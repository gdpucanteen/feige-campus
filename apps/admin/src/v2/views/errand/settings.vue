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
          <el-table-column :label="t('admin.v2.common.colActions')" width="120">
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
          <el-table-column prop="createdAt" :label="t('admin.v2.errandConfig.colCreatedAt')" min-width="160" />
          <el-table-column :label="t('admin.v2.common.colActions')" width="120">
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
          <el-table-column prop="publishedAt" :label="t('admin.v2.errandConfig.colPublishedAt')" min-width="160" />
          <el-table-column :label="t('admin.v2.common.colActions')" width="120">
            <template #default="{ row }">
              <el-button size="small" :disabled="row.status !== 'PUBLISHED' && row.status !== 'SUPERSEDED'"
                         @click="openRollback(row as ConfigView)">{{ t('admin.v2.errandConfig.rollbackTo') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else :description="t('admin.v2.errandConfig.noHistory')" />

        <div class="v2-errand-config__actions">
          <el-button type="primary" @click="draftOpen = true">{{ t('admin.v2.errandConfig.newDraft') }}</el-button>
        </div>
      </template>
    </el-card>

    <!-- 新建草稿：十二个开关 + 理由；依赖违规 422 时按服务端 message 提示 -->
    <el-dialog v-model="draftOpen" :title="t('admin.v2.errandConfig.draftDialogTitle')" width="560px">
      <el-form label-width="150px">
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
        <el-form-item :label="t('admin.v2.errandConfig.labelUrgeCooldown')">
          <el-input-number v-model="draftForm.urgeCooldownMinutes" :min="0" :max="1440" :step="5" />
        </el-form-item>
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
    <el-dialog v-model="approvalOpen" :title="approvalTitle" width="460px">
      <p>{{ approvalHint }}</p>
      <el-form label-width="88px">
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
  publishErrandConfig,
  rollbackErrandConfig,
} from '@/v2/api/admin'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { isUuidV7 } from '../shared/format'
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

const draftOpen = ref(false)
const draftForm = ref({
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
  changeReason: '',
})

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
  reload, submitDraft, openPublish, openRollback, submitApproval, cancelScheduled, evidenceText,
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
h4 {
  margin: 16px 0 8px;
}
</style>
