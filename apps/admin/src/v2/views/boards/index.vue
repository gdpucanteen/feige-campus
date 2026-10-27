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
          <el-table-column :label="t('admin.v2.boards.colId')" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colName')" min-width="140">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).name) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.boards.colSort')" width="90">
            <template #default="{ row }">{{ asRow(row).sortIndex }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTenant')" min-width="100">
            <template #default="{ row }">{{ asRow(row).tenantId ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.boards.colExtras')" min-width="160">
            <template #default="{ row }">
              <!-- 服务端行视图只有 id/tenantId/name/state/sortIndex：这三项没有事实源，如实显示未下发 -->
              {{ optional(asRow(row).requiresVerification) }} · {{ optional(asRow(row).slug) }} · {{ optional(asRow(row).description) }}
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-boards__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="createVisible" :title="t('admin.v2.boards.create')" width="520px">
      <el-form>
        <el-form-item :label="t('admin.v2.boards.labelName')" required>
          <el-input v-model="createForm.name" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelSlug')" required>
          <el-input v-model="createForm.slug" maxlength="32" placeholder="flea-market" />
          <p class="v2-boards__hint">{{ t('admin.v2.boards.slugHint') }}</p>
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelRequiresVerification')">
          <el-switch v-model="createForm.requiresVerification" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.boards.labelSortIndex')">
          <el-input-number v-model="createForm.sortIndex" :min="0" :max="10000" />
        </el-form-item>
      </el-form>
      <p class="v2-boards__hint">{{ t('admin.v2.boards.descriptionGapNote') }}</p>
      <p v-if="createError" class="v2-boards__error">{{ createError }}</p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="createVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="submitCreate">{{ t('admin.v2.boards.create') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：板块列表 + 新建（Admin 端）。
 *
 * `POST /api/v2/admin/boards` 已装配（BoardApplicationService）：slug 是唯一键 code 的来源，
 * 重复 slug 服务端 409，表单不发 description（board 表没有这一列，服务端对非空值 400，
 * 能力登记表 `POST /api/v2/admin/boards#description` 记录了这格缺口）。
 * 建单落 operation_audit（BOARD_CREATE），与订单强操作同一套留痕。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { createBoard, listBoards } from '../../api/admin'
import { describeActionFailure } from '../shared/errors'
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

const createVisible = ref(false)
const createError = ref('')
const createForm = ref({ name: '', slug: '', requiresVerification: false, sortIndex: 0 })

function openCreate(): void {
  createError.value = ''
  createForm.value = { name: '', slug: '', requiresVerification: false, sortIndex: 0 }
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
  const result = await list.runAction(() => createBoard(body))
  if (!result.ok) {
    createError.value = describeActionFailure(result.cause)
    return
  }
  createVisible.value = false
  ElMessage.success(t('admin.v2.boards.created', { name: result.value.name }))
  await list.reload()
}

defineExpose({ list, nameFilter, optional, openCreate, submitCreate, createVisible, createError, createForm })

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
  color: #646a73;
  font-size: 12px;
}
.v2-boards__hint {
  margin: 4px 0 0;
  color: #646a73;
  font-size: 12px;
}
.v2-boards__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-boards__phase--error {
  color: #d03050;
}
.v2-boards__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-boards__error {
  margin: 8px 0 0;
  color: #d03050;
  font-size: 13px;
}
</style>
