<template>
  <section class="campus-directory" data-test="secondhand-campus-directory" :aria-busy="busy">
    <h4>{{ t('admin.v2.secondhandCampuses.title') }}</h4>
    <p>{{ t('admin.v2.secondhandCampuses.hint') }}</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <el-button :loading="busy" :disabled="busy" @click="load">{{ t('admin.v2.common.refresh') }}</el-button>
    <el-form v-if="directory" :disabled="busy || conflicted" label-width="auto" @submit.prevent="save">
      <el-form-item v-for="(campus, index) in draft" :key="campus.id ?? index"
                    :label="t('admin.v2.secondhandCampuses.name')">
        <el-input v-model="campus.name" maxlength="36" class="campus-directory__name" />
        <el-switch v-model="campus.enabled" :aria-label="t('admin.v2.secondhandSettings.enabled')"
                   :active-text="t('admin.v2.secondhandSettings.enabled')" />
        <el-button v-if="!campus.id" text type="danger" @click="draft.splice(index, 1)">
          {{ t('admin.v2.secondhandSettings.meetingRemove') }}
        </el-button>
      </el-form-item>
      <el-form-item>
        <el-button :disabled="draft.length >= 32" @click="draft.push({ name: '', enabled: true })">
          {{ t('admin.v2.secondhandCampuses.add') }}
        </el-button>
      </el-form-item>
      <el-form-item :label="t('admin.v2.secondhandSettings.meetingReason')">
        <el-input v-model="reason" maxlength="200" />
      </el-form-item>
      <el-alert v-if="!validDraft" :title="t('admin.v2.secondhandCampuses.invalidNames')"
                type="warning" :closable="false" />
      <el-form-item>
        <el-button type="primary" native-type="submit" :disabled="!validDraft || reason.trim().length < 4">
          {{ t('admin.v2.common.save') }}
        </el-button>
        <span v-if="saved" role="status">{{ t('admin.v2.secondhandCampuses.saved') }}</span>
      </el-form-item>
    </el-form>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { V2ApiError } from '../../api/client'
import { getSecondhandCampuses, saveSecondhandCampuses, type CampusDirectory, type CampusDirectoryUpdate,
  type SecondhandCampus } from '../../api/secondhandCampuses'
import { verificationSession } from '../../api/session'
import { presentError } from '../shared/errors'

const emit = defineEmits<{ change: [campuses: SecondhandCampus[]] }>()
const { t } = useI18n()
const directory = ref<CampusDirectory>()
const draft = ref<CampusDirectoryUpdate['campuses']>([])
const busy = ref(false)
const error = ref('')
const conflicted = ref(false)
const saved = ref(false)
const reason = ref('')
let owner = ''
let mounted = true

const validDraft = computed(() => {
  const names = draft.value.map(campus => campus.name.trim())
  return names.length <= 32 && names.every(name => name.length > 0 && name.length <= 36)
    && new Set(names.map(name => name.toLowerCase())).size === names.length
})

function current(session: string): boolean {
  return mounted && verificationSession() === session
}

function accept(next: CampusDirectory, session: string): void {
  directory.value = next
  owner = session
  draft.value = next.campuses.map(campus => ({ ...campus }))
  reason.value = ''
  conflicted.value = false
  emit('change', next.campuses)
}

function clearPreviousSchool(): void {
  directory.value = undefined
  draft.value = []
  reason.value = ''
  saved.value = false
  emit('change', [])
}

async function load(): Promise<void> {
  if (busy.value) return
  const session = verificationSession()
  if (directory.value && owner !== session) clearPreviousSchool()
  busy.value = true
  saved.value = false
  error.value = ''
  try {
    const next = await getSecondhandCampuses()
    if (current(session)) accept(next, session)
  } catch (failure) {
    if (current(session)) error.value = presentError(failure).text
  } finally {
    if (!current(session) && mounted && directory.value) clearPreviousSchool()
    busy.value = false
  }
}

async function save(): Promise<void> {
  const expectedVersion = directory.value?.version
  const explanation = reason.value.trim()
  if (expectedVersion === undefined || busy.value || conflicted.value || !validDraft.value || explanation.length < 4) return
  const session = owner
  if (!current(session)) {
    clearPreviousSchool()
    error.value = t('admin.v2.secondhandCampuses.schoolChanged')
    return
  }
  busy.value = true
  saved.value = false
  error.value = ''
  try {
    const campuses = draft.value.map(campus => ({ ...campus, name: campus.name.trim() }))
    const next = await saveSecondhandCampuses({ expectedVersion, reason: explanation, campuses }, {
      assertCurrent: () => {
        if (!current(session)) throw new Error(t('admin.v2.secondhandCampuses.schoolChanged'))
      },
    })
    if (current(session)) {
      accept(next, session)
      saved.value = true
    }
  } catch (failure) {
    if (current(session)) {
      const presented = presentError(failure)
      conflicted.value = presented.kind === 'conflict' || (failure instanceof V2ApiError && failure.httpStatus === 409)
      error.value = conflicted.value ? t('admin.v2.secondhandCampuses.conflict') : presented.text
    }
  } finally {
    if (!current(session) && mounted) clearPreviousSchool()
    busy.value = false
  }
}

onMounted(() => { void load() })
onBeforeUnmount(() => { mounted = false })
</script>

<style scoped>
.campus-directory { margin: 0 0 20px; }
.campus-directory p { color: var(--el-text-color-secondary); }
.campus-directory :deep(.el-form) { margin-top: 12px; }
.campus-directory__name { width: min(280px, 100%); margin-inline-end: 12px; }
.campus-directory [role="status"] { margin-inline-start: 8px; }
</style>
