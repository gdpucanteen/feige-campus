<template>
  <div class="v2-zones">
    <el-card>
      <template #header>
        <div class="v2-zones__bar">
          <span class="v2-zones__title">校园区域配置</span>
          <el-input v-model="campusIdFilter" class="v2-zones__campus" clearable
                    placeholder="按校区 ID 过滤（可选，UUIDv7）" />
          <el-button :disabled="list.busy.value" @click="refresh">刷新</el-button>
          <el-button type="primary" :disabled="creating" @click="openCreateDialog">新建区域</el-button>
        </div>
      </template>

      <p class="v2-zones__note">
        校园取送区域是骑手中转交接的取送范围口径。服务时间为当日分钟数（0–1439，自零点起算）；
        结束分钟小于开始分钟表示跨零点窗口（如 1320→180 即 22:00 至次日 03:00）。
        更新由服务端按行 version 做并发裁决，冲突 409。
      </p>

      <div v-if="list.phase.value === 'loading'" class="v2-zones__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-zones__phase v2-zones__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="refresh">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="没有符合条件的区域" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-zones__table">
          <el-table-column label="区域名" min-width="140">
            <template #default="{ row }">{{ asRow(row).name }}</template>
          </el-table-column>
          <el-table-column label="校区 ID" min-width="150">
            <template #default="{ row }">{{ asRow(row).campusId }}</template>
          </el-table-column>
          <el-table-column label="服务窗口" min-width="140">
            <template #default="{ row }">
              {{ windowText(asRow(row)) }}
              <el-tag v-if="crossesMidnight(asRow(row))" size="small" type="warning">跨零点</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="asRow(row).serviceable ? 'success' : 'info'">
                {{ asRow(row).serviceable ? '可服务' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="version" label="版本" width="80" />
          <el-table-column label="更新时间" min-width="130">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).updatedAt) }}</template>
          </el-table-column>
          <el-table-column label="创建时间" min-width="130">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="100" fixed="right">
            <template #default="{ row }">
              <el-button size="small" :disabled="submitting" @click="openEditDialog(asRow(row))">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-zones__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>

    <!-- 新建区域：campusId + 名称 + 服务窗口 + 可服务（契约 ErrandZoneUpsertRequest，新建/更新同形状） -->
    <el-dialog v-model="createVisible" title="新建校园取送区域" width="560px" :close-on-click-modal="false">
      <el-form label-width="110px">
        <el-form-item label="校区 ID" required>
          <el-input v-model="createCampusId" placeholder="UUIDv7，与跑腿订单同一标识空间" />
        </el-form-item>
        <el-form-item label="区域名" required>
          <el-input v-model="createName" maxlength="64" show-word-limit placeholder="1-64 个字符" />
        </el-form-item>
        <el-form-item label="服务开始" required>
          <el-input-number v-model="createOpen" :min="0" :max="1439" controls-position="right" />
          <span class="v2-zones__minute">{{ minuteText(createOpen) }}（自零点起算的分钟数）</span>
        </el-form-item>
        <el-form-item label="服务结束" required>
          <el-input-number v-model="createClose" :min="0" :max="1439" controls-position="right" />
          <span class="v2-zones__minute">{{ minuteText(createClose) }}{{ createClose < createOpen ? '（跨零点）' : '' }}</span>
        </el-form-item>
        <el-form-item label="可服务">
          <el-switch v-model="createServiceable" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="creating" @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <!-- 编辑区域：请求形状与新建一致；行 version 由服务端并发裁决（冲突 409 → 刷新后重试） -->
    <el-dialog v-model="editVisible" title="编辑校园取送区域" width="560px" :close-on-click-modal="false">
      <p v-if="editRow" class="v2-zones__fact">
        {{ editRow.name }}（{{ editRow.id }}） · 当前版本 {{ editRow.version }}（服务端最近一次写入的版本号；并发裁决由服务端自行比对，请求体不携带它）
      </p>
      <el-form label-width="110px">
        <el-form-item label="校区 ID" required>
          <el-input v-model="editCampusId" placeholder="UUIDv7，与跑腿订单同一标识空间" />
        </el-form-item>
        <el-form-item label="区域名" required>
          <el-input v-model="editName" maxlength="64" show-word-limit placeholder="1-64 个字符" />
        </el-form-item>
        <el-form-item label="服务开始" required>
          <el-input-number v-model="editOpen" :min="0" :max="1439" controls-position="right" />
          <span class="v2-zones__minute">{{ minuteText(editOpen) }}（自零点起算的分钟数）</span>
        </el-form-item>
        <el-form-item label="服务结束" required>
          <el-input-number v-model="editClose" :min="0" :max="1439" controls-position="right" />
          <span class="v2-zones__minute">{{ minuteText(editClose) }}{{ editClose < editOpen ? '（跨零点）' : '' }}</span>
        </el-form-item>
        <el-form-item label="可服务">
          <el-switch v-model="editServiceable" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="submitting" @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitEdit">保存</el-button>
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
import { ElMessage } from 'element-plus'
import {
  createErrandZone,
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
  else ElMessage.warning('校区 ID 需为 UUIDv7 格式，过滤条件未生效')
})

function refresh(): void {
  void list.reload()
}

// ---------------------------------------------------------------- 保存体（新建/更新同形状，无 expectedVersion）

function buildZoneBody(campusId: string, name: string, openMinute: number, closeMinute: number,
                       serviceable: boolean): { ok: true; body: ZoneUpsertBody } | { ok: false; warning: string } {
  if (!isUuidV7(campusId)) return { ok: false as const, warning: '校区 ID 需为 UUIDv7 格式' }
  const trimmed = name.trim()
  if (trimmed.length < 1 || trimmed.length > ZONE_NAME_MAX) {
    return { ok: false as const, warning: `区域名需 1-${ZONE_NAME_MAX} 个字符` }
  }
  if (!Number.isInteger(openMinute) || openMinute < 0 || openMinute > 1439) {
    return { ok: false as const, warning: '服务开始需为 0-1439 的整数分钟' }
  }
  if (!Number.isInteger(closeMinute) || closeMinute < 0 || closeMinute > 1439) {
    return { ok: false as const, warning: '服务结束需为 0-1439 的整数分钟' }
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

function openCreateDialog(): void {
  createCampusId.value = ''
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
    ElMessage.success(`区域「${saved.name}」已创建`)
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
  editCampusId.value = row.campusId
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
    ElMessage.success(`区域「${saved.name}」已更新（版本 ${saved.version}）`)
    editVisible.value = false
    await list.reload()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      // 并发裁决在**服务端**：ErrandCampusZoneService:71-76 自己 `find` 出当前 rowVersion 再 CAS，
      // 请求体（ErrandZoneUpsertRequest）**不带版本** —— 所以直接重试是有效且正确的，不需要用户改什么。
      // 这里要修的只是**显示**：刷新列表后把弹窗指向的那一行换成最新行，让头部"当前版本 N"跟上
      // （旧实现只刷新了列表，弹窗仍指着旧行 ⇒ 版本号是旧的，看起来像"没刷新"）。
      ElMessage.error('区域已被他人修改，列表已刷新；请核对下方最新版本后重新提交')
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
