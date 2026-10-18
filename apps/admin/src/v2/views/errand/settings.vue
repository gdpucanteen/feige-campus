<template>
  <div class="v2-errand-config">
    <el-card>
      <template #header>
        <div class="v2-errand-config__bar">
          <span class="v2-errand-config__title">{{ t('admin.v2.errand.settings.title') }}</span>
          <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-errand-config__note">
        {{ t('admin.v2.errand.settings.note') }}
      </p>

      <div v-if="phase === 'loading'" class="v2-errand-config__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-errand-config__phase v2-errand-config__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <h4>{{ t('admin.v2.errand.settings.hCurrent') }}</h4>
        <el-descriptions v-if="published" :column="3" border>
          <el-descriptions-item :label="t('admin.v2.errand.settings.colVersion')">v{{ published.version }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.settings.publishedAt')">{{ published.publishedAt || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.settings.checksum')">{{ published.checksum || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.settings.pickupEvidence')">
            {{ evidenceText(published.payload.pickupEvidenceReq, published.payload.pickupEvidenceMin,
              published.payload.pickupEvidenceMax) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.settings.deliveryEvidence')">
            {{ evidenceText(published.payload.deliveryEvidenceReq, published.payload.deliveryEvidenceMin,
              published.payload.deliveryEvidenceMax) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.settings.phoneWindow')">
            {{ published.payload.phoneVisibleMinutes }} {{ t('admin.v2.errand.settings.unitMinute') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.settings.autoComplete')">{{ published.payload.autoCompleteHours }} {{ t('admin.v2.errand.settings.unitHour') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.settings.receiptLimit')">
            {{ published.payload.receiptCodeMaxAttempts }} {{ t('admin.v2.errand.settings.unitCount') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.settings.postSale')">{{ published.payload.postSaleWindowDays }} {{ t('admin.v2.errand.settings.unitDay') }}
            ｜{{ t('admin.v2.errand.settings.evidenceRetentionInline') }} {{ published.payload.evidenceRetentionDays }} {{ t('admin.v2.errand.settings.unitDay') }}
            ｜{{ t('admin.v2.errand.settings.riskExemptInline') }} {{ published.payload.riskExempt ? t('admin.v2.errand.settings.boolYes') : t('admin.v2.errand.settings.boolNo') }}
          </el-descriptions-item>
        </el-descriptions>
        <el-empty v-else :description="t('admin.v2.errand.settings.emptyPublished')" />

        <h4>{{ t('admin.v2.errand.settings.hDrafts') }}</h4>
        <el-table v-if="drafts.length" :data="drafts">
          <el-table-column :label="t('admin.v2.errand.settings.colVersion')" width="80">
            <template #default>{{ t('admin.v2.errand.settings.draftRow') }}</template>
          </el-table-column>
          <el-table-column prop="changeReason" :label="t('admin.v2.errand.settings.changeReason')" min-width="180" />
          <el-table-column prop="createdAt" :label="t('admin.v2.errand.settings.createdAt')" min-width="160" />
          <el-table-column :label="t('admin.v2.common.colActions')" width="120">
            <template #default="{ row }">
              <el-button size="small" type="primary" @click="openPublish(row as ConfigView)">{{ t('admin.v2.errand.settings.publish') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else :description="t('admin.v2.errand.settings.emptyDrafts')" />

        <h4>{{ t('admin.v2.errand.settings.hHistory') }}</h4>
        <el-table v-if="history.length" :data="history">
          <el-table-column :label="t('admin.v2.errand.settings.colVersion')" width="80">
            <template #default="{ row }">v{{ row.version }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="110">
            <template #default="{ row }">
              <el-tag :type="row.status === 'PUBLISHED' ? 'success' : 'info'">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="changeReason" :label="t('admin.v2.errand.settings.changeReason')" min-width="180" />
          <el-table-column prop="publishedAt" :label="t('admin.v2.errand.settings.publishedAt')" min-width="160" />
          <el-table-column :label="t('admin.v2.common.colActions')" width="120">
            <template #default="{ row }">
              <el-button size="small" :disabled="row.status !== 'PUBLISHED' && row.status !== 'SUPERSEDED'"
                         @click="openRollback(row as ConfigView)">{{ t('admin.v2.errand.settings.rollback') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else :description="t('admin.v2.errand.settings.emptyHistory')" />

        <div class="v2-errand-config__actions">
          <el-button type="primary" @click="draftOpen = true">{{ t('admin.v2.errand.settings.newDraft') }}</el-button>
        </div>
      </template>
    </el-card>

    <!-- 新建草稿：十二个开关 + 理由；依赖违规 422 时按服务端 message 提示 -->
    <el-dialog v-model="draftOpen" :title="t('admin.v2.errand.settings.draftTitle')" width="560px">
      <el-form label-width="150px">
        <el-form-item :label="t('admin.v2.errand.settings.pickupEvidence')">
          <el-select v-model="draftForm.pickupEvidenceReq" style="width: 140px">
            <el-option v-for="value in EVIDENCE_REQ_OPTIONS" :key="value" :value="value" :label="value" />
          </el-select>
          <el-input-number v-model="draftForm.pickupEvidenceMin" :min="0" :max="9" />
          <el-input-number v-model="draftForm.pickupEvidenceMax" :min="0" :max="9" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.settings.deliveryEvidence')">
          <el-select v-model="draftForm.deliveryEvidenceReq" style="width: 140px">
            <el-option v-for="value in EVIDENCE_REQ_OPTIONS" :key="value" :value="value" :label="value" />
          </el-select>
          <el-input-number v-model="draftForm.deliveryEvidenceMin" :min="0" :max="9" />
          <el-input-number v-model="draftForm.deliveryEvidenceMax" :min="0" :max="9" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.settings.phoneWindowMin')">
          <el-input-number v-model="draftForm.phoneVisibleMinutes" :min="0" :max="1440" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.settings.autoCompleteHours')">
          <el-input-number v-model="draftForm.autoCompleteHours" :min="1" :max="720" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.settings.receiptLimit')">
          <el-input-number v-model="draftForm.receiptCodeMaxAttempts" :min="3" :max="10" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.settings.evidenceRetention')">
          <el-input-number v-model="draftForm.evidenceRetentionDays" :min="1" :max="3650" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.settings.postSaleDays')">
          <el-input-number v-model="draftForm.postSaleWindowDays" :min="0" :max="30" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.settings.riskExempt')">
          <el-switch v-model="draftForm.riskExempt" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.settings.changeReason')">
          <el-input v-model="draftForm.changeReason" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="draftOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="submitting" @click="submitDraft">{{ t('admin.v2.errand.settings.saveDraft') }}</el-button>
      </template>
    </el-dialog>

    <!-- 发布 / 回滚：approvalId + 二次确认 -->
    <el-dialog v-model="approvalOpen" :title="approvalTitle" width="420px">
      <p>{{ approvalHint }}</p>
      <el-input v-model="approvalIdInput" :placeholder="t('admin.v2.errand.settings.approvalPlaceholder')" />
      <template #footer>
        <el-button @click="approvalOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="submitting" @click="submitApproval">{{ t('admin.v2.errand.settings.confirm') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 跑腿履约配置（契约 ErrandConfigBoard / ErrandFulfillmentConfigView）。
 *
 * 服务端事实（出处 packages/api-contract/openapi.yaml，读码核对）：
 *  - 发布生成新版本且旧版本退位保留；"回滚"以历史 payload 发布新版本，不改写任何历史行——
 *    已创建订单使用其自身的策略快照，本页变更只影响之后的新订单。
 *  - 发布与回滚都走审批单 approvalId（UUIDv7）+ 二次确认（敏感写操作）。
 *  - 草稿创建受服务端依赖校验约束：违规 422（UNAUTHORIZED_SCOPE 之外的依赖型错误）本页按服务端 message 原文提示。
 *
 * i18n：模板文本/静态属性走 t()（admin.v2.errand.settings.* + admin.v2.common.*）；
 * 脚本侧动态提示（approvalTitle/Hint、ElMessageBox）沿用中文约定。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import {
  createErrandConfigDraft,
  getErrandConfig,
  publishErrandConfig,
  rollbackErrandConfig,
} from '@/v2/api/admin'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

const { t } = useI18n()

type Schemas = components['schemas']
type EvidenceReq = Schemas['ErrandFulfillmentConfigPayload']['pickupEvidenceReq']
type ConfigView = Schemas['ErrandFulfillmentConfigView']
type ConfigBoard = Schemas['ErrandConfigBoard']

const EVIDENCE_REQ_OPTIONS = ['REQUIRED', 'OPTIONAL', 'DISABLED'] as const

const phase = ref<'loading' | 'error' | 'ready'>('loading')
const errorText = ref('')
const busy = computed(() => phase.value === 'loading' || submitting.value)
const submitting = ref(false)

const published = ref<ConfigView | null>(null)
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
  changeReason: '',
})

const approvalOpen = ref(false)
const approvalTitle = ref('')
const approvalHint = ref('')
const approvalIdInput = ref('')
const pendingPublishDraftId = ref<string | null>(null)
const pendingRollbackVersion = ref<number | null>(null)

function evidenceText(req: string, min: number, max: number): string {
  return req === 'DISABLED' ? '关闭' : `${req}（${min}–${max} 张）`
}

async function reload() {
  phase.value = 'loading'
  try {
    const board: ConfigBoard = await getErrandConfig()
    published.value = board.published ?? null
    drafts.value = board.drafts ?? []
    history.value = board.history ?? []
    phase.value = 'ready'
  } catch (error) {
    errorText.value = error instanceof Error ? error.message : String(error)
    phase.value = 'error'
  }
}

onMounted(reload)

async function submitDraft() {
  if (draftForm.value.changeReason.trim().length < 2) {
    ElMessageBox.alert('变更理由至少 2 个字符', '校验未通过')
    return
  }
  submitting.value = true
  try {
    await createErrandConfigDraft({ ...draftForm.value, changeReason: draftForm.value.changeReason.trim() })
    draftOpen.value = false
    await reload()
  } catch (error) {
    ElMessageBox.alert(error instanceof Error ? error.message : String(error), '草稿未保存（依赖校验未通过时请调整开关）')
  } finally {
    submitting.value = false
  }
}

function openPublish(row: ConfigView) {
  pendingPublishDraftId.value = row.id
  pendingRollbackVersion.value = null
  approvalTitle.value = '发布配置草稿'
  approvalHint.value = '发布将分配新版本号并使旧发布版本退位保留；新订单即刻按新版本冻结快照。'
  approvalIdInput.value = ''
  approvalOpen.value = true
}

function openRollback(row: ConfigView) {
  pendingPublishDraftId.value = null
  pendingRollbackVersion.value = row.version
  approvalTitle.value = `回滚到 v${row.version}`
  approvalHint.value = '回滚会以该历史版本的配置发布一个新版本；历史行不会被改写，已创建订单不受影响。'
  approvalIdInput.value = ''
  approvalOpen.value = true
}

async function submitApproval() {
  if (approvalIdInput.value.trim().length < 8) {
    ElMessageBox.alert('请填写审批单 ID（UUIDv7）', '缺少审批')
    return
  }
  submitting.value = true
  try {
    if (pendingPublishDraftId.value) {
      await publishErrandConfig(pendingPublishDraftId.value, { approvalId: approvalIdInput.value.trim() })
    } else if (pendingRollbackVersion.value !== null) {
      await rollbackErrandConfig({
        toVersion: pendingRollbackVersion.value,
        changeReason: draftForm.value.changeReason.trim() || `回滚到 v${pendingRollbackVersion.value}`,
        approvalId: approvalIdInput.value.trim(),
      })
    }
    approvalOpen.value = false
    await reload()
  } catch (error) {
    ElMessageBox.alert(error instanceof Error ? error.message : String(error), '操作未完成')
  } finally {
    submitting.value = false
  }
}

defineExpose({
  phase, published, drafts, history, draftForm, approvalOpen, approvalTitle,
  approvalIdInput, pendingPublishDraftId, pendingRollbackVersion, submitting,
  reload, submitDraft, openPublish, openRollback, submitApproval, evidenceText,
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
h4 {
  margin: 16px 0 8px;
}
</style>
