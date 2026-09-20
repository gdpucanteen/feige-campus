<template>
  <div class="v2-courses">
    <el-card>
      <template #header>
        <div class="v2-courses__bar">
          <span class="v2-courses__title">课程（V2）</span>
          <el-input v-model="keyword" class="v2-courses__keyword" placeholder="课程名/代码本地过滤" clearable />
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
          <el-button type="primary" :disabled="list.busy.value" @click="openImport">批量导入</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-courses__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading'" class="v2-courses__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-courses__phase v2-courses__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="当前学校还没有课程" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-courses__table">
          <el-table-column label="课程 ID" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column label="代码" min-width="110">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).code) }}</template>
          </el-table-column>
          <el-table-column label="名称" min-width="150">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).name) }}</template>
          </el-table-column>
          <el-table-column label="学院" min-width="120">
            <template #default="{ row }">{{ optional(asRow(row).college) }}</template>
          </el-table-column>
          <el-table-column label="教师" min-width="100">
            <template #default="{ row }">{{ optional(asRow(row).teacher) }}</template>
          </el-table-column>
          <el-table-column label="学分" width="90">
            <template #default="{ row }">{{ formatBps(asRow(row).creditBps, 100) }}</template>
          </el-table-column>
          <el-table-column label="学期" min-width="100">
            <template #default="{ row }">{{ optional(asRow(row).semesterCode) }}</template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-courses__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="importVisible" title="课程批量导入（V2）" width="640px">
      <el-alert class="v2-courses__alert" type="info" :closable="false" :title="CSV_NOTICE" />
      <el-form>
        <el-form-item label="学期代码（必填，≤16）">
          <el-input v-model="importForm.semesterCode" maxlength="16" placeholder="例如 2026-2027-1" />
        </el-form-item>
        <el-form-item label="学期起点（可选）">
          <el-input v-model="importForm.semesterStartDate" placeholder="YYYY-MM-DD；缺省按当天算单双周" />
        </el-form-item>
        <el-form-item label="批次键（可选，≤64）">
          <el-input v-model="importForm.batchKey" maxlength="64" placeholder="缺省为 学期代码-学期起点；重放同一批次请显式固定" />
        </el-form-item>
        <el-form-item label="先试算不写库">
          <el-switch v-model="importForm.dryRun" />
        </el-form-item>
        <el-form-item label="行数组 JSON（必填）">
          <el-input
            v-model="importForm.rowsJson"
            type="textarea"
            :rows="10"
            placeholder="[{&quot;courseCode&quot;:&quot;CS101&quot;,&quot;courseName&quot;:&quot;计算机导论&quot;,&quot;credit&quot;:3,&quot;weekday&quot;:1,&quot;startSlot&quot;:1,&quot;endSlot&quot;:2,&quot;weekParity&quot;:&quot;ALL&quot;}]"
          />
        </el-form-item>
      </el-form>
      <p v-if="importError" class="v2-courses__error">{{ importError }}</p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="importVisible = false">取消</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="submitImport">{{ importForm.dryRun ? '试算' : '提交导入' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="receiptVisible" title="导入回执（V2）" width="520px">
      <p class="v2-courses__dialog-fact">
        批次标识 {{ receipt?.jobId ?? '—' }} · {{ importStateText(receipt?.state) }} ·
        行数 {{ receipt?.totalRows ?? '—' }} · 落库 {{ receipt?.importedRows ?? '未回填' }} ·
        失败 {{ receipt?.failedRows ?? '未回填' }}
      </p>
      <p class="v2-courses__dialog-fact">
        服务端这里的"批次标识"回填的是 batchKey（不是 UUID），错误报告地址为
        {{ receipt?.errorReportUrl ?? '未下发' }}。
      </p>
      <template #footer>
        <el-button @click="receiptVisible = false">知道了</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：课程列表与批量导入（Admin 端）。
 *
 * 服务端事实（`V2AdminOrderController#importCourses`）：
 *  - 只有 JSON 行数组被消费，CSV 显式 503 ⇒ 格式选择器不给 CSV 选项，只把理由写出来；
 *  - 行数组非空且 ≤2000，学期代码 ≤16，批次键 ≤64；
 *  - `semesterStartDate` 缺省按当天算单双周 ⇒ 需要精确周次的导入必须显式填，页面把这句话写出来；
 *  - `dryRun` 为真时回执 state 仍是 RUNNING（试算不写库），文案不谎称"已导入"；
 *  - 回执的 jobId 回填的是 batchKey 而不是契约声明的 UUID ⇒ 显示成"批次标识"并说明，不假装它是任务 UUID。
 */
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { importCourses, listCourses } from '../../api/admin'
import { capabilityGap, capabilityNotice } from '../shared/capability'
import { formatBps, importStateText, maskedOrDash } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type CourseRow = Schemas['Course']
type ImportRow = Schemas['CourseImportRow']
const WEEK_PARITY = ['ALL', 'ODD', 'EVEN']
const MAX_ROWS = 2000

const CSV_NOTICE = capabilityNotice('POST /api/v2/admin/courses#CSV') ?? ''

const keyword = ref('')

/** 登记表是唯一开关：服务端补上这条筛选后删掉登记条目，本地筛选与口径说明会一起撤掉，不会留下"看起来在筛"的空壳。 */
const LOCAL_FILTER = capabilityGap('GET /api/v2/admin/courses#keyword') !== undefined

const list = useCursorList<CourseRow, { keyword?: string }>({
  fetchPage: (query) => listCourses(query),
  filter: () => ({ keyword: keyword.value.trim() || undefined }),
  local: LOCAL_FILTER
    ? (row, filter) => {
        const needle = (filter.keyword ?? '').toLowerCase()
        if (needle === '') return true
        return (row.name ?? '').toLowerCase().includes(needle) || (row.code ?? '').toLowerCase().includes(needle)
      }
    : undefined,
  localLabel: LOCAL_FILTER ? '本地筛选（服务端不按 keyword 过滤，只作用于已加载行）' : undefined,
})

function asRow(row: unknown): CourseRow {
  return row as CourseRow
}

function optional(value: unknown): string {
  return value === undefined || value === null || value === '' ? '未下发' : String(value)
}

const importVisible = ref(false)
const receiptVisible = ref(false)
const importError = ref('')
const receipt = ref<Schemas['CourseImportReceipt'] | null>(null)
const importForm = ref({
  semesterCode: '',
  semesterStartDate: '',
  batchKey: '',
  dryRun: true,
  rowsJson: '[]',
})

function openImport(): void {
  importError.value = ''
  importVisible.value = true
}

/** 行数组的本地校验：形状不对就没必要去打服务端——导入是写库动作，试算也一样占批次键。 */
function parseRows(raw: string): { ok: true; rows: ImportRow[] } | { ok: false; error: string } {
  let parsed: unknown
  try {
    parsed = JSON.parse(raw)
  } catch {
    return { ok: false as const, error: '行数组不是合法 JSON' }
  }
  if (!Array.isArray(parsed)) return { ok: false as const, error: '行数组必须是 JSON 数组' }
  if (parsed.length === 0) return { ok: false as const, error: '至少一行课程' }
  if (parsed.length > MAX_ROWS) return { ok: false as const, error: `单次导入最多 ${MAX_ROWS} 行` }

  for (const [index, item] of parsed.entries()) {
    if (typeof item !== 'object' || item === null) return { ok: false as const, error: `第 ${index + 1} 行不是对象` }
    const row = item as Record<string, unknown>
    if (typeof row.courseCode !== 'string' || row.courseCode.trim() === '') {
      return { ok: false as const, error: `第 ${index + 1} 行缺 courseCode` }
    }
    if (typeof row.courseName !== 'string' || row.courseName.trim() === '') {
      return { ok: false as const, error: `第 ${index + 1} 行缺 courseName` }
    }
    if (row.credit !== undefined && (typeof row.credit !== 'number' || !Number.isFinite(row.credit) || row.credit < 0)) {
      return { ok: false as const, error: `第 ${index + 1} 行 credit 必须是非负数字` }
    }
    if (row.weekParity !== undefined && !WEEK_PARITY.includes(String(row.weekParity))) {
      return { ok: false as const, error: `第 ${index + 1} 行 weekParity 只支持 ALL/ODD/EVEN` }
    }
  }
  return { ok: true as const, rows: parsed as ImportRow[] }
}

async function submitImport(): Promise<void> {
  if (list.phase.value === 'submitting') return
  const semesterCode = importForm.value.semesterCode.trim()
  if (semesterCode === '' || semesterCode.length > 16) {
    importError.value = '学期代码必填且不超过 16 个字符'
    return
  }
  const startDate = importForm.value.semesterStartDate.trim()
  if (startDate !== '' && !/^\d{4}-\d{2}-\d{2}$/.test(startDate)) {
    importError.value = '学期起点格式必须是 YYYY-MM-DD'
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
  receiptVisible.value = true
  ElMessage.success(importForm.value.dryRun ? '试算完成（未写库）' : '导入批次已受理')
  await list.reload()
}

defineExpose({
  LOCAL_FILTER,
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
  color: #646a73;
  font-size: 12px;
}
.v2-courses__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-courses__phase--error {
  color: #d03050;
}
.v2-courses__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-courses__alert {
  margin-bottom: 12px;
}
.v2-courses__error {
  margin: 0;
  color: #d03050;
  font-size: 13px;
}
.v2-courses__dialog-fact {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 13px;
}
</style>
