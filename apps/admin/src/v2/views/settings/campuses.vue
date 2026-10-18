<template>
  <div class="v2-campuses">
    <el-card>
      <template #header>
        <div class="v2-campuses__bar">
          <span class="v2-campuses__title">{{ t('admin.v2.settings.campuses.title') }}</span>
          <div class="v2-campuses__actions">
            <el-button :disabled="loading" @click="load">{{ t('admin.v2.common.refresh') }}</el-button>
            <!-- 按钮恒可见：平台管理员之外的角色点了会被服务端 403，原话透出（服务端是唯一事实源） -->
            <el-button
              type="primary"
              :disabled="creating || loading"
              @click="openCreateDialog"
            >{{ t('admin.v2.settings.campuses.newCampus') }}</el-button>
          </div>
        </div>
      </template>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="v2-campuses__note"
        :title="t('admin.v2.settings.campuses.note')"
      />

      <el-table
        v-loading="loading"
        :data="rows"
        class="v2-campuses__table"
        :empty-text="t('admin.v2.settings.campuses.empty')"
      >
        <el-table-column
          prop="tenantId"
          :label="t('admin.v2.settings.campuses.colTenantId')"
          width="90"
        />
        <el-table-column
          prop="code"
          :label="t('admin.v2.settings.campuses.colCode')"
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
              {{ asRow(row).status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          prop="memberCount"
          :label="t('admin.v2.settings.campuses.colMemberCount')"
          width="110"
        />
        <el-table-column
          :label="t('admin.v2.settings.campuses.colSwitchPolicy')"
          width="140"
        >
          <template #default="{ row }">
            <el-tooltip
              :content="asRow(row).memberSwitchPolicy === 'LOCKED'
                ? t('admin.v2.settings.campuses.tooltipLocked')
                : t('admin.v2.settings.campuses.tooltipAllowed')"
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
          :label="t('admin.v2.settings.campuses.colVersion')"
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
            >{{ t('admin.v2.settings.campuses.edit') }}</el-button>
            <el-button
              size="small"
              :type="asRow(row).status === 'ACTIVE' ? 'danger' : 'success'"
              :disabled="submitting"
              @click="toggleStatus(asRow(row))"
            >{{ asRow(row).status === 'ACTIVE' ? t('admin.v2.settings.campuses.disable') : t('admin.v2.settings.campuses.enable') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 新建校区：名称 + 会员切校策略；服务端强制平台管理员（否则 403 原话透出） -->
    <el-dialog
      v-model="createVisible"
      :title="t('admin.v2.settings.campuses.createTitle')"
      width="560px"
      :close-on-click-modal="false"
    >
      <el-form label-width="120px">
        <el-form-item
          :label="t('admin.v2.common.colName')"
          required
        >
          <el-input
            v-model="createName"
            maxlength="64"
            show-word-limit
            :placeholder="t('admin.v2.settings.campuses.namePlaceholder')"
          />
        </el-form-item>
        <el-form-item
          :label="t('admin.v2.settings.campuses.switchPolicy')"
          required
        >
          <el-radio-group v-model="createPolicy">
            <el-radio value="LOCKED">{{ t('admin.v2.settings.campuses.policyLocked') }}</el-radio>
            <el-radio value="ALLOWED">{{ t('admin.v2.settings.campuses.policyAllowed') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.settings.campuses.coords')">
          <div class="v2-campuses__coords">
            <el-input-number v-model="createLat" :precision="6" :min="-90" :max="90"
              :controls="false" :placeholder="t('admin.v2.settings.campuses.latPlaceholder')" class="v2-campuses__coord" />
            <el-input-number v-model="createLng" :precision="6" :min="-180" :max="180"
              :controls="false" :placeholder="t('admin.v2.settings.campuses.lngPlaceholder')" class="v2-campuses__coord" />
          </div>
        </el-form-item>
        <p class="v2-campuses__hint">{{ t('admin.v2.settings.campuses.coordsHint') }}</p>
      </el-form>
      <template #footer>
        <el-button
          :disabled="creating"
          @click="createVisible = false"
        >{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button
          type="primary"
          :loading="creating"
          @click="submitCreate"
        >{{ t('admin.v2.settings.campuses.create') }}</el-button>
      </template>
    </el-dialog>

    <!-- 编辑校区：expectedVersion 随行带入做乐观锁；409 时提示刷新 -->
    <el-dialog
      v-model="editVisible"
      :title="editRow ? t('admin.v2.settings.campuses.editTitleWith', { name: editRow.name, tenantId: editRow.tenantId }) : t('admin.v2.settings.campuses.editTitle')"
      width="560px"
      :close-on-click-modal="false"
    >
      <p class="v2-campuses__fact">
        {{ t('admin.v2.settings.campuses.currentVersion', { version: editVersion }) }}
      </p>
      <el-form label-width="120px">
        <el-form-item :label="t('admin.v2.common.colName')">
          <el-input
            v-model="editName"
            maxlength="64"
            show-word-limit
            :placeholder="t('admin.v2.settings.campuses.editNamePlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.settings.campuses.statusLabel')">
          <el-select v-model="editStatus">
            <el-option
              :label="t('admin.v2.settings.campuses.statusActive')"
              value="ACTIVE"
            />
            <el-option
              :label="t('admin.v2.settings.campuses.statusDisabled')"
              value="DISABLED"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.settings.campuses.switchPolicy')">
          <el-radio-group v-model="editPolicy">
            <el-radio value="LOCKED">{{ t('admin.v2.settings.campuses.policyLocked') }}</el-radio>
            <el-radio value="ALLOWED">{{ t('admin.v2.settings.campuses.policyAllowed') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.settings.campuses.coords')">
          <div class="v2-campuses__coords">
            <el-input-number v-model="editLat" :precision="6" :min="-90" :max="90"
              :controls="false" :placeholder="t('admin.v2.settings.campuses.editLatPlaceholder')" class="v2-campuses__coord" />
            <el-input-number v-model="editLng" :precision="6" :min="-180" :max="180"
              :controls="false" :placeholder="t('admin.v2.settings.campuses.editLngPlaceholder')" class="v2-campuses__coord" />
          </div>
        </el-form-item>
        <el-form-item
          :label="t('admin.v2.settings.campuses.reasonLabel')"
          required
        >
          <el-input
            v-model="editReason"
            type="textarea"
            :rows="3"
            maxlength="512"
            :placeholder="t('admin.v2.settings.campuses.reasonPlaceholderEdit')"
          />
        </el-form-item>
      </el-form>
      <p class="v2-campuses__hint">{{ editPolicyHint }}</p>
      <template #footer>
        <el-button
          :disabled="submitting"
          @click="editVisible = false"
        >{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button
          type="primary"
          :loading="submitting"
          @click="submitEdit"
        >{{ t('admin.v2.settings.campuses.save') }}</el-button>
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
 *
 * i18n：模板文本/静态属性走 t()（admin.v2.settings.campuses.* + admin.v2.common.*）；
 * 脚本侧动态提示（ElMessage/Box）与 POLICY_HINTS 展示文案也走 t()。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createCampus, listCampuses, updateCampus } from '../../api/admin'
import type { CampusRecord, MemberSwitchPolicy } from '../../api/admin'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
import { V2ApiError } from '../../api/client'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { formatRfc3339 } from '../shared/format'

const { t } = useI18n()

const rows = ref<CampusRecord[]>([])
const loading = ref(false)
const creating = ref(false)
const submitting = ref(false)

/** 编辑弹窗底部的策略说明：随当前所选策略切换。 */
const editPolicyHint = computed(() => (editPolicy.value === 'LOCKED'
  ? t('admin.v2.settings.campuses.hintLocked')
  : t('admin.v2.settings.campuses.hintAllowed')))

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

function openCreateDialog(): void {
  createName.value = ''
  createPolicy.value = 'LOCKED'
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  if (creating.value) return
  const name = createName.value.trim()
  if (name.length < 1 || name.length > 64) {
    ElMessage.warning('校区名称需 1-64 个字符')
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
    ElMessage.success(`校区「${created.name}」已创建`)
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

function openEditDialog(row: CampusRecord): void {
  editRow.value = row
  editName.value = row.name
  editStatus.value = row.status
  editPolicy.value = row.memberSwitchPolicy
  editReason.value = ''
  editVersion.value = row.version
  editLat.value = row.latitude ?? undefined
  editLng.value = row.longitude ?? undefined
  editVisible.value = true
}

/** 409（乐观锁冲突）：一句话 + 重新拉列表，别让管理员对着旧行继续改。 */
function handleMutationError(cause: unknown): void {
  if (cause instanceof V2ApiError && cause.httpStatus === 409) {
    ElMessage.error('校区已被他人修改，请刷新后重试')
    void load()
    return
  }
  ElMessage.error(describeActionFailure(cause))
}

async function submitEdit(): Promise<void> {
  const row = editRow.value
  if (row === null || submitting.value) return
  const reason = editReason.value.trim()
  if (reason.length < 2 || reason.length > 512) {
    ElMessage.warning('请填写变更理由（2-512 个字符），理由将进入审计')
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
    ElMessage.warning('请至少修改名称、状态、会员切校策略或坐标中的一项')
    return
  }
  submitting.value = true
  try {
    const saved = await updateCampus(row.tenantId, body)
    ElMessage.success(`校区「${saved.name}」已更新（版本 ${saved.version}）`)
    editVisible.value = false
    await load()
  } catch (cause) {
    handleMutationError(cause)
  } finally {
    submitting.value = false
  }
}

// ---------- 启停（快捷动作：状态翻转 + 理由弹窗） ----------

async function toggleStatus(row: CampusRecord): Promise<void> {
  if (submitting.value) return
  const next: CampusRecord['status'] = row.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
  const action = next === 'ACTIVE' ? '启用' : '停用'
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      `确认${action}校区「${row.name}」（ID ${row.tenantId}）？变更理由将进入审计。`,
      `${action}校区`,
      {
        type: 'warning',
        confirmButtonText: `确认${action}`,
        cancelButtonText: '取消',
        inputPlaceholder: '请输入变更理由（2-512 个字符）',
        inputPattern: /^[\s\S]{2,512}$/,
        inputErrorMessage: '理由需 2-512 个字符',
      },
    )
    reason = (result.value ?? '').trim()
  } catch {
    return // 用户取消
  }
  if (reason.length < 2) {
    ElMessage.warning('理由需 2-512 个字符')
    return
  }
  submitting.value = true
  try {
    await updateCampus(row.tenantId, { status: next, expectedVersion: row.version, reason })
    ElMessage.success(`已${action}校区「${row.name}」`)
    await load()
  } catch (cause) {
    handleMutationError(cause)
  } finally {
    submitting.value = false
  }
}

defineExpose({
  load, rows, loading, creating, submitting,
  openCreateDialog, submitCreate, openEditDialog, submitEdit, toggleStatus,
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
  color: #909399;
  font-size: 12px;
}

.v2-campuses__fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary, #909399);
  font-size: 12px;
}
</style>
