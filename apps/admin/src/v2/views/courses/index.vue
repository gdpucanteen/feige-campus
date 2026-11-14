<template>
  <div class="v2-courses">
    <el-card>
      <template #header>
        <div class="v2-courses__bar">
          <span class="v2-courses__title">{{ t('admin.v2.courses.title') }}</span>
          <!-- keyword 是**服务端**筛选（filter 进查询串），所以清除（×）也必须重打一次服务端：
               只清空 v-model 的话，框是空的、行还是旧关键词的；更糟的是清空后点"加载更多"
               会拿旧游标配新筛选，把两个条件的行混进一份清单（代次守卫防的是并发请求互踩，
               防不了筛选值变了而游标没变）。@keyup.enter 与 @clear 是两个"应用筛选"入口。 -->
          <el-input v-model="keyword" class="v2-courses__keyword" :placeholder="t('admin.v2.courses.keywordPlaceholder')" clearable
                     @keyup.enter="list.reload()" @clear="list.reload()" />
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button type="primary" :disabled="list.busy.value" @click="openImport">{{ t('admin.v2.courses.import') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-courses__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-courses__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-courses__phase v2-courses__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.courses.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-courses__table">
          <el-table-column :label="t('admin.v2.courses.colId')" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.courses.colCode')" min-width="110">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).code) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colName')" min-width="150">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).name) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.courses.colCollege')" min-width="120">
            <template #default="{ row }">{{ optional(asRow(row).college) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.courses.colTeacher')" min-width="100">
            <template #default="{ row }">{{ optional(asRow(row).teacher) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.courses.colCredit')" width="90" align="right">
            <template #default="{ row }">{{ formatBps(asRow(row).creditBps, 100) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.courses.colSemester')" min-width="100">
            <template #default="{ row }">{{ optional(asRow(row).semesterCode) }}</template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-courses__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="importVisible" :close-on-click-modal="false" :title="t('admin.v2.courses.importTitle')" width="720px" @closed="importFocus.restore()">
      <el-form>
        <el-form-item :label="t('admin.v2.courses.labelSemesterCode')">
          <el-input v-model="importForm.semesterCode" maxlength="16" :placeholder="t('admin.v2.courses.semesterCodePlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.courses.labelSemesterStart')">
          <el-input v-model="importForm.semesterStartDate" :placeholder="t('admin.v2.courses.semesterStartPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.courses.labelBatchKey')">
          <div class="v2-courses__batchrow">
            <el-input v-model="importForm.batchKey" maxlength="64" :placeholder="t('admin.v2.courses.batchKeyPlaceholder')" />
            <el-button @click="importForm.batchKey = genBatchKey()">{{ t('admin.v2.courses.batchKeyRegen') }}</el-button>
          </div>
          <span class="v2-courses__hint">{{ t('admin.v2.courses.batchKeyHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.courses.labelDryRun')">
          <el-switch v-model="importForm.dryRun" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.courses.labelRowsJson')">
          <el-input
            v-model="importForm.rowsJson"
            type="textarea"
            :rows="10"
            :placeholder="ROWS_PLACEHOLDER"
          />
        </el-form-item>
      </el-form>
      <p v-if="importError" class="v2-courses__error">{{ importError }}</p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="importVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="submitImport">{{ importForm.dryRun ? t('admin.v2.courses.dryRun') : t('admin.v2.courses.submitImport') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="receiptVisible" :title="t('admin.v2.courses.receiptTitle')" width="560px" @closed="receiptFocus.restore()">
      <p class="v2-courses__dialog-fact">
        {{ t('admin.v2.courses.receiptBatch') }} {{ receipt?.jobId ?? '—' }} · {{ importStateText(receipt?.state) }} ·
        {{ t('admin.v2.courses.receiptRows') }} {{ receipt?.totalRows ?? '—' }} · {{ t('admin.v2.courses.receiptImported') }} {{ receipt?.importedRows ?? t('admin.v2.common.notBackfilled') }} ·
        {{ t('admin.v2.courses.receiptFailed') }} {{ receipt?.failedRows ?? t('admin.v2.common.notBackfilled') }}
      </p>
      <p class="v2-courses__dialog-fact">
        {{ t('admin.v2.courses.receiptBatchNote') }}
        {{ receipt?.errorReportUrl ?? t('admin.v2.common.notIssued') }}。
      </p>
      <template #footer>
        <el-button @click="receiptVisible = false">{{ t('admin.v2.common.acknowledge') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：课程列表与批量导入（Admin 端）。
 *
 * 服务端事实（`V2AdminOrderController#importCourses`）：
 *  - 契约的 format 只是来源格式声明，线上载体恒为结构化行数组（CSV 上传由客户端解析成行再提交），
 *    JSON 与 CSV 服务端走进同一条导入链——原先那条"CSV 解析器 503"随 Agent D 的整改删除；
 *  - 行数组非空且 ≤2000，学期代码 ≤16，批次键 ≤64；
 *  - `semesterStartDate` 缺省按当天算单双周 ⇒ 需要精确周次的导入必须显式填，页面把这句话写出来；
 *  - `dryRun` 为真时回执 state 仍是 RUNNING（试算不写库），文案不谎称"已导入"；
 *  - 回执的 jobId 回填的是 batchKey 而不是契约声明的 UUID ⇒ 显示成"批次标识"并说明，不假装它是任务 UUID。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { importCourses, listCourses } from '../../api/admin'
import { formatBps, importStateText, maskedOrDash } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type CourseRow = Schemas['Course']
type ImportRow = Schemas['CourseImportRow']
const WEEK_PARITY = ['ALL', 'ODD', 'EVEN']
const MAX_ROWS = 2000

const { t } = useI18n()

/**
 * 行数组示例是 JSON 载荷样例，不是 UI 文案：保持字面量，不进 i18n
 * （vue-i18n 把 `{`/`}` 当插值语法，样例里的花括号得逐个转义，得不偿失）。
 */
const ROWS_PLACEHOLDER = '[{"courseCode":"CS101","courseName":"计算机导论","credit":3,"weekday":1,"startSlot":1,"endSlot":2,"weekParity":"ALL"}]' // bug4-ignore: JSON 载荷样例（非 UI 文案）

const keyword = ref('')


const list = useCursorList<CourseRow, { keyword?: string }>({
  fetchPage: (query) => listCourses(query),
  filter: () => ({ keyword: keyword.value.trim() || undefined }),
})

function asRow(row: unknown): CourseRow {
  return row as CourseRow
}

function optional(value: unknown): string {
  return value === undefined || value === null || value === '' ? t('admin.v2.courses.notPublished') : String(value)
}

const importVisible = ref(false)
const receiptVisible = ref(false)
const importFocus = useDialogFocusReturn()
const receiptFocus = useDialogFocusReturn()
const importError = ref('')
const receipt = ref<Schemas['CourseImportReceipt'] | null>(null)
const importForm = ref({
  semesterCode: '',
  semesterStartDate: '',
  batchKey: '',
  dryRun: true,
  rowsJson: '[]',
})

/** 批次键是导入幂等键，只该由系统给：同一键重复导入会被服务端去重。 */
function genBatchKey(): string {
  const d = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  return `import-${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}`
}

function openImport(): void {
  importFocus.remember()
  importError.value = ''
  // 空着就预填一个：运营不该自己想一个"幂等键"，但保留可改（重跑同一批次要复用旧键）
  if (importForm.value.batchKey.trim() === '') importForm.value.batchKey = genBatchKey()
  importVisible.value = true
}

/** 行数组的本地校验：形状不对就没必要去打服务端——导入是写库动作，试算也一样占批次键。 */
function parseRows(raw: string): { ok: true; rows: ImportRow[] } | { ok: false; error: string } {
  let parsed: unknown
  try {
    parsed = JSON.parse(raw)
  } catch {
    return { ok: false as const, error: t('admin.v2.courses.rowsNotJson') }
  }
  if (!Array.isArray(parsed)) return { ok: false as const, error: t('admin.v2.courses.rowsNotArray') }
  if (parsed.length === 0) return { ok: false as const, error: t('admin.v2.courses.rowsEmpty') }
  if (parsed.length > MAX_ROWS) return { ok: false as const, error: t('admin.v2.courses.rowsTooMany', { max: MAX_ROWS }) }

  for (const [index, item] of parsed.entries()) {
    if (typeof item !== 'object' || item === null) return { ok: false as const, error: t('admin.v2.courses.rowNotObject', { line: index + 1 }) }
    const row = item as Record<string, unknown>
    if (typeof row.courseCode !== 'string' || row.courseCode.trim() === '') {
      return { ok: false as const, error: t('admin.v2.courses.rowMissingCode', { line: index + 1 }) }
    }
    if (typeof row.courseName !== 'string' || row.courseName.trim() === '') {
      return { ok: false as const, error: t('admin.v2.courses.rowMissingName', { line: index + 1 }) }
    }
    if (row.credit !== undefined && (typeof row.credit !== 'number' || !Number.isFinite(row.credit) || row.credit < 0)) {
      return { ok: false as const, error: t('admin.v2.courses.rowBadCredit', { line: index + 1 }) }
    }
    if (row.weekParity !== undefined && !WEEK_PARITY.includes(String(row.weekParity))) {
      return { ok: false as const, error: t('admin.v2.courses.rowBadParity', { line: index + 1 }) }
    }
  }
  return { ok: true as const, rows: parsed as ImportRow[] }
}

async function submitImport(): Promise<void> {
  if (list.phase.value === 'submitting') return
  const semesterCode = importForm.value.semesterCode.trim()
  if (semesterCode === '' || semesterCode.length > 16) {
    importError.value = t('admin.v2.courses.semesterCodeInvalid')
    return
  }
  const startDate = importForm.value.semesterStartDate.trim()
  if (startDate !== '' && !/^\d{4}-\d{2}-\d{2}$/.test(startDate)) {
    importError.value = t('admin.v2.courses.semesterStartInvalid')
    return
  }
  const parsed = parseRows(importForm.value.rowsJson)
  if (!parsed.ok) {
    importError.value = parsed.error
    return
  }
  importError.value = ''

  const batchKey = importForm.value.batchKey.trim()
  const body: Schemas['CourseImportRequest'] = {
    semesterCode,
    format: 'JSON',
    rows: parsed.rows,
    dryRun: importForm.value.dryRun,
    ...(startDate !== '' ? { semesterStartDate: startDate } : {}),
    ...(batchKey !== '' ? { batchKey } : {}),
  }
  const result = await list.runAction(() => importCourses(body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  receipt.value = result.value
  importVisible.value = false
  receiptFocus.remember()
  receiptVisible.value = true
  ElMessage.success(importForm.value.dryRun ? t('admin.v2.courses.dryRunDoneToast') : t('admin.v2.courses.importAcceptedTitle'))
  await list.reload()
}

defineExpose({
  list,
  keyword,
  importVisible,
  receiptVisible,
  importError,
  importForm,
  receipt,
  optional,
  openImport,
  parseRows,
  submitImport,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-courses__batchrow {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}
.v2-courses__hint {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-courses__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-courses__title {
  font-weight: 600;
}
.v2-courses__keyword {
  width: 220px;
}
.v2-courses__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-courses__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-courses__phase--error {
  color: var(--feige-danger-text);
}
.v2-courses__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-courses__error {
  margin: 0;
  color: var(--feige-danger-text);
  font-size: 13px;
}
.v2-courses__dialog-fact {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
</style>
