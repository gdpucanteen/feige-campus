<template>
  <div class="v2-audit">
    <el-card>
      <template #header>
        <div class="v2-audit__bar">
          <span class="v2-audit__title">{{ t('admin.v2.auditLogs.title') }}</span>
          <!-- 操作人：能选就选（选项=本次结果里出现过的人），选不到才手输 UUID；形状不对当场标红 -->
          <el-select
            v-model="actorId"
            class="v2-audit__actor"
            :class="{ 'v2-audit__actor--bad': actorBad }"
            filterable
            clearable
            allow-create
            default-first-option
            :reserve-keyword="false"
            :placeholder="t('admin.v2.auditLogs.actorPlaceholder')"
            :title="actorBad ? t('admin.v2.auditLogs.actorIdFormat') : ''"
            data-test="actor-select"
          >
            <el-option v-for="item in actorOptions" :key="item.id" :label="item.label" :value="item.id" />
          </el-select>
          <el-select
            v-model="actionQuickPick"
            class="v2-audit__action-pick"
            :placeholder="t('admin.v2.auditLogs.quickPickPlaceholder')"
            clearable
            @change="onActionQuickPick"
          >
            <el-option
              v-for="item in ACTION_QUICK_PICKS"
              :key="item.value"
              :label="t(item.labelKey)"
              :value="item.value"
            />
          </el-select>
          <el-input v-model="actionFilter" class="v2-audit__action" :placeholder="t('admin.v2.auditLogs.actionPlaceholder')" clearable />
          <el-input v-model="timeFrom" class="v2-audit__time" :placeholder="t('admin.v2.auditLogs.fromPlaceholder')" clearable />
          <el-input v-model="timeTo" class="v2-audit__time" :placeholder="t('admin.v2.auditLogs.toPlaceholder')" clearable />
          <el-select v-model="stateFilter" class="v2-audit__state" :placeholder="t('admin.v2.auditLogs.statePlaceholder')" clearable>
            <el-option v-for="item in AUDIT_STATE_FILTERS" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="runQuery()">{{ t('admin.v2.auditLogs.query') }}</el-button>
          <el-button :disabled="list.busy.value" @click="openExport">{{ t('admin.v2.auditLogs.newExport') }}</el-button>
        </div>
      </template>

      <p class="v2-audit__note">{{ SCOPE_NOTICE }}</p>
      <p v-if="STATE_NOTICE" class="v2-audit__note v2-audit__note--warn">{{ STATE_NOTICE }}</p>
      <p class="v2-audit__note">{{ FILTER_NOTICE }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-audit__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-audit__phase v2-audit__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="runQuery()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.auditLogs.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-audit__table" table-layout="fixed">
          <el-table-column :label="t('admin.v2.auditLogs.colOccurredAt')" width="145" show-overflow-tooltip>
            <template #default="{ row }">{{ formatRfc3339(asRow(row).occurredAt) }}</template>
          </el-table-column>
          <!-- 动作是 `CONTENT_REVIEW_DECIDE` 这种长常量词：按词内断行完整显示，不靠悬浮才看得到。 -->
          <el-table-column fixed="right" :label="t('admin.v2.auditLogs.colAction')" width="170">
            <template #default="{ row }">
              <span class="v2-audit__code">{{ asRow(row).action }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.auditLogs.colOutcome')" width="100">
            <template #default="{ row }">
              <el-tag :type="auditStateTag(asRow(row).state)">{{ auditStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.auditLogs.colActor')" min-width="150">
            <template #default="{ row }">
              <span class="v2-audit__stack">
                <span>{{ actorRoleText(asRow(row).actorRole) }}</span>
                <span class="v2-audit__stack-sub">{{ shortId(asRow(row).actorId) }}</span>
              </span>
            </template>
          </el-table-column>
          <!-- 对象与租户都可能是长 ID：拆两行（类型 / 短 ID），比单行省略更可读。 -->
          <el-table-column :label="t('admin.v2.common.colTarget')" min-width="130">
            <template #default="{ row }">
              <span class="v2-audit__stack">
                <span>{{ asRow(row).targetType ?? '—' }}</span>
                <span class="v2-audit__stack-sub">{{ shortId(asRow(row).targetId) }}</span>
              </span>
            </template>
          </el-table-column>
          <!-- 100px 放不下「学校（租户）」6 个字（约 75px 文本 + 28px 内边距 = 103px），
               表头会折成两行并把这个表头行撑高一倍。 -->
          <el-table-column :label="t('admin.v2.common.colTenant')" width="112">
            <template #default="{ row }">{{ asRow(row).tenantId ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.auditLogs.colReason')" min-width="125">
            <template #default="{ row }">
              <span class="v2-audit__reason" :title="maskedOrDash(asRow(row).reason)">{{ maskedOrDash(asRow(row).reason) }}</span>
            </template>
          </el-table-column>
          <!-- 来源 IP 与 trace 都是定位字段，合成一列两行，避免九列挤到互相截断。 -->
          <el-table-column :label="`${t('admin.v2.auditLogs.colIp')} / trace`" min-width="140" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="v2-audit__stack">
                <span>{{ maskedOrDash(asRow(row).ipMasked) }}</span>
                <span class="v2-audit__stack-sub">{{ maskedOrDash(asRow(row).traceId) }}</span>
              </span>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-audit__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="exportVisible" :close-on-click-modal="false" :title="t('admin.v2.auditLogs.exportTitle')" width="560px" @closed="exportFocus.restore()">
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
        :title="t('admin.v2.auditLogs.columnsNotice')"
      />
      <el-form>
        <el-form-item :label="t('admin.v2.auditLogs.labelResource')">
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
        <el-form-item :label="t('admin.v2.auditLogs.labelColumns')">
          <el-input v-model="exportForm.columns" :placeholder="t('admin.v2.auditLogs.columnsPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.auditLogs.labelFrom')">
          <el-input v-model="exportForm.from" placeholder="2026-09-01T00:00:00Z" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.auditLogs.labelTo')">
          <el-input v-model="exportForm.to" placeholder="2026-09-30T00:00:00Z" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.auditLogs.labelFormat')">
          <el-radio-group v-model="exportForm.format">
            <el-radio-button value="CSV">CSV</el-radio-button>
            <el-radio-button value="XLSX">XLSX</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.auditLogs.labelPii')">
          <el-radio-group v-model="exportForm.piiMode">
            <el-radio-button value="MASKED">{{ t('admin.v2.auditLogs.piiMasked') }}</el-radio-button>
            <el-radio-button value="ENCRYPTED">{{ t('admin.v2.auditLogs.piiEncrypted') }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="exportBusy" @click="exportVisible = false">{{ t('admin.v2.common.close') }}</el-button>
        <el-tooltip :content="EXPORT_BLOCK_NOTICE" :disabled="!exportBlocked">
          <el-button type="primary" :disabled="exportBusy || exportBlocked" @click="submitExport">{{ t('admin.v2.common.submit') }}</el-button>
        </el-tooltip>
      </template>
    </el-dialog>

    <el-dialog v-model="jobVisible" :title="t('admin.v2.auditLogs.receiptTitle')" width="560px" @closed="jobFocus.restore()">
      <p class="v2-audit__dialog-fact">
        {{ t('admin.v2.auditLogs.receiptJob') }} {{ job?.jobId }} · {{ job?.resource }} · {{ exportStateText(job?.state) }} ·
        {{ t('admin.v2.courses.receiptRows') }} {{ job?.rowCount ?? t('admin.v2.common.notBackfilled') }}
      </p>
      <p class="v2-audit__dialog-fact">
        <!-- 受理响应里 downloadUrl 恒为空：产物是异步生成的短时效签名地址 -->
        {{ t('admin.v2.auditLogs.downloadLabel') }}{{ job?.downloadUrl || t('admin.v2.auditLogs.downloadUnavailable') }}
        <template v-if="job?.expiresAt"> · {{ t('admin.v2.auditLogs.expiresAt') }} {{ formatRfc3339(job.expiresAt) }}</template>
      </p>
      <p v-if="job?.failureReason" class="v2-audit__dialog-fact">{{ t('admin.v2.auditLogs.failureReason') }}{{ job.failureReason }}</p>
      <template #footer>
        <el-button :loading="pickUpBusy" @click="pickUp">{{ t('admin.v2.auditLogs.pickUp') }}</el-button>
        <el-button @click="jobVisible = false">{{ t('admin.v2.common.acknowledge') }}</el-button>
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
 *    受理响应不含 downloadUrl（产物异步生成）。**2026-09-23 起取件路由已交付**
 *    （契约 GET /api/v2/admin/exports/{jobId}，服务端 AdminExportJobWorker#download）：
 *    回执弹窗里「取件」按钮按 jobId 重取任务并重签短时效下载地址——URL 不落库，
 *    每次取件都是新签名；未完成/已过期/越校由后端 404/403，前端如实转述。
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
 *    取件那条独立登记（#downloadUrl）随取件路由交付一并兑现：DONE 任务点「取件」即得新签名。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { createExport, getExport, listAuditLogs, type AuditStateFilter } from '../../api/admin'
import { capabilityNotice } from '../shared/capability'
import {
  actorRoleText,
  AUDIT_FILTER_STATE_DOMAIN,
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
import type { components } from '@api-schema'
import { useDialogFocusReturn } from '../../shared/dialog-focus'

type Schemas = components['schemas']
type AuditRow = Schemas['AuditLog']
type ExportResource = Schemas['ExportCreateRequest']['resource']
type Query = { actorId?: string; action?: string; from?: string; to?: string; state?: AuditStateFilter }

const { t } = useI18n()

const SCOPE_NOTICE = t('admin.v2.auditLogs.actorNote')
const FILTER_NOTICE = t('admin.v2.auditLogs.queryNote')
const STATE_NOTICE =
  t('admin.v2.auditLogs.outcomeNote')
  + t('admin.v2.auditLogs.unknownNote')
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
  'CONTENTS', 'USERS', 'ORDERS', 'PAYMENTS', 'LEDGER', 'VERIFICATIONS', 'RATINGS', 'FEEDBACK', 'AUDIT_LOGS', 'WITHDRAWALS', 'OPERATIONAL_REPORTS',
]

const actorId = ref('')
/** 导出/取件两个弹窗各自记触发焦点（取件是从导出弹窗里点出来的，不能共用一个）。 */
const exportFocus = useDialogFocusReturn()
const jobFocus = useDialogFocusReturn()
/** 深链用（?actorId=，2026-10-24 用户档案/私信治理页跳入）。 */
const route = useRoute()
const actionFilter = ref('')
/**
 * 常用动作码快捷选择：仅用于把已知高频动作码一键填进 actionFilter（服务端精确匹配），
 * 不作为唯一入口——冷门动作码仍走自由文本输入。取值来自各业务页实际落审计的 action 字符串。
 */
const ACTION_QUICK_PICKS: ReadonlyArray<{ value: string; labelKey: string }> = [
  { value: 'REPORT_UPHELD', labelKey: 'admin.v2.auditLogs.quickPick.REPORT_UPHELD' },
  { value: 'REPORT_REJECTED', labelKey: 'admin.v2.auditLogs.quickPick.REPORT_REJECTED' },
  { value: 'CONTENT_FOLD', labelKey: 'admin.v2.auditLogs.quickPick.CONTENT_FOLD' },
  { value: 'CONTENT_DELETE', labelKey: 'admin.v2.auditLogs.quickPick.CONTENT_DELETE' },
  { value: 'CONTENT_RESTORE', labelKey: 'admin.v2.auditLogs.quickPick.CONTENT_RESTORE' },
  { value: 'CONTENT_TOP', labelKey: 'admin.v2.auditLogs.quickPick.CONTENT_TOP' },
  { value: 'ERRAND_RIDER_APPROVE', labelKey: 'admin.v2.auditLogs.quickPick.ERRAND_RIDER_APPROVE' },
  { value: 'ERRAND_RIDER_SUSPEND', labelKey: 'admin.v2.auditLogs.quickPick.ERRAND_RIDER_SUSPEND' },
  { value: 'ERRAND_RIDER_DENY', labelKey: 'admin.v2.auditLogs.quickPick.ERRAND_RIDER_DENY' },
  { value: 'ERRAND_RIDER_QUALIFY', labelKey: 'admin.v2.auditLogs.quickPick.ERRAND_RIDER_QUALIFY' },
  { value: 'ERRAND_PROFILE_VIEW', labelKey: 'admin.v2.auditLogs.quickPick.ERRAND_PROFILE_VIEW' },
  { value: 'ERRAND_SLA_TASK_CLOSE', labelKey: 'admin.v2.auditLogs.quickPick.ERRAND_SLA_TASK_CLOSE' },
  { value: 'ERRAND_RISK_APPEAL_RESOLVE', labelKey: 'admin.v2.auditLogs.quickPick.ERRAND_RISK_APPEAL_RESOLVE' },
  { value: 'FORCE_REFUND', labelKey: 'admin.v2.auditLogs.quickPick.FORCE_REFUND' },
  { value: 'RULE_ARBITRATION', labelKey: 'admin.v2.auditLogs.quickPick.RULE_ARBITRATION' },
  { value: 'PUBLISH', labelKey: 'admin.v2.auditLogs.quickPick.PUBLISH' },
  { value: 'ROLLBACK', labelKey: 'admin.v2.auditLogs.quickPick.ROLLBACK' },
  { value: 'BAN_ACCOUNT', labelKey: 'admin.v2.auditLogs.quickPick.BAN_ACCOUNT' },
  { value: 'FORUM_SETTING_UPDATE', labelKey: 'admin.v2.auditLogs.quickPick.FORUM_SETTING_UPDATE' },
]
const actionQuickPick = ref('')
function onActionQuickPick(value: string): void {
  actionFilter.value = value
}
const timeFrom = ref('')
const timeTo = ref('')
/** 结论筛选：取值域直接来自契约（APPLIED/DENIED/UNKNOWN），空字符串=不筛这个维度。 */
const stateFilter = ref<'' | AuditStateFilter>('')
/**
 * 文案按值域逐格挂：`Record<AuditStateFilter, string>` 会强制每一格都有说法，
 * 契约加一格而这里没补文案就在 `check:ts` 阶段红，而不是到页面上变成一个没有标签的裸值。
 */
const AUDIT_STATE_FILTER_LABELS: Record<AuditStateFilter, string> = {
  APPLIED: t('admin.v2.auditLogs.outcomeAppliedOption'),
  DENIED: t('admin.v2.auditLogs.outcomeDeniedOption'),
  UNKNOWN: t('admin.v2.auditLogs.outcomeUnknownOption'),
}
const AUDIT_STATE_FILTERS: ReadonlyArray<{ value: AuditStateFilter; label: string }> =
  AUDIT_FILTER_STATE_DOMAIN.map((value) => ({ value, label: AUDIT_STATE_FILTER_LABELS[value] }))

/** 形状不对当场标红：守卫只在提交时弹提示，敲错的人得等到点了「查询」才知道。 */
const actorBad = computed(() => {
  const value = actorId.value.trim()
  return value !== '' && !isUuidV7(value)
})

/** 选项 = 本次已加载结果里出现过的操作人。不额外打接口：这不改变"缺省=看自己"的语义，
 *  只是把已经翻到过的人摊开供选，仍是「可选项」，不冒充全站用户目录。 */
const actorOptions = computed(() => {
  const seen = new Map<string, string>()
  for (const row of list.loaded.value) {
    const id = String((row as AuditRow).actorId ?? '')
    if (id === '' || seen.has(id)) continue
    seen.set(id, `${actorRoleText((row as AuditRow).actorRole)} · ${id}`)
  }
  return [...seen].map(([id, label]) => ({ id, label }))
})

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
    return t('admin.v2.auditLogs.actorIdFormat')
  }
  for (const value of [timeFrom.value.trim(), timeTo.value.trim()]) {
    if (value !== '' && !isRfc3339(value)) {
      return t('admin.v2.auditLogs.timeWindowFormat')
    }
  }
  return undefined
}

/**
 * 上一次「查询」实际生效的筛选快照。自由文本条件（动作码/时间窗/操作人）只随「查询」生效，
 * 而 loadMore 是发请求那一刻才读 filter()——不拦的话，敲了字还没点查询就去点「加载更多」，
 * 新条件会拼着旧游标发出去，两种条件的行混进同一条翻页链。
 */
const queriedFilters = ref({ actorId: '', action: '', from: '', to: '', state: '' as '' | AuditStateFilter })

async function runQuery(): Promise<void> {
  const warning = queryGuard()
  if (warning !== undefined) {
    ElMessage.warning(warning)
    return
  }
  queriedFilters.value = {
    actorId: actorId.value.trim(),
    action: actionFilter.value.trim(),
    from: timeFrom.value.trim(),
    to: timeTo.value.trim(),
    state: stateFilter.value,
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

/*
 * 自由文本条件已偏离上次查询 ⇒ 作废游标：nextCursor/hasMore 清掉，「加载更多」按钮随之
 * 消失，直到重新点「查询」用新条件建立新翻页链。stateFilter 不在此列（上面已自动重查，
 * 重查会同步刷新快照，这里比对不到漂移）。
 */
watch([actionFilter, timeFrom, timeTo, actorId], () => {
  const drifted = actionFilter.value.trim() !== queriedFilters.value.action
    || timeFrom.value.trim() !== queriedFilters.value.from
    || timeTo.value.trim() !== queriedFilters.value.to
    || actorId.value.trim() !== queriedFilters.value.actorId
  if (!drifted) return
  list.nextCursor.value = null
  list.hasMore.value = false
})

// keep-alive（2026-10-24）下 onMounted 只跑一次：用户档案页第二次带 ?actorId= 跳进来时
// 挂载钩子不会再执行——深链改由路由 watcher 承接（形状仍先过 isUuidV7，非法不预填）。
watch(() => route?.query?.actorId, () => {
  const deepActor = route?.query?.actorId
  const value = Array.isArray(deepActor) ? deepActor[0] : deepActor
  if (typeof value === 'string' && isUuidV7(value) && value !== actorId.value) {
    actorId.value = value
    void runQuery()
  }
})

function asRow(row: unknown): AuditRow {
  return row as AuditRow
}

function shortId(value: string | undefined): string {
  return value ? `${value.slice(0, 8)}…${value.slice(-4)}` : '—'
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
  exportFocus.remember()
  exportVisible.value = true
}

function prepareExport(): { ok: true; body: Schemas['ExportCreateRequest'] } | { ok: false; warning: string } {
  const columns = exportForm.value.columns
    .split(',')
    .map((item) => item.trim())
    .filter((item) => item !== '')
  if (columns.length === 0) {
    return { ok: false as const, warning: t('admin.v2.auditLogs.columnsRequired') }
  }
  const from = exportForm.value.from.trim()
  const to = exportForm.value.to.trim()
  for (const value of [from, to]) {
    if (value !== '' && !isRfc3339(value)) {
      return { ok: false as const, warning: t('admin.v2.auditLogs.timeWindowFormat') }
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
    jobFocus.remember()
    jobVisible.value = true
    ElMessage.success(t('admin.v2.auditLogs.exportAccepted', { state: exportStateText(result.state) }))
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    exportBusy.value = false
  }
}

/**
 * 取件（GET /api/v2/admin/exports/{jobId}）：幂等重取任务并重签短时效地址。
 * 拿到 downloadUrl 就直接打开下载；没有（未完成）则提示等待；后端 404/403 原样转述。
 */
const pickUpBusy = ref(false)
async function pickUp() {
  const current = job.value
  if (!current?.jobId || pickUpBusy.value) return
  pickUpBusy.value = true
  try {
    const refreshed = await getExport(current.jobId)
    job.value = refreshed
    if (refreshed.downloadUrl) {
      window.open(refreshed.downloadUrl, '_blank', 'noopener')
    } else {
      ElMessage.info(t('admin.v2.auditLogs.downloadUnavailable'))
    }
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    pickUpBusy.value = false
  }
}

const exportState = computed(() => exportStateText(job.value?.state))

defineExpose({
  list,
  actorId,
  actorBad,
  actorOptions,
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
  // 深链（2026-10-24）：用户档案/私信治理页带 ?actorId= 跳进来时预填操作者并按它查询——
  // "这个人干了什么"从档案一步可达。非法形状不预填（queryGuard 会拦，直接别把它塞进输入框）。
  const deepActor = route?.query?.actorId
  const value = Array.isArray(deepActor) ? deepActor[0] : deepActor
  if (typeof value === 'string' && isUuidV7(value)) actorId.value = value
  void list.reload()
})
</script>

<style scoped>
/* 聚焦时 EP 自己的主色环也会画在这层，必须一起压掉：非法值在前台时红框要比"你在这"更优先 */
.v2-audit__actor--bad :deep(.el-select__wrapper),
.v2-audit__actor--bad :deep(.el-select__wrapper.is-focused) {
  box-shadow: inset 0 0 0 1px var(--el-color-danger) !important;
}
.v2-audit__actor--bad :deep(.el-select__placeholder) {
  color: var(--feige-danger-text);
}
.v2-audit__bar {
  display: flex;
  align-items: center;
  gap: 12px;
  /* 701px 实测：标题 + 4 个定宽筛选 + 2 个按钮共 6 项挤在一行，两个按钮右缘跑到 715 / 854。
     允许换行即可——定宽控件各自占行，不会再把按钮推出视口。 */
  flex-wrap: wrap;
  row-gap: 8px;
}
.v2-audit__title {
  font-weight: 600;
  flex: none;
}
.v2-audit__actor {
  /* 操作人显示完整 UUID：短 ID 在筛选框里不可辨，两个同前缀的人等于没区分 */
  width: 320px;
  max-width: 100%;
}
.v2-audit__action-pick {
  width: 180px;
  max-width: 100%;
}
.v2-audit__action {
  width: 220px;
  max-width: 100%;
}
.v2-audit__time {
  width: 230px;
  max-width: 100%;
}
.v2-audit__state {
  width: 220px;
  max-width: 100%;
}
.v2-audit__resource {
  width: 200px;
  max-width: 100%;
}
/* 窄屏：定宽控件改成"弹性 160px 起"，410px 内容宽可以两列并排，工具条不至于堆成 5 行高 */
@media (max-width: 1200px) {
  .v2-audit__actor,
  .v2-audit__action-pick,
  .v2-audit__action,
  .v2-audit__time,
  .v2-audit__state,
  .v2-audit__resource {
    flex: 1 1 160px;
    width: auto;
    min-width: 0;
  }
}
.v2-audit__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
/* 修饰类必须排在基类之后：两边都是单类选择器，同分时后写的规则胜，写反了这条琥珀色永远不会生效。 */
.v2-audit__note--warn {
  color: var(--feige-warning-text);
}
/* 两行堆叠字段：类型/短 ID、IP/trace，给窄列留出可读的第二行。 */
.v2-audit__stack {
  display: flex;
  flex-direction: column;
  line-height: 1.35;
}
.v2-audit__stack-sub {
  color: var(--feige-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 动作常量词按字符断行，两行内露出完整值；比单行省略更适合审计复核。 */
.v2-audit__code {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 11px;
  line-height: 1.35;
  word-break: break-all;
}
/* 理由给两行：常见「举报成立，内容下架」这类短句两行内能读完。 */
.v2-audit__reason {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  line-height: 1.4;
}
.v2-audit__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-audit__phase--error {
  color: var(--feige-danger-text);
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
  color: var(--feige-text-secondary);
  font-size: 13px;
}
</style>
