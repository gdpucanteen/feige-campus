<template>
  <div class="v2-risk-appeals">
    <el-card>
      <template #header>
        <div class="v2-risk-appeals__bar">
          <span class="v2-risk-appeals__title">风险误判申诉</span>
          <el-select v-model="statusFilter" class="v2-risk-appeals__select">
            <el-option label="全部状态" value="" />
            <el-option v-for="value in ERRAND_APPEAL_STATUS_DOMAIN" :key="value" :value="value"
                       :label="appealStatusText(value)" />
          </el-select>
          <el-button :disabled="loading" @click="load">刷新</el-button>
        </div>
      </template>

      <p class="v2-risk-appeals__note">
        对 HIGH/CRITICAL 风险标注的申诉通道（一单一申诉）。申诉裁决只记录结论，不改写风险等级——
        风险改写仍走管理员 markRisk 审批通道；并发裁决由服务端单胜（CAS），败方 409。
        列表为有界清单（≤200，非游标）。
      </p>

      <el-table v-loading="loading" :data="rows" class="v2-risk-appeals__table" empty-text="没有符合条件的申诉">
        <el-table-column label="订单 ID" min-width="150">
          <template #default="{ row }">{{ asRow(row).orderId }}</template>
        </el-table-column>
        <el-table-column label="申诉人" min-width="130">
          <template #default="{ row }">{{ asRow(row).appealedBy }}</template>
        </el-table-column>
        <el-table-column label="申诉理由" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ asRow(row).reason }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="appealStatusTag(asRow(row).status)">{{ appealStatusText(asRow(row).status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="裁决结论" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">{{ asRow(row).resolution ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="裁决人" min-width="120">
          <template #default="{ row }">{{ asRow(row).resolvedBy ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="裁决时间" min-width="130">
          <template #default="{ row }">{{ formatRfc3339(asRow(row).resolvedAt) || '—' }}</template>
        </el-table-column>
        <el-table-column label="发起时间" min-width="130">
          <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="primary"
                       :disabled="submitting || asRow(row).status !== 'PENDING'"
                       @click="openResolve(asRow(row))">裁决</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 裁决对话框：verdict radio + 结论 textarea；结论 2~500 字（契约 ErrandRiskAppealResolveRequest） -->
    <el-dialog v-model="resolveVisible" title="裁决风险误判申诉" width="560px" :close-on-click-modal="false">
      <p v-if="resolvingRow" class="v2-risk-appeals__fact">
        订单 {{ resolvingRow.orderId }} · 申诉人 {{ resolvingRow.appealedBy }}
      </p>
      <el-form label-width="100px">
        <el-form-item label="裁决" required>
          <el-radio-group v-model="resolveVerdict">
            <el-radio value="UPHELD">维持风险标注（UPHELD）</el-radio>
            <el-radio value="OVERTURNED">误判翻案（OVERTURNED）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="裁决结论" required>
          <el-input v-model="resolveConclusion" type="textarea" :rows="3" maxlength="500" show-word-limit
                    placeholder="2~500 字，写入操作审计" />
        </el-form-item>
      </el-form>
      <p class="v2-risk-appeals__note">
        翻案不自动改写风险等级（改写走 markRisk 审批通道）；同一申诉只有待裁决状态可裁定，并发提交服务端单胜。
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="resolveVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="confirmResolve">确认裁决</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 跑腿风险误判申诉（契约 ErrandRiskAppealListResponse / ErrandRiskAppealResolveRequest）。
 *
 * 服务端事实（出处 packages/api-contract/openapi.yaml，读码核对）：
 *  - GET /admin/errand/risk-appeals：有界清单（≤200，非游标），status 服务端筛选 ——
 *    所以本页不走 useCursorList（那是游标分页状态机），用"加载中/错误/行"三态直挂。
 *  - POST resolve：body 是 { uphold: boolean, resolution: string(2~500) } ——
 *    uphold=true 对应 UPHELD（维持风险标注），false 对应 OVERTURNED（误判翻案）；
 *    只有 PENDING 可裁决，并发裁决 CAS 单胜，败方 409（本页明说"已被他人裁决"并就地刷新）。
 *  - 裁决不改写风险等级：页面文案如实声明，不提供任何"改风险"的入口或暗示。
 */
import { onMounted, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  listErrandRiskAppeals,
  resolveErrandRiskAppeal,
  type AdminErrandRiskAppealRow,
} from '../../api/admin'
import { V2ApiError } from '../../api/client'
import {
  ERRAND_APPEAL_STATUS_DOMAIN,
  formatRfc3339,
  type TagType,
} from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type AppealStatus = Schemas['ErrandRiskAppealStatus']
type AppealRow = AdminErrandRiskAppealRow

const APPEAL_STATUS_TEXT: Record<AppealStatus, string> = {
  PENDING: '待裁决',
  UPHELD: '维持原判',
  OVERTURNED: '误判翻案',
}
const APPEAL_STATUS_TAG: Record<AppealStatus, TagType> = {
  PENDING: 'warning',
  UPHELD: 'info',
  OVERTURNED: 'success',
}

function appealStatusText(status: AppealStatus): string {
  return APPEAL_STATUS_TEXT[status]
}
function appealStatusTag(status: AppealStatus): TagType {
  return APPEAL_STATUS_TAG[status]
}

function asRow(row: unknown): AppealRow {
  return row as AppealRow
}

// ---------------------------------------------------------------- 列表（有界，非游标）

const rows = shallowRef<AppealRow[]>([])
const loading = ref(false)
const statusFilter = ref<'' | AppealStatus>('')

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listErrandRiskAppeals({
      status: statusFilter.value === '' ? undefined : statusFilter.value,
    })
    rows.value = data.items
  } catch (cause) {
    ElMessage.error(describeLoadFailure(cause))
  } finally {
    loading.value = false
  }
}

watch(statusFilter, () => void load())

onMounted(() => {
  void load()
})

// ---------------------------------------------------------------- 裁决

const resolveVisible = ref(false)
const resolvingRow = shallowRef<AppealRow | null>(null)
const resolveVerdict = ref<'UPHELD' | 'OVERTURNED'>('UPHELD')
const resolveConclusion = ref('')
const submitting = ref(false)

function openResolve(row: AppealRow): void {
  if (row.status !== 'PENDING') {
    ElMessage.warning('只有待裁决（PENDING）的申诉可以裁决')
    return
  }
  resolvingRow.value = row
  resolveVerdict.value = 'UPHELD'
  resolveConclusion.value = ''
  resolveVisible.value = true
}

/** 结论下限/上限与服务端同源（2~500，进审计）；先挡住必然 400 的那一类。 */
function prepareResolve(): { ok: true; body: Schemas['ErrandRiskAppealResolveRequest'] } | { ok: false; warning: string } {
  const row = resolvingRow.value
  if (!row) return { ok: false as const, warning: '未选中申诉' }
  const conclusion = resolveConclusion.value.trim()
  if (conclusion.length < 2) return { ok: false as const, warning: '裁决结论至少 2 个字符（进操作审计）' }
  if (conclusion.length > 500) return { ok: false as const, warning: '裁决结论最长 500 个字符' }
  return {
    ok: true as const,
    body: { uphold: resolveVerdict.value === 'UPHELD', resolution: conclusion },
  }
}

async function confirmResolve(): Promise<void> {
  const row = resolvingRow.value
  if (!row || submitting.value) return
  const prepared = prepareResolve()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  submitting.value = true
  try {
    const receipt = await resolveErrandRiskAppeal(row.id, prepared.body)
    resolveVisible.value = false
    ElMessage.success(receipt.state === 'NO_OP'
      ? '服务端判定无需变更（同键重放）'
      : `裁决已受理（审计 ${receipt.auditLogId}）；${prepared.body.uphold ? '维持风险标注' : '按误判翻案记录'}`)
    await load()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      ElMessage.error('该申诉已被他人裁决，列表已刷新，请基于最新状态确认')
      await load()
      return
    }
    ElMessage.error(describeActionFailure(cause))
  } finally {
    submitting.value = false
  }
}

defineExpose({
  rows,
  loading,
  statusFilter,
  load,
  appealStatusText,
  appealStatusTag,
  resolveVisible,
  resolvingRow,
  resolveVerdict,
  resolveConclusion,
  submitting,
  openResolve,
  prepareResolve,
  confirmResolve,
  describeLoadFailure,
})
</script>

<style scoped>
.v2-risk-appeals__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-risk-appeals__title {
  font-weight: 600;
}
.v2-risk-appeals__select {
  width: 170px;
}
.v2-risk-appeals__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-risk-appeals__table {
  width: 100%;
}
.v2-risk-appeals__fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
</style>
