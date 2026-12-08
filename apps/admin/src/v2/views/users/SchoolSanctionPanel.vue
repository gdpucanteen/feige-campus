<template>
  <section class="school-sanctions">
    <h3>{{ t('admin.schoolSanctions.title') }}</h3>
    <p v-if="error" role="alert">{{ error }}</p>
    <button v-if="loadFailed && !busy" type="button" @click="load">{{ t('admin.schoolSanctions.reload') }}</button>
    <p v-if="!busy && !error && !items.length">{{ t('admin.schoolSanctions.empty') }}</p>
    <p>{{ t('admin.schoolSanctions.permissionNote') }}</p>
    <article v-for="row in items" :key="row.sanctionId">
      <strong>{{ row.publicReason }}</strong>
      <p>{{ row.actions.join('、') }} · {{ timeLabel(row.startsAt) }} → {{ row.endsAt ? timeLabel(row.endsAt) : t('admin.schoolSanctions.noEnd') }}</p>
      <p>{{ t('admin.schoolSanctions.case') }} {{ row.caseReference }} · {{ row.internalEvidence }}</p>
      <p v-if="row.revokedAt">{{ t('admin.schoolSanctions.revoked') }} {{ timeLabel(row.revokedAt) }}</p>
      <button v-else-if="mayRevoke(row)" data-test="revoke-open" type="button" :disabled="busy" @click="selectRevoke(row)">
        {{ t('admin.schoolSanctions.revoke') }}
      </button>
    </article>
    <button v-if="cursor" data-test="load-more" type="button" :disabled="busy" @click="load">{{ t('admin.schoolSanctions.more') }}</button>
    <form v-if="canManage && (actionOptions.length || revokeTarget)" @submit.prevent="write">
      <fieldset :disabled="busy">
        <legend>{{ revokeTarget ? t('admin.schoolSanctions.revoke') + ' · ' + revokeTarget.caseReference : t('admin.schoolSanctions.create') }}</legend>
        <template v-if="!revokeTarget">
          <label v-for="action in actionOptions" :key="action.key">
            <input v-model="draft.actions" type="checkbox" :value="action.key" :disabled="!action.authorized">
            {{ action.label }} · {{ action.baseline }} · {{ action.authorized ? t('admin.schoolSanctions.authorized') : t('admin.schoolSanctions.missingActionPermission') }}
            <small>{{ action.requirements }}</small>
          </label>
          <label>{{ t('admin.schoolSanctions.starts') }} <input v-model="draft.startsAt" type="datetime-local" required></label>
          <label>{{ t('admin.schoolSanctions.ends') }} <input v-model="draft.endsAt" type="datetime-local"></label>
        </template>
        <label>{{ t('admin.schoolSanctions.reason') }} <textarea v-model="draft.publicReason" data-test="public-reason" required maxlength="512" /></label>
        <label>{{ t('admin.schoolSanctions.evidence') }} <textarea v-model="draft.internalEvidence" data-test="evidence" required maxlength="4000" /></label>
        <label>{{ t('admin.schoolSanctions.case') }} <input v-model="draft.caseReference" data-test="case" required maxlength="128"></label>
        <label>{{ t('admin.schoolSanctions.otp') }} <input v-model="draft.otpCode" inputmode="numeric" autocomplete="one-time-code"></label>
        <button v-if="!revokeTarget" type="button" data-test="preview" :disabled="!createBody" @click="preview">{{ t('admin.schoolSanctions.preview') }}</button>
        <ul v-if="previewResult && previewFingerprint === fingerprint">
          <li v-for="action in previewResult.actions" :key="action.actionKey">{{ action.label }} · {{ t('admin.schoolSanctions.overlap', { count: action.overlappingSanctions }) }}</li>
          <li>{{ t('admin.schoolSanctions.expires', { time: draft.endsAt || t('admin.schoolSanctions.noEnd') }) }}</li>
          <li v-for="path in previewResult.fulfillmentPaths" :key="path">{{ path }}</li>
        </ul>
        <button type="submit" :disabled="revokeTarget ? !requiredFields : !previewResult || previewFingerprint !== fingerprint">
          {{ revokeTarget ? t('admin.schoolSanctions.revoke') : t('admin.schoolSanctions.create') }}
        </button>
        <button v-if="revokeTarget" type="button" @click="resetForm">{{ t('admin.schoolSanctions.cancel') }}</button>
      </fieldset>
    </form>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { components } from '@api-schema'
import { generateIdempotencyKey } from '../../api/client'
import { listUserSanctions, previewUserSanction, createUserSanction, revokeUserSanction } from '../../api/admin'

type Schemas = components['schemas']
type Row = Schemas['AdminSchoolUserSanction']
const props = defineProps<{ subjectId: string; canManage: boolean; actionOptions: { key: string; label: string; requirements: string; baseline: string; authorized: boolean }[] }>()
const { t } = useI18n()
const items = ref<Row[]>([])
const cursor = ref<string | null>(null)
const busy = ref(false)
const error = ref('')
const loadFailed = ref(false)
const revokeTarget = ref<Row>()
const previewResult = ref<Schemas['SchoolUserSanctionPreview']>()
const previewFingerprint = ref('')
const attemptKeys = new Map<string, string>()
const draft = reactive({ actions: [] as string[], startsAt: '', endsAt: '', publicReason: '', internalEvidence: '', caseReference: '', otpCode: '' })
const source = computed(() => ({ sourceType: 'ADMIN_USER_DIRECTORY' as const, sourceId: props.subjectId, sourceRole: 'SUBJECT' as const }))
const body = computed(() => ({
  ...source.value, publicReason: draft.publicReason.trim(), internalEvidence: draft.internalEvidence.trim(),
  caseReference: draft.caseReference.trim(), otpCode: draft.otpCode.trim() || undefined,
}))
const requiredFields = computed(() => Boolean(body.value.publicReason && body.value.internalEvidence && body.value.caseReference))
const createBody = computed<Schemas['SchoolUserSanctionCreateRequest'] | null>(() => {
  if (!requiredFields.value || !draft.actions.length || !draft.startsAt) return null
  if (draft.actions.some(key => !props.actionOptions.some(action => action.key === key && action.authorized))) return null
  const start = new Date(draft.startsAt)
  const end = draft.endsAt ? new Date(draft.endsAt) : null
  if (!Number.isFinite(start.getTime()) || (end && (!Number.isFinite(end.getTime()) || end <= start))) return null
  return { ...body.value, actions: [...draft.actions], startsAt: start.toISOString(), endsAt: end?.toISOString() ?? null }
})
const fingerprint = computed(() => JSON.stringify({ ...createBody.value, otpCode: undefined }))

function timeLabel(time: string) { return new Date(time).toLocaleString() }

function mayRevoke(row: Row) {
  const allowed = new Set(props.actionOptions.filter(action => action.authorized)
    .map(action => action.key.toUpperCase().replaceAll('.', '_')))
  return props.canManage && row.actions.every(action => allowed.has(action))
}

async function run(operation: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await operation()
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : t('admin.schoolSanctions.failed')
  } finally {
    busy.value = false
  }
}

function load() {
  if (busy.value) return
  loadFailed.value = false
  return run(async () => {
    const page = await listUserSanctions(props.subjectId, { cursor: cursor.value ?? undefined, limit: 20 })
      .catch(cause => {
        loadFailed.value = true
        throw cause
      })
    items.value.push(...page.items)
    cursor.value = page.hasMore ? page.nextCursor : null
  })
}

function resetForm() {
  revokeTarget.value = undefined
  previewResult.value = undefined
  Object.assign(draft, { actions: [], startsAt: '', endsAt: '', publicReason: '', internalEvidence: '', caseReference: '', otpCode: '' })
}

function selectRevoke(row: Row) {
  resetForm()
  revokeTarget.value = row
}

function preview() {
  const request = createBody.value
  if (!request) return
  const key = fingerprint.value
  return run(async () => {
    previewResult.value = await previewUserSanction(props.subjectId, request)
    previewFingerprint.value = key
  })
}

function writeKey(request: object) {
  const signature = JSON.stringify(request)
  const existing = attemptKeys.get(signature)
  if (existing) return existing
  const key = generateIdempotencyKey()
  attemptKeys.set(signature, key)
  return key
}

async function write() {
  if (!props.canManage || busy.value || !requiredFields.value) return
  const chosen = revokeTarget.value
  const request = createBody.value
  if (chosen ? !mayRevoke(chosen) : !request || !previewResult.value || fingerprint.value !== previewFingerprint.value) return
  let saved = false
  await run(async () => {
    if (chosen) {
      const revoke = { ...body.value, expectedVersion: chosen.version }
      const idempotencyKey = writeKey({ sanctionId: chosen.sanctionId, ...revoke, otpCode: undefined })
      await revokeUserSanction(props.subjectId, chosen.sanctionId, revoke, { idempotencyKey })
    } else if (request) {
      const idempotencyKey = writeKey({ ...request, otpCode: undefined })
      await createUserSanction(props.subjectId, request, { idempotencyKey })
    }
    saved = true
    resetForm()
    attemptKeys.clear()
  })
  if (saved) {
    cursor.value = null
    items.value = []
    await load()
  }
}

onMounted(load)
</script>

<style scoped>
.school-sanctions { padding-block: 12px; }
.school-sanctions article, .school-sanctions form { border-block-start: 1px solid var(--el-border-color-light); padding-block: 12px; }
.school-sanctions label { display: block; margin-block: 8px; }
.school-sanctions textarea { width: min(100%, 420px); vertical-align: top; }
</style>
