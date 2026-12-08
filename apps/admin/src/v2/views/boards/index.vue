<template>
  <div class="v2-boards">
    <el-card>
      <template #header>
        <div class="v2-boards__bar">
          <span class="v2-boards__title">{{ t('admin.v2.boards.title') }}</span>
          <el-input v-model="nameFilter" class="v2-boards__name" :placeholder="t('admin.v2.boards.nameFilterPlaceholder')" clearable />
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button type="primary" :disabled="list.busy.value" @click="openCreate">{{ t('admin.v2.boards.create') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-boards__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-boards__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-boards__phase v2-boards__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.boards.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-boards__table">
          <el-table-column :label="t('admin.v2.boards.colId')" width="120">
            <template #default="{ row }">
              <span class="v2-boards__id" :title="asRow(row).id">{{ shortId(asRow(row).id) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colName')" min-width="180">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).name) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.boards.colSort')" width="80">
            <template #default="{ row }">{{ asRow(row).sortIndex }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTenant')" min-width="120">
            <template #default="{ row }">{{ asRow(row).tenantId ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.boards.colExtras')" min-width="300">
            <template #default="{ row }">
              <!-- V156 起 description 是真实列；V157 起行视图也带 requiresVerification，三项都有事实源。
                   布尔值不再直出 true/false，改中文口径；说明单独一行省略，悬停看全文。 -->
              <div class="v2-boards__extras">
                <span class="v2-boards__extras-meta">
                  {{ asRow(row).requiresVerification ? t('admin.v2.boards.verificationRequired') : t('admin.v2.boards.verificationOpen') }}
                  · {{ optional(asRow(row).slug) }}
                </span>
                <span
                  v-if="asRow(row).description"
                  class="v2-boards__extras-desc"
                  :title="asRow(row).description"
                >{{ asRow(row).description }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="110" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" data-test="board-edit" @click="openEdit(asRow(row))">
                {{ t('admin.v2.boards.edit') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-boards__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="createVisible" :title="t('admin.v2.boards.create')" width="560px"
               :before-close="beforeCreateClose">
      <el-form>
        <el-form-item :label="t('admin.v2.boards.labelName')" required>
          <el-input v-model="createForm.name" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelSlug')" required>
          <el-input v-model="createForm.slug" maxlength="32" placeholder="flea-market" />
          <p class="v2-boards__hint">{{ t('admin.v2.boards.slugHint') }}</p>
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelDescription')">
          <el-input v-model="createForm.description" maxlength="200" show-word-limit
                    data-test="board-description" :placeholder="t('admin.v2.boards.descriptionPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelRequiresVerification')">
          <el-switch v-model="createForm.requiresVerification" />
          <p class="v2-boards__hint" data-test="boards-verification-hint">{{ t('admin.v2.boards.requiresVerificationHint') }}</p>
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelSortIndex')">
          <el-input-number v-model="createForm.sortIndex" :min="0" :max="10000" />
        </el-form-item>
      </el-form>
      <p v-if="createError" class="v2-boards__error">{{ createError }}</p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="closeCreate">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="submitCreate">{{ t('admin.v2.boards.create') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="editVisible" :title="t('admin.v2.boards.edit')" width="560px"
               :before-close="beforeEditClose">
      <el-form>
        <el-form-item :label="t('admin.v2.boards.labelName')" required>
          <el-input v-model="editForm.name" maxlength="32" data-test="board-edit-name" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelSlug')">
          <el-input :model-value="editTargetSlug" disabled data-test="board-edit-slug" />
          <p class="v2-boards__hint">{{ t('admin.v2.boards.slugImmutableHint') }}</p>
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelDescription')">
          <el-input v-model="editForm.description" maxlength="200" show-word-limit
                    data-test="board-edit-description" :placeholder="t('admin.v2.boards.descriptionPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelRequiresVerification')">
          <el-switch v-model="editForm.requiresVerification" data-test="board-edit-verified" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelSortIndex')">
          <el-input-number v-model="editForm.sortIndex" :min="0" :max="10000" data-test="board-edit-sort" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelState')">
          <el-select v-model="editForm.state" data-test="board-edit-state">
            <el-option value="ACTIVE" :label="t('admin.v2.boards.stateActive')" />
            <el-option value="INACTIVE" :label="t('admin.v2.boards.stateInactive')" />
          </el-select>
        </el-form-item>
      </el-form>
      <p v-if="editError" class="v2-boards__error">{{ editError }}</p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="closeEdit">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="submitEdit">{{ t('admin.v2.common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：板块列表 + 新建 + 编辑（Admin 端）。
 *
 * `POST /api/v2/admin/boards` 已装配（BoardApplicationService）：slug 是唯一键 code 的来源，
 * 重复 slug 服务端 409；description 自 V156 起是真实列（可空、≤200 字），表单可填、列表回显，
 * 留空不进请求体（空串会在客户端渲染成空副标题而不是省略）。
 * V157 起 `PUT /api/v2/admin/boards/{id}` 让名称/描述/认证门槛/排序/上下线建完还能改；
 * slug 是板块身份，编辑弹窗只读展示、不进请求体。
 * 建单/编辑分别落 operation_audit（BOARD_CREATE / BOARD_UPDATE），与订单强操作同一套留痕。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { createBoard, listBoards, updateBoard } from '../../api/admin'
import { describeActionFailure } from '../shared/errors'
import { useUnsavedDialogGuard } from '../shared/useUnsavedDialogGuard'
import { V2ApiError } from '../../api/client'
import { maskedOrDash, releaseStateTag, releaseStateText } from '../shared/format'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type BoardRow = Schemas['Board']

const { t } = useI18n()

const nameFilter = ref('')

const list = useCursorList<BoardRow, Record<string, never>>({
  fetchPage: (query) => listBoards(query),
  filter: () => ({}),
  local: (row) => (row.name ?? '').toLowerCase().includes(nameFilter.value.trim().toLowerCase()),
  localLabel: t('admin.v2.boards.localFilterLabel'),
})

function asRow(row: unknown): BoardRow {
  return row as BoardRow
}

function optional(value: unknown): string {
  return value === undefined || value === null || value === '' ? t('admin.v2.boards.notIssued') : String(value)
}

/** 36 位 UUID 缩到 14 字符，全值挂 title；列表只做识别，复制走详情/审计。 */
function shortId(value?: string): string {
  if (!value) return '—'
  return value.length > 16 ? `${value.slice(0, 8)}…${value.slice(-4)}` : value
}

const createVisible = ref(false)
const createError = ref('')
const createForm = ref({ name: '', slug: '', description: '', requiresVerification: false, sortIndex: 0 })
const createBaseline = ref('')

const createDirty = computed(() => createVisible.value
  && JSON.stringify(createForm.value) !== createBaseline.value)
const { guardClose: guardCreateClose } = useUnsavedDialogGuard(() => createDirty.value)

function beforeCreateClose(done: () => void): void {
  guardCreateClose(done)
}

function closeCreate(): void {
  guardCreateClose(() => { createVisible.value = false })
}

function openCreate(): void {
  createError.value = ''
  createForm.value = { name: '', slug: '', description: '', requiresVerification: false, sortIndex: 0 }
  createBaseline.value = JSON.stringify(createForm.value)
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  if (list.phase.value === 'submitting') return
  const name = createForm.value.name.trim()
  const slug = createForm.value.slug.trim()
  if (name === '' || name.length > 32) {
    createError.value = t('admin.v2.boards.nameRequired')
    return
  }
  if (!/^[a-z0-9-]{1,32}$/.test(slug)) {
    createError.value = t('admin.v2.boards.slugPattern')
    return
  }
  createError.value = ''
  const body: Schemas['BoardCreateRequest'] = {
    name,
    slug,
    requiresVerification: createForm.value.requiresVerification,
    sortIndex: createForm.value.sortIndex,
  }
  const description = createForm.value.description.trim()
  if (description !== '') body.description = description
  const result = await list.runAction(() => createBoard(body))
  if (!result.ok) {
    createError.value = describeActionFailure(result.cause)
    return
  }
  createVisible.value = false
  ElMessage.success(t('admin.v2.boards.created', { name: result.value.name }))
  await list.reload()
}

const editVisible = ref(false)
const editError = ref('')
const editBaseline = ref('')
const editTargetId = ref('')
const editTargetSlug = ref('')
const editForm = ref({
  name: '',
  description: '',
  requiresVerification: false,
  sortIndex: 0,
  state: 'ACTIVE' as 'ACTIVE' | 'INACTIVE',
})

/** V157：建完还能改的五格；slug 是板块身份（uk_board_code 来源），只读展示，不进请求体。 */
function openEdit(row: BoardRow): void {
  editError.value = ''
  editTargetId.value = row.id
  editTargetSlug.value = row.slug ?? ''
  editForm.value = {
    name: row.name ?? '',
    description: row.description ?? '',
    requiresVerification: row.requiresVerification === true,
    sortIndex: row.sortIndex ?? 0,
    state: row.state === 'INACTIVE' ? 'INACTIVE' : 'ACTIVE',
  }
  editBaseline.value = JSON.stringify(editForm.value)
  editVisible.value = true
}

const editDirty = computed(() => editVisible.value
  && JSON.stringify(editForm.value) !== editBaseline.value)
const { guardClose: guardEditClose } = useUnsavedDialogGuard(() => editDirty.value)

function beforeEditClose(done: () => void): void {
  guardEditClose(done)
}

function closeEdit(): void {
  guardEditClose(() => { editVisible.value = false })
}

async function submitEdit(): Promise<void> {
  if (list.phase.value === 'submitting') return
  const name = editForm.value.name.trim()
  if (name === '' || name.length > 32) {
    editError.value = t('admin.v2.boards.nameRequired')
    return
  }
  editError.value = ''
  const description = editForm.value.description.trim()
  const body: Schemas['BoardUpdateRequest'] = {
    name,
    description: description === '' ? null : description,
    requiresVerification: editForm.value.requiresVerification,
    sortIndex: editForm.value.sortIndex,
    state: editForm.value.state,
  }
  const result = await list.runAction(() => updateBoard(editTargetId.value, body))
  if (!result.ok) {
    if (result.cause instanceof V2ApiError && result.cause.httpStatus === 409) {
      // 板块 PUT 的乐观锁由服务端按行当前版本做 CAS，请求体里没有版本可带；
      // 所以冲突后拿旧表单重试会直接盖掉他人改动。这里关掉弹窗、刷新列表，让用户基于最新行重新编辑。
      editVisible.value = false
      await list.reload()
      ElMessage.warning(t('admin.v2.boards.conflictRefreshed'))
      return
    }
    editError.value = describeActionFailure(result.cause)
    return
  }
  editVisible.value = false
  ElMessage.success(t('admin.v2.boards.updated', { name: result.value.name }))
  await list.reload()
}

defineExpose({ list, nameFilter, optional, openCreate, submitCreate, createVisible, createError, createForm,
  createDirty, closeCreate, beforeCreateClose,
  openEdit, submitEdit, editVisible, editError, editTargetId, editTargetSlug, editForm,
  editDirty, closeEdit, beforeEditClose })

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-boards__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-boards__title {
  font-weight: 600;
}
.v2-boards__name {
  width: 220px;
}
.v2-boards__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-boards__hint {
  margin: 4px 0 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-boards__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-boards__phase--error {
  color: var(--feige-danger-text);
}
.v2-boards__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-boards__error {
  margin: 8px 0 0;
  color: var(--feige-danger-text);
  font-size: 13px;
}
.v2-boards__id {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  white-space: nowrap;
}
.v2-boards__extras {
  display: flex;
  flex-direction: column;
  line-height: 1.3;
}
.v2-boards__extras-meta {
  white-space: nowrap;
}
.v2-boards__extras-desc {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
</style>
