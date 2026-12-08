<template>
  <el-card class="errand-school-policy" data-test="errand-school-policy">
    <template #header>
      <div class="errand-school-policy__heading">
        <span>{{ t('admin.v2.errandZones.policyTitle') }}</span>
        <el-tag v-if="policy" size="small" type="info">v{{ policy.version }}</el-tag>
      </div>
    </template>

    <p class="errand-school-policy__scope">{{ t('admin.v2.errandZones.policyScope') }}</p>
    <el-alert v-if="loadError" :title="loadError" type="error" show-icon :closable="false" />

    <div v-if="policy" v-loading="loading" class="errand-school-policy__body">
      <div class="errand-school-policy__switches">
        <div class="errand-school-policy__switch-row">
          <div>
            <strong>{{ t('admin.v2.errandZones.publishEnabled') }}</strong>
            <p>{{ t('admin.v2.errandZones.publishHint') }}</p>
          </div>
          <el-switch v-model="publishEnabled" data-test="publish-enabled" />
        </div>
        <div class="errand-school-policy__switch-row">
          <div>
            <strong>{{ t('admin.v2.errandZones.acceptEnabled') }}</strong>
            <p>{{ t('admin.v2.errandZones.acceptHint') }}</p>
          </div>
          <el-switch v-model="acceptEnabled" data-test="accept-enabled" />
        </div>
      </div>

      <div class="errand-school-policy__impact">
        <strong>{{ t('admin.v2.errandZones.impactTitle') }}</strong>
        <div class="errand-school-policy__tags">
          <el-tag type="info">{{ t('admin.v2.errandZones.unpaidCount') }}：{{ policy.unpaidPendingCount }}</el-tag>
          <el-tag type="warning">{{ t('admin.v2.errandZones.awaitingAcceptanceCount') }}：{{ policy.awaitingAcceptanceCount }}</el-tag>
          <el-tag type="success">{{ t('admin.v2.errandZones.inProgressCount') }}：{{ policy.inProgressCount }}</el-tag>
        </div>
        <p>{{ t('admin.v2.errandZones.unaffectedHint') }}</p>
      </div>

      <div class="errand-school-policy__timezone">
        <el-form-item :label="t('admin.v2.errandZones.timeZone')">
          <el-input v-model="timeZoneId" maxlength="64" data-test="time-zone-id" placeholder="Asia/Shanghai" />
          <p>{{ t('admin.v2.errandZones.timeZoneHint') }}</p>
        </el-form-item>
        <el-button v-if="timeZoneChanged" :loading="previewLoading" data-test="preview-time-zone"
                   @click="createPreview">
          {{ t('admin.v2.errandZones.preview') }}
        </el-button>
      </div>

      <el-form-item :label="t('admin.v2.errandZones.reason')">
        <el-input v-model="reason" type="textarea" maxlength="500" show-word-limit :rows="2"
                  data-test="policy-reason" :placeholder="t('admin.v2.errandZones.reasonPlaceholder')" />
      </el-form-item>

      <div class="errand-school-policy__actions">
        <el-button :disabled="loading || saving" data-test="reload-policy" @click="load">
          {{ t('admin.v2.errandZones.reloadPolicy') }}
        </el-button>
        <el-button type="primary" :loading="saving" :disabled="!canSave" data-test="save-policy" @click="save">
          {{ t('admin.v2.errandZones.savePolicy') }}
        </el-button>
      </div>
    </div>

    <el-dialog v-model="previewVisible" :title="t('admin.v2.errandZones.previewTitle')" width="720px"
               :close-on-click-modal="false" @closed="previewFocus.restore()">
      <template v-if="preview">
        <p>{{ preview.currentTimeZoneId }} → {{ preview.targetTimeZoneId }}</p>
        <p>{{ t('admin.v2.errandZones.minutesUnchanged') }}</p>
        <p>{{ preview.semantics }}</p>
        <el-table :data="preview.zones" max-height="360">
          <el-table-column prop="name" :label="t('admin.v2.errandZones.colZoneName')" min-width="120" />
          <el-table-column prop="campusId" :label="t('admin.v2.errandZones.colCampusId')" min-width="150" />
          <el-table-column prop="beforeInterpretation" :label="t('admin.v2.errandZones.currentInterpretation')" min-width="220" />
          <el-table-column prop="afterInterpretation" :label="t('admin.v2.errandZones.targetInterpretation')" min-width="220" />
          <el-table-column prop="version" :label="t('admin.v2.errandZones.colVersion')" width="90" />
        </el-table>
      </template>
      <template #footer>
        <el-button @click="previewVisible = false">{{ t('admin.v2.common.close') }}</el-button>
        <el-button type="primary" data-test="confirm-time-zone-preview" @click="confirmPreview">
          {{ t('admin.v2.common.confirm') }}
        </el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import {
  getErrandSchoolPolicy,
  previewErrandTimeZone,
  updateErrandSchoolPolicy,
} from '../../api/admin'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'
import { describeActionFailure } from '../shared/errors'

type Schemas = components['schemas']
type Policy = Schemas['ErrandSchoolPolicyView']
type Preview = Schemas['ErrandTimeZoneMigrationPreview']

const { t } = useI18n()
const policy = ref<Policy | null>(null)
const publishEnabled = ref(true)
const acceptEnabled = ref(true)
const timeZoneId = ref('UTC')
const reason = ref('')
const preview = ref<Preview | null>(null)
const previewConfirmed = ref(false)
const previewVisible = ref(false)
const previewFocus = useDialogFocusReturn()
const loading = ref(false)
const saving = ref(false)
const previewLoading = ref(false)
const loadError = ref('')

const timeZoneChanged = computed(() => Boolean(policy.value && timeZoneId.value.trim() !== policy.value.timeZoneId))
const dirty = computed(() => Boolean(policy.value && (
  publishEnabled.value !== policy.value.publishEnabled
  || acceptEnabled.value !== policy.value.acceptEnabled
  || timeZoneChanged.value
)))
const canSave = computed(() => !loading.value && !saving.value && dirty.value
  && reason.value.trim().length >= 2
  && (!timeZoneChanged.value || (previewConfirmed.value && preview.value?.targetTimeZoneId === timeZoneId.value.trim())))

function applyPolicy(value: Policy): void {
  policy.value = value
  publishEnabled.value = value.publishEnabled
  acceptEnabled.value = value.acceptEnabled
  timeZoneId.value = value.timeZoneId
  preview.value = null
  previewConfirmed.value = false
}

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    applyPolicy(await getErrandSchoolPolicy())
  } catch (cause) {
    loadError.value = `${t('admin.v2.errandZones.loadFailed')}: ${describeActionFailure(cause)}`
  } finally {
    loading.value = false
  }
}

async function createPreview(): Promise<void> {
  const target = timeZoneId.value.trim()
  if (!target || !timeZoneChanged.value) return
  previewLoading.value = true
  previewConfirmed.value = false
  try {
    preview.value = await previewErrandTimeZone(target)
    previewFocus.remember()
    previewVisible.value = true
  } catch (cause) {
    ElMessage.error(`${t('admin.v2.errandZones.previewFailed')}: ${describeActionFailure(cause)}`)
  } finally {
    previewLoading.value = false
  }
}

function confirmPreview(): void {
  previewConfirmed.value = true
  previewVisible.value = false
}

async function save(): Promise<void> {
  if (!policy.value) return
  if (timeZoneChanged.value && !previewConfirmed.value) {
    ElMessage.warning(t('admin.v2.errandZones.previewRequired'))
    return
  }
  saving.value = true
  try {
    const saved = await updateErrandSchoolPolicy({
      publishEnabled: publishEnabled.value,
      acceptEnabled: acceptEnabled.value,
      timeZoneId: timeZoneId.value.trim(),
      expectedVersion: policy.value.version,
      reason: reason.value.trim(),
      timeZonePreviewChecksum: timeZoneChanged.value ? preview.value?.checksum : undefined,
    })
    applyPolicy(saved)
    reason.value = ''
    ElMessage.success(t('admin.v2.errandZones.policySaved', { version: saved.version }))
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      const draft = { publish: publishEnabled.value, accept: acceptEnabled.value, zone: timeZoneId.value }
      await load()
      publishEnabled.value = draft.publish
      acceptEnabled.value = draft.accept
      timeZoneId.value = draft.zone
      preview.value = null
      previewConfirmed.value = false
      ElMessage.warning(t('admin.v2.forumSettings.conflictReloaded'))
    } else {
      ElMessage.error(`${t('admin.v2.errandZones.saveFailed')}: ${describeActionFailure(cause)}`)
    }
  } finally {
    saving.value = false
  }
}

defineExpose({ policy, publishEnabled, acceptEnabled, timeZoneId, reason, preview, previewConfirmed,
  previewVisible, canSave, load, createPreview, confirmPreview, save })

onMounted(load)
</script>

<style scoped>
.errand-school-policy { margin-bottom: 16px; }
.errand-school-policy__heading { display: flex; align-items: center; gap: 10px; font-weight: 600; }
.errand-school-policy__scope, .errand-school-policy__switch-row p, .errand-school-policy__impact p,
.errand-school-policy__timezone p { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.55; }
.errand-school-policy__switches { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.errand-school-policy__switch-row { display: flex; align-items: center; justify-content: space-between; gap: 18px; padding: 14px 16px; border: 1px solid var(--el-border-color-lighter); border-radius: 8px; }
.errand-school-policy__switch-row p { margin: 6px 0 0; }
.errand-school-policy__impact { margin: 18px 0; padding: 14px 16px; background: var(--el-fill-color-lighter); border-radius: 8px; }
.errand-school-policy__tags { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 10px; }
.errand-school-policy__impact p { margin: 10px 0 0; }
.errand-school-policy__timezone { display: flex; align-items: flex-start; gap: 12px; }
.errand-school-policy__timezone .el-form-item { flex: 1; margin-bottom: 8px; }
.errand-school-policy__timezone p { margin: 6px 0 0; }
.errand-school-policy__actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 14px; }
@media (max-width: 720px) {
  .errand-school-policy__switches { grid-template-columns: 1fr; }
  .errand-school-policy__timezone { display: block; }
}
</style>
