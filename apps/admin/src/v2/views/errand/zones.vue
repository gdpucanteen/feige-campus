<template>
  <div class="v2-zones">
    <el-card>
      <template #header>
        <div class="v2-zones__bar">
          <span class="v2-zones__title">{{ t('admin.v2.errandZones.title') }}</span>
          <el-input v-model="campusIdFilter" class="v2-zones__campus" clearable
                    :placeholder="t('admin.v2.errandZones.campusFilterPlaceholder')" />
          <el-button :disabled="list.busy.value" @click="refresh">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button type="primary" :disabled="creating" @click="openCreateDialog">{{ t('admin.v2.errandZones.createZone') }}</el-button>
        </div>
      </template>

      <p class="v2-zones__note">
        {{ t('admin.v2.errandZones.note') }}
      </p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-zones__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-zones__phase v2-zones__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="refresh">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.errandZones.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-zones__table">
          <el-table-column :label="t('admin.v2.errandZones.colZoneName')" min-width="140">
            <template #default="{ row }">{{ asRow(row).name }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errandZones.colCampusId')" min-width="150">
            <template #default="{ row }">{{ asRow(row).campusId }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errandZones.colServiceWindow')" min-width="140">
            <template #default="{ row }">
              {{ windowText(asRow(row)) }}
              <el-tag v-if="crossesMidnight(asRow(row))" size="small" type="warning">{{ t('admin.v2.errandZones.crossesMidnightTag') }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="asRow(row).serviceable ? 'success' : 'info'">
                {{ asRow(row).serviceable ? t('admin.v2.errandZones.serviceable') : t('admin.v2.errandZones.disabled') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="version" :label="t('admin.v2.errandZones.colVersion')" width="80" />
          <el-table-column :label="t('admin.v2.errandZones.colUpdatedAt')" min-width="130">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).updatedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="130">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="100" fixed="right">
            <template #default="{ row }">
              <el-button size="small" :disabled="submitting" @click="openEditDialog(asRow(row))">{{ t('admin.v2.errandZones.edit') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-zones__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <!-- 新建区域：campusId + 名称 + 服务窗口 + 可服务（契约 ErrandZoneUpsertRequest，新建/更新同形状） -->
    <el-dialog v-model="createVisible" :title="t('admin.v2.errandZones.createDialogTitle')" width="560px" :close-on-click-modal="false">
      <el-form label-width="110px">
        <el-form-item :label="t('admin.v2.errandZones.colCampusId')" required>
          <el-input v-model="createCampusId" :placeholder="t('admin.v2.errandZones.campusIdPlaceholder')" />
          <div v-if="schoolCampusName" class="v2-zones__minute">
            {{ t('admin.v2.errandZones.schoolCampusHint', { name: schoolCampusName }) }}
          </div>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandZones.colZoneName')" required>
          <el-input v-model="createName" maxlength="64" show-word-limit :placeholder="t('admin.v2.errandZones.namePlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandZones.labelOpen')" required>
          <el-input-number v-model="createOpen" :min="0" :max="1439" controls-position="right" />
          <span class="v2-zones__minute">{{ minuteText(createOpen) }}{{ t('admin.v2.errandZones.minuteFromMidnight') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandZones.labelClose')" required>
          <el-input-number v-model="createClose" :min="0" :max="1439" controls-position="right" />
          <span class="v2-zones__minute">{{ minuteText(createClose) }}{{ createClose < createOpen ? t('admin.v2.errandZones.crossesMidnightSuffix') : '' }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandZones.serviceable')">
          <el-switch v-model="createServiceable" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="creating" @click="createVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">{{ t('admin.v2.errandZones.create') }}</el-button>
      </template>
    </el-dialog>

    <!-- 编辑区域：请求形状与新建一致；行 version 由服务端并发裁决（冲突 409 → 刷新后重试） -->
    <el-dialog v-model="editVisible" :title="t('admin.v2.errandZones.editDialogTitle')" width="560px" :close-on-click-modal="false">
      <p v-if="editRow" class="v2-zones__fact">
        {{ t('admin.v2.errandZones.editFact', { name: editRow.name, id: editRow.id, version: editRow.version }) }}
      </p>
      <el-form label-width="110px">
        <el-form-item :label="t('admin.v2.errandZones.colCampusId')" required>
          <el-input v-model="editCampusId" :placeholder="t('admin.v2.errandZones.campusIdPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandZones.colZoneName')" required>
          <el-input v-model="editName" maxlength="64" show-word-limit :placeholder="t('admin.v2.errandZones.namePlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandZones.labelOpen')" required>
          <el-input-number v-model="editOpen" :min="0" :max="1439" controls-position="right" />
          <span class="v2-zones__minute">{{ minuteText(editOpen) }}{{ t('admin.v2.errandZones.minuteFromMidnight') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandZones.labelClose')" required>
          <el-input-number v-model="editClose" :min="0" :max="1439" controls-position="right" />
          <span class="v2-zones__minute">{{ minuteText(editClose) }}{{ editClose < editOpen ? t('admin.v2.errandZones.crossesMidnightSuffix') : '' }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandZones.serviceable')">
          <el-switch v-model="editServiceable" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="submitting" @click="editVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="submitting" @click="submitEdit">{{ t('admin.v2.errandZones.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 校园取送区域配置（契约 ErrandZonePage / ErrandZoneUpsertRequest）。
 *
 * 服务端事实（出处 packages/api-contract/openapi.yaml，读码核对）：
 *  - GET /admin/errand/zones：keyset 游标分页；campusId（UUIDv7）可选，缺省 = 当前租户全部校区。
 *    形状不合法的 campusId 必然 400，本页在校验不过时拦下不发，并明说"过滤条件未生效"。
 *  - POST/PUT 共用 ErrandZoneUpsertRequest（campusId/name/openMinute/closeMinute/serviceable 全必填）；
 *    请求体**没有** expectedVersion —— 并发裁决完全在服务端（ErrandCampusZoneService:71-76 自己
 *    find 出当前 rowVersion 再 CAS，失败抛 CONFLICT/409）。**推论**：409 是"两次写入撞在同一窗口"的
 *    瞬时竞争，直接重试即有效；页面不该把行上的 version 当成"提交给服务端的依据"来讲（只是展示值）。
 *  - openMinute/closeMinute 是 0–1439 的当日分钟数；close < open 为跨零点窗口，不是校验错误。
 */
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import {
  createErrandZone,
  getErrandCampus,
  listErrandZones,
  updateErrandZone,
  type ErrandZoneRow,
} from '../../api/admin'
import { V2ApiError } from '../../api/client'
import { formatRfc3339, isUuidV7 } from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'

type ZoneRow = ErrandZoneRow
type ZoneUpsertBody = Parameters<typeof createErrandZone>[0]

const ZONE_NAME_MAX = 64

const { t } = useI18n()

// ---------------------------------------------------------------- 分钟口径（0–1439，自零点起算）

/** 分钟数 → `HH:mm` 展示；越界值按边界钳制（契约本就限定 0–1439，这里只是展示兜底）。 */
function minuteText(minute: number): string {
  const clamped = Math.max(0, Math.min(1439, Math.trunc(minute)))
  const hours = Math.floor(clamped / 60)
  const minutes = clamped % 60
  return `${String(hours).padStart(2, '0')}:${String(minutes).padStart(2, '0')}`
}

function windowText(row: ZoneRow): string {
  return `${minuteText(row.openMinute)} → ${minuteText(row.closeMinute)}`
}

function crossesMidnight(row: ZoneRow): boolean {
  return row.closeMinute < row.openMinute
}

function asRow(row: unknown): ZoneRow {
  return row as ZoneRow
}

// ---------------------------------------------------------------- 列表（游标 + 可选校区过滤）

const campusIdFilter = ref('')

/** 非法 campusId 不发给服务端（必然 400），也不做本地筛选伪装。 */
function validCampusIdFilter(): string | undefined {
  const raw = campusIdFilter.value.trim()
  return raw !== '' && isUuidV7(raw) ? raw : undefined
}

const list = useCursorList<ZoneRow, { campusId?: string }>({
  fetchPage: (query) => listErrandZones(query),
  filter: () => ({ campusId: validCampusIdFilter() }),
})

watch(campusIdFilter, (value) => {
  const raw = value.trim()
  if (raw === '' || isUuidV7(raw)) void list.reload()
  else ElMessage.warning(t('admin.v2.errandZones.campusIdFilterInvalid'))
})

function refresh(): void {
  void list.reload()
}

// ---------------------------------------------------------------- 保存体（新建/更新同形状，无 expectedVersion）

function buildZoneBody(campusId: string, name: string, openMinute: number, closeMinute: number,
                       serviceable: boolean): { ok: true; body: ZoneUpsertBody } | { ok: false; warning: string } {
  if (!isUuidV7(campusId)) return { ok: false as const, warning: t('admin.v2.errandZones.campusIdInvalid') }
  const trimmed = name.trim()
  if (trimmed.length < 1 || trimmed.length > ZONE_NAME_MAX) {
    return { ok: false as const, warning: t('admin.v2.errandZones.nameLengthInvalid', { max: ZONE_NAME_MAX }) }
  }
  if (!Number.isInteger(openMinute) || openMinute < 0 || openMinute > 1439) {
    return { ok: false as const, warning: t('admin.v2.errandZones.openMinuteInvalid') }
  }
  if (!Number.isInteger(closeMinute) || closeMinute < 0 || closeMinute > 1439) {
    return { ok: false as const, warning: t('admin.v2.errandZones.closeMinuteInvalid') }
  }
  return {
    ok: true as const,
    body: { campusId, name: trimmed, openMinute, closeMinute, serviceable },
  }
}

// ---------------------------------------------------------------- 新建

const createVisible = ref(false)
const createCampusId = ref('')
const createName = ref('')
const createOpen = ref(480)
const createClose = ref(1320)
const createServiceable = ref(true)
const creating = ref(false)

/**
 * 本校学校级校区（M2-2）：campusId 由服务端按租户派生，页面不再让管理员手抄 UUID。
 * 拉取失败保持空值，管理员仍可手动填写（不编造校区标识）。
 */
const schoolCampusId = ref('')
const schoolCampusName = ref('')

async function loadSchoolCampus(): Promise<void> {
  try {
    const campus = await getErrandCampus()
    schoolCampusId.value = campus.campusId
    schoolCampusName.value = campus.name ?? ''
  } catch {
    schoolCampusId.value = ''
    schoolCampusName.value = ''
  }
}

function openCreateDialog(): void {
  createCampusId.value = schoolCampusId.value
  createName.value = ''
  createOpen.value = 480
  createClose.value = 1320
  createServiceable.value = true
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  if (creating.value) return
  const prepared = buildZoneBody(createCampusId.value.trim(), createName.value,
    createOpen.value, createClose.value, createServiceable.value)
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  creating.value = true
  try {
    const saved = await createErrandZone(prepared.body)
    ElMessage.success(t('admin.v2.errandZones.createdToast', { name: saved.name }))
    createVisible.value = false
    await list.reload()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    creating.value = false
  }
}

// ---------------------------------------------------------------- 编辑（409 → 刷新提示）

const editVisible = ref(false)
const editRow = ref<ZoneRow | null>(null)
const editCampusId = ref('')
const editName = ref('')
const editOpen = ref(480)
const editClose = ref(1320)
const editServiceable = ref(true)
const submitting = ref(false)

function openEditDialog(row: ZoneRow): void {
  editRow.value = row
  editCampusId.value = row.campusId || schoolCampusId.value
  editName.value = row.name
  editOpen.value = row.openMinute
  editClose.value = row.closeMinute
  editServiceable.value = row.serviceable
  editVisible.value = true
}

async function submitEdit(): Promise<void> {
  const row = editRow.value
  if (row === null || submitting.value) return
  const prepared = buildZoneBody(editCampusId.value.trim(), editName.value,
    editOpen.value, editClose.value, editServiceable.value)
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  submitting.value = true
  try {
    const saved = await updateErrandZone(row.id, prepared.body)
    ElMessage.success(t('admin.v2.errandZones.updatedToast', { name: saved.name, version: saved.version }))
    editVisible.value = false
    await list.reload()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      // 并发裁决在**服务端**：ErrandCampusZoneService:71-76 自己 `find` 出当前 rowVersion 再 CAS，
      // 请求体（ErrandZoneUpsertRequest）**不带版本** —— 所以直接重试是有效且正确的，不需要用户改什么。
      // 这里要修的只是**显示**：刷新列表后把弹窗指向的那一行换成最新行，让头部"当前版本 N"跟上
      // （旧实现只刷新了列表，弹窗仍指着旧行 ⇒ 版本号是旧的，看起来像"没刷新"）。
      ElMessage.error(t('admin.v2.errandZones.conflictReloaded'))
      await list.reload()
      const fresh = list.rows.value.find((candidate) => candidate.id === row.id)
      if (fresh) editRow.value = fresh
      return
    }
    ElMessage.error(describeActionFailure(cause))
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  void list.reload()
  void loadSchoolCampus()
})

defineExpose({
  list,
  campusIdFilter,
  refresh,
  minuteText,
  windowText,
  crossesMidnight,
  createVisible,
  createCampusId,
  createName,
  createOpen,
  createClose,
  createServiceable,
  creating,
  openCreateDialog,
  submitCreate,
  editVisible,
  editRow,
  editCampusId,
  editName,
  editOpen,
  editClose,
  editServiceable,
  submitting,
  openEditDialog,
  submitEdit,
  buildZoneBody,
  describeLoadFailure,
})
</script>

<style scoped>
.v2-zones__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-zones__title {
  font-weight: 600;
}
.v2-zones__campus {
  width: 300px;
}
.v2-zones__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-zones__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-zones__phase--error {
  color: #d03050;
}
.v2-zones__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-zones__fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary, #909399);
  font-size: 12px;
}
.v2-zones__minute {
  margin-left: 8px;
  color: #909399;
  font-size: 12px;
}
</style>
