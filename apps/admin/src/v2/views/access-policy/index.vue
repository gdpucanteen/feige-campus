<template>
  <el-card class="v2-access-policy">
    <template #header>
      <div class="v2-access-policy__bar">
        <strong>{{ t('admin.v2.accessPolicy.title') }}</strong>
        <el-input v-model="schoolId" class="v2-access-policy__school" :placeholder="t('admin.v2.accessPolicy.schoolPlaceholder')" clearable @keyup.enter="load" />
        <el-button :loading="loading" @click="load">{{ t('admin.v2.accessPolicy.loadButton') }}</el-button>
      </div>
    </template>
    <el-alert v-if="loadError" type="error" :title="loadError" :closable="false" />
    <el-empty v-else-if="!policy" :description="t('admin.v2.accessPolicy.notLoaded')" />
    <template v-else>
      <p>{{ t('admin.v2.common.colTenant') }} {{ policy.tenantId }} · {{ labels('effective') }} v{{ policy.policyVersion }} · {{ labels(policy.current.source) }}</p>
      <p v-if="policy.draft">{{ labels('draft') }} v{{ policy.draft.version }} · {{ labels(policy.draft.status) }} {{ policy.draft.scheduledAt && displayInstant(policy.draft.scheduledAt) }}</p>
      <p v-if="policy.draft?.status === 'SCHEDULED'">{{ labels('cancelBeforeEdit') }}</p>
      <el-alert v-if="policy.draft?.failureCode" type="warning" :closable="false" :title="labels(policy.draft.failureCode === 'TENANT_DISABLED' ? 'schoolDisabled' : 'dispatchFailed')">
        {{ policy.draft.failureCode }} · {{ labels('attempts') }} {{ policy.draft.attempts }}
        <span v-if="policy.draft.retryAt"> · {{ labels('retryAt') }} {{ displayInstant(policy.draft.retryAt) }}</span>
      </el-alert>
      <el-alert v-if="comparison" type="warning" :closable="false" :title="labels('conflict') + ' v' + comparison.policyVersion">
        {{ labels('effective') }} · {{ modeText(comparison.current.proposal.mode) }} · {{ labels('intake') }} {{ gate(comparison.current.proposal.studentVerificationEnabled) }}
        <p>{{ labels('draftConflict') }} v{{ policy.draft?.version ?? 0 }} → v{{ comparison.draft?.version ?? 0 }}</p>
        <p>{{ labels('localDraft') }} · {{ modeText(form.mode) }} · {{ labels('intake') }} {{ gate(form.studentVerificationEnabled) }}</p>
        <p>{{ labels('remoteDraft') }} · {{ modeText(remoteProposal.mode) }} · {{ labels('intake') }} {{ gate(remoteProposal.studentVerificationEnabled) }}</p>
        <p v-for="entry in conflictActions" :key="entry">{{ entry }}</p>
        <el-button @click="adoptComparison">{{ labels('rebase') }}</el-button>
      </el-alert>
      <el-form label-width="auto" :disabled="saving">
        <el-form-item :label="labels('template')">
          <el-radio-group v-model="template" @change="prefill">
            <el-radio-button v-for="item in templates" :key="item" :value="item">{{ labels(item) }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.accessPolicy.labelMode')">
          <el-select v-model="form.mode"><el-option v-for="mode in modes" :key="mode" :label="modeText(mode)" :value="mode" /></el-select>
        </el-form-item>
        <el-form-item :label="labels('intake')">
          <el-switch v-model="form.studentVerificationEnabled" />
          <span>{{ labels('intakeHint') }}</span>
        </el-form-item>
        <el-form-item :label="labels('action')">
          <el-input v-model="search" :placeholder="labels('search')" clearable />
          <el-select v-model="group" clearable :placeholder="labels('group')"><el-option v-for="g in groups" :key="g" :label="labels(g)" :value="g" /></el-select>
        </el-form-item>
        <el-table :data="filtered" max-height="388" row-key="key">
          <el-table-column :label="labels('action')" min-width="140"><template #default="{ row }">{{ actionLabel(row) }}</template></el-table-column>
          <el-table-column v-for="column in columns" :key="column" :label="labels(column)" min-width="130">
            <template #default="{ row }">
              <el-select v-if="row.wiring === 'CONFIGURABLE'" :model-value="form.actions[row.key]?.[column] ?? 'INHERIT'" @update:model-value="setColumn(row.key,column,$event)">
                <el-option v-for="value in settings" :key="value" :label="labels(value)" :value="value" />
              </el-select>
              <span v-else>{{ labels(row[column].baseline) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="labels('wiring')" min-width="125"><template #default="{ row }">{{ labels(row.wiring) }}</template></el-table-column>
        </el-table>
        <p>{{ labels('objectHint') }}</p>
        <p v-if="unwiredIntent">{{ labels('intentHint') }} ({{ unwiredIntent }})</p>
        <el-form-item :label="labels('changes')"><span>{{ differences.join(' · ') || labels('noChanges') }}</span></el-form-item>
        <el-form-item :label="t('admin.v2.accessPolicy.labelReason')" required>
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="512" show-word-limit :placeholder="t('admin.v2.accessPolicy.reasonPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.users.labelOtp')">
          <el-input v-model="otpCode" maxlength="16" :placeholder="t('admin.v2.verification.otpPlaceholder')" />
        </el-form-item>
        <div class="actions">
          <el-button @click="preview">{{ labels('preview') }}</el-button>
          <el-button type="primary" :disabled="!!comparison || !!unwiredIntent || policy.draft?.status === 'SCHEDULED'" @click="save('SAVE')">{{ labels('save') }}</el-button>
          <el-button :disabled="!publishable" @click="save('PUBLISH')">{{ labels('publish') }}</el-button>
          <el-button @click="resetForm">{{ t('admin.v2.accessPolicy.reloadButton') }}</el-button>
        </div>
        <el-collapse>
          <el-collapse-item :title="labels('schedule')">
            <p>{{ labels('timeZone') }} · {{ operatorZone }}<span v-if="scheduledAt"> · {{ scheduledAt.toISOString() }}</span></p>
            <el-date-picker v-model="scheduledAt" type="datetime" />
            <el-button :disabled="!schedulable || !scheduledAt" @click="save('SCHEDULE')">{{ labels('schedule') }}</el-button>
            <el-button :disabled="!!comparison || policy.draft?.status !== 'SCHEDULED'" @click="save('CANCEL')">{{ labels('cancel') }}</el-button>
          </el-collapse-item>
          <el-collapse-item :title="labels('history')">
            <p v-for="op in policy.operations" :key="op.draftVersion">{{ labels(operationLabels[op.operation] ?? op.operation) }} · {{ displayInstant(op.at) }} · {{ op.actor }} · {{ op.reason }}
              <span v-if="op.scheduledAt"> · {{ labels('schedule') }} {{ displayInstant(op.scheduledAt) }}</span>
              <span v-if="op.rollbackVersion"> · v{{ op.rollbackVersion }} → v{{ op.policyVersion }}</span>
            </p>
            <el-button v-if="policy.nextOperationBefore" :loading="paging.operations" @click="loadOlder('operations')">{{ labels('moreOperations') }}</el-button>
            <p v-for="r in policy.history" :key="r.version">v{{ r.version }} · {{ displayInstant(r.at) }} · {{ r.reason }} · {{ modeText(r.proposal.mode) }} · {{ labels('intake') }} {{ gate(r.proposal.studentVerificationEnabled) }}
              <el-button v-if="r.version < policy.policyVersion" :disabled="!!comparison" @click="save('ROLLBACK',r.version)">{{ labels('rollback') }}</el-button>
            </p>
            <el-button v-if="policy.nextHistoryBefore" :loading="paging.history" @click="loadOlder('history')">{{ labels('moreHistory') }}</el-button>
          </el-collapse-item>
        </el-collapse>
        <section v-if="previewed">
          <h3>{{ labels('preview') }}</h3>
          <p>{{ labels('previewHint') }}</p>
          <p>{{ labels('intake') }} · {{ gate(previewed.newApplications) }} · {{ labels('pendingReview') }} {{ gate(previewed.pendingReviewContinues) }}</p>
          <p>{{ labels('readerScenario') }} · {{ labels('unverified') }} {{ gate(previewed.unverifiedReader) }} · {{ labels('sameSchool') }} {{ gate(previewed.verifiedSameSchoolReader) }} · {{ labels('otherSchool') }} {{ gate(previewed.verifiedOtherSchoolReader) }}</p>
          <p v-for="row in previewed.actions" :key="row.key">{{ actionLabel(row) }} · {{ labels('unverified') }} {{ decisionText(row.unverified) }} · {{ labels('verified') }} {{ decisionText(row.verified) }}</p>
        </section>
      </el-form>
    </template>
  </el-card>
</template>

<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import type { components } from '@api-schema'
import { getSchoolPolicyWorkspace, previewSchoolPolicy, schoolPolicyCommand } from '../../api/admin'
import { verificationSession } from '../../api/session'
import { me } from '../../api/auth'
import { describeActionFailure, describeLoadFailure, presentError } from '../shared/errors'
import { formatRfc3339 } from '../shared/format'

type S = components['schemas']
type Workspace = S['SchoolPolicyWorkspace']
type Proposal = S['SchoolPolicyProposal']
type Command = S['SchoolPolicyWorkflowCommand']
type Column = keyof S['PolicyActionColumns']
const { t } = useI18n()
const labels = (key: string) => t(`admin.v2.policyWorkflow.${key}`)
function actionLabel(row: { key: string; label: string }): string {
  return row.key === 'growth.incentive.join' ? labels('action_growth_incentive_join') : row.label
}
const modeText = (mode: Proposal['mode']) => t(`admin.v2.accessPolicy.mode_${mode}`)
const gate = (value: boolean) => value ? t('admin.v2.accessPolicy.gateOn') : t('admin.v2.accessPolicy.gateOff')
const operationLabels: Record<string,string> = {SAVE:'save',PUBLISH:'publish',SCHEDULE:'schedule',CANCEL:'cancel',ROLLBACK:'rollback'}
const modes = ['OFF','VERIFIED_ONLY','VERIFIED_SAME_SCHOOL'] as const
const operatorZone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC'
function displayInstant(instant: string) { return formatRfc3339(instant) + ' (' + operatorZone + ' · ' + instant + ')' }
const templates = ['custom','open','postOnly'] as const
const settings = ['INHERIT','ALLOW','DENY'] as const
const columns = ['unverified','verified'] as const
function decisionText(decision: S['SchoolActionDecision']) {
  return labels(decision.outcome === 'CONTINUE' ? decision.baseline : decision.outcome)
}
const schoolId = ref('')
const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
const policy = ref<Workspace | null>(null)
const comparison = ref<Workspace | null>(null)
const empty = (): Proposal => ({ mode: 'OFF', studentVerificationEnabled: false, actions: {} })
const form = ref<Proposal>(empty())
const reason = ref('')
const otpCode = ref('')
const group = ref('')
const search = ref('')
const template = ref<string>('custom')
const scheduledAt = ref<Date | null>(null)
const previewed = ref<S['SchoolPolicyPreviewResult'] | null>(null)
const unwiredIntent = ref(0)
let owner = ''
let generation = 0
let mounted = true
const groups = computed(() => [...new Set(policy.value?.actions.map(row => row.group) ?? [])])
const filtered = computed(() => policy.value?.actions.filter(row => (!group.value || row.group === group.value)
  && (actionLabel(row) + ' ' + row.key).toLowerCase().includes(search.value.trim().toLowerCase())) ?? [])
function same(a: Proposal,b: Proposal) { return JSON.stringify(a) === JSON.stringify(b) }
const publishable = computed(() => {
  const draft = policy.value?.draft
  return !!draft && ['DRAFT','SCHEDULED'].includes(draft.status) && draft.baseVersion === policy.value?.policyVersion
    && same(form.value,draft.proposal) && !comparison.value && !unwiredIntent.value
})
const differences = computed(() => {
  const current = policy.value?.current.proposal
  if (!current) return []
  const list: string[] = []
  if (current.mode !== form.value.mode) list.push(modeText(current.mode) + ' → ' + modeText(form.value.mode))
  if (current.studentVerificationEnabled !== form.value.studentVerificationEnabled)
    list.push(labels('intake') + ' ' + gate(current.studentVerificationEnabled) + ' → ' + gate(form.value.studentVerificationEnabled))
  for (const row of policy.value?.actions ?? []) for (const column of columns) {
    const before = current.actions[row.key]?.[column] ?? 'INHERIT'
    const after = form.value.actions[row.key]?.[column] ?? 'INHERIT'
    if (before !== after) list.push(actionLabel(row) + ' ' + labels(column) + ' ' + labels(before) + ' → ' + labels(after))
  }
  return list
})
const schedulable = computed(() => publishable.value || !!policy.value?.draft && policy.value.draft.status === 'FAILED'
  && policy.value.draft.baseVersion === policy.value.policyVersion && same(form.value,policy.value.draft.proposal)
  && !comparison.value && !unwiredIntent.value)
function resetForm() {
  const workspace = policy.value
  const draft = workspace?.draft
  const base = draft && ['DRAFT','SCHEDULED','FAILED'].includes(draft.status) ? draft.proposal : workspace?.current.proposal
  form.value = base ? JSON.parse(JSON.stringify(base)) : empty()
  unwiredIntent.value = 0
  template.value = 'custom'
  reason.value = ''
  otpCode.value = ''
  scheduledAt.value = null
  previewed.value = null
}
function setColumn(key: string,column: Column,value: S['PolicyActionColumns'][Column]) {
  form.value.actions[key] = { ...(form.value.actions[key] ?? {unverified:'INHERIT',verified:'INHERIT'}), [column]:value }
}
function prefill() {
  const selected = template.value
  const current = policy.value?.current.proposal
  if (!current) return
  form.value = JSON.parse(JSON.stringify(current))
  unwiredIntent.value = 0
  if (selected === 'custom') return
  for (const row of policy.value?.actions ?? []) {
    if (row.wiring === 'PROTECTED' || row.wiring === 'UNAVAILABLE') continue
    const pair = { verified: 'ALLOW', unverified: selected === 'postOnly' && (row.group === 'dm' || row.key.startsWith('secondhand.dm.')) ? 'DENY' : 'ALLOW' } as const
    form.value.actions[row.key] = pair
    if (row.wiring !== 'CONFIGURABLE') unwiredIntent.value++
  }
}
function clearScope() {
  generation++
  owner = ''
  policy.value = comparison.value = null
  loading.value = saving.value = false
  loadError.value = ''
  resetForm()
}
watch(schoolId, clearScope, { flush: 'sync' })
watch(form, () => { previewed.value = null }, { deep:true, flush:'sync' })
function guard(id: string, session: string, sequence: number) {
  return () => {
    if (!mounted || sequence !== generation || schoolId.value.trim() !== id || session !== verificationSession())
      throw new Error('School policy session changed')
  }
}
function current(check: () => void) { try { check(); return true } catch { return false } }
function install(workspace: Workspace, session: string) {
  if (workspace.tenantId !== schoolId.value.trim()) throw new Error('Unexpected school policy scope')
  owner = session
  policy.value = workspace
  comparison.value = null
  paging.value = {history:false,operations:false}
  resetForm()
}
async function load() {
  const id = schoolId.value.trim()
  if (!id) return
  const session = verificationSession()
  const check = guard(id,session,++generation)
  loading.value = true
  saving.value = false
  loadError.value = ''
  try {
    const row = await getSchoolPolicyWorkspace(id,{ assertCurrent:check,skipCache:true })
    check()
    install(row,session)
  } catch (error) { if (current(check)) loadError.value = describeLoadFailure(error) }
  finally { if (current(check)) loading.value = false }
}
const paging = ref({history:false,operations:false})
async function loadOlder(stream: 'history' | 'operations') {
  const base = policy.value
  if (!base || owner !== verificationSession() || paging.value[stream]) return
  const before = stream === 'history' ? base.nextHistoryBefore : base.nextOperationBefore
  if (before === null || before === undefined) return
  const check = guard(base.tenantId,owner,generation)
  const pending = paging.value
  pending[stream] = true
  try {
    const next = await getSchoolPolicyWorkspace(base.tenantId,{assertCurrent:check,skipCache:true},
      stream === 'history' ? {historyBefore:before} : {operationBefore:before})
    if (!current(check) || policy.value !== base || next.tenantId !== base.tenantId) return
    if (stream === 'history') {
      base.history.push(...next.history)
      base.nextHistoryBefore = next.nextHistoryBefore
    } else {
      base.operations.push(...next.operations)
      base.nextOperationBefore = next.nextOperationBefore
    }
  } catch (error) { if (current(check)) ElMessage.error(describeLoadFailure(error)) }
  finally { pending[stream] = false }
}
const remoteProposal = computed(() => comparison.value?.draft?.proposal ?? comparison.value?.current.proposal ?? empty())
const conflictActions = computed(() => {
  const entries = []
  const remote = remoteProposal.value.actions
  for (const key of new Set([...Object.keys(form.value.actions),...Object.keys(remote)])) {
    for (const col of columns) {
      const local = form.value.actions[key]?.[col] ?? 'INHERIT'
      const latest = remote[key]?.[col] ?? 'INHERIT'
      if (local !== latest) entries.push(key + ' · ' + labels(col) + ' · ' + labels(local) + ' → ' + labels(latest))
    }
  }
  return entries
})
function adoptComparison() {
  if (!comparison.value || owner !== verificationSession()) return
  policy.value = comparison.value
  comparison.value = null
}
async function preview() {
  const loaded = policy.value
  if (!loaded || owner !== verificationSession() || unwiredIntent.value) return
  const check = guard(loaded.tenantId,owner,generation)
  const sent = JSON.stringify(form.value)
  try {
    const result = await previewSchoolPolicy(loaded.tenantId,{...form.value,expectedVersion:loaded.policyVersion},{assertCurrent:check})
    if (current(check) && JSON.stringify(form.value) === sent) previewed.value = result
  } catch (error) { if (current(check)) ElMessage.error(describeActionFailure(error)) }
}
async function save(operation: Command['operation'] = 'SAVE', rollbackVersion?: number) {
  const loaded = policy.value
  if (!loaded || owner !== verificationSession() || schoolId.value.trim() !== loaded.tenantId || comparison.value || saving.value || loading.value) return
  if (!reason.value.trim()) { ElMessage.warning(t('admin.v2.accessPolicy.reasonRequired')); return }
  if (operation === 'SAVE' && (unwiredIntent.value || loaded.draft?.status === 'SCHEDULED') || operation === 'PUBLISH' && !publishable.value || operation === 'SCHEDULE' && !schedulable.value) return
  const note = reason.value.trim()
  const check = guard(loaded.tenantId,owner,generation)
  const options = { assertCurrent:check,skipCache:true }
  saving.value = true
  try {
    const receipt = await schoolPolicyCommand(loaded.tenantId,{
      operation,expectedVersion:loaded.policyVersion,expectedDraftVersion:loaded.draft?.version ?? 0,reason:note,
      ...(otpCode.value.trim() ? { otpCode:otpCode.value.trim() } : {}),
      ...(operation === 'SAVE' ? form.value : {}),
      ...(operation === 'SCHEDULE' && scheduledAt.value ? { scheduledAt:scheduledAt.value.toISOString() } : {}),
      ...(operation === 'ROLLBACK' ? { rollbackVersion } : {}),
    },options)
    check()
    const updated = await getSchoolPolicyWorkspace(loaded.tenantId, options)
    check()
    install(updated,owner)
    ElMessage.success(t('admin.v2.accessPolicy.saveSuccess',{version:receipt.policyVersion}))
  } catch (error) {
    if (!current(check)) return
    ElMessage.error(describeActionFailure(error))
    if (presentError(error).code === 'OPTIMISTIC_LOCK_CONFLICT') {
      try {
        const latest = await getSchoolPolicyWorkspace(loaded.tenantId,options)
        if (current(check) && latest.tenantId === loaded.tenantId) comparison.value = latest
      } catch (refreshError) { if (current(check)) ElMessage.error(describeLoadFailure(refreshError)) }
    }
  } finally { if (current(check)) saving.value = false }
}
let timer: ReturnType<typeof setInterval> | undefined
onMounted(() => {
  const session = verificationSession()
  const initial = generation
  const check = () => {
    if (!mounted || initial !== generation || session !== verificationSession()) throw new Error('School policy session changed')
  }
  timer = setInterval(() => { if (policy.value && owner !== verificationSession()) clearScope() },200)
  me({skipCache:true,assertCurrent:check}).then(user => {
    if (current(check) && !schoolId.value && user.tenantId) { schoolId.value = user.tenantId; void load() }
  }).catch(() => undefined)
})
onBeforeUnmount(() => { mounted = false; generation++; clearInterval(timer) })
defineExpose({schoolId,loading,saving,policy,form,reason,otpCode,comparison,load,save,resetForm,preview})
</script>

<style scoped>
.v2-access-policy__bar, .actions { display:flex; gap:12px; align-items:center; flex-wrap:wrap; }
.v2-access-policy__school { max-width:260px; }
.el-form { margin-top:16px; }
.el-select { max-width:300px; }
.el-form-item span { margin-left:12px; }
.el-collapse { margin-top:20px; }
</style>
