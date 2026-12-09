<template>
  <section data-test="secondhand-meeting-place-settings">
    <el-button v-if="!configuration" :loading="busy" @click="load">{{ t('admin.v2.secondhandSettings.meetingOpen') }}</el-button>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <el-form v-if="configuration" label-width="170px" :disabled="busy">
      <el-alert :title="t('admin.v2.secondhandSettings.meetingClosureNotice')" type="info" :closable="false" />
      <el-form-item :label="t('admin.v2.secondhandSettings.meetingEnabled')">
        <el-switch v-model="configuration.enabled" />
      </el-form-item>
      <el-form-item :label="t('admin.v2.secondhandSettings.meetingPrivateRescheduling')">
        <el-switch v-model="configuration.privateReschedulingAllowed" />
      </el-form-item>
      <el-form-item :label="t('admin.v2.secondhandSettings.meetingTimeZone')">
        <el-input v-model="configuration.timeZone" maxlength="64" placeholder="Asia/Shanghai" />
      </el-form-item>
      <el-form-item v-for="(place, index) in configuration.places" :key="index" :label="t('admin.v2.secondhandSettings.meetingPlace')">
        <fieldset class="meeting-place__editor">
          <div class="meeting-place__row">
            <el-input v-model="place.code" maxlength="32" :placeholder="t('admin.v2.secondhandSettings.meetingCode')" />
            <el-input v-model="place.campus" maxlength="36" :placeholder="t('admin.v2.secondhandSettings.meetingCampus')" />
            <el-select v-if="enabledCampuses.length" :model-value="place.campus" filterable
                       class="meeting-place__campus-select" :aria-label="t('admin.v2.secondhandCampuses.fillMeetingLabel')"
                       :placeholder="t('admin.v2.secondhandCampuses.fillMeetingLabel')"
                       @update:model-value="place.campus = $event">
              <el-option v-for="campus in enabledCampuses" :key="campus.id" :label="campus.name" :value="campus.name" />
            </el-select>
            <el-input v-model="place.name" maxlength="64" :placeholder="t('admin.v2.secondhandSettings.meetingName')" />
          </div>
          <el-input v-model="place.location" maxlength="120" :placeholder="t('admin.v2.secondhandSettings.meetingLocation')" />
          <div class="meeting-place__row">
            <el-switch v-model="place.enabled" :active-text="t('admin.v2.secondhandSettings.meetingEnabled')" />
            <el-button text type="danger" @click="configuration.places.splice(index, 1)">{{ t('admin.v2.secondhandSettings.meetingRemove') }}</el-button>
          </div>
          <span>{{ t('admin.v2.secondhandSettings.meetingWindowHelp') }}</span>
          <div v-for="(window, windowIndex) in place.windows" :key="windowIndex" class="meeting-place__row">
            <el-input-number v-model="window.dayOfWeek" :min="1" :max="7" :precision="0" />
            <el-input-number v-model="window.openMinute" :min="0" :max="1410" :step="30" :precision="0" />
            <el-input-number v-model="window.closeMinute" :min="30" :max="1440" :step="30" :precision="0" />
            <el-button text type="danger" @click="place.windows.splice(windowIndex, 1)">{{ t('admin.v2.secondhandSettings.meetingRemove') }}</el-button>
          </div>
          <el-button :disabled="place.windows.length >= 14" @click="place.windows.push({ dayOfWeek: 1, openMinute: 540, closeMinute: 1020 })">
            {{ t('admin.v2.secondhandSettings.meetingAddWindow') }}
          </el-button>
        </fieldset>
      </el-form-item>
      <el-form-item>
        <el-button :disabled="configuration.places.length >= 24" @click="addPlace">{{ t('admin.v2.secondhandSettings.meetingAdd') }}</el-button>
        <el-button @click="load">{{ t('admin.v2.secondhandSettings.meetingReload') }}</el-button>
      </el-form-item>
      <el-form-item :label="t('admin.v2.secondhandSettings.meetingReason')">
        <el-input v-model="reason" maxlength="200" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :disabled="reason.trim().length < 4" @click="save">
          {{ t('admin.v2.secondhandSettings.meetingSave') }}
        </el-button>
        <span v-if="saved" role="status">{{ t('admin.v2.secondhandSettings.meetingSaved') }}</span>
      </el-form-item>
    </el-form>
  </section>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { SecondhandCampus } from '../../api/secondhandCampuses'
import { getSecondhandMeetingPolicy, saveSecondhandMeetingPolicy, type SecondhandMeetingPolicy } from '../../api/secondhandMeeting'

const props = defineProps<{ campuses?: SecondhandCampus[] }>()
const { t } = useI18n()
const enabledCampuses = computed(() => props.campuses?.filter(campus => campus.enabled) ?? [])
const configuration = ref<SecondhandMeetingPolicy>()
const busy = ref(false)
const error = ref('')
const saved = ref(false)
const reason = ref('')

async function load(): Promise<void> {
  if (busy.value) return
  busy.value = true
  saved.value = false
  error.value = ''
  try {
    configuration.value = await getSecondhandMeetingPolicy()
    configuration.value.privateReschedulingAllowed ??= true
    reason.value = ''
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : t('admin.v2.secondhandSettings.meetingFailed')
  } finally {
    busy.value = false
  }
}

function addPlace(): void {
  configuration.value?.places.push({ code: '', campus: '', name: '', location: '', enabled: false, windows: [] })
}

async function save(): Promise<void> {
  const policy = configuration.value
  if (!policy || busy.value) return
  busy.value = true
  saved.value = false
  error.value = ''
  try {
    configuration.value = await saveSecondhandMeetingPolicy({ expectedVersion: policy.version, enabled: policy.enabled,
      timeZone: policy.timeZone.trim(), places: policy.places, reason: reason.value.trim(),
      privateReschedulingAllowed: policy.privateReschedulingAllowed })
    reason.value = ''
    saved.value = true
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : t('admin.v2.secondhandSettings.meetingFailed')
  } finally {
    busy.value = false
  }
}
</script>

<style scoped>
.meeting-place__editor { min-width: 0; display: grid; gap: 8px; padding: 12px; width: 100%; border: 1px solid var(--el-border-color); }
.meeting-place__row { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.meeting-place__row :deep(.el-input) { max-width: 200px; }
.meeting-place__campus-select { width: 220px; }
</style>
