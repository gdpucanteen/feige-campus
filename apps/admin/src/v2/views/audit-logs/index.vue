<template>
  <div class="v2-audit">
    <el-card>
      <template #header>
        <div class="v2-audit__bar">
          <span class="v2-audit__title">操作审计（V2）</span>
          <el-input v-model="actorId" class="v2-audit__actor" placeholder="操作者账号 ID（UUIDv7），留空=只看本人" clearable />
          <el-input v-model="actionFilter" class="v2-audit__action" placeholder="动作名精确匹配，如 identity.login" clearable />
          <el-input v-model="timeFrom" class="v2-audit__time" placeholder="起始时刻（RFC3339，含时区）" clearable />
          <el-input v-model="timeTo" class="v2-audit__time" placeholder="截止时刻（RFC3339，含时区）" clearable />
          <el-select v-model="stateFilter" class="v2-audit__state" placeholder="结论（全部）" clearable>
            <el-option v-for="item in AUDIT_STATE_FILTERS" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="runQuery()">查询</el-button>
          <el-button :disabled="list.busy.value" @click="openExport">新建导出任务</el-button>
        </div>
      </template>

      <p class="v2-audit__note">{{ SCOPE_NOTICE }}</p>
      <p v-if="STATE_NOTICE" class="v2-audit__note v2-audit__note--warn">{{ STATE_NOTICE }}</p>
      <p class="v2-audit__note">{{ FILTER_NOTICE }}</p>

      <div v-if="list.phase.value === 'loading'" class="v2-audit__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-audit__phase v2-audit__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="runQuery()">重试</el-button>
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
          <el-table-column label="结果" width="130">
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
        v-if="exportBlocked"
        class="v2-audit__alert"
        type="error"
        :closable="false"
        :title="EXPORT_BLOCK_NOTICE"
      />
      <el-alert
        v-if="EXPORT_ARTIFACT_NOTICE"
        class="v2-audit__alert"
        type="warning"
        :closable="false"
        :title="EXPORT_ARTIFACT_NOTICE"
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
            <el-option
              v-for="item in EXPORT_RESOURCES"
              :key="item"
              :label="item"
              :value="item"
              :disabled="exportGapNotice(item) !== ''"
            />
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
        <el-tooltip :content="EXPORT_BLOCK_NOTICE" :disabled="!exportBlocked">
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
 *  - actorId 缺省时按"当前管理员自己"过滤——这不是全站审计流水，是"我的操作记录"。
 *    缺省语义必须写在页面最显眼处，否则安全排查会把"查不到"读成"没发生"。
 *    这句话在 2026-09-21 之前对平台管理员是假的（服务端把 actorId 丢掉、只按 tenant_id IS NULL 查，
 *    等于把别的平台管理员的动作算到他头上）；W1 复查轮换成 listVisibleToPlatformAdmin 后才成立。
 *  - actorId 只认 UUIDv7 形状：填错今天回 400 VALIDATION_FAILED（W1 复查轮补的 parseActorId，
 *    此前是 500 INTERNAL_ERROR，登记条目因此从 capability.ts 删掉）。本页仍保留客户端形状守卫，
 *    为的是当场提示、不白跑一次必然失败的请求，而不是替服务端做校验。
 *  - 2026-09-20 真进程复现：`action` 与时间窗**由服务端参与查询**，且 action 是精确匹配
 *    （写 `LOGIN` 或前缀一律 0 行），时间窗不带时区直接 400。所以条件改动必须重取一次，
 *    本地筛不再充当筛选口径。时间窗两个输入框是这一轮才接进模板的：此前只有 ref 与用例赋值，
 *    管理员在界面上根本填不进去——用例把它当"已生效的筛选"断言，属于自证式假绿。
 *  - 导出任务必须带列清单（PII 门禁静态校验的前提），缺列 400；
 *    受理响应不含 downloadUrl；真进程复现：`GET /api/v2/admin/exports/{id}` 根本不存在
 *    （404 接口不存在），契约也没有任何取件路由 —— 所以文案只说"事后取不到件"，
 *    不承诺"任务完成后另行获取"（那需要一个今天不存在的通道）。
 *
 * 2026-09-20 真进程冒烟改了两处：
 *  - 「结果」列当时不做任何判断依据 —— 服务端 toView 里 state 恒为字符串 APPLIED，
 *    被 MFA/自封禁/审批门禁拒掉的动作用于是也显示成"已生效"。**这一条已由 V28 + 读侧下发修掉**：
 *    现在 APPLIED/DENIED/UNKNOWN 三态各有所指，页顶说明改成解释 UNKNOWN（不可考≠已执行）；
 *  - 导出资源逐项判定（2026-09-21 起）：契约的九个 resource 里五个服务端读得到
 *    （CONTENTS/USERS/ORDERS/RATINGS/FEEDBACK），四个（PAYMENTS/LEDGER/VERIFICATIONS/AUDIT_LOGS）
 *    服务端确实没有对应的读规格，直接 503 并点名缺哪一层。此前是九个**全部** 400——
 *    交付层把契约取值原样当成 subjectType 传下去了。本页默认停在 AUDIT_LOGS（本行数据的导出），
 *    那颗按钮的禁用理由说的是"这一项今天做不到"，不是"导出功能坏了"；换资源就放开。
 *    取件那条独立登记（#downloadUrl）留着：没有 worker、契约也没有取件路由，所以 202 之后
 *    等不到文件，文案只说"事后取不到件"，不承诺"任务完成后另行获取"。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { createExport, listAuditLogs, type AuditStateFilter } from '../../api/admin'
import { capabilityNotice } from '../shared/capability'
import {
  actorRoleText,
  auditStateTag,
  auditStateText,
  exportStateText,
  formatRfc3339,
  isRfc3339,
  isUuidV7,
  maskedOrDash,
} from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type AuditRow = Schemas['AuditLog']
type ExportResource = Schemas['ExportCreateRequest']['resource']
type Query = { actorId?: string; action?: string; from?: string; to?: string; state?: AuditStateFilter }

const SCOPE_NOTICE = '缺省只查询「当前登录管理员本人」的审计事实：服务端把空的 actorId 解释为本人，不是全平台。'
const FILTER_NOTICE = '动作名、时间窗与结论三样都由服务端参与查询（真进程复现：action 是精确匹配，写前缀或子串查不到任何行；时间窗按 RFC3339 比较）——改完条件要按「查询」重取一次，不是在已加载行里筛；结论下拉是离散选择，一改就重取，不会拿旧游标配新条件。'
const STATE_NOTICE =
  '「结果」取 operation_audit.outcome（V28）：被拒绝＝门禁把这次动作拒了（MFA 缺失/校验码错、跨校无权、审批引用不合格）；'
  + '「结论不可考」＝该行写在补列之前，库里没留下结论，不是"已执行"。两种都可以直接当筛选条件选（FAILED 不提供：本系统今天不写它）。'
const EXPORT_ARTIFACT_NOTICE = capabilityNotice('POST /api/v2/admin/exports#downloadUrl') ?? ''
/**
 * 导出能力按**资源逐项**判定（登记 key = `POST /api/v2/admin/exports#<RESOURCE>`）。
 *
 * 契约九个取值里五个服务端读得到（CONTENTS/USERS/ORDERS/RATINGS/FEEDBACK），四个 503。
 * 这里此前是一条全局登记（"九个取值与服务端词表零交集，任何按契约提交的取值都 400"）——那句话
 * 在 2026-09-21 之前是真的，但服务端补上词表翻译之后如果还留着全局那条，就等于宣称
 * 一个做得成的动作做不成。登记拆成逐项，页面也就跟着从"整颗按钮按住"变成"选到做不成的资源才按住"。
 */
function exportGapNotice(resource: ExportResource): string {
  return capabilityNotice(`POST /api/v2/admin/exports#${resource}`) ?? ''
}

const EXPORT_RESOURCES: readonly ExportResource[] = [
  'CONTENTS', 'USERS', 'ORDERS', 'PAYMENTS', 'LEDGER', 'VERIFICATIONS', 'RATINGS', 'FEEDBACK', 'AUDIT_LOGS',
]

const actorId = ref('')
const actionFilter = ref('')
const timeFrom = ref('')
const timeTo = ref('')
/** 结论筛选：取值域直接来自契约（APPLIED/DENIED/UNKNOWN），空字符串=不筛这个维度。 */
const stateFilter = ref<'' | AuditStateFilter>('')
const AUDIT_STATE_FILTERS: ReadonlyArray<{ value: AuditStateFilter; label: string }> = [
  { value: 'DENIED', label: '被拒绝（门禁挡下的那些动作）' },
  { value: 'APPLIED', label: '已执行' },
  { value: 'UNKNOWN', label: '结论不可考（早于 V28）' },
]

const list = useCursorList<AuditRow, Query>({
  fetchPage: (query) => listAuditLogs(query),
  filter: () => ({
    actorId: actorId.value.trim() || undefined,
    action: actionFilter.value.trim() || undefined,
    from: timeFrom.value.trim() || undefined,
    to: timeTo.value.trim() || undefined,
    state: stateFilter.value || undefined,
  }),
})

/**
 * 三个入口条件都先过形状：时间窗不带时区服务端 400，actorId 非 UUIDv7 今天也回 400
 * （2026-09-21 之前是 500）—— 客户端先拦不是为了替服务端校验，而是把错误直接指到
 * "该改哪个框"，并省掉一次必然失败的请求。
 */
function queryGuard(): string | undefined {
  const actor = actorId.value.trim()
  if (actor !== '' && !isUuidV7(actor)) {
    return '操作者账号 ID 必须是 UUIDv7 形状（形如 0197…-7…-…）：这个值服务端会直接拒绝'
  }
  for (const value of [timeFrom.value.trim(), timeTo.value.trim()]) {
    if (value !== '' && !isRfc3339(value)) {
      return '时间窗必须是带时区偏移的 RFC3339，例如 2026-09-01T00:00:00Z'
    }
  }
  return undefined
}

async function runQuery(): Promise<void> {
  const warning = queryGuard()
  if (warning !== undefined) {
    ElMessage.warning(warning)
    return
  }
  await list.reload()
}

/*
 * 结论下拉一改就重取：`nextCursor` 是上一次条件换回来的，带着旧游标"加载更多"会把两批
 * 条件混成一份清单——在安全排查里这就是一份看着自洽、实际混了别的结论的行集。
 * 文本框（动作码 / 时间窗）不这么做：每敲一个字发一次请求；下拉是离散选择，改一次查一次。
 * 与 activities / announcements / feedback / page-release / ratings 五页对 stateFilter 的处理同形。
 */
watch(stateFilter, () => void runQuery())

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

/** 选中项做不成时才按住：理由就是这一项自己的登记文案。 */
const EXPORT_BLOCK_NOTICE = computed(() => exportGapNotice(exportForm.value.resource))
const exportBlocked = computed(() => EXPORT_BLOCK_NOTICE.value !== '')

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
  // 选中项服务端读不到就是必然 503，不发这一次请求；换成读得到的资源即可继续（不是整颗按钮废掉）。
  if (exportBlocked.value) {
    ElMessage.warning(EXPORT_BLOCK_NOTICE.value)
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
  stateFilter,
  AUDIT_STATE_FILTERS,
  exportVisible,
  jobVisible,
  exportBusy,
  job,
  exportForm,
  exportState,
  exportBlocked,
  SCOPE_NOTICE,
  FILTER_NOTICE,
  STATE_NOTICE,
  EXPORT_ARTIFACT_NOTICE,
  EXPORT_BLOCK_NOTICE,
  exportGapNotice,
  shortId,
  queryGuard,
  runQuery,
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
.v2-audit__time {
  width: 230px;
}
.v2-audit__state {
  width: 220px;
}
.v2-audit__resource {
  width: 200px;
}
.v2-audit__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
/* 修饰类必须排在基类之后：两边都是单类选择器，同分时后写的规则胜，写反了这条琥珀色永远不会生效。 */
.v2-audit__note--warn {
  color: #b8860b;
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
