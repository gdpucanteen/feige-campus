import { computed, onScopeDispose, ref } from 'vue'
import { ElMessage } from 'element-plus'
import i18n from '@feige/i18n'
import { createExport, getExport, listExports } from '../../api/admin'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ExportJob = Schemas['ExportJob']
type ExportResource = Schemas['ExportCreateRequest']['resource']

/** composable 无组件上下文，走 @feige/i18n 全局单例（运行时与 app.use 是同一实例）。 */
const t = (key: string, named?: Record<string, unknown>): string =>
  (i18n.global.t as (key: string, named?: Record<string, unknown>) => string)(key, named)

/**
 * 各导出资源必须登记的脱敏列（PII 门禁静态校验）。
 *
 * 服务端 createExportJob 预扫实际 masked 字段，要求客户端登记列是其超集：
 *  - user：phone（手机号 HMAC 列）被脱敏，必须登记；
 *  - order / ledger：投影列无 PII，但 columns 必填非空，这里登记实际业务列即可。
 */
const MASKED_COLUMNS: Record<ExportResource, string[]> = {
  CONTENTS: ['title', 'authorId'],
  USERS: ['nickname', 'phone', 'role', 'verification'],
  ORDERS: ['bizType', 'amountMinor', 'currency', 'buyerUserId', 'sellerUserId', 'riderUserId'],
  PAYMENTS: ['bizType', 'amountMinor', 'channel', 'payerUserId', 'outTradeNo'],
  LEDGER: ['businessEventId', 'direction', 'amountMinor', 'currency', 'balanceAfter', 'sourceType', 'sourceId'],
  VERIFICATIONS: ['accountId', 'type', 'student_number_digest', 'student_number_hmac'],
  RATINGS: ['score', 'content'],
  FEEDBACK: ['contact_ciphertext', 'state'],
  AUDIT_LOGS: ['action', 'actorId', 'actorRole', 'targetType', 'targetId'],
  WITHDRAWALS: ['withdrawalId', 'accountId', 'amountMinor', 'currency', 'state'],
  OPERATIONAL_REPORTS: ['period', 'metric', 'value', 'tenantId'],
}

const POLL_INTERVAL_MS = 3000
const MAX_POLLS = 40 // 3s * 40 = 2 分钟

/**
 * 业务页「导出 Excel」共享逻辑：提交全量异步任务 → 自动轮询 → 完成通知 → 自动下载。
 *
 * 对标美团商家后台/飞书导出：点一次按钮，后台跑完自动提示并给文件，不要求管理员反复点「取件」。
 * 产物格式固定 XLSX（服务端 AdminExportJobWorker 按 format 分流 OOXML 写出）。
 */
export function useExportJob() {
  const busy = ref(false)
  const current = ref<ExportJob | null>(null)
  const records = ref<ExportJob[]>([])
  const timer = ref<ReturnType<typeof setInterval> | null>(null)

  const stateText = computed(() => current.value?.state ?? '')

  function stopPolling() {
    if (timer.value !== null) {
      clearInterval(timer.value)
      timer.value = null
    }
  }

  // 组件卸载即停表：导航走后不再空转轮询，也不在别的页面弹出下载窗口。
  // failSilently：本 composable 也允许在无作用域的上下文里被调用（如纯单测）。
  onScopeDispose(stopPolling, true)

  function onTerminal(job: ExportJob) {
    stopPolling()
    current.value = job
    if (job.state === 'SUCCEEDED') {
      ElMessage.success(t('admin.v2.export.completed', { n: job.rowCount ?? 0 }))
      if (job.downloadUrl) {
        window.open(job.downloadUrl, '_blank', 'noopener')
      }
      void refreshRecords()
    } else if (job.state === 'FAILED') {
      ElMessage.error(t('admin.v2.export.failed', { reason: job.failureReason ?? t('admin.v2.export.failureUnknown') }))
    } else if (job.state === 'EXPIRED') {
      ElMessage.warning(t('admin.v2.export.expired'))
    } else {
      // 到达轮询上限仍未终态：明确告知任务还在后台，不再静默放弃。
      ElMessage.warning(t('admin.v2.export.stillRunning'))
    }
  }

  function startPolling(jobId: string) {
    stopPolling()
    let polls = 0
    timer.value = setInterval(() => {
      polls += 1
      // 上限判定放在 tick 开头：即使 getExport 持续失败（网络断、任务被清、429），
      // 轮询也会在上限处停下 —— 原实现把上限检查放在成功分支里，持续失败时 interval 永不停止。
      if (polls > MAX_POLLS) {
        stopPolling()
        ElMessage.warning(t('admin.v2.export.stillRunning'))
        return
      }
      getExport(jobId)
        .then((refreshed) => {
          current.value = refreshed
          if (['SUCCEEDED', 'FAILED', 'EXPIRED'].includes(refreshed.state)) {
            onTerminal(refreshed)
          }
        })
        .catch(() => {
          // 轮询瞬时失败不打断；连续失败同样受 polls > MAX_POLLS 上限约束，不会无限轮询。
        })
    }, POLL_INTERVAL_MS)
  }

  /** 发起一次全量 Excel 导出。resource 由业务页固定（订单/流水/用户）。 */
  async function start(resource: ExportResource): Promise<void> {
    if (busy.value) return
    busy.value = true
    try {
      const job = await createExport({
        resource,
        format: 'XLSX',
        columns: MASKED_COLUMNS[resource],
        piiMode: 'MASKED',
      })
      current.value = job
      ElMessage.success(t('admin.v2.export.accepted'))
      startPolling(job.jobId)
    } catch (cause) {
      ElMessage.error(cause instanceof Error ? cause.message : t('admin.v2.export.startFailed'))
    } finally {
      busy.value = false
    }
  }

  /** 刷新导出记录列表（业务页内嵌「导出记录」抽屉用）。 */
  async function refreshRecords(): Promise<void> {
    try {
      records.value = await listExports()
    } catch {
      // 刷新失败保留当前列表：把失败清空成“暂无导出记录”是把失败伪装成事实。
      ElMessage.warning(t('admin.v2.export.recordsRefreshFailed'))
    }
  }

  /** 记录区里点「下载」：单条重签后直接打开。 */
  async function pickUp(jobId: string): Promise<void> {
    try {
      const refreshed = await getExport(jobId)
      if (refreshed.downloadUrl) {
        window.open(refreshed.downloadUrl, '_blank', 'noopener')
      } else {
        ElMessage.info(t('admin.v2.export.pickupNotReady'))
      }
    } catch (cause) {
      ElMessage.error(cause instanceof Error ? cause.message : t('admin.v2.export.pickupFailed'))
    }
  }

  return { busy, current, records, stateText, start, refreshRecords, pickUp }
}
