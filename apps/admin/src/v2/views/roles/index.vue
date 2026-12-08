<template>
  <div class="v2-roles">
    <!-- ── 角色列表 ──────────────────────────────────────────── -->
    <el-card class="v2-roles__card">
      <template #header>
        <div class="v2-roles__bar">
          <span class="v2-roles__title">{{ t('admin.v2.security.rbac.rolesTitle') }}</span>
          <!-- V72：写入口按 roles.manage 显隐（无权用户按钮不可见，服务端拦截器兜底） -->
          <el-button
            v-if="canManageRoles"
            type="primary"
            data-test="role-create"
            @click="openCreate"
          >{{ t('admin.v2.security.rbac.newRole') }}</el-button>
        </div>
      </template>

      <div
        v-if="phase === 'loading'"
        class="v2-roles__phase"
      >{{ t('admin.v2.common.loading') }}</div>
      <div
        v-else-if="phase === 'error'"
        class="v2-roles__phase v2-roles__phase--error"
      >
        <p>{{ errorText }}</p>
        <el-button @click="load">{{ t('admin.v2.common.retry') }}</el-button>
      </div>

      <el-table
        v-else
        :data="roles"
        data-test="role-table"
      >
        <template #empty>
          <el-empty
            :image-size="96"
            :description="t('admin.v2.security.rbac.rolesEmpty')"
          />
        </template>
        <el-table-column
          :label="t('admin.v2.security.rbac.colRole')"
          min-width="180"
        >
          <template #default="{ row }">
            <el-link
              type="primary"
              :underline="false"
              data-test="role-detail"
              @click="openDetail(asRole(row))"
            >{{ asRole(row).name ?? '—' }}</el-link>
            <el-tag
              :type="asRole(row).builtIn ? 'info' : 'success'"
              size="small"
              class="v2-roles__tag"
            >{{ asRole(row).builtIn ? t('admin.v2.security.rbac.builtIn') : t('admin.v2.security.rbac.custom') }}</el-tag>
            <el-tag
              v-if="asRole(row).status === 'DISABLED'"
              type="danger"
              size="small"
              class="v2-roles__tag"
            >{{ t('admin.v2.security.rbac.disabledTag') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column
          :label="t('admin.v2.security.rbac.colDesc')"
          min-width="200"
        >
          <template #default="{ row }">{{ asRole(row).description ?? '—' }}</template>
        </el-table-column>
        <el-table-column
          :label="t('admin.v2.security.rbac.colPerms')"
          width="100"
        >
          <template #default="{ row }">{{ asRole(row).permissionKeys?.length ?? 0 }}</template>
        </el-table-column>
        <el-table-column
          :label="t('admin.v2.security.rbac.colMembers')"
          width="150"
        >
          <template #default="{ row }">
            <template v-if="!asRole(row).builtIn">
              <span>{{ asRole(row).memberCount ?? 0 }}</span>
              <el-button
                link
                type="primary"
                size="small"
                data-test="role-members"
                @click="openMembers(asRole(row))"
              >{{ t('admin.v2.security.rbac.viewMembers') }}</el-button>
            </template>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column
          :label="t('admin.v2.common.colActions')"
          width="240"
          fixed="right"
        >
          <template #default="{ row }">
            <template v-if="asRole(row).roleId && !asRole(row).builtIn && canManageRoles">
              <el-button
                size="small"
                data-test="role-edit"
                @click="openEdit(asRole(row))"
              >{{ t('admin.v2.security.rbac.editRole') }}</el-button>
              <el-button
                size="small"
                :type="asRole(row).status === 'DISABLED' ? 'success' : 'warning'"
                plain
                :disabled="mutating"
                data-test="role-toggle-status"
                @click="toggleStatus(asRole(row))"
              >{{ asRole(row).status === 'DISABLED' ? t('admin.v2.security.rbac.enableRole') : t('admin.v2.security.rbac.disableRole') }}</el-button>
              <el-button
                size="small"
                type="danger"
                plain
                :disabled="mutating"
                data-test="role-delete"
                @click="removeRole(asRole(row))"
              >{{ t('admin.v2.security.rbac.deleteRole') }}</el-button>
            </template>
            <span
              v-else
              class="v2-roles__builtin-hint"
            >{{ t('admin.v2.security.rbac.builtInHint') }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- ── 权限目录（只读） ───────────────────────────────────── -->
    <el-card class="v2-roles__card">
      <template #header>
        <span class="v2-roles__title">{{ t('admin.v2.security.rbac.catalogTitle') }}</span>
      </template>
      <p class="v2-roles__note">{{ t('admin.v2.security.rbac.catalogNote') }}</p>
      <div
        v-for="group in catalog"
        :key="group.key"
        class="v2-roles__group"
      >
        <div class="v2-roles__group-title">{{ group.label }}</div>
        <el-tag
          v-for="option in group.items"
          :key="option.key"
          class="v2-roles__perm-tag"
          type="info"
          effect="plain"
        >{{ option.label }}</el-tag>
      </div>
    </el-card>

    <!-- ── 角色编辑器 ────────────────────────────────────────── -->
    <el-dialog
      v-model="editorVisible"
      :title="editingRoleId === null ? t('admin.v2.security.rbac.newRole') : t('admin.v2.security.rbac.editRole')"
      width="720px"
      :close-on-click-modal="false"
      :before-close="beforeEditorClose"
    >
      <el-form label-width="96px">
        <el-form-item :label="t('admin.v2.security.rbac.editorName')">
          <el-input
            v-model="editorName"
            maxlength="64"
            data-test="role-name"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.security.rbac.editorDesc')">
          <el-input
            v-model="editorDescription"
            maxlength="256"
            data-test="role-description"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.security.rbac.editorPerms')">
          <div class="v2-roles__editor-groups">
            <div
              v-for="group in catalog"
              :key="group.key"
              class="v2-roles__editor-group"
            >
              <div class="v2-roles__editor-group-title">
                <el-checkbox
                  :model-value="groupFullyPicked(group)"
                  :indeterminate="groupPartiallyPicked(group)"
                  @change="toggleGroup(group, $event as boolean)"
                >
                  {{ group.label }}
                </el-checkbox>
              </div>
              <el-checkbox-group
                v-model="editorPicked"
                class="v2-roles__editor-options"
                data-test="role-permissions"
              >
                <el-checkbox
                  v-for="option in group.items"
                  :key="option.key"
                  :value="option.key"
                >{{ option.label }}</el-checkbox>
              </el-checkbox-group>
            </div>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="closeEditor">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button
          type="primary"
          :loading="saving"
          data-test="role-save"
          @click="saveRole"
        >{{ t('admin.v2.security.rbac.save') }}</el-button>
      </template>
    </el-dialog>

    <!-- ── 权限明细抽屉：任意角色（含内置）的有效键一目了然 ─────────── -->
    <el-drawer
      v-model="detailVisible"
      :title="t('admin.v2.security.rbac.detailTitle', { name: detailRole?.name ?? '' })"
      size="480px"
    >
      <template v-if="detailRole">
        <p class="v2-roles__note">{{ detailRole.description ?? t('admin.v2.security.rbac.noDescription') }}</p>
        <div
          v-for="group in catalog"
          :key="group.key"
          class="v2-roles__group"
        >
          <div class="v2-roles__group-title">{{ group.label }}</div>
          <el-tag
            v-for="option in group.items"
            :key="option.key"
            class="v2-roles__perm-tag"
            :type="detailKeys.has(option.key) ? 'success' : 'info'"
            :effect="detailKeys.has(option.key) ? 'dark' : 'plain'"
          >{{ option.label }}</el-tag>
        </div>
      </template>
    </el-drawer>

    <!-- ── 在册成员对话框 ──────────────────────────────────────── -->
    <el-dialog
      v-model="membersVisible"
      :title="t('admin.v2.security.rbac.membersTitle', { name: membersRole?.name ?? '' })"
      width="560px"
    >
      <el-empty
        v-if="members.length === 0 && !membersLoading"
        :description="t('admin.v2.security.rbac.membersEmpty')"
      />
      <el-table
        v-else
        :data="members"
        data-test="member-table"
      >
        <el-table-column
          :label="t('admin.v2.users.colNickname')"
          min-width="130"
        >
          <template #default="{ row }">{{ maskedOrDash((row as { nickname?: string }).nickname) }}</template>
        </el-table-column>
        <el-table-column
          label="ID"
          min-width="240"
        >
          <template #default="{ row }">
            <span class="v2-roles__member-id">{{ (row as { accountId: string }).accountId }}</span>
          </template>
        </el-table-column>
        <el-table-column
          :label="t('admin.v2.security.rbac.colAssignedAt')"
          min-width="150"
        >
          <template #default="{ row }">{{ formatRfc3339((row as { assignedAt?: string | null }).assignedAt ?? undefined) }}</template>
        </el-table-column>
        <el-table-column
          :label="t('admin.v2.common.colActions')"
          width="120"
          fixed="right"
        >
          <template #default="{ row }">
            <el-button
              size="small"
              type="danger"
              plain
              :disabled="!canManageRoles || mutating"
              data-test="member-remove"
              @click="removeMember(asMember(row))"
            >{{ t('admin.v2.security.rbac.removeAssignment') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div
        v-if="membersHasMore"
        class="v2-roles__more"
      >
        <el-button
          :loading="membersLoading"
          @click="loadMembers(true)"
        >{{ t('admin.v2.common.loadMore') }}</el-button>
      </div>
      <p class="v2-roles__note">{{ t('admin.v2.security.rbac.membersNote') }}</p>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 角色与权限中心（V72）：自定义角色的全生命周期 + 权限目录展示。
 *
 * 契约事实（packages/api-contract/openapi.yaml）：
 *  - GET  /admin/permissions：权限点目录（服务端固定、按权限集分组），编辑器勾选树的数据源；
 *  - GET  /admin/roles：本校角色（内置只读 + 自定义），hasMore 恒 false 一次取全；
 *  - POST/PUT/DELETE /admin/roles：自定义角色 CRUD，服务端强制"权限集 ⊆ 操作者本人有效权限"，
 *    越权 403 会点名键——原样透出，不粉饰；
 *  - DELETE 的 409 = 仍有在册成员，引导去用户管理解除指派（这里不隐藏该事实）。
 *
 * 授权说明：本页 GET 走 roles.read、写动作走 roles.manage——没这两个权限的账号菜单里
 * 根本看不到本页（菜单过滤），直连 URL 会被服务端拦截器 403。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  assignAccountRole,
  createAdminRole,
  deleteAdminRole,
  getPermissionCatalog,
  listAdminRoles,
  listRoleMembers,
  updateAdminRole,
  type AdminPermissionGroup,
  type AdminRoleMember,
  type AdminRoleViewRow,
} from '../../api/admin'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useUnsavedDialogGuard } from '../shared/useUnsavedDialogGuard'
import { formatRfc3339, maskedOrDash } from '../shared/format'
import { usePermissions } from '../../shared/permissions'

type Phase = 'loading' | 'ready' | 'error'

const { t } = useI18n()

// V72：写入口按有效权限显隐（roles.manage）；未加载时 fail-open，服务端拦截器兜底。
const { has: hasPermission } = usePermissions()
const canManageRoles = computed(() => hasPermission('roles.manage'))

const phase = ref<Phase>('loading')
const errorText = ref('')
const roles = ref<AdminRoleViewRow[]>([])
const catalog = ref<AdminPermissionGroup[]>([])

const editorVisible = ref(false)
const editingRoleId = ref<string | null>(null)
const editorName = ref('')
const editorDescription = ref('')
const editorPicked = ref<string[]>([])
const editorBaseline = ref('')
const editorDirty = computed(() => editorVisible.value && JSON.stringify({
  name: editorName.value, description: editorDescription.value, picked: editorPicked.value,
}) !== editorBaseline.value)
const { guardClose: guardEditorClose } = useUnsavedDialogGuard(() => editorDirty.value)

function beforeEditorClose(done: () => void): void {
  guardEditorClose(done)
}

function closeEditor(): void {
  guardEditorClose(() => { editorVisible.value = false })
}
const saving = ref(false)
// 互斥在飞锁：停用/启用、删角色、解除指派共用，防止连点触发重复写（幂等性不够：解除指派会二次刷新）。
const mutating = ref(false)

async function load(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  try {
    const [rolePage, catalogView] = await Promise.all([
      listAdminRoles({ skipCache: true }),
      getPermissionCatalog(),
    ])
    roles.value = rolePage.items
    catalog.value = catalogView.groups
    phase.value = 'ready'
  } catch (cause) {
    errorText.value = describeLoadFailure(cause)
    phase.value = 'error'
  }
}

function asRole(row: unknown): AdminRoleViewRow {
  return row as AdminRoleViewRow
}

// ── 编辑器 ───────────────────────────────────────────────────
function openCreate(): void {
  editingRoleId.value = null
  editorName.value = ''
  editorDescription.value = ''
  editorPicked.value = []
  editorBaseline.value = JSON.stringify({ name: '', description: '', picked: [] })
  editorVisible.value = true
}

function openEdit(role: AdminRoleViewRow): void {
  editingRoleId.value = role.roleId
  editorName.value = role.name
  editorDescription.value = role.description ?? ''
  editorPicked.value = [...role.permissionKeys]
  editorBaseline.value = JSON.stringify({
    name: editorName.value, description: editorDescription.value, picked: editorPicked.value,
  })
  editorVisible.value = true
}

// ── 状态切换 / 明细 / 成员 ────────────────────────────────────
/** 停用/启用：名称与权限集原样回传，只改状态（整体替换语义下的最小改动）。
 *  停用会立即收回该角色下所有成员的权限——提交前确认，避免误停用把一批运营挡在门外。 */
async function toggleStatus(role: AdminRoleViewRow): Promise<void> {
  if (mutating.value) return
  const next = role.status === 'DISABLED' ? 'ACTIVE' : 'DISABLED'
  if (next === 'DISABLED') {
    const confirmed = await ElMessageBox.confirm(
      t('admin.v2.security.rbac.disableRoleConfirm', { name: role.name }),
      t('admin.v2.security.rbac.disableRole'),
      { type: 'warning' },
    ).then(() => true).catch(() => false)
    if (!confirmed) return
  }
  mutating.value = true
  try {
    await updateAdminRole(role.roleId, {
      name: role.name,
      description: role.description ?? undefined,
      status: next,
      permissionKeys: [...role.permissionKeys],
    })
    ElMessage.success(next === 'DISABLED'
      ? t('admin.v2.security.rbac.successDisabled')
      : t('admin.v2.security.rbac.successEnabled'))
    await load()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    mutating.value = false
  }
}

const detailVisible = ref(false)
const detailRole = ref<AdminRoleViewRow | null>(null)

/** 权限明细抽屉：内置角色也能看（它的键集来自目录固定集）。 */
const detailKeys = ref<ReadonlySet<string>>(new Set())

function openDetail(role: AdminRoleViewRow): void {
  detailRole.value = role
  detailKeys.value = new Set(role.permissionKeys)
  detailVisible.value = true
}

const membersVisible = ref(false)
const membersRole = ref<AdminRoleViewRow | null>(null)
const members = ref<AdminRoleMember[]>([])
const membersHasMore = ref(false)
const membersLoading = ref(false)
let membersCursor: string | null = null

async function loadMembers(append: boolean): Promise<void> {
  const role = membersRole.value
  if (role === null || membersLoading.value) return
  membersLoading.value = true
  try {
    const page = await listRoleMembers(role.roleId,
      append && membersCursor ? { cursor: membersCursor, limit: 20 } : { limit: 20 })
    members.value = append ? [...members.value, ...page.items] : page.items
    membersCursor = page.nextCursor ?? null
    membersHasMore.value = page.hasMore
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    membersLoading.value = false
  }
}

function openMembers(role: AdminRoleViewRow): void {
  membersRole.value = role
  members.value = []
  membersCursor = null
  membersHasMore.value = false
  membersVisible.value = true
  void loadMembers(false)
}

function asMember(row: unknown): AdminRoleMember {
  return row as AdminRoleMember
}

/** 成员行直接解除指派（与用户管理的解除同一条接口）；成功后刷新成员与角色列表。 */
async function removeMember(member: AdminRoleMember): Promise<void> {
  if (mutating.value) return
  const confirmed = await ElMessageBox.confirm(
    t('admin.v2.security.rbac.removeAssignConfirm'),
    t('admin.v2.security.rbac.removeAssignment'),
    { type: 'warning' },
  ).then(() => true).catch(() => false)
  if (!confirmed) return
  mutating.value = true
  try {
    await assignAccountRole(member.accountId, { roleId: null })
    ElMessage.success(t('admin.v2.security.rbac.assignSuccess'))
    await loadMembers(false)
    await load()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    mutating.value = false
  }
}

function groupPickedKeys(group: AdminPermissionGroup): string[] {
  const picked = new Set(editorPicked.value)
  return group.items.filter(option => picked.has(option.key)).map(option => option.key)
}

function groupFullyPicked(group: AdminPermissionGroup): boolean {
  return groupPickedKeys(group).length === group.items.length
}

function groupPartiallyPicked(group: AdminPermissionGroup): boolean {
  const picked = groupPickedKeys(group).length
  return picked > 0 && picked < group.items.length
}

function toggleGroup(group: AdminPermissionGroup, checked: boolean): void {
  const rest = editorPicked.value.filter(key => !group.items.some(option => option.key === key))
  editorPicked.value = checked ? [...rest, ...group.items.map(option => option.key)] : rest
}

async function saveRole(): Promise<void> {
  if (saving.value) return
  const name = editorName.value.trim()
  if (name.length < 2) {
    ElMessage.warning(t('admin.v2.security.rbac.nameRequired'))
    return
  }
  if (editorPicked.value.length === 0) {
    ElMessage.warning(t('admin.v2.security.rbac.permsRequired'))
    return
  }
  saving.value = true
  try {
    const body = { name, description: editorDescription.value.trim(), permissionKeys: [...editorPicked.value] }
    if (editingRoleId.value === null) {
      await createAdminRole(body)
      ElMessage.success(t('admin.v2.security.rbac.successCreated'))
    } else {
      await updateAdminRole(editingRoleId.value, body)
      ElMessage.success(t('admin.v2.security.rbac.successUpdated'))
    }
    editorVisible.value = false
    await load()
  } catch (cause) {
    // 403 防提权会点名越界键、409 角色名冲突：原样透出服务端语义。
    ElMessage.error(describeActionFailure(cause))
  } finally {
    saving.value = false
  }
}

async function removeRole(role: AdminRoleViewRow): Promise<void> {
  if (mutating.value) return
  const confirmed = await ElMessageBox.confirm(
    t('admin.v2.security.rbac.deleteConfirm', { name: role.name }),
    t('admin.v2.security.rbac.deleteRole'),
    { type: 'warning' },
  ).then(() => true).catch(() => false)
  if (!confirmed) return
  mutating.value = true
  try {
    await deleteAdminRole(role.roleId)
    ElMessage.success(t('admin.v2.security.rbac.successDeleted'))
    await load()
  } catch (cause) {
    // 409 = 仍有在册成员：提示去用户管理解除指派。
    ElMessage.error(describeActionFailure(cause))
  } finally {
    mutating.value = false
  }
}

defineExpose({
  phase, errorText, roles, catalog, canManageRoles, mutating,
  editorVisible, editingRoleId, editorName, editorDescription, editorPicked, saving,
  editorDirty, closeEditor, beforeEditorClose,
  detailVisible, detailRole, detailKeys, membersVisible, membersRole, members, membersHasMore,
  load, openCreate, openEdit, saveRole, removeRole, toggleStatus, openDetail, openMembers,
  loadMembers, groupFullyPicked, toggleGroup,
})

onMounted(() => {
  void load()
})
</script>

<style scoped>
.v2-roles {
  display: flex;
  flex-direction: column;
}
.v2-roles__card {
  margin-bottom: 16px;
}
.v2-roles__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.v2-roles__title {
  font-weight: 600;
}
.v2-roles__note {
  margin: 0 0 12px;
  color: var(--feige-text-secondary, #5a6e8a);
  font-size: 12px;
}
.v2-roles__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary, #5a6e8a);
}
.v2-roles__phase--error {
  color: var(--feige-danger, #c2413b);
}
.v2-roles__tag {
  margin-left: 8px;
}
.v2-roles__builtin-hint {
  color: var(--feige-text-placeholder, #8fa1b8);
  font-size: 12px;
}
.v2-roles__group {
  margin-bottom: 12px;
}
.v2-roles__group-title {
  font-weight: 600;
  font-size: 13px;
  margin-bottom: 6px;
}
.v2-roles__perm-tag {
  margin: 0 6px 6px 0;
}
.v2-roles__editor-groups {
  width: 100%;
  max-height: 46vh;
  overflow: auto;
  border: 1px solid var(--feige-glass-border-subtle, #d9e4f2);
  border-radius: 8px;
  padding: 8px 12px;
}
.v2-roles__editor-group {
  margin-bottom: 8px;
}
.v2-roles__editor-group-title {
  font-weight: 600;
}
.v2-roles__editor-options {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.v2-roles__more {
  display: flex;
  justify-content: center;
  padding-top: 8px;
}
.v2-roles__member-id {
  word-break: break-all;
  font-size: 12px;
  color: var(--feige-text-secondary, #5a6e8a);
}
</style>
