<template>
  <div class="channel-complaints">
    <el-card>
      <template #header>
        <div class="channel-complaints__header">
          <h2>{{ t('admin.v2.secondhandComplaints.title') }}</h2>
          <div class="channel-complaints__header-actions">
            <el-button :disabled="busy" @click="openPolicy">{{ t('admin.v2.secondhandComplaints.policySettings') }}</el-button>
            <el-button type="primary" :disabled="busy" @click="openRegister">{{ t('admin.v2.secondhandComplaints.register') }}</el-button>
          </div>
        </div>
      </template>
      <el-alert class="channel-complaints__note" type="info" :closable="false"
                :title="t('admin.v2.secondhandComplaints.note')" />
      <div class="channel-complaints__filters">
        <el-select v-model="statusFilter" clearable :placeholder="t('admin.v2.secondhandComplaints.allStatus')" @change="reload">
          <el-option v-for="status in statuses" :key="status" :label="statusLabel(status)" :value="status" />
        </el-select>
        <el-select v-model="channelFilter" clearable :placeholder="t('admin.v2.secondhandComplaints.allChannels')" @change="reload">
          <el-option v-for="channel in channels" :key="channel" :label="channelLabel(channel)" :value="channel" />
        </el-select>
        <el-checkbox v-model="overdueOnly" @change="reload">{{ t('admin.v2.secondhandComplaints.overdueOnly') }}</el-checkbox>
        <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
      </div>
      <div v-if="phase === 'loading'" class="channel-complaints__phase">{{ t('admin.v2.common.loading') }}</div>
      <el-result v-else-if="phase === 'error'" icon="error" :title="t('admin.v2.secondhandComplaints.loadFailed')" :sub-title="errorText">
        <template #extra><el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button></template>
      </el-result>
      <template v-else>
        <el-table v-loading="busy" :data="rows" row-key="id" @row-click="openDetail">
          <el-table-column :label="t('admin.v2.secondhandComplaints.colChannel')" width="105">
            <template #default="{ row }">{{ channelLabel(row.channel) }}</template>
          </el-table-column>
          <el-table-column prop="merchantRef" :label="t('admin.v2.secondhandComplaints.colMerchant')" min-width="130" />
          <el-table-column prop="complaintRef" :label="t('admin.v2.secondhandComplaints.colComplaint')" min-width="150" />
          <el-table-column :label="t('admin.v2.secondhandComplaints.localStatusLabel')" width="125">
            <template #default="{ row }"><el-tag>{{ statusLabel(row.localStatus) }}</el-tag></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandComplaints.colOrder')" min-width="160">
            <template #default="{ row }">{{ row.linkedOrder?.orderNo ?? t('admin.v2.secondhandComplaints.unmatched') }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandComplaints.responseDueAt')" min-width="165">
            <template #default="{ row }">
              <template v-if="row.handling">
                {{ formatRfc3339(row.handling.responseDueAt) }}
                <el-tag v-if="row.handling.overdue" type="danger" size="small">{{ t('admin.v2.secondhandComplaints.overdue') }}</el-tag>
              </template>
              <span v-else>{{ t('admin.v2.secondhandComplaints.unassigned') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandComplaints.colChannelState')" min-width="160">
            <template #default="{ row }">{{ row.channelObservation ? channelStatusLabel(row.channelObservation.status) : t('admin.v2.secondhandComplaints.unverified') }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandComplaints.colUpdatedAt')" min-width="170">
            <template #default="{ row }">{{ formatRfc3339(row.updatedAt) }}</template>
          </el-table-column>
          <el-table-column width="100" fixed="right">
            <template #default="{ row }"><el-button text @click.stop="openDetail(row)">{{ t('admin.v2.secondhandComplaints.colView') }}</el-button></template>
          </el-table-column>
        </el-table>
        <el-empty v-if="!rows.length" :description="t('admin.v2.secondhandComplaints.empty')" />
        <div v-if="nextCursor" class="channel-complaints__more">
          <el-button :disabled="busy" @click="loadMore">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="registerOpen" :title="t('admin.v2.secondhandComplaints.registerTitle')" width="560px" destroy-on-close @closed="registerFocus.restore()">
      <el-form label-width="150px">
        <el-form-item :label="t('admin.v2.secondhandComplaints.colChannel')">
          <el-select v-model="registerForm.channel"><el-option v-for="channel in channels" :key="channel" :label="channelLabel(channel)" :value="channel" /></el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandComplaints.colMerchant')"><el-input v-model="registerForm.merchantRef" maxlength="96" /></el-form-item>
        <el-form-item :label="t('admin.v2.secondhandComplaints.colComplaint')"><el-input v-model="registerForm.complaintRef" maxlength="96" /></el-form-item>
        <el-form-item :label="t('admin.v2.secondhandComplaints.reasonLabel')"><el-input v-model="registerForm.reason" type="textarea" maxlength="200" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="registerOpen = false">{{ t('admin.v2.common.cancel') }}</el-button><el-button type="primary" :loading="saving" @click="register">{{ t('admin.v2.secondhandComplaints.register') }}</el-button></template>
    </el-dialog>

    <el-dialog v-model="policyOpen" :title="t('admin.v2.secondhandComplaints.policySettings')" width="560px" destroy-on-close @closed="policyFocus.restore()">
      <el-alert type="info" :closable="false" :title="t('admin.v2.secondhandComplaints.policyHelp')" />
      <el-form label-width="170px" :disabled="policySaving">
        <el-form-item :label="t('admin.v2.secondhandComplaints.policyChannel')">
          <el-select v-model="policyScope.channel" clearable @change="loadPolicy">
            <el-option v-for="channel in channels" :key="channel" :label="channelLabel(channel)" :value="channel" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="policyScope.channel" :label="t('admin.v2.secondhandComplaints.colMerchant')">
          <el-input v-model="policyScope.merchantRef" maxlength="96" clearable
            @change="loadPolicy" />
        </el-form-item>
        <el-alert v-if="policyError" type="error" :closable="false" :title="policyError" />
        <el-form-item :label="t('admin.v2.secondhandComplaints.policyEnabled')">
          <el-switch v-model="policyForm.enabled" />
        </el-form-item>
        <el-form-item v-if="policyForm.enabled" :label="t('admin.v2.secondhandComplaints.responseMinutes')">
          <el-input-number v-model="policyForm.responseMinutes" :min="1" :max="43200" :step="15" />
        </el-form-item>
        <el-form-item v-if="policyForm.enabled" :label="t('admin.v2.secondhandComplaints.defaultEscalationAssignee')">
          <el-select v-model="policyForm.escalationAssignee" clearable filterable remote
            :remote-method="searchPolicyAssignees" :loading="policyAssigneeLoading"
            :placeholder="t('admin.v2.secondhandComplaints.defaultEscalationAssigneeOptional')">
            <el-option v-for="assignee in policyAssignees" :key="assignee.id" :value="assignee.id"
              :label="`${assignee.displayName} · ${assignee.id}`" />
            <template v-if="policyAssigneeCursor || policyAssigneeError" #footer>
              <el-button :loading="policyAssigneeLoading"
                @click.stop="searchPolicyAssignees(policyAssigneeQuery, !!policyAssigneeCursor)">
                {{ policyAssigneeError ? t('admin.v2.common.retry') : t('admin.v2.common.loadMore') }}
              </el-button>
            </template>
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandComplaints.reasonLabel')">
          <el-input v-model="policyForm.reason" type="textarea" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="policyOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="policySaving" :disabled="!policyReady" @click="savePolicy">
          {{ t('admin.v2.common.save') }}
        </el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="detailOpen" :title="t('admin.v2.secondhandComplaints.detailTitle')" size="min(680px, 94vw)" destroy-on-close @close="closeDetail">
      <el-skeleton v-if="detailLoading" :rows="6" animated />
      <el-alert v-else-if="detailError" type="error" :closable="false" :title="detailError" />
      <el-form v-else-if="detail" label-width="180px" :disabled="busy">
        <el-descriptions :column="1" border>
          <el-descriptions-item :label="t('admin.v2.secondhandComplaints.colChannel')">{{ channelLabel(detail.channel) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandComplaints.colMerchant')">{{ detail.merchantRef }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandComplaints.colComplaint')">{{ detail.complaintRef }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandComplaints.colCreatedAt')">{{ formatRfc3339(detail.createdAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandComplaints.assignee')">
              <code v-if="detail.handling?.assigneeId">{{ detail.handling.assigneeId }}</code>
              <span v-else-if="detail.handling">{{ t('admin.v2.secondhandComplaints.unassigned') }}</span>
            <span v-else>{{ t('admin.v2.secondhandComplaints.unassigned') }}</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.handling" :label="t('admin.v2.secondhandComplaints.responseDueAt')">
            {{ formatRfc3339(detail.handling.responseDueAt) }}
            <el-tag v-if="detail.handling.overdue" type="danger" size="small">{{ t('admin.v2.secondhandComplaints.overdue') }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.handling?.escalatedAt" :label="t('admin.v2.secondhandComplaints.escalatedAt')">
            {{ formatRfc3339(detail.handling.escalatedAt) }} · <code>{{ detail.handling.escalatedBy }}</code>
          </el-descriptions-item>
        </el-descriptions>
        <el-form-item :label="t('admin.v2.secondhandComplaints.localStatusLabel')">
          <el-select v-model="editForm.localStatus"><el-option v-for="status in statuses" :key="status" :label="statusLabel(status)" :value="status" /></el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandComplaints.orderNoLabel')">
          <el-input v-model="editForm.orderNo" maxlength="64" clearable :placeholder="t('admin.v2.secondhandComplaints.orderNoHint')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandComplaints.colChannelState')">
          <el-select v-model="editForm.channelStatus" clearable :placeholder="t('admin.v2.secondhandComplaints.unverified')">
            <el-option v-for="status in channelStatuses" :key="status" :label="channelStatusLabel(status)" :value="status" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="editForm.channelStatus" :label="t('admin.v2.secondhandComplaints.sourceRefLabel')">
          <el-input v-model="editForm.sourceRef" maxlength="96" />
        </el-form-item>
        <template v-if="detail.localStatus !== 'CLOSED' && editForm.localStatus !== 'CLOSED'">
          <el-form-item>
            <el-checkbox v-model="editForm.changeHandling" @change="toggleHandling">
              {{ t('admin.v2.secondhandComplaints.changeHandling') }}
            </el-checkbox>
          </el-form-item>
          <template v-if="editForm.changeHandling">
            <el-form-item :label="t('admin.v2.secondhandComplaints.assignee')">
              <el-select v-model="editForm.assigneeId" filterable remote :remote-method="searchAssignees" :loading="assigneeLoading"
                :placeholder="editForm.escalate ? t('admin.v2.secondhandComplaints.defaultEscalationAssigneeOptional') : ''">
                <el-option v-for="assignee in assigneeOptions" :key="assignee.id" :value="assignee.id"
                           :label="`${assignee.displayName} · ${assignee.id}`" />
                <template v-if="assigneeCursor || assigneeError" #footer>
                  <el-button :loading="assigneeLoading" @click.stop="searchAssignees(assigneeQuery, !!assigneeCursor)">
                    {{ assigneeError ? t('admin.v2.common.retry') : t('admin.v2.common.loadMore') }}
                  </el-button>
                </template>
              </el-select>
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandComplaints.responseDueAt')">
              <el-input v-model="editForm.responseDueAt" placeholder="2026-12-10T15:00:00+08:00" />
            </el-form-item>
            <el-form-item v-if="detail.handling">
              <el-checkbox v-model="editForm.escalate">{{ t('admin.v2.secondhandComplaints.escalate') }}</el-checkbox>
            </el-form-item>
          </template>
        </template>
        <el-form-item :label="t('admin.v2.secondhandComplaints.reasonLabel')"><el-input v-model="editForm.reason" type="textarea" maxlength="200" /></el-form-item>
        <el-descriptions v-if="detail.channelObservation" :column="1" border>
          <el-descriptions-item :label="t('admin.v2.secondhandComplaints.verifiedAt')">{{ formatRfc3339(detail.channelObservation.verifiedAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandComplaints.verifiedBy')"><code>{{ detail.channelObservation.verifiedBy }}</code></el-descriptions-item>
        </el-descriptions>
        <el-button type="primary" :loading="saving" @click="save">{{ t('admin.v2.common.save') }}</el-button>
      </el-form>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import { presentError } from '@/v2/views/shared/errors'
import { useDialogFocusReturn } from '@/v2/shared/dialog-focus'
import { formatRfc3339, isRfc3339, SECONDHAND_CHANNEL_COMPLAINT_CHANNEL_DOMAIN } from '@/v2/views/shared/format'
import {
  getSecondhandChannelComplaint, listSecondhandChannelComplaints, listSecondhandChannelComplaintAssignees,
  getSecondhandChannelComplaintPolicy, registerSecondhandChannelComplaint,
  updateSecondhandChannelComplaint, updateSecondhandChannelComplaintPolicy,
  type ComplaintAssignee, type SecondhandChannelComplaint, type SecondhandChannelComplaintPolicy,
} from '@/v2/api/secondhandChannelComplaints'

const { t } = useI18n()
const statuses = ['OPEN', 'IN_PROGRESS', 'CLOSED'] as const
const channelStatuses = ['RECEIVED', 'ACTION_REQUIRED', 'PROCESSING', 'CLOSED'] as const
const channels = SECONDHAND_CHANNEL_COMPLAINT_CHANNEL_DOMAIN
type LocalStatus = typeof statuses[number]
type Channel = typeof channels[number]
type ChannelStatus = typeof channelStatuses[number]
const LOCAL_STATUS_LABELS: Record<LocalStatus, string> = {
  OPEN: 'admin.v2.secondhandComplaints.local.OPEN',
  IN_PROGRESS: 'admin.v2.secondhandComplaints.local.IN_PROGRESS',
  CLOSED: 'admin.v2.secondhandComplaints.local.CLOSED',
}
const CHANNEL_LABELS: Record<Channel, string> = {
  WECHAT: 'admin.v2.secondhandComplaints.provider.WECHAT',
  TIANQUE: 'admin.v2.secondhandComplaints.provider.TIANQUE',
}
const CHANNEL_STATUS_LABELS: Record<ChannelStatus, string> = {
  RECEIVED: 'admin.v2.secondhandComplaints.channel.RECEIVED',
  ACTION_REQUIRED: 'admin.v2.secondhandComplaints.channel.ACTION_REQUIRED',
  PROCESSING: 'admin.v2.secondhandComplaints.channel.PROCESSING',
  CLOSED: 'admin.v2.secondhandComplaints.channel.CLOSED',
}
const phase = ref<'loading' | 'ready' | 'error'>('loading')
const busy = ref(false)
const saving = ref(false)
const errorText = ref('')
const rows = ref<SecondhandChannelComplaint[]>([])
const nextCursor = ref<string | null>(null)
const statusFilter = ref<LocalStatus>()
const channelFilter = ref<Channel>()
const overdueOnly = ref(false)
const registerOpen = ref(false)
const policyOpen = ref(false)
const policySaving = ref(false)
const policyLoading = ref(false)
const policyError = ref('')
const policyScope = reactive({ channel: '' as Channel | '', merchantRef: '' })
const policyQuery = computed(() => ({
  channel: policyScope.channel || null,
  merchantRef: policyScope.channel ? policyScope.merchantRef.trim() || null : null,
}))
const loadedPolicyScope = ref<string | null>(null)
const policyReady = computed(() => !policyLoading.value && loadedPolicyScope.value === JSON.stringify(policyQuery.value))
const policyForm = reactive({ enabled: false, responseMinutes: 60, escalationAssignee: '', expectedVersion: 0, reason: '' })
const policyAssignees = ref<ComplaintAssignee[]>([])
const policyAssigneeQuery = ref('')
const policyAssigneeCursor = ref<string | null>(null)
const policyAssigneeLoading = ref(false)
const policyAssigneeError = ref(false)
let policyGeneration = 0
let policyAssigneeGeneration = 0
const registerFocus = useDialogFocusReturn()
const policyFocus = useDialogFocusReturn()
const detailOpen = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detail = ref<SecondhandChannelComplaint>()
const registerForm = reactive({ channel: 'WECHAT' as Channel, merchantRef: '', complaintRef: '', reason: '' })
const editForm = reactive({ localStatus: 'OPEN' as LocalStatus, orderNo: '', channelStatus: '' as '' | ChannelStatus,
  sourceRef: '', reason: '', changeHandling: false, assigneeId: '', responseDueAt: '', escalate: false })
let generation = 0
let detailGeneration = 0
let assigneeGeneration = 0
const assigneeOptions = ref<ComplaintAssignee[]>([])
const assigneeQuery = ref('')
const assigneeCursor = ref<string | null>(null)
const assigneeLoading = ref(false)
const assigneeError = ref(false)

async function openPolicy(): Promise<void> {
  policyFocus.remember()
  policyOpen.value = true
  policyScope.channel = ''
  policyScope.merchantRef = ''
  policyForm.reason = ''
  await Promise.all([loadPolicy(), searchPolicyAssignees('')])
}

async function loadPolicy(): Promise<void> {
  const current = ++policyGeneration
  const { channel, merchantRef } = policyQuery.value
  const scope = JSON.stringify(policyQuery.value)
  loadedPolicyScope.value = null
  policyLoading.value = true
  policyError.value = ''
  try {
    const query = { ...(channel ? { channel } : {}), ...(merchantRef ? { merchantRef } : {}) }
    const policy = await getSecondhandChannelComplaintPolicy(query)
    if (current !== policyGeneration) return
    applyPolicy(policy)
    loadedPolicyScope.value = scope
  } catch (cause) {
    if (current === policyGeneration) policyError.value = errorTextOf(cause, 'admin.v2.secondhandComplaints.policyLoadFailed')
  } finally { if (current === policyGeneration) policyLoading.value = false }
}

function applyPolicy(policy: SecondhandChannelComplaintPolicy): void {
  policyForm.enabled = policy.enabled
  policyForm.responseMinutes = policy.responseMinutes ?? 60
  policyForm.escalationAssignee = policy.escalationAssignee ?? ''
  policyForm.expectedVersion = policy.version
  policyForm.reason = ''
}

async function searchPolicyAssignees(q: string, more = false): Promise<void> {
  const sequence = ++policyAssigneeGeneration
  policyAssigneeQuery.value = q
  if (!more) {
    policyAssignees.value = []
    policyAssigneeCursor.value = null
  }
  policyAssigneeLoading.value = true
  policyAssigneeError.value = false
  try {
    const page = await listSecondhandChannelComplaintAssignees({ q: q.trim(), limit: 20,
      ...(more && policyAssigneeCursor.value ? { cursor: policyAssigneeCursor.value } : {}) })
    if (sequence !== policyAssigneeGeneration) return
    policyAssignees.value = [...policyAssignees.value, ...page.items]
    policyAssigneeCursor.value = page.nextCursor ?? null
  } catch { if (sequence === policyAssigneeGeneration) policyAssigneeError.value = true }
  finally { if (sequence === policyAssigneeGeneration) policyAssigneeLoading.value = false }
}

async function savePolicy(): Promise<void> {
  if (policySaving.value || !policyReady.value) return
  if (policyForm.reason.trim().length < 4 || (policyForm.enabled
      && (!Number.isInteger(policyForm.responseMinutes) || policyForm.responseMinutes < 1 || policyForm.responseMinutes > 43200))) {
    await ElMessageBox.alert(t('admin.v2.secondhandComplaints.policyValidation'))
    return
  }
  policySaving.value = true
  try {
    const updated = await updateSecondhandChannelComplaintPolicy({
      ...policyQuery.value,
      enabled: policyForm.enabled,
      responseMinutes: policyForm.enabled ? policyForm.responseMinutes : null,
      escalationAssignee: policyForm.enabled ? policyForm.escalationAssignee || null : null,
      expectedVersion: policyForm.expectedVersion,
      reason: policyForm.reason.trim(),
    })
    applyPolicy(updated)
    ElMessageBox.alert(t('admin.v2.secondhandComplaints.policySaved'))
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, 'admin.v2.secondhandComplaints.saveFailed'))
  } finally { policySaving.value = false }
}

function errorTextOf(cause: unknown, key: string): string { return presentError(cause).text || t(key) }
function statusLabel(status: LocalStatus): string { return status in LOCAL_STATUS_LABELS ? t(LOCAL_STATUS_LABELS[status]) : '' }
function channelStatusLabel(status: ChannelStatus): string { return status in CHANNEL_STATUS_LABELS ? t(CHANNEL_STATUS_LABELS[status]) : '' }
function channelLabel(channel: Channel): string { return channel in CHANNEL_LABELS ? t(CHANNEL_LABELS[channel]) : '' }

function openRegister(): void {
  registerFocus.remember()
  registerOpen.value = true
}

function filters() {
  return { limit: 50, ...(statusFilter.value ? { status: statusFilter.value } : {}),
    ...(channelFilter.value ? { channel: channelFilter.value } : {}), ...(overdueOnly.value ? { overdueOnly: true } : {}) }
}

async function reload(): Promise<void> {
  const current = ++generation
  phase.value = 'loading'
  errorText.value = ''
  busy.value = true
  try {
    const result = await listSecondhandChannelComplaints(filters())
    if (current !== generation) return
    rows.value = result.items
    nextCursor.value = result.nextCursor
    phase.value = 'ready'
  } catch (cause) {
    if (current !== generation) return
    errorText.value = errorTextOf(cause, 'admin.v2.secondhandComplaints.loadFailed')
    phase.value = 'error'
  } finally { if (current === generation) busy.value = false }
}

async function loadMore(): Promise<void> {
  const cursor = nextCursor.value
  if (!cursor || busy.value) return
  const current = generation
  busy.value = true
  try {
    const result = await listSecondhandChannelComplaints({ cursor, ...filters() })
    if (current !== generation) return
    rows.value.push(...result.items)
    nextCursor.value = result.nextCursor
  } catch (cause) {
    if (current === generation) await ElMessageBox.alert(errorTextOf(cause, 'admin.v2.secondhandComplaints.loadFailed'))
  } finally { if (current === generation) busy.value = false }
}

async function register(): Promise<void> {
  if (saving.value) return
  if (!registerForm.merchantRef.trim() || !registerForm.complaintRef.trim() || registerForm.reason.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandComplaints.registerValidation'))
    return
  }
  saving.value = true
  try {
    await registerSecondhandChannelComplaint({ ...registerForm, reason: registerForm.reason.trim() })
    registerOpen.value = false
    registerForm.merchantRef = ''
    registerForm.complaintRef = ''
    registerForm.reason = ''
    await reload()
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, 'admin.v2.secondhandComplaints.saveFailed'))
  } finally { saving.value = false }
}

async function openDetail(row: SecondhandChannelComplaint): Promise<void> {
  detailOpen.value = true
  detailLoading.value = true
  detailError.value = ''
  const current = ++detailGeneration
  ++assigneeGeneration
  detail.value = undefined
  try {
    const value = await getSecondhandChannelComplaint(row.id)
    if (current !== detailGeneration) return
    detail.value = value
    editForm.localStatus = value.localStatus
    editForm.orderNo = value.linkedOrder?.orderNo ?? ''
    editForm.channelStatus = value.channelObservation?.status as ChannelStatus | undefined ?? ''
    editForm.sourceRef = value.channelObservation?.sourceRef ?? ''
    editForm.reason = ''
    resetHandling(value)
  } catch (cause) {
    if (current === detailGeneration) detailError.value = errorTextOf(cause, 'admin.v2.secondhandComplaints.loadFailed')
  } finally { if (current === detailGeneration) detailLoading.value = false }
}

function closeDetail(): void {
  ++detailGeneration
  ++assigneeGeneration
}

function resetHandling(value: SecondhandChannelComplaint): void {
  editForm.changeHandling = false
  editForm.assigneeId = value.handling?.assigneeId ?? ''
  editForm.responseDueAt = value.handling?.responseDueAt ?? ''
  editForm.escalate = false
}

function toggleHandling(): void {
  if (editForm.changeHandling) void searchAssignees('')
}

async function searchAssignees(q: string, more = false): Promise<void> {
  const sequence = ++assigneeGeneration
  assigneeQuery.value = q
  if (!more) {
    assigneeOptions.value = []
    assigneeCursor.value = null
  }
  assigneeLoading.value = true
  assigneeError.value = false
  try {
    const page = await listSecondhandChannelComplaintAssignees({ q: q.trim(), limit: 20,
      ...(more && assigneeCursor.value ? { cursor: assigneeCursor.value } : {}) })
    if (sequence !== assigneeGeneration) return
    assigneeOptions.value = [...assigneeOptions.value, ...page.items]
    assigneeCursor.value = page.nextCursor ?? null
  } catch { if (sequence === assigneeGeneration) assigneeError.value = true }
  finally { if (sequence === assigneeGeneration) assigneeLoading.value = false }
}

async function save(): Promise<void> {
  const current = detail.value
  if (!current || saving.value) return
  const sourceRef = editForm.sourceRef.trim()
  const channelStatus = editForm.channelStatus
  const verification = channelStatus && (channelStatus !== current.channelObservation?.status
      || sourceRef !== current.channelObservation.sourceRef) ? { status: channelStatus, sourceRef } : null
  if (editForm.reason.trim().length < 4 || (verification && !sourceRef)) {
    await ElMessageBox.alert(t('admin.v2.secondhandComplaints.updateValidation'))
    return
  }
  const handlingChanged = editForm.changeHandling && editForm.localStatus !== 'CLOSED' && current.localStatus !== 'CLOSED'
  const due = editForm.responseDueAt.trim()
  const orderNo = editForm.orderNo.trim()
  const includeOrderNo = !!orderNo || (handlingChanged && !!current.linkedOrder)
  if (handlingChanged && ((!editForm.assigneeId && !editForm.escalate) || !isRfc3339(due) || !Number.isFinite(Date.parse(due))
      || (editForm.escalate && editForm.assigneeId === current.handling?.assigneeId))) {
    await ElMessageBox.alert(t('admin.v2.secondhandComplaints.handlingValidation'))
    return
  }
  const requestGeneration = detailGeneration
  saving.value = true
  try {
    const updated = await updateSecondhandChannelComplaint(current.id, {
      expectedVersion: current.version, localStatus: editForm.localStatus,
      ...(includeOrderNo ? { orderNo } : {}),
      ...(verification ? { channelVerification: verification } : {}),
      ...(handlingChanged ? { handling: { assigneeId: editForm.assigneeId || null, responseDueAt: due, escalate: editForm.escalate } } : {}),
      reason: editForm.reason.trim(),
    })
    if (requestGeneration === detailGeneration) {
      detail.value = updated
      editForm.reason = ''
      resetHandling(updated)
    }
    await reload()
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, 'admin.v2.secondhandComplaints.saveFailed'))
    if (requestGeneration === detailGeneration && presentError(cause).kind === 'conflict') await openDetail(current)
  } finally { saving.value = false }
}

onMounted(reload)
</script>

<style scoped>
.channel-complaints__header { display: flex; align-items: center; justify-content: space-between; }
.channel-complaints__header h2 { margin: 0; }
.channel-complaints__note { margin-bottom: 14px; }
.channel-complaints__filters { display: flex; gap: 10px; margin-bottom: 12px; }
.channel-complaints__header-actions { display: flex; gap: 8px; }
.channel-complaints__phase { padding: 28px; text-align: center; }
.channel-complaints__more { display: flex; justify-content: center; padding: 14px; }
</style>
