<template>
  <div class="v2-cross-tenant">
    <div class="v2-cross-tenant__hero">
      <div>
        <h2 class="v2-cross-tenant__title">{{ t('admin.v2.crossTenant.title') }}</h2>
        <p class="v2-cross-tenant__sub">{{ t('admin.v2.crossTenant.subtitle') }}</p>
      </div>
      <div class="v2-cross-tenant__controls">
        <el-date-picker
          v-model="range"
          type="daterange"
          class="v2-cross-tenant__range"
          value-format="YYYY-MM-DD"
          :range-separator="t('admin.v2.crossTenant.rangeSeparator')"
          :start-placeholder="t('admin.v2.crossTenant.startPlaceholder')"
          :end-placeholder="t('admin.v2.crossTenant.endPlaceholder')"
          :clearable="false"
          :disabled="busy"
        />
        <el-button :disabled="busy || !canQuery" type="primary" @click="query">
          {{ t('admin.v2.crossTenant.query') }}
        </el-button>
        <el-button :disabled="busy || !canQuery" @click="confirmRefresh">
          {{ t('admin.v2.crossTenant.refresh') }}
        </el-button>
      </div>
    </div>

    <el-alert
      v-if="blockedText"
      class="v2-cross-tenant__alert"
      type="warning"
      :closable="false"
      :title="blockedText"
      show-icon
    />

    <el-card class="v2-cross-tenant__filters" shadow="never">
      <div class="v2-cross-tenant__filter-row">
        <label class="v2-cross-tenant__label">{{ t('admin.v2.crossTenant.metricLabel') }}</label>
        <el-select
          v-model="metric"
          class="v2-cross-tenant__metric"
          :disabled="busy || metrics.length === 0"
          :placeholder="t('admin.v2.crossTenant.metricPlaceholder')"
        >
          <el-option
            v-for="name in metrics"
            :key="name"
            :value="name"
            :label="metricLabel(name)"
          />
        </el-select>

        <label class="v2-cross-tenant__label">{{ t('admin.v2.crossTenant.schoolsLabel') }}</label>
        <el-select
          v-model="schools"
          class="v2-cross-tenant__schools"
          multiple
          collapse-tags
          filterable
          :disabled="busy || campuses.length === 0"
          :placeholder="t('admin.v2.crossTenant.schoolsPlaceholder')"
        >
          <el-option
            v-for="campus in campuses"
            :key="campus.tenantId"
            :value="Number(campus.tenantId)"
            :label="`${campus.name}（${campus.code}）`"
          />
        </el-select>
      </div>
      <p class="v2-cross-tenant__hint">{{ t('admin.v2.crossTenant.scopeHint') }}</p>
    </el-card>

    <div v-if="phase === 'loading'" class="v2-cross-tenant__phase">{{ t('admin.v2.common.loading') }}</div>
    <div v-else-if="phase === 'error'" class="v2-cross-tenant__phase v2-cross-tenant__phase--error">
      <p>{{ errorText }}</p>
      <el-button @click="query">{{ t('admin.v2.common.retry') }}</el-button>
    </div>

    <el-card v-else-if="stats" class="v2-cross-tenant__result" shadow="never">
      <div class="v2-cross-tenant__summary">
        <span>{{ t('admin.v2.crossTenant.summaryRows', { rows: stats.rowCount }) }}</span>
        <span>{{ t('admin.v2.crossTenant.summaryTotal', { total: totalValue }) }}</span>
        <span>{{ t('admin.v2.crossTenant.summaryWindow', { from: dateOf(stats.from), to: dateOf(stats.to) }) }}</span>
      </div>

      <!-- 空表不是"业务为 0"，是"还没派生"：这条提示是本页存在的理由（W2-P-P1-001） -->
      <el-alert
        v-if="stats.items.length === 0"
        class="v2-cross-tenant__empty"
        type="info"
        :closable="false"
      >
        {{ t('admin.v2.crossTenant.emptyHint') }}
      </el-alert>

      <el-table v-else :data="rows" class="v2-cross-tenant__table" size="small">
        <el-table-column :label="t('admin.v2.crossTenant.colDate')" prop="metricDate" width="140" />
        <el-table-column :label="t('admin.v2.crossTenant.colSchool')" width="220">
          <template #default="{ row }">{{ schoolLabel(row.tenantId) }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.crossTenant.colMetric')" width="180">
          <template #default="{ row }">{{ metricLabel(row.metric) }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.crossTenant.colValue')" prop="value" width="120" align="right" />
      </el-table>
    </el-card>

    <p class="v2-cross-tenant__boundary">{{ t('admin.v2.crossTenant.boundary') }}</p>
  </div>
</template>

<script setup lang="ts">
/**
 * 跨校报表页（W2-P-P1-001 的页面入口）。
 *
 * 这个页面的存在理由不是"再做一个图表"，而是修补"打开报表看到 0，以为业务全死"的误判：
 * 1. 数据来自 cross_tenant_analytics_view（派生读模型），不是直接扫事实表——跨校读取必须留
 *    CROSS_TENANT_READ 审计，服务端只认这条路径；
 * 2. 视图**不会自己长数据**：本仓没有调度设施，派生是显式触发的幂等重算，
 *    所以页面上有「重算派生」按钮，且空表时提示"先重算"而不是把 0 当业务结论；
 * 3. 指标字典从 /metrics 拉（常量登记），确保空视图时下拉也有值——否则第一步就无从选起。
 *
 * 权限：服务端两个端点都要求平台管理员（非平台一律 403），页面把 403 如实上屏，
 * 不做"前端藏起来假装没这功能"。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  crossTenantMetrics,
  crossTenantStats,
  refreshCrossTenantStats,
  listCampuses,
  type AdminCrossTenantStats,
  type CampusRecord,
} from '../../api/admin'
import { V2ApiError } from '../../api/client'
import { listJoin } from '../shared/format'

const { t, te } = useI18n()

const DAY_MS = 86_400_000
const MAX_SPAN_DAYS = 92

const busy = ref(false)
const phase = ref<'idle' | 'loading' | 'error' | 'done'>('idle')
const errorText = ref('')
const metrics = ref<string[]>([])
const campuses = ref<CampusRecord[]>([])
const schools = ref<number[]>([])
const metric = ref('')
const range = ref<[string, string]>(defaultRange())
const stats = ref<AdminCrossTenantStats | null>(null)

function defaultRange(): [string, string] {
  const now = new Date()
  const start = new Date(now.getTime() - 7 * DAY_MS)
  return [start.toISOString().slice(0, 10), now.toISOString().slice(0, 10)]
}

function dateOf(value: string): string {
  // 契约里 from/to 是 RFC3339 Instant（带时区）；表格与摘要只显示日期部分
  return value.slice(0, 10)
}

function metricLabel(name: string): string {
  const key = `admin.v2.crossTenant.metric.${name}`
  // 未登记的指标名（后端将来扩指标）原样显示，不吞掉
  return te(key) ? t(key) : name
}

function schoolLabel(tenantId: string | number): string {
  const hit = campuses.value.find(c => String(c.tenantId) === String(tenantId))
  return hit ? `${hit.name}（${hit.code}）` : String(tenantId)
}

const canQuery = computed(() => metric.value !== '' && schools.value.length > 0)

const rows = computed(() => stats.value?.items ?? [])

const totalValue = computed(() => rows.value.reduce((sum, r) => sum + (r.value ?? 0), 0))

const blockedText = computed(() => {
  if (phase.value === 'error' && errorText.value) return ''
  if (campuses.value.length === 0 && phase.value === 'done') return t('admin.v2.crossTenant.noCampuses')
  return ''
})

/** 失败一律按服务端原话/错误码上屏，不伪装成"暂无数据"。 */
function describeFailure(cause: unknown): string {
  if (cause instanceof V2ApiError) {
    if (cause.httpStatus === 403) return t('admin.v2.crossTenant.noPlatformAdmin')
    if (cause.httpStatus === 400) return t('admin.v2.crossTenant.invalidInput')
    if (cause.message) return cause.message
  }
  return t('admin.v2.crossTenant.failed')
}

async function loadDictionaries(): Promise<void> {
  // 字典两路都失败也继续（页面仍可解释"为什么没得选"）；allSettled 各自独立
  const [dict, campusList] = await Promise.allSettled([
    crossTenantMetrics(),
    listCampuses(),
  ])
  if (dict.status === 'fulfilled') {
    metrics.value = dict.value
    if (!metric.value && dict.value.length > 0) metric.value = dict.value[0]
  }
  if (campusList.status === 'fulfilled') {
    campuses.value = campusList.value.items
  }
  if (dict.status === 'rejected') {
    phase.value = 'error'
    errorText.value = describeFailure(dict.reason)
  } else {
    phase.value = 'done'
  }
}

function requireSelection(): boolean {
  if (!metric.value || schools.value.length === 0) {
    ElMessage.warning(t('admin.v2.crossTenant.selectionRequired'))
    return false
  }
  return true
}

/** 窗口上限 92 天：服务端硬上限 366 天，页面收得更紧（跨校按天明细超过一季度没人看）。 */
function windowOf(): { fromInstant: string; toInstant: string; fromDate: string; toDate: string } | null {
  const [fromDate, toDate] = range.value
  if (!fromDate || !toDate) return null
  const span = (Date.parse(`${toDate}T00:00:00Z`) - Date.parse(`${fromDate}T00:00:00Z`)) / DAY_MS
  if (!Number.isFinite(span) || span < 0 || span > MAX_SPAN_DAYS) {
    ElMessage.warning(t('admin.v2.crossTenant.rangeTooLong', { days: MAX_SPAN_DAYS }))
    return null
  }
  return {
    fromDate,
    toDate,
    fromInstant: `${fromDate}T00:00:00Z`,
    toInstant: `${toDate}T23:59:59Z`,
  }
}

async function query(): Promise<void> {
  if (!requireSelection()) return
  const w = windowOf()
  if (!w) return
  busy.value = true
  phase.value = 'loading'
  errorText.value = ''
  try {
    stats.value = await crossTenantStats(schools.value, metric.value, w.fromInstant, w.toInstant)
    phase.value = 'done'
  } catch (cause) {
    stats.value = null
    phase.value = 'error'
    errorText.value = describeFailure(cause)
  } finally {
    busy.value = false
  }
}

async function confirmRefresh(): Promise<void> {
  if (!requireSelection()) return
  const w = windowOf()
  if (!w) return
  const schoolNames = listJoin(schools.value.map(id => schoolLabel(id)))
  // 派生是写动作（先删窗口内旧行再重算），必须二次确认并回显学校与窗口
  try {
    await ElMessageBox.confirm(
      t('admin.v2.crossTenant.refreshConfirm', { schools: schoolNames, from: w.fromDate, to: w.toDate }),
      t('admin.v2.crossTenant.refreshTitle'),
      { confirmButtonText: t('admin.v2.common.confirm'), cancelButtonText: t('admin.v2.common.cancel'), type: 'warning' },
    )
  } catch {
    return
  }
  busy.value = true
  errorText.value = ''
  try {
    const result = await refreshCrossTenantStats({
      schools: schools.value,
      from: w.fromDate,
      to: w.toDate,
    })
    ElMessage.success(t('admin.v2.crossTenant.refreshDone', {
      rows: result.rowsWritten,
      schools: result.schoolCount,
    }))
    // 重算完立刻按同一窗口重读：让管理员看到"写进去的就是这些行"
    await query()
  } catch (cause) {
    phase.value = 'error'
    errorText.value = describeFailure(cause)
  } finally {
    busy.value = false
  }
}

onMounted(() => { void loadDictionaries() })
</script>

<style scoped>
.v2-cross-tenant { display: flex; flex-direction: column; gap: 16px; }
.v2-cross-tenant__hero { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
.v2-cross-tenant__title { margin: 0 0 4px; font-size: 20px; font-weight: 600; }
.v2-cross-tenant__sub { margin: 0; color: var(--feige-text-secondary); font-size: 13px; }
.v2-cross-tenant__controls { display: flex; align-items: center; gap: 8px; }
.v2-cross-tenant__range { width: 260px; }
.v2-cross-tenant__filter-row { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.v2-cross-tenant__label { color: var(--feige-text-secondary); font-size: 13px; }
.v2-cross-tenant__metric { width: 200px; }
.v2-cross-tenant__schools { min-width: 320px; flex: 1; }
.v2-cross-tenant__hint { margin: 10px 0 0; color: var(--feige-text-secondary); font-size: 12px; }
.v2-cross-tenant__phase { padding: 24px; text-align: center; color: var(--feige-text-secondary); }
.v2-cross-tenant__phase--error { color: var(--feige-danger-text); }
.v2-cross-tenant__summary { display: flex; gap: 20px; margin-bottom: 12px; color: var(--feige-text-primary); font-size: 13px; }
.v2-cross-tenant__empty { margin-bottom: 8px; }
.v2-cross-tenant__boundary { margin: 0; color: var(--feige-text-secondary); font-size: 12px; }
</style>
