<template>
  <section class="statement-calendar" v-loading="loadingRoutes">
    <h1>{{ t('admin.v2.merchantStatements.title') }}</h1>
    <el-alert v-if="routeError" :title="routeError" type="error" :closable="false" />
    <el-button v-if="routeError" @click="loadRoutes">{{ t('admin.v2.common.retry') }}</el-button>
    <el-empty v-if="!loadingRoutes && !routeError && routes.length === 0"
      :description="t('admin.v2.merchantStatements.noRoutes')" />

    <template v-if="selected && draft">
      <div class="statement-filters">
        <el-select v-model="channel" :disabled="saving" :aria-label="t('admin.v2.merchantStatements.channel')">
          <el-option v-for="route in routes" :key="route.channel" :value="route.channel"
            :label="`${channelName(route.channel)} · ${route.merchantLabel}`" />
        </el-select>
        <el-date-picker v-model="range" type="daterange" value-format="YYYY-MM-DD" :clearable="false"
          :start-placeholder="t('admin.v2.merchantStatements.startDate')"
          :end-placeholder="t('admin.v2.merchantStatements.endDate')" @change="loadDays" />
        <el-button :loading="loadingDays" @click="loadDays">{{ t('admin.v2.common.refresh') }}</el-button>
        <el-button v-if="canManage" :disabled="saving" @click="loadRoutes">{{ t('admin.v2.merchantStatements.reloadPolicy') }}</el-button>
      </div>

      <el-alert v-if="!selected.importAvailable" :title="t('admin.v2.merchantStatements.unavailable')"
        type="warning" :closable="false" />
      <p>{{ t('admin.v2.merchantStatements.zone') }} · {{ selected.zone }}</p>
      <el-alert v-if="dayError" :title="dayError" type="error" :closable="false" />
      <el-table v-loading="loadingDays" :data="days" row-key="date">
        <el-table-column prop="date" :label="t('admin.v2.merchantStatements.billDate')" min-width="115" />
        <el-table-column :label="t('admin.v2.common.colState')" min-width="140">
          <template #default="{ row }">
            <el-tag :type="statusType(row.state)">{{ stateName(row.state) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.merchantStatements.releaseTime')" min-width="175">
          <template #default="{ row }">{{ localTime(row.releaseAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.merchantStatements.missingAt')" min-width="175">
          <template #default="{ row }">{{ localTime(row.missingAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.merchantStatements.nextRetry')" min-width="175">
          <template #default="{ row }">
            {{ row.state === 'RETRY' && row.job ? localTime(row.job.runAfter) : '—' }}
          </template>
        </el-table-column>
        <el-table-column prop="revisions" :label="t('admin.v2.merchantStatements.revisions')" min-width="110" />
      </el-table>
      <p class="statement-note">{{ t('admin.v2.merchantStatements.importNote') }}</p>

      <el-card v-if="canManage" shadow="never">
        <template #header>{{ t('admin.v2.merchantStatements.policy') }}</template>
        <el-form :model="draft" label-position="top" :disabled="saving" @submit.prevent="save">
          <div class="statement-policy">
            <el-form-item :label="t('admin.v2.merchantStatements.autoImport')">
              <el-switch v-model="draft.enabled" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.merchantStatements.zone')">
              <el-input v-model="draft.zone" maxlength="64" placeholder="Asia/Shanghai" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.merchantStatements.releaseTime')">
              <el-input v-model="releaseClock" type="time" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.merchantStatements.lookback')">
              <el-input-number v-model="draft.lookbackDays" :min="1" :max="31" :precision="0" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.merchantStatements.retryMinutes')">
              <el-input-number v-model="draft.retryMinutes" :min="0" :max="1440" :precision="0" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.merchantStatements.missingMinutes')">
              <el-input-number v-model="draft.missingAfterMinutes" :min="1" :max="1440" :precision="0" />
            </el-form-item>
          </div>
          <el-form-item :label="t('admin.v2.merchantStatements.reason')">
            <el-input v-model="draft.reason" maxlength="180" />
          </el-form-item>
          <el-button native-type="submit" type="primary" :loading="saving" :disabled="!draft.reason.trim()">
            {{ t('admin.v2.merchantStatements.save') }}
          </el-button>
        </el-form>
      </el-card>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import {
  listStatementDays, listStatementRoutes, saveStatementPolicy,
  type StatementChannel, type StatementDay, type StatementPolicyRequest, type StatementRoute,
} from '../../api/merchantStatements'
import { usePermissions } from '../../shared/permissions'
import { verificationSession } from '../../api/session'

const { t } = useI18n()
const permissions = usePermissions()
const canManage = computed(() => permissions.loaded.value && permissions.has('finance.statement.manage'))
const routes = ref<StatementRoute[]>([])
const days = ref<StatementDay[]>([])
const channel = ref<StatementChannel>()
const selected = computed(() => routes.value.find(route => route.channel === channel.value))
const draft = ref<StatementPolicyRequest>()
const releaseClock = computed({
  get() {
    const minute = draft.value?.releaseMinute ?? 0
    return String(Math.floor(minute / 60)).padStart(2, '0') + ':' + String(minute % 60).padStart(2, '0')
  },
  set(clock: string) {
    if (!draft.value || !/^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(clock)) return
    const [hour, minute] = clock.split(':').map(Number)
    draft.value.releaseMinute = (hour ?? 0) * 60 + (minute ?? 0)
  },
})
const range = ref<[string, string]>(recentDays('Asia/Shanghai'))
const loadingRoutes = ref(false)
const loadingDays = ref(false)
const saving = ref(false)
const routeError = ref('')
const dayError = ref('')
let dayRequest = 0
let mounted = true
let owner = ''

function current(session: string) {
  return mounted && verificationSession() === session
}

function recentDays(zone: string): [string, string] {
  const parts = new Intl.DateTimeFormat('en', {
    timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit',
  }).formatToParts()
  const today = parts.find(part => part.type === 'year')?.value + '-'
    + parts.find(part => part.type === 'month')?.value + '-' + parts.find(part => part.type === 'day')?.value
  const start = new Date(today + 'T00:00:00Z')
  start.setUTCDate(start.getUTCDate() - 13)
  return [start.toISOString().slice(0, 10), today]
}

function channelName(value: StatementChannel) {
  const labels = {
    WECHAT: t('admin.v2.merchantStatements.channels.WECHAT'),
    WECHAT_FALLBACK: t('admin.v2.merchantStatements.channels.WECHAT_FALLBACK'),
    TIANQUE: t('admin.v2.merchantStatements.channels.TIANQUE'),
  }
  return labels[value]
}

function stateName(value: StatementDay['state']) {
  const labels = {
    DISABLED: t('admin.v2.merchantStatements.state.DISABLED'),
    WAITING_RELEASE: t('admin.v2.merchantStatements.state.WAITING_RELEASE'),
    AWAITING_IMPORT: t('admin.v2.merchantStatements.state.AWAITING_IMPORT'),
    MISSING: t('admin.v2.merchantStatements.state.MISSING'),
    QUEUED: t('admin.v2.merchantStatements.state.QUEUED'),
    RUNNING: t('admin.v2.merchantStatements.state.RUNNING'),
    RETRY: t('admin.v2.merchantStatements.state.RETRY'),
    IMPORTED: t('admin.v2.merchantStatements.state.IMPORTED'),
    FAILED: t('admin.v2.merchantStatements.state.FAILED'),
    REVISED: t('admin.v2.merchantStatements.state.REVISED'),
  }
  return labels[value]
}

function statusType(state: StatementDay['state']): 'success' | 'warning' | 'danger' | 'info' {
  if (state === 'IMPORTED') return 'success'
  if (state === 'REVISED' || state === 'FAILED' || state === 'MISSING') return 'danger'
  if (state === 'RUNNING' || state === 'RETRY') return 'warning'
  return 'info'
}

function localTime(instant: string) {
  return new Intl.DateTimeFormat(undefined, {
    timeZone: selected.value?.zone, dateStyle: 'short', timeStyle: 'short',
  }).format(new Date(instant))
}

function edit(route: StatementRoute): StatementPolicyRequest {
  return {
    expectedVersion: route.version, enabled: route.enabled, zone: route.zone, releaseMinute: route.releaseMinute,
    lookbackDays: route.lookbackDays, retryMinutes: route.retryMinutes, missingAfterMinutes: route.missingAfterMinutes,
    reason: '',
  }
}

async function loadRoutes() {
  const session = verificationSession()
  loadingRoutes.value = true
  routeError.value = ''
  try {
    const result = await listStatementRoutes()
    if (!current(session)) return
    owner = session
    routes.value = result
    const next = result.find(route => route.channel === channel.value) ?? result[0]
    if (channel.value === next?.channel && next) {
      draft.value = edit(next)
      await loadDays()
    } else {
      channel.value = next?.channel
    }
  } catch {
    if (!current(session)) return
    routes.value = []
    routeError.value = t('admin.v2.merchantStatements.loadFailed')
  } finally {
    loadingRoutes.value = false
  }
}

async function loadDays() {
  const currentRequest = ++dayRequest
  const session = owner
  days.value = []
  dayError.value = ''
  loadingDays.value = false
  if (!channel.value || !current(session)) return
  const [from, to] = range.value
  if (Date.parse(to) - Date.parse(from) >= 31 * 86_400_000) {
    dayError.value = t('admin.v2.merchantStatements.maxRange')
    return
  }
  loadingDays.value = true
  try {
    const result = await listStatementDays(channel.value, from, to)
    if (currentRequest === dayRequest && current(session)) days.value = result
  } catch {
    if (currentRequest === dayRequest && current(session)) dayError.value = t('admin.v2.merchantStatements.loadFailed')
  } finally {
    if (currentRequest === dayRequest) loadingDays.value = false
  }
}

async function save() {
  const currentChannel = channel.value
  const session = owner
  if (!canManage.value || !currentChannel || !draft.value?.reason.trim() || saving.value) return
  if (!current(session)) {
    routes.value = []
    days.value = []
    return
  }
  saving.value = true
  try {
    const saved = await saveStatementPolicy(currentChannel, { ...draft.value, reason: draft.value.reason.trim() }, {
      assertCurrent: () => {
        if (!current(session)) throw new Error('Merchant statement session changed')
      },
    })
    if (!current(session)) return
    routes.value = routes.value.map(route => route.channel === currentChannel ? saved : route)
    draft.value = edit(saved)
    await loadDays()
    ElMessage.success(t('admin.v2.merchantStatements.saved'))
  } catch {
    if (current(session)) ElMessage.error(t('admin.v2.merchantStatements.saveFailed'))
  } finally {
    saving.value = false
  }
}

watch(channel, () => {
  if (!selected.value) return
  draft.value = edit(selected.value)
  range.value = recentDays(selected.value.zone)
  void loadDays()
})

onMounted(loadRoutes)
onBeforeUnmount(() => { mounted = false })
</script>

<style scoped>
.statement-calendar { display: grid; align-content: start; gap: 16px; }
.statement-calendar h1, .statement-calendar p { margin: 0; }
.statement-filters { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
.statement-filters .el-select { width: 232px; }
.statement-policy { display: grid; grid-template-columns: repeat(auto-fit, minmax(205px, 1fr)); gap: 0 16px; }
.statement-note { color: var(--el-text-color-secondary); }
</style>
