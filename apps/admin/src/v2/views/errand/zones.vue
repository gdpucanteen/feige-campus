<template>
  <div class="v2-zones">
    <ErrandSchoolPolicyPanel />
    <el-card>
      <template #header>
        <div class="v2-zones__bar">
          <span class="v2-zones__title">{{ t('admin.v2.errandZones.title') }}</span>
          <el-input v-model="campusIdFilter" class="v2-zones__campus" clearable
                    :placeholder="t('admin.v2.errandZones.campusFilterPlaceholder')"
                    @keyup.enter="checkCampusFilter" @blur="checkCampusFilter" />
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
    <el-dialog v-model="createVisible" :title="t('admin.v2.errandZones.createDialogTitle')" width="560px" :close-on-click-modal="false" :before-close="beforeCreateClose" @closed="createFocus.restore()">
      <el-form label-width="128px">
        <el-form-item :label="t('admin.v2.errandZones.colCampusId')" required>
          <el-input v-if="createCampusLocked" :model-value="campusLockedText" data-test="create-campus-locked" disabled />
          <el-input v-else v-model="createCampusId" data-test="create-campus-input" :placeholder="t('admin.v2.errandZones.campusIdPlaceholder')" />
          <div class="v2-zones__minute">
            <span v-if="createCampusLocked">{{ t('admin.v2.errandZones.campusLocked') }}</span>
            <span v-else>{{ t('admin.v2.errandZones.campusManualHint') }}</span>
            <el-button v-if="schoolCampusId && !campusManualCreate" link type="primary" size="small"
                       data-test="create-campus-manual" @click="campusManualCreate = true">{{ t('admin.v2.errandZones.campusManualToggle') }}</el-button>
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
        <el-button :disabled="creating" @click="closeCreate">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">{{ t('admin.v2.errandZones.create') }}</el-button>
      </template>
    </el-dialog>

    <!-- 编辑区域：请求形状与新建一致；行 version 由服务端并发裁决（冲突 409 → 刷新后重试） -->
    <el-dialog v-model="editVisible" :title="t('admin.v2.errandZones.editDialogTitle')" width="560px" :close-on-click-modal="false" :before-close="beforeEditClose" @closed="editFocus.restore()">
      <p v-if="editRow" class="v2-zones__fact">
        {{ t('admin.v2.errandZones.editFact', { name: editRow.name, id: editRow.id, version: editRow.version }) }}
      </p>
      <el-form label-width="128px">
        <el-form-item :label="t('admin.v2.errandZones.colCampusId')" required>
          <el-input v-if="editCampusLocked" :model-value="campusLockedText" data-test="edit-campus-locked" disabled />
          <el-input v-else v-model="editCampusId" data-test="edit-campus-input" :placeholder="t('admin.v2.errandZones.campusIdPlaceholder')" />
          <div class="v2-zones__minute">
            <span v-if="editCampusLocked">{{ t('admin.v2.errandZones.campusLocked') }}</span>
            <span v-else>{{ t('admin.v2.errandZones.campusManualHint') }}</span>
          </div>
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
        <el-button :disabled="submitting" @click="closeEdit">{{ t('admin.v2.common.cancel') }}</el-button>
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
 *    形状不合法的 campusId 必然 400，本页拦下不发；“过滤条件未生效”的提醒只在确认动作
 *    （Enter/失焦/刷新）时给——逐字输入的半个 UUID 必然非法，逐键警告等于刷屏。
 *  - POST/PUT 共用 ErrandZoneUpsertRequest（campusId/name/openMinute/closeMinute/serviceable 全必填）；
 *    请求体**没有** expectedVersion —— 并发裁决完全在服务端（ErrandCampusZoneService:71-76 自己
 *    find 出当前 rowVersion 再 CAS，失败抛 CONFLICT/409）。**推论**：409 是"两次写入撞在同一窗口"的
 *    瞬时竞争，直接重试即有效；页面不该把行上的 version 当成"提交给服务端的依据"来讲（只是展示值）。
 *  - openMinute/closeMinute 是 0–1439 的当日分钟数；close < open 为跨零点窗口，不是校验错误。
 */
import { computed, onMounted, ref, watch } from 'vue'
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
import { useUnsavedDialogGuard } from '../shared/useUnsavedDialogGuard'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import ErrandSchoolPolicyPanel from './SchoolPolicyPanel.vue'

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
  // 空串/合法 UUID 才自动重查；非法串不打服务端（必然 400），也不在每次按键上弹警告——
  // 部分 UUID 逐字输入时每一拍都非法，逐键 toast 等于刷屏。形状反馈由确认动作承担。
  if (raw === '' || isUuidV7(raw)) void list.reload()
})

/** Enter/失焦/手动刷新时的形状反馈：非法才说“过滤条件未生效”，打字过程不吵。 */
function checkCampusFilter(): void {
  const raw = campusIdFilter.value.trim()
  if (raw !== '' && !isUuidV7(raw)) ElMessage.warning(t('admin.v2.errandZones.campusIdFilterInvalid'))
}

function refresh(): void {
  checkCampusFilter()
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
/** 关弹窗把焦点还给「新建」按钮：长表格里改完一行不该从页面顶上重新 Tab。 */
const createFocus = useDialogFocusReturn()
const createCampusId = ref('')
const createName = ref('')
const createOpen = ref(480)
const createClose = ref(1320)
const createServiceable = ref(true)
const creating = ref(false)
const createBaseline = ref('')

const createSnapshot = () => JSON.stringify({
  campusId: createCampusId.value,
  name: createName.value,
  open: createOpen.value,
  close: createClose.value,
  serviceable: createServiceable.value,
})
const createDirty = computed(() => createVisible.value && createSnapshot() !== createBaseline.value)
const { guardClose: guardCreateClose } = useUnsavedDialogGuard(() => createDirty.value)

function beforeCreateClose(done: () => void): void {
  guardCreateClose(done)
}

function closeCreate(): void {
  guardCreateClose(() => { createVisible.value = false })
}

/**
 * 本校学校级校区（M2-2）：campusId 由服务端按租户派生，页面不再让管理员手抄 UUID。
 * 拉取失败保持空值，管理员仍可手动填写（不编造校区标识）。
 */
const schoolCampusId = ref('')
const schoolCampusName = ref('')

/** 系统知道本校校区就不该让人抄 UUID；只有拉取失败才退回手输，并说明原因。 */
const campusManualCreate = ref(false)
const campusManualEdit = ref(false)

const createCampusLocked = computed(() => schoolCampusId.value !== '' && !campusManualCreate.value)
const campusLockedText = computed(() => (schoolCampusName.value !== ''
  ? `${schoolCampusName.value} · ${schoolCampusId.value}`
  : schoolCampusId.value))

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
  createFocus.remember()
  campusManualCreate.value = false
  createCampusId.value = schoolCampusId.value
  createName.value = ''
  createOpen.value = 480
  createClose.value = 1320
  createServiceable.value = true
  createBaseline.value = createSnapshot()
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
const editFocus = useDialogFocusReturn()
const editRow = ref<ZoneRow | null>(null)
const editCampusId = ref('')

/** 行本身属于本校校区时同样只读：改校区等于把区域搬到另一个学校。 */
const editCampusLocked = computed(() => schoolCampusId.value !== ''
  && !campusManualEdit.value && editCampusId.value === schoolCampusId.value)
const editName = ref('')
const editOpen = ref(480)
const editClose = ref(1320)
const editServiceable = ref(true)
const submitting = ref(false)
const editBaseline = ref('')

const editSnapshot = () => JSON.stringify({
  campusId: editCampusId.value,
  name: editName.value,
  open: editOpen.value,
  close: editClose.value,
  serviceable: editServiceable.value,
})
const editDirty = computed(() => editVisible.value && editSnapshot() !== editBaseline.value)
const { guardClose: guardEditClose } = useUnsavedDialogGuard(() => editDirty.value)

function beforeEditClose(done: () => void): void {
  guardEditClose(done)
}

function closeEdit(): void {
  guardEditClose(() => { editVisible.value = false })
}

function openEditDialog(row: ZoneRow): void {
  editFocus.remember()
  campusManualEdit.value = false
  editRow.value = row
  editCampusId.value = row.campusId || schoolCampusId.value
  editName.value = row.name
  editOpen.value = row.openMinute
  editClose.value = row.closeMinute
  editServiceable.value = row.serviceable
  editBaseline.value = editSnapshot()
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
      if (fresh) {
        // 只把"用户没动过"的字段对齐到最新行；已改过的输入保留。
        // 全量覆盖会把正在编辑的内容静默抹掉，全量保留又会让用户拿旧值再提交一次。
        if (editName.value === row.name) editName.value = fresh.name
        if (editOpen.value === row.openMinute) editOpen.value = fresh.openMinute
        if (editClose.value === row.closeMinute) editClose.value = fresh.closeMinute
        if (editServiceable.value === row.serviceable) editServiceable.value = fresh.serviceable
        const rowCampus = row.campusId || schoolCampusId.value
        if (editCampusId.value === rowCampus) editCampusId.value = fresh.campusId || schoolCampusId.value
        editRow.value = fresh
        // 没动过的字段已对齐最新行；基线同步换新，避免用户没输入却被离开守卫再问一次。
        editBaseline.value = JSON.stringify({
          campusId: fresh.campusId || schoolCampusId.value,
          name: fresh.name,
          open: fresh.openMinute,
          close: fresh.closeMinute,
          serviceable: fresh.serviceable,
        })
      }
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
  schoolCampusId,
  schoolCampusName,
  createCampusLocked,
  editCampusLocked,
  campusManualCreate,
  campusManualEdit,
  refresh,
  checkCampusFilter,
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
  createDirty,
  closeCreate,
  beforeCreateClose,
  editDirty,
  closeEdit,
  beforeEditClose,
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
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-zones__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-zones__phase--error {
  color: var(--feige-danger-text);
}
.v2-zones__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-zones__fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary, var(--feige-text-secondary));
  font-size: 12px;
}
.v2-zones__minute {
  margin-left: 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
</style>
