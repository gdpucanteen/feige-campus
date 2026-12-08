<template>
  <div class="v2-campuses">
    <el-card>
      <template #header>
        <div class="v2-campuses__bar">
          <span class="v2-campuses__title">{{ t('admin.v2.campuses.title') }}</span>
          <div class="v2-campuses__actions">
            <el-button :disabled="loading" @click="load">{{ t('admin.v2.common.refresh') }}</el-button>
            <!-- 按钮恒可见：平台管理员之外的角色点了会被服务端 403，原话透出（服务端是唯一事实源） -->
            <el-button
              type="primary"
              :disabled="creating || loading"
              @click="openCreateDialog"
            >{{ t('admin.v2.campuses.newCampus') }}</el-button>
          </div>
        </div>
      </template>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="v2-campuses__note"
        :title="t('admin.v2.campuses.noteTitle')"
      />

      <el-table
        v-loading="loading"
        :data="rows"
        class="v2-campuses__table"
        :empty-text="t('admin.v2.campuses.emptyText')"
      >
        <el-table-column
          prop="tenantId"
          :label="t('admin.v2.campuses.colTenantId')"
          width="90"
        />
        <el-table-column
          prop="code"
          :label="t('admin.v2.campuses.colCode')"
          min-width="100"
        />
        <el-table-column
          prop="name"
          :label="t('admin.v2.common.colName')"
          min-width="160"
        />
        <el-table-column
          :label="t('admin.v2.common.colState')"
          width="100"
        >
          <template #default="{ row }">
            <el-tag :type="asRow(row).status === 'ACTIVE' ? 'success' : 'info'">
              {{ campusStatusText(asRow(row).status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column align="right"
          prop="memberCount"
          :label="t('admin.v2.campuses.colMemberCount')"
          width="110"
        />
        <el-table-column
          :label="t('admin.v2.campuses.colPolicy')"
          width="140"
        >
          <template #default="{ row }">
            <el-tooltip
              :content="asRow(row).memberSwitchPolicy === 'LOCKED'
                ? t('admin.v2.campuses.policyLockedTooltip')
                : t('admin.v2.campuses.policyAllowedTooltip')"
              placement="top"
            >
              <el-tag :type="asRow(row).memberSwitchPolicy === 'LOCKED' ? 'danger' : 'success'">
                {{ asRow(row).memberSwitchPolicy }}
              </el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column
          prop="version"
          :label="t('admin.v2.campuses.colVersion')"
          width="80"
        />
        <el-table-column
          :label="t('admin.v2.common.colCreatedAt')"
          min-width="150"
        >
          <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
        </el-table-column>
        <el-table-column
          :label="t('admin.v2.common.colActions')"
          width="170"
          fixed="right"
        >
          <template #default="{ row }">
            <el-button
              size="small"
              :disabled="submitting"
              @click="openEditDialog(asRow(row))"
            >{{ t('admin.v2.campuses.actionEdit') }}</el-button>
            <el-button
              size="small"
              :type="asRow(row).status === 'ACTIVE' ? 'danger' : 'success'"
              :disabled="submitting"
              @click="toggleStatus(asRow(row))"
            >{{ asRow(row).status === 'ACTIVE' ? t('admin.v2.campuses.actionDisable') : t('admin.v2.campuses.actionEnable') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 新建校区：名称 + 会员切校策略；服务端强制平台管理员（否则 403 原话透出） -->
    <el-dialog
      v-model="createVisible"
      :title="t('admin.v2.campuses.newCampus')"
      width="560px"
      :close-on-click-modal="false"
      :before-close="beforeCreateClose"
    >
      <el-form label-width="128px">
        <el-form-item
          :label="t('admin.v2.common.colName')"
          required
        >
          <el-input
            v-model="createName"
            maxlength="64"
            show-word-limit
            :placeholder="t('admin.v2.campuses.namePlaceholder')"
          />
        </el-form-item>
        <el-form-item
          :label="t('admin.v2.campuses.colPolicy')"
          required
        >
          <el-radio-group v-model="createPolicy">
            <el-radio value="LOCKED">{{ t('admin.v2.campuses.policyLockedOption') }}</el-radio>
            <el-radio value="ALLOWED">{{ t('admin.v2.campuses.policyAllowedOption') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.campuses.colCoords')">
          <div class="v2-campuses__coords">
            <el-input-number v-model="createLat" :precision="6" :min="-90" :max="90"
              :controls="false" :placeholder="t('admin.v2.campuses.latPlaceholder')" class="v2-campuses__coord" />
            <el-input-number v-model="createLng" :precision="6" :min="-180" :max="180"
              :controls="false" :placeholder="t('admin.v2.campuses.lngPlaceholder')" class="v2-campuses__coord" />
          </div>
        </el-form-item>
        <p class="v2-campuses__hint">{{ t('admin.v2.campuses.coordsHint') }}</p>
      </el-form>
      <template #footer>
        <el-button
          :disabled="creating"
          @click="closeCreate"
        >{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button
          type="primary"
          :loading="creating"
          @click="submitCreate"
        >{{ t('admin.v2.campuses.actionCreate') }}</el-button>
      </template>
    </el-dialog>

    <!-- 编辑校区：expectedVersion 随行带入做乐观锁；409 时提示刷新 -->
    <el-dialog
      v-model="editVisible"
      :title="editRow ? t('admin.v2.campuses.editTitleWith', { name: editRow.name, id: editRow.tenantId }) : t('admin.v2.campuses.editTitle')"
      width="560px"
      :close-on-click-modal="false"
      :before-close="beforeEditClose"
    >
      <p class="v2-campuses__fact">
        {{ t('admin.v2.campuses.editVersionFact', { version: editVersion }) }}
      </p>
      <el-form label-width="128px">
        <el-form-item :label="t('admin.v2.common.colName')">
          <el-input
            v-model="editName"
            maxlength="64"
            show-word-limit
            :placeholder="t('admin.v2.campuses.keepNamePlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.common.colState')">
          <el-select v-model="editStatus">
            <el-option
              :label="t('admin.v2.campuses.statusActiveOption')"
              value="ACTIVE"
            />
            <el-option
              :label="t('admin.v2.campuses.statusDisabledOption')"
              value="DISABLED"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.campuses.colPolicy')">
          <el-radio-group v-model="editPolicy">
            <el-radio value="LOCKED">{{ t('admin.v2.campuses.policyLockedOption') }}</el-radio>
            <el-radio value="ALLOWED">{{ t('admin.v2.campuses.policyAllowedOption') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.campuses.colCoords')">
          <div class="v2-campuses__coords">
            <el-input-number v-model="editLat" :precision="6" :min="-90" :max="90"
              :controls="false" :placeholder="t('admin.v2.campuses.latKeepPlaceholder')" class="v2-campuses__coord" />
            <el-input-number v-model="editLng" :precision="6" :min="-180" :max="180"
              :controls="false" :placeholder="t('admin.v2.campuses.lngKeepPlaceholder')" class="v2-campuses__coord" />
          </div>
        </el-form-item>
        <el-form-item
          :label="t('admin.v2.campuses.colReason')"
          required
        >
          <el-input
            v-model="editReason"
            type="textarea"
            :rows="3"
            maxlength="512"
            :placeholder="t('admin.v2.campuses.reasonPlaceholder')"
          />
        </el-form-item>
      </el-form>
      <p class="v2-campuses__hint">{{ POLICY_HINTS[editPolicy] }}</p>
      <template #footer>
        <el-button
          :disabled="submitting"
          @click="closeEdit"
        >{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button
          type="primary"
          :loading="submitting"
          @click="submitEdit"
        >{{ t('admin.v2.campuses.actionSave') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 校区管理（校区即租户）。
 *
 * 服务端事实：列表 GET /api/v2/admin/campuses（平台管理员之外 403）；新建/更新同域强制
 * 平台管理员；更新带 expectedVersion 乐观锁（不一致 409）与必填 reason（进审计）。
 * 列表只有全量一页（契约 CampusListResponse，非游标）；新建按钮恒可见——
 * 权限由服务端裁决，本页只负责把 403 原话透出，不做前端复判（与路由守卫同一口径）。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createCampus, listCampuses, updateCampus } from '../../api/admin'
import type { CampusRecord, MemberSwitchPolicy } from '../../api/admin'
import type { components } from '@api-schema'

type Schemas = components['schemas']
import { V2ApiError } from '../../api/client'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useUnsavedDialogGuard } from '../shared/useUnsavedDialogGuard'
import { formatRfc3339 } from '../shared/format'

const { t } = useI18n()

/** 校区状态中文映射（2026-10-24）：此前英文枚举直出（ACTIVE/DISABLED）。 */
function campusStatusText(status: string): string {
  return status === 'ACTIVE' ? t('admin.v2.campuses.actionEnable')
    : status === 'DISABLED' ? t('admin.v2.campuses.actionDisable') : status
}

const rows = ref<CampusRecord[]>([])
const loading = ref(false)
const creating = ref(false)
const submitting = ref(false)

const POLICY_HINTS = computed<Record<MemberSwitchPolicy, string>>(() => ({
  LOCKED: t('admin.v2.campuses.policyHintLocked'),
  ALLOWED: t('admin.v2.campuses.policyHintAllowed'),
}))

/** el-table 作用域插槽的 row 无类型，集中一个断言口。 */
function asRow(row: unknown): CampusRecord {
  return row as CampusRecord
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listCampuses()
    rows.value = data.items
  } catch (cause) {
    ElMessage.error(describeLoadFailure(cause))
  } finally {
    loading.value = false
  }
}

// ---------- 新建 ----------

const createVisible = ref(false)
const createName = ref('')
const createPolicy = ref<MemberSwitchPolicy>('LOCKED')
const createLat = ref<number | undefined>(undefined)
const createLng = ref<number | undefined>(undefined)
const createBaseline = ref('')

const createSnapshot = () => JSON.stringify({
  name: createName.value, policy: createPolicy.value, lat: createLat.value ?? null, lng: createLng.value ?? null,
})
const createDirty = computed(() => createVisible.value && createSnapshot() !== createBaseline.value)
const { guardClose: guardCreateClose } = useUnsavedDialogGuard(() => createDirty.value)

function beforeCreateClose(done: () => void): void {
  guardCreateClose(done)
}

function closeCreate(): void {
  guardCreateClose(() => { createVisible.value = false })
}

function openCreateDialog(): void {
  createName.value = ''
  createPolicy.value = 'LOCKED'
  // 坐标与名称同型：一次性输入，跨弹窗残留会让下一个校区误带上一次的坐标
  createLat.value = undefined
  createLng.value = undefined
  createBaseline.value = createSnapshot()
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  if (creating.value) return
  const name = createName.value.trim()
  if (name.length < 1 || name.length > 64) {
    ElMessage.warning(t('admin.v2.campuses.nameLengthError'))
    return
  }
  creating.value = true
  try {
    const created = await createCampus({
      name,
      memberSwitchPolicy: createPolicy.value,
      latitude: createLat.value,
      longitude: createLng.value,
    })
    ElMessage.success(t('admin.v2.campuses.created', { name: created.name }))
    createVisible.value = false
    await load()
  } catch (cause) {
    // 非平台管理员在这里拿到 403：服务端原话透出，不做本地复判
    ElMessage.error(describeActionFailure(cause))
  } finally {
    creating.value = false
  }
}

// ---------- 编辑 ----------

const editVisible = ref(false)
const editRow = ref<CampusRecord | null>(null)
const editName = ref('')
const editStatus = ref<'ACTIVE' | 'DISABLED'>('ACTIVE')
const editPolicy = ref<MemberSwitchPolicy>('LOCKED')
const editReason = ref('')
const editVersion = ref(0)
const editLat = ref<number | undefined>(undefined)
const editLng = ref<number | undefined>(undefined)
const editBaseline = ref('')

const editSnapshot = () => JSON.stringify({
  name: editName.value, status: editStatus.value, policy: editPolicy.value,
  reason: editReason.value, lat: editLat.value ?? null, lng: editLng.value ?? null,
})
const editDirty = computed(() => editVisible.value && editSnapshot() !== editBaseline.value)
const { guardClose: guardEditClose } = useUnsavedDialogGuard(() => editDirty.value)

function beforeEditClose(done: () => void): void {
  guardEditClose(done)
}

function closeEdit(): void {
  guardEditClose(() => { editVisible.value = false })
}

function openEditDialog(row: CampusRecord): void {
  editRow.value = row
  editName.value = row.name
  editStatus.value = row.status
  editPolicy.value = row.memberSwitchPolicy
  editReason.value = ''
  editVersion.value = row.version
  editLat.value = row.latitude ?? undefined
  editLng.value = row.longitude ?? undefined
  editBaseline.value = editSnapshot()
  editVisible.value = true
}

/** 409（乐观锁冲突）：一句话 + 重新拉列表，别让管理员对着旧行继续改。 */
async function handleMutationError(cause: unknown): Promise<void> {
  if (cause instanceof V2ApiError && cause.httpStatus === 409) {
    ElMessage.error(t('admin.v2.campuses.mutationConflict'))
    await load()
    // 编辑弹窗必须关：本页 expectedVersion 是实打实发出去的（`submitEdit`/`toggleStatus`
    // 都带 `expectedVersion: editVersion/row.version`），不像跑腿 zones 那样服务端自读
    // rowVersion 后 CAS。不关的话 editRow/editVersion 还是刷新前的旧值，管理员按提示
    // 再点一次"保存"必然再吃一个 409，且提示一字不差——不自行关闭重开就出不来。
    // 也不做"弹窗跟随新行"的部分同步：名称/状态/策略/坐标四格都可能被他人改过，
    // 半新半旧的弹窗会拼出一次把别人改动覆盖回去的提交，关掉重开才是唯一安全解。
    if (editVisible.value) {
      editVisible.value = false
      ElMessage.warning(t('admin.v2.campuses.dialogClosed'))
    }
    return
  }
  ElMessage.error(describeActionFailure(cause))
}

async function submitEdit(): Promise<void> {
  const row = editRow.value
  if (row === null || submitting.value) return
  const reason = editReason.value.trim()
  if (reason.length < 2 || reason.length > 512) {
    ElMessage.warning(t('admin.v2.campuses.reasonRequired'))
    return
  }
  const name = editName.value.trim()
  // 请求体形状交还契约：CampusUpdateRequest（坐标是 [number,'null']，未提供=保持现值）。
  const body: Schemas['CampusUpdateRequest'] = { expectedVersion: editVersion.value, reason }
  if (name !== '' && name !== row.name) body.name = name
  if (editStatus.value !== row.status) body.status = editStatus.value
  if (editPolicy.value !== row.memberSwitchPolicy) body.memberSwitchPolicy = editPolicy.value
  // 坐标语义：填了才发（未提供 = 保持现值）；清空输入框不发，避免误清已配置坐标
  if (editLat.value !== undefined && editLat.value !== row.latitude) body.latitude = editLat.value
  if (editLng.value !== undefined && editLng.value !== row.longitude) body.longitude = editLng.value
  if (body.name === undefined && body.status === undefined && body.memberSwitchPolicy === undefined
    && body.latitude === undefined && body.longitude === undefined) {
    ElMessage.warning(t('admin.v2.campuses.nothingChanged'))
    return
  }
  submitting.value = true
  try {
    const saved = await updateCampus(row.tenantId, body)
    ElMessage.success(t('admin.v2.campuses.updated', { name: saved.name, version: saved.version }))
    editVisible.value = false
    await load()
  } catch (cause) {
    await handleMutationError(cause)
  } finally {
    submitting.value = false
  }
}

// ---------- 启停（快捷动作：状态翻转 + 理由弹窗） ----------

async function toggleStatus(row: CampusRecord): Promise<void> {
  if (submitting.value) return
  const next: CampusRecord['status'] = row.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
  const action = t(next === 'ACTIVE' ? 'admin.v2.campuses.actionEnable' : 'admin.v2.campuses.actionDisable')
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      t('admin.v2.campuses.togglePrompt', { action: action, name: row.name, id: row.tenantId }),
      t('admin.v2.campuses.toggleTitle', { action: action }),
      {
        type: 'warning',
        confirmButtonText: t('admin.v2.campuses.toggleConfirm', { action: action }),
        cancelButtonText: t('admin.v2.common.cancel'),
        inputPlaceholder: t('admin.v2.campuses.toggleReasonPlaceholder'),
        inputPattern: /^[\s\S]{2,512}$/,
        inputErrorMessage: t('admin.v2.campuses.reasonLength'),
      },
    )
    reason = (result.value ?? '').trim()
  } catch {
    return // 用户取消
  }
  if (reason.length < 2) {
    ElMessage.warning(t('admin.v2.campuses.reasonLength'))
    return
  }
  submitting.value = true
  try {
    await updateCampus(row.tenantId, { status: next, expectedVersion: row.version, reason })
    ElMessage.success(t('admin.v2.campuses.toggled', { action: action, name: row.name }))
    await load()
  } catch (cause) {
    await handleMutationError(cause)
  } finally {
    submitting.value = false
  }
}

defineExpose({
  load, rows, loading, creating, submitting, POLICY_HINTS,
  openCreateDialog, submitCreate,
  createVisible, createName, createPolicy, createLat, createLng,
  createDirty, closeCreate, beforeCreateClose,
  openEditDialog, submitEdit,
  editVisible, editRow, editName, editStatus, editPolicy, editReason, editVersion, editLat, editLng,
  editDirty, closeEdit, beforeEditClose,
  toggleStatus,
})

onMounted(() => {
  void load()
})
</script>

<style scoped>
.v2-campuses__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}

.v2-campuses__title {
  font-weight: 600;
}

.v2-campuses__actions {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
}

.v2-campuses__note {
  margin-bottom: 12px;
}

.v2-campuses__table {
  width: 100%;
}

.v2-campuses__hint {
  margin: 0 0 8px 12px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}

.v2-campuses__fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary, #5a6e8a);
  font-size: 12px;
}
</style>
