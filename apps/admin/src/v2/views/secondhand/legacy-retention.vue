<template>
  <div class="v2-legacy-retention">
    <el-card v-if="canReadApprovals">
      <template #header>{{ t('admin.v2.secondhandLegacyRetention.title') }}</template>
      <el-alert :title="t('admin.v2.secondhandLegacyRetention.note')" type="info" :closable="false" />
      <el-form v-if="canRequest" inline class="v2-legacy-retention__request" @submit.prevent="requestApproval">
        <el-form-item :label="t('admin.v2.secondhandLegacyRetention.policyRevision')">
          {{ policyRevision ?? '—' }}
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandLegacyRetention.requestReason')">
          <el-input v-model="requestReason" maxlength="200" />
        </el-form-item>
        <el-button type="primary" :loading="requestBusy" :disabled="policyRevision === null" @click="requestApproval">
          {{ t('admin.v2.secondhandLegacyRetention.request') }}
        </el-button>
      </el-form>
      <el-select v-model="approvalState" clearable :placeholder="t('admin.v2.secondhandLegacyRetention.state')"
        :disabled="approvalBusy" @change="loadApprovals(false)">
        <el-option v-for="state in SECONDHAND_LEGACY_POLICY_APPROVAL_STATE_DOMAIN" :key="state"
          :label="approvalStateLabel(state)" :value="state" />
      </el-select>
      <el-table v-loading="approvalBusy" :data="approvals" row-key="id" size="small">
        <el-table-column prop="policyRevision" :label="t('admin.v2.secondhandLegacyRetention.policyRevision')" width="115" />
        <el-table-column :label="t('admin.v2.secondhandLegacyRetention.state')" width="120">
          <template #default="{ row }">{{ displayedApprovalState(row) }}</template>
        </el-table-column>
        <el-table-column prop="requestReason" :label="t('admin.v2.secondhandLegacyRetention.requestReason')" min-width="190" />
        <el-table-column prop="requestedBy" label="requestedBy" min-width="230" />
        <el-table-column :label="t('admin.v2.secondhandLegacyRetention.validUntil')" min-width="180">
          <template #default="{ row }">{{ row.validUntil ? formatRfc3339(row.validUntil) : '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.secondhandLegacyRetention.decisionReason')" min-width="190">
          <template #default="{ row }">{{ row.decisionReason || '—' }}</template>
        </el-table-column>
        <el-table-column v-if="canDecide" :label="t('admin.v2.secondhandLegacyRetention.decisionReason')" width="210" fixed="right">
          <template #default="{ row }">
            <template v-if="isApprovalActionable(row)">
              <el-input v-model="decisionReasons[row.id]" maxlength="500" size="small" />
              <el-button link type="success" :disabled="decisionBusy" @click="decide(row.id, 'APPROVE')">
                {{ t('admin.v2.secondhandLegacyRetention.approve') }}
              </el-button>
              <el-button link type="danger" :disabled="decisionBusy" @click="decide(row.id, 'REJECT')">
                {{ t('admin.v2.secondhandLegacyRetention.reject') }}
              </el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <el-button v-if="approvalCursor" :disabled="approvalBusy" @click="loadApprovals(true)">
        {{ t('admin.v2.secondhandLegacyRetention.loadMore') }}
      </el-button>
    </el-card>

    <el-card v-if="canAudit" class="v2-legacy-retention__audit">
      <template #header>{{ t('admin.v2.secondhandLegacyRetention.search') }}</template>
      <el-form inline @submit.prevent="loadAudits(false)">
        <el-form-item :label="t('admin.v2.secondhandLegacyRetention.reason')">
          <el-input v-model="auditReason" maxlength="200" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandLegacyRetention.family')">
          <el-select v-model="family" clearable>
            <el-option v-for="item in families" :key="item" :label="item" :value="item" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandLegacyRetention.from')">
          <el-date-picker v-model="from" type="datetime" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandLegacyRetention.to')">
          <el-date-picker v-model="to" type="datetime" />
        </el-form-item>
        <el-button type="primary" :loading="auditBusy" @click="loadAudits(false)">
          {{ t('admin.v2.secondhandLegacyRetention.search') }}
        </el-button>
      </el-form>
      <el-table v-loading="auditBusy" :data="audits" row-key="id" size="small">
        <el-table-column prop="contentFamily" :label="t('admin.v2.secondhandLegacyRetention.family')" min-width="170" />
        <el-table-column prop="contentId" :label="t('admin.v2.secondhandLegacyRetention.contentId')" min-width="230" />
        <el-table-column prop="action" :label="t('admin.v2.secondhandLegacyRetention.action')" width="130" />
        <el-table-column prop="sourceState" :label="t('admin.v2.secondhandLegacyRetention.sourceState')" width="140" />
        <el-table-column :label="t('admin.v2.secondhandLegacyRetention.firstNoticeAt')" min-width="175">
          <template #default="{ row }">{{ formatRfc3339(row.firstNoticeAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.secondhandLegacyRetention.responseDeadline')" min-width="175">
          <template #default="{ row }">{{ formatRfc3339(row.responseDeadline) }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.secondhandLegacyRetention.actedAt')" min-width="175">
          <template #default="{ row }">{{ formatRfc3339(row.actedAt) }}</template>
        </el-table-column>
        <el-table-column prop="policyRevision" :label="t('admin.v2.secondhandLegacyRetention.policyRevision')" width="110" />
        <el-table-column prop="operatorId" :label="t('admin.v2.secondhandLegacyRetention.operatorId')" min-width="230" />
      </el-table>
      <el-empty v-if="auditLoaded && audits.length === 0" :description="t('admin.v2.secondhandLegacyRetention.empty')" />
      <el-button v-if="auditCursor" :disabled="auditBusy" @click="loadAudits(true)">
        {{ t('admin.v2.secondhandLegacyRetention.loadMore') }}
      </el-button>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import {
  decideSecondhandLegacyPolicyApproval, listSecondhandLegacyOverdueAudits,
  getSecondhandLegacyNoticePolicy, listSecondhandLegacyPolicyApprovals, requestSecondhandLegacyPolicyApproval,
} from '@/v2/api/admin'
import type { components } from '@api-schema'
import { formatRfc3339, SECONDHAND_LEGACY_POLICY_APPROVAL_STATE_DOMAIN } from '@/v2/views/shared/format'
import { presentError } from '@/v2/views/shared/errors'
import { usePermissions } from '@/v2/shared/permissions'

const { t } = useI18n()
type Schemas = components['schemas']
type Approval = Schemas['SecondhandLegacyPolicyApproval']
type Audit = Schemas['SecondhandLegacyOverdueAudit']
const families = ['SECONDHAND_LISTING', 'SECONDHAND_COMMENT', 'FORUM_COMMENT'] as const
const { has, loaded } = usePermissions()
const canRequest = computed(() => loaded.value && has('secondhand.settings'))
const canDecide = computed(() => loaded.value && has('secondhand.retention.approve'))
const canReadApprovals = computed(() => canRequest.value || canDecide.value)
const canAudit = computed(() => loaded.value && has('secondhand.retention.audit'))
const policyRevision = ref<number | null>(null)
const requestReason = ref('')
const requestBusy = ref(false)
const decisionBusy = ref(false)
const approvalBusy = ref(false)
const approvals = ref<Approval[]>([])
const approvalState = ref<Approval['state'] | ''>('')
const approvalCursor = ref<string | null>(null)
const decisionReasons = ref<Record<string, string>>({})
const auditReason = ref('')
const family = ref<(typeof families)[number] | ''>('')
const from = ref<Date | null>(null)
const to = ref<Date | null>(null)
const audits = ref<Audit[]>([])
const auditQuery = shallowRef<Parameters<typeof listSecondhandLegacyOverdueAudits>[0] | null>(null)
const auditCursor = ref<string | null>(null)
const auditBusy = ref(false)
const auditLoaded = ref(false)

function displayedApprovalState(row: Approval): string {
  if (row.state === 'PENDING' && Date.parse(row.expiresAt) <= Date.now()) {
    return approvalStateLabel('EXPIRED')
  }
  return approvalStateLabel(row.state)
}

function approvalStateLabel(state: Approval['state']): string {
  return state === 'EXPIRED' ? t('admin.v2.secondhandLegacyRetention.stateExpired') : state
}

function isApprovalActionable(row: Approval): boolean {
  return row.state === 'PENDING' && Date.parse(row.expiresAt) > Date.now()
}

function fail(cause: unknown): void {
  ElMessage.error(presentError(cause).text || t('admin.v2.secondhandLegacyRetention.actionFailed'))
}

async function requestApproval(): Promise<void> {
  if (!canRequest.value || policyRevision.value === null || requestBusy.value || requestReason.value.trim().length < 4) return
  requestBusy.value = true
  try {
    await requestSecondhandLegacyPolicyApproval({ expectedPolicyRevision: policyRevision.value,
      reason: requestReason.value.trim() })
    requestReason.value = ''
    ElMessage.success(t('admin.v2.secondhandLegacyRetention.requestSuccess'))
    await loadApprovals(false)
  } catch (cause) { fail(cause) } finally { requestBusy.value = false }
}

async function decide(id: string, decision: 'APPROVE' | 'REJECT'): Promise<void> {
  const reason = decisionReasons.value[id]?.trim() ?? ''
  if (!canDecide.value || decisionBusy.value || reason.length < 4) return
  decisionBusy.value = true
  try {
    await decideSecondhandLegacyPolicyApproval(id, { decision, reason })
    ElMessage.success(t('admin.v2.secondhandLegacyRetention.decisionSuccess'))
    await loadApprovals(false)
  } catch (cause) { fail(cause) } finally { decisionBusy.value = false }
}

async function loadApprovals(more: boolean): Promise<void> {
  if (!canReadApprovals.value || approvalBusy.value) return
  approvalBusy.value = true
  try {
    const page = await listSecondhandLegacyPolicyApprovals({ limit: 50,
      ...(approvalState.value ? { state: approvalState.value } : {}),
      ...(more && approvalCursor.value ? { cursor: approvalCursor.value } : {}) }, { skipCache: true })
    approvals.value = more ? [...approvals.value, ...page.items] : page.items
    approvalCursor.value = page.nextCursor ?? null
  } catch (cause) { fail(cause) } finally { approvalBusy.value = false }
}

async function loadAudits(more: boolean): Promise<void> {
  if (!canAudit.value || auditBusy.value) return
  const reason = auditReason.value.trim()
  if (!more && (reason.length < 4 || (!!from.value !== !!to.value))) return
  const query = more ? auditQuery.value : {
    limit: 50, reason,
    ...(family.value ? { contentFamily: family.value } : {}),
    ...(from.value && to.value ? { from: from.value.toISOString(), to: to.value.toISOString() } : {}),
  }
  if (!query || (more && !auditCursor.value)) return
  auditBusy.value = true
  try {
    const page = await listSecondhandLegacyOverdueAudits({ ...query,
      ...(more && auditCursor.value ? { cursor: auditCursor.value } : {}) }, { skipCache: true })
    auditQuery.value = query
    audits.value = more ? [...audits.value, ...page.items] : page.items
    auditCursor.value = page.nextCursor ?? null
    auditLoaded.value = true
  } catch (cause) { fail(cause) } finally { auditBusy.value = false }
}

watch(canReadApprovals, (allowed) => { if (allowed) void loadApprovals(false) }, { immediate: true })
watch(canRequest, (allowed) => {
  if (!allowed) {
    policyRevision.value = null
    return
  }
  void getSecondhandLegacyNoticePolicy({ skipCache: true })
    .then((policy) => {
      if (canRequest.value && policy.enabled && policy.overdueAction === 'SOFT_DELETE') {
        policyRevision.value = policy.revision
      }
    }).catch(fail)
}, { immediate: true })
defineExpose({ approvals, audits, loadApprovals, loadAudits, requestApproval, decide,
  displayedApprovalState, isApprovalActionable })
</script>

<style scoped>
.v2-legacy-retention { display: grid; gap: 16px; }
.v2-legacy-retention__request { margin-top: 16px; }
.v2-legacy-retention__audit { min-width: 0; }
</style>
