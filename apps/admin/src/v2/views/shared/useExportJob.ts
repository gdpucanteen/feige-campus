import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { createExport, getExport, listExports } from '../../api/admin'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ExportJob = Schemas['ExportJob']
type ExportResource = Schemas['ExportCreateRequest']['resource']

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

  function onTerminal(job: ExportJob) {
    stopPolling()
    current.value = job
    if (job.state === 'SUCCEEDED') {
      ElMessage.success(`导出完成，共 ${job.rowCount ?? 0} 行，正在下载…`)
      if (job.downloadUrl) {
        window.open(job.downloadUrl, '_blank', 'noopener')
      }
      void refreshRecords()
    } else if (job.state === 'FAILED') {
      ElMessage.error(`导出失败：${job.failureReason ?? '未知原因'}`)
    } else if (job.state === 'EXPIRED') {
      ElMessage.warning('导出产物已过期，请重新发起')
    }
  }

  function startPolling(jobId: string) {
    stopPolling()
    let polls = 0
    timer.value = setInterval(() => {
      polls += 1
      getExport(jobId)
        .then((refreshed) => {
          current.value = refreshed
          if (['SUCCEEDED', 'FAILED', 'EXPIRED'].includes(refreshed.state) || polls >= MAX_POLLS) {
            onTerminal(refreshed)
          }
        })
        .catch(() => {
          // 轮询瞬时失败不打断：到 MAX_POLLS 自然停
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
      ElMessage.success('导出任务已受理，后台生成中…')
      startPolling(job.jobId)
    } catch (cause) {
      ElMessage.error(cause instanceof Error ? cause.message : '导出发起失败')
    } finally {
      busy.value = false
    }
  }

  /** 刷新导出记录列表（业务页内嵌「导出记录」抽屉用）。 */
  async function refreshRecords(): Promise<void> {
    try {
      records.value = await listExports()
    } catch {
      records.value = []
    }
  }

  /** 记录区里点「下载」：单条重签后直接打开。 */
  async function pickUp(jobId: string): Promise<void> {
    try {
      const refreshed = await getExport(jobId)
      if (refreshed.downloadUrl) {
        window.open(refreshed.downloadUrl, '_blank', 'noopener')
      } else {
        ElMessage.info('任务尚未完成或产物已过期')
      }
    } catch (cause) {
      ElMessage.error(cause instanceof Error ? cause.message : '取件失败')
    }
  }

  return { busy, current, records, stateText, start, refreshRecords, pickUp }
}
