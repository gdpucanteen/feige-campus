<template>
  <div class="v2-risk-appeals">
    <el-card>
      <template #header>
        <div class="v2-risk-appeals__bar">
          <span class="v2-risk-appeals__title">{{ t('admin.v2.errandRiskAppeals.title') }}</span>
          <el-select v-model="statusFilter" class="v2-risk-appeals__select">
            <el-option :label="t('admin.v2.common.allStates')" value="" />
            <el-option v-for="value in ERRAND_APPEAL_STATUS_DOMAIN" :key="value" :value="value"
                       :label="appealStatusText(value)" />
          </el-select>
          <el-button :disabled="loading" @click="load">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-risk-appeals__note">
        {{ t('admin.v2.errandRiskAppeals.note') }}
      </p>

      <el-table v-loading="loading" :data="rows" class="v2-risk-appeals__table" :empty-text="t('admin.v2.errandRiskAppeals.empty')">
        <el-table-column :label="t('admin.v2.errandRiskAppeals.colOrderId')" min-width="150">
          <template #default="{ row }">{{ asRow(row).orderId }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.errandRiskAppeals.colAppealedBy')" min-width="130">
          <template #default="{ row }">{{ asRow(row).appealedBy }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.errandRiskAppeals.colReason')" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ asRow(row).reason }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.common.colState')" width="110">
          <template #default="{ row }">
            <el-tag :type="appealStatusTag(asRow(row).status)">{{ appealStatusText(asRow(row).status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.errandRiskAppeals.colResolution')" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">{{ asRow(row).resolution ?? '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.errandRiskAppeals.colResolvedBy')" min-width="120">
          <template #default="{ row }">{{ asRow(row).resolvedBy ?? '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.errandRiskAppeals.colResolvedAt')" min-width="130">
          <template #default="{ row }">{{ formatRfc3339(asRow(row).resolvedAt) || '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.errandRiskAppeals.colFiledAt')" min-width="130">
          <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.common.colActions')" width="100" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="primary"
                       :disabled="submitting || asRow(row).status !== 'PENDING'"
                       @click="openResolve(asRow(row))">{{ t('admin.v2.errandRiskAppeals.resolveBtn') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 裁决对话框：verdict radio + 结论 textarea；结论 2~500 字（契约 ErrandRiskAppealResolveRequest） -->
    <el-dialog v-model="resolveVisible" :title="t('admin.v2.errandRiskAppeals.dialogTitle')" width="560px" :close-on-click-modal="false">
      <p v-if="resolvingRow" class="v2-risk-appeals__fact">
        {{ t('admin.v2.errandRiskAppeals.resolveFact', { orderId: resolvingRow.orderId, appealedBy: resolvingRow.appealedBy }) }}
      </p>
      <el-form label-width="96px">
        <el-form-item :label="t('admin.v2.errandRiskAppeals.labelVerdict')" required>
          <el-radio-group v-model="resolveVerdict">
            <el-radio value="UPHELD">{{ t('admin.v2.errandRiskAppeals.verdictUpheld') }}</el-radio>
            <el-radio value="OVERTURNED">{{ t('admin.v2.errandRiskAppeals.verdictOverturned') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errandRiskAppeals.colResolution')" required>
          <el-input v-model="resolveConclusion" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errandRiskAppeals.conclusionPlaceholder')" />
        </el-form-item>
      </el-form>
      <p class="v2-risk-appeals__note">
        {{ t('admin.v2.errandRiskAppeals.resolveNote') }}
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="resolveVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="submitting" @click="confirmResolve">{{ t('admin.v2.errandRiskAppeals.confirmResolve') }}</el-button>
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
 *    所以本页不走 useCursorList（那是游标分页状态机），用"加载中/错误/行"三态直挂；
 *    但手写 loader 自己带请求代次（见 load() 上方注释），并发筛选不混条件。
 *  - POST resolve：body 是 { uphold: boolean, resolution: string(2~500) } ——
 *    uphold=true 对应 UPHELD（维持风险标注），false 对应 OVERTURNED（误判翻案）；
 *    只有 PENDING 可裁决，并发裁决 CAS 单胜，败方 409（本页明说"已被他人裁决"并就地刷新）。
 *  - 裁决不改写风险等级：页面文案如实声明，不提供任何"改风险"的入口或暗示。
 */
import { onMounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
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
import type { components } from '@api-schema'

type Schemas = components['schemas']
type AppealStatus = Schemas['ErrandRiskAppealStatus']
type AppealRow = AdminErrandRiskAppealRow

const { t } = useI18n()

const APPEAL_STATUS_TEXT: Record<AppealStatus, string> = {
  PENDING: t('admin.v2.riskAppeals.statePending'),
  UPHELD: t('admin.v2.riskAppeals.stateUpheld'),
  OVERTURNED: t('admin.v2.riskAppeals.stateOverturned'),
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

/**
 * 请求代次：每一次 load 发起就 +1，响应回来时校验自己出发时的代次是否仍是当前代次。
 *
 * 为什么必须有它：本页刻意不走 useCursorList（有界清单，见页首注释），于是**享受不到
 * 共享层的代次守卫**。watch 筛选在一个 RTT 内连改两次 ⇒ 两个请求并发，先发的后回时
 * `rows.value = data.items` 会把**旧条件**的行盖到**新条件**的结果上——筛选框是新值、
 * 表格是旧值。代次判定在响应落地前整批丢弃，与 useCursorList:108/121/132 同形。
 *
 * 注意不能只加 `if (loading.value) return`：那会把第二次（管理员最新意图）的请求整个
 * 吞掉，列表停在旧筛选结果上，与不清守卫的显示症状相同、只是概率更低。
 */
let generation = 0

async function load(): Promise<void> {
  const gen = ++generation
  loading.value = true
  try {
    const data = await listErrandRiskAppeals({
      status: statusFilter.value === '' ? undefined : statusFilter.value,
    })
    // 已被更新的请求取代（又一次 load）：整批丢弃，绝不覆盖新结果。
    if (gen !== generation) return
    rows.value = data.items
  } catch (cause) {
    if (gen !== generation) return
    ElMessage.error(describeLoadFailure(cause))
  } finally {
    // 只有自己的代次还是当前代次时才收加载态；否则它已被新一代 load 接管。
    if (gen === generation) loading.value = false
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
    ElMessage.warning(t('admin.v2.riskAppeals.onlyPending'))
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
  if (!row) return { ok: false as const, warning: t('admin.v2.riskAppeals.noSelection') }
  const conclusion = resolveConclusion.value.trim()
  if (conclusion.length < 2) return { ok: false as const, warning: t('admin.v2.riskAppeals.verdictTooShort') }
  if (conclusion.length > 500) return { ok: false as const, warning: t('admin.v2.riskAppeals.verdictTooLong') }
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
      ? t('admin.v2.riskAppeals.idempotentNoop')
      : t('admin.v2.riskAppeals.verdictAccepted', {
        audit: receipt.auditLogId,
        outcome: prepared.body.uphold
          ? t('admin.v2.riskAppeals.outcomeUpheld')
          : t('admin.v2.riskAppeals.outcomeOverturned'),
      }))
    await load()
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      ElMessage.error(t('admin.v2.riskAppeals.conflictReloaded'))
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
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-risk-appeals__table {
  width: 100%;
}
.v2-risk-appeals__fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
</style>
