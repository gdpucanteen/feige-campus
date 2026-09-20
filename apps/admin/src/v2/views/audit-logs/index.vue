<template>
  <div class="v2-audit">
    <el-card>
      <template #header>
        <div class="v2-audit__bar">
          <span class="v2-audit__title">操作审计（V2）</span>
          <el-input v-model="actorId" class="v2-audit__actor" placeholder="操作者账号 ID（UUIDv7），留空=只看本人" clearable />
          <el-input v-model="actionFilter" class="v2-audit__action" placeholder="动作名本地过滤，如 BAN_ACCOUNT" clearable />
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
          <el-button :disabled="list.busy.value" @click="openExport">新建导出任务</el-button>
        </div>
      </template>

      <p class="v2-audit__note">{{ SCOPE_NOTICE }}</p>
      <p v-if="STATE_NOTICE" class="v2-audit__note v2-audit__note--warn">{{ STATE_NOTICE }}</p>
      <p v-if="list.localNote.value" class="v2-audit__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading'" class="v2-audit__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-audit__phase v2-audit__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="没有符合条件的审计事实" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-audit__table">
          <el-table-column label="发生时间" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).occurredAt) }}</template>
          </el-table-column>
          <el-table-column label="动作" min-width="160">
            <template #default="{ row }">{{ asRow(row).action }}</template>
          </el-table-column>
          <el-table-column label="结果（服务端恒下发）" width="130">
            <template #default="{ row }">
              <el-tag :type="auditStateTag(asRow(row).state)">{{ auditStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作者" min-width="180">
            <template #default="{ row }">
              {{ actorRoleText(asRow(row).actorRole) }} · {{ shortId(asRow(row).actorId) }}
            </template>
          </el-table-column>
          <el-table-column label="对象" min-width="150">
            <template #default="{ row }">
              {{ asRow(row).targetType ?? '—' }} / {{ shortId(asRow(row).targetId) }}
            </template>
          </el-table-column>
          <el-table-column label="学校（租户）" min-width="100">
            <template #default="{ row }">{{ asRow(row).tenantId ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="理由" min-width="180">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).reason) }}</template>
          </el-table-column>
          <el-table-column label="来源 IP（脱敏）" min-width="130">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).ipMasked) }}</template>
          </el-table-column>
          <el-table-column label="trace" min-width="130">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).traceId) }}</template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-audit__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="exportVisible" title="新建导出任务（V2）" width="560px">
      <el-alert
        v-if="EXPORT_NOTICE"
        class="v2-audit__alert"
        type="error"
        :closable="false"
        :title="EXPORT_NOTICE"
      />
      <el-alert
        class="v2-audit__alert"
        type="warning"
        :closable="false"
        title="导出必须登记列清单：哪些列被脱敏是 PII 门禁静态校验的前提；缺列服务端直接 400"
      />
      <el-form>
        <el-form-item label="资源">
          <el-select v-model="exportForm.resource" class="v2-audit__resource">
            <el-option v-for="item in EXPORT_RESOURCES" :key="item" :label="item" :value="item" />
          </el-select>
        </el-form-item>
        <el-form-item label="列名（逗号分隔，必填）">
          <el-input v-model="exportForm.columns" placeholder="例如 occurredAt,action,actorId,reason" />
        </el-form-item>
        <el-form-item label="时间窗起（可选，RFC3339）">
          <el-input v-model="exportForm.from" placeholder="2026-09-01T00:00:00Z" />
        </el-form-item>
        <el-form-item label="时间窗止（可选，RFC3339）">
          <el-input v-model="exportForm.to" placeholder="2026-09-30T00:00:00Z" />
        </el-form-item>
        <el-form-item label="格式">
          <el-radio-group v-model="exportForm.format">
            <el-radio-button value="CSV">CSV</el-radio-button>
            <el-radio-button value="XLSX">XLSX</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="PII 处理">
          <el-radio-group v-model="exportForm.piiMode">
            <el-radio-button value="MASKED">脱敏</el-radio-button>
            <el-radio-button value="ENCRYPTED">加密</el-radio-button>
          </el-radio-group>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="exportBusy" @click="exportVisible = false">关闭</el-button>
        <el-tooltip :content="EXPORT_NOTICE" :disabled="!exportBlocked">
          <el-button type="primary" :disabled="exportBusy || exportBlocked" @click="submitExport">提交</el-button>
        </el-tooltip>
      </template>
    </el-dialog>

    <el-dialog v-model="jobVisible" title="导出任务回执（V2）" width="520px">
      <p class="v2-audit__dialog-fact">
        任务 {{ job?.jobId }} · {{ job?.resource }} · {{ exportStateText(job?.state) }} ·
        行数 {{ job?.rowCount ?? '未回填' }}
      </p>
      <p class="v2-audit__dialog-fact">
        <!-- 受理响应里 downloadUrl 恒为空：产物是异步生成的短时效签名地址 -->
        下载链接：{{ job?.downloadUrl || '受理时不下发；契约里也没有任何查询/下载路由，事后取不到件' }}
        <template v-if="job?.expiresAt"> · 有效期至 {{ formatRfc3339(job.expiresAt) }}</template>
      </p>
      <p v-if="job?.failureReason" class="v2-audit__dialog-fact">失败原因：{{ job.failureReason }}</p>
      <template #footer>
        <el-button @click="jobVisible = false">知道了</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：操作审计查询与导出任务（Admin 端）。
 *
 * 服务端事实（`V2AdminReadController#auditLogs`，出处登记在 shared/capability.ts）：
 *  - 审计查询**只认 actorId**，且 actorId 缺省时按"当前管理员自己"过滤——
 *    这不是全站审计流水，是"我的操作记录"。缺省语义必须写在页面最显眼处，
 *    否则安全排查会把"查不到"读成"没发生"。
 *  - `action` 与时间窗不参与服务端查询 ⇒ 本地筛选 + 显示口径。
 *  - 导出任务必须带列清单（PII 门禁静态校验的前提），缺列 400；
 *    受理响应不含 downloadUrl；真进程复现：`GET /api/v2/admin/exports/{id}` 根本不存在
 *    （404 接口不存在），契约也没有任何取件路由 —— 所以文案只说"事后取不到件"，
 *    不承诺"任务完成后另行获取"（那需要一个今天不存在的通道）。
 *
 * 2026-09-20 真进程冒烟改了两处：
 *  - 「结果」列不做任何判断依据 —— 服务端 toView 里 state 恒为字符串 APPLIED，
 *    被 MFA/自封禁/审批门禁拒掉的动作用于是也显示成"已生效"，所以列名与页顶说明都点名这件事；
 *  - 导出提交按钮默认禁用 —— 契约的 resource 九个取值服务端一个都不认（400 未登记 subjectType），
 *    表单留着是让管理员看见原因，不是留着让人去点一个必然失败的按钮。
 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { createExport, listAuditLogs } from '../../api/admin'
import { capabilityNotice } from '../shared/capability'
import {
  actorRoleText,
  auditStateTag,
  auditStateText,
  exportStateText,
  formatRfc3339,
  isRfc3339,
  maskedOrDash,
} from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type AuditRow = Schemas['AuditLog']
type ExportResource = Schemas['ExportCreateRequest']['resource']
type Query = { actorId?: string }

const SCOPE_NOTICE = '缺省只查询「当前登录管理员本人」的审计事实：服务端把空的 actorId 解释为本人，不是全平台。'
const STATE_NOTICE = capabilityNotice('GET /api/v2/admin/audit-logs#state') ?? ''
const EXPORT_NOTICE = capabilityNotice('POST /api/v2/admin/exports#resource') ?? ''
const exportBlocked = computed(() => EXPORT_NOTICE !== '')

const EXPORT_RESOURCES: readonly ExportResource[] = [
  'CONTENTS', 'USERS', 'ORDERS', 'PAYMENTS', 'LEDGER', 'VERIFICATIONS', 'RATINGS', 'FEEDBACK', 'AUDIT_LOGS',
]

const actorId = ref('')
const actionFilter = ref('')
const timeFrom = ref('')
const timeTo = ref('')

const list = useCursorList<AuditRow, Query>({
  fetchPage: (query) => listAuditLogs(query),
  filter: () => ({ actorId: actorId.value.trim() || undefined }),
  local: (row, filter) => {
    // 只填 actorId 时它已经由服务端裁决；这里补 action 与时间窗两个本地维度。
    void filter
    const needle = actionFilter.value.trim().toUpperCase()
    if (needle !== '' && !(row.action ?? '').toUpperCase().includes(needle)) return false
    const at = Date.parse(row.occurredAt)
    if (!Number.isNaN(at)) {
      const from = timeFrom.value.trim()
      const to = timeTo.value.trim()
      if (from !== '' && at < Date.parse(from)) return false
      if (to !== '' && at > Date.parse(to)) return false
    }
    return true
  },
  localLabel: '本地筛选（action 与时间窗服务端不参与查询，只作用于已加载行）',
})

function asRow(row: unknown): AuditRow {
  return row as AuditRow
}

function shortId(value: string | undefined): string {
  return value ? `${value.slice(0, 8)}…` : '—'
}

const exportVisible = ref(false)
const jobVisible = ref(false)
const exportBusy = ref(false)
const job = ref<Schemas['ExportJob'] | null>(null)
const exportForm = ref({
  resource: 'AUDIT_LOGS' as ExportResource,
  columns: 'occurredAt,action,actorId,tenantId,targetType,targetId,state,reason',
  from: '',
  to: '',
  format: 'CSV' as Schemas['ExportCreateRequest']['format'],
  piiMode: 'MASKED' as Schemas['ExportCreateRequest']['piiMode'],
})

function openExport(): void {
  exportVisible.value = true
}

function prepareExport(): { ok: true; body: Schemas['ExportCreateRequest'] } | { ok: false; warning: string } {
  const columns = exportForm.value.columns
    .split(',')
    .map((item) => item.trim())
    .filter((item) => item !== '')
  if (columns.length === 0) {
    return { ok: false as const, warning: '必须登记列清单（服务端据此核对脱敏列，缺列直接 400）' }
  }
  const from = exportForm.value.from.trim()
  const to = exportForm.value.to.trim()
  for (const value of [from, to]) {
    if (value !== '' && !isRfc3339(value)) {
      return { ok: false as const, warning: '时间窗必须是带时区偏移的 RFC3339，例如 2026-09-01T00:00:00Z' }
    }
  }
  return {
    ok: true as const,
    body: {
      resource: exportForm.value.resource,
      format: exportForm.value.format,
      piiMode: exportForm.value.piiMode,
      columns,
      ...(from !== '' ? { from } : {}),
      ...(to !== '' ? { to } : {}),
    },
  }
}

async function submitExport(): Promise<void> {
  if (exportBusy.value) return
  // 服务端登记的 subjectType 与契约 resource 枚举零交集（真进程复现：九个合法取值全部 400），
  // 表单留着让管理员看见原因，但这一次提交无论如何不会成功，所以不发请求。
  if (EXPORT_NOTICE !== '') {
    ElMessage.warning(EXPORT_NOTICE)
    return
  }
  const prepared = prepareExport()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  exportBusy.value = true
  try {
    const result = await createExport(prepared.body)
    job.value = result
    exportVisible.value = false
    jobVisible.value = true
    ElMessage.success(`导出任务已受理（${exportStateText(result.state)}）`)
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    exportBusy.value = false
  }
}

const exportState = computed(() => exportStateText(job.value?.state))

defineExpose({
  list,
  actorId,
  actionFilter,
  timeFrom,
  timeTo,
  exportVisible,
  jobVisible,
  exportBusy,
  job,
  exportForm,
  exportState,
  exportBlocked,
  SCOPE_NOTICE,
  STATE_NOTICE,
  EXPORT_NOTICE,
  shortId,
  openExport,
  prepareExport,
  submitExport,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-audit__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-audit__title {
  font-weight: 600;
}
.v2-audit__actor {
  width: 300px;
}
.v2-audit__action {
  width: 220px;
}
.v2-audit__resource {
  width: 200px;
}
.v2-audit__note--warn {
  color: #b8860b;
}
.v2-audit__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-audit__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-audit__phase--error {
  color: #d03050;
}
.v2-audit__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-audit__alert {
  margin-bottom: 12px;
}
.v2-audit__dialog-fact {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 13px;
}
</style>
