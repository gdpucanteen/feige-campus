/**
 * 仲裁工作台的逻辑层（2026-11-28）：队列页签、案件全貌、举证签出、聊天记录、裁决与执行。
 *
 * 抽成 composable 而不是堆在 .vue 里：这里的每一步都是"会不会判错钱"的流程，
 * 必须能脱离模板单测——尤其是"什么时候要审批单与动态码"这条分级口径，
 * 它与服务端 AdminOrderActions 是同一个答案，两边各说一套就会出现"页面让点、服务端 409"。
 *
 * 不做的事：不在这里决定案件能不能退（那由服务端的到账期闸与取货线闸终审），
 * 页面只把服务端已经下发的事实摆到运营眼前，让不该点的按钮在点之前就置灰。
 */
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { components } from '@api-schema'
import {
  actOnOrder,
  createApproval,
  getAdminMediaAuditUrl,
  getAdminOrderDetail,
  listApprovals,
  listSecondhandDisputes,
  listOrderConversation,
  ruleSecondhandDispute,
  type AdminApproval,
  type ArbitrationRuling,
  type DisputeQueueItem,
} from '@/v2/api/admin'
import { V2ApiError } from '@/v2/api/client'
import { describeActionFailure } from '@/v2/views/shared/errors'
import {
  isUuidV7,
  rulingMovesFunds,
  type ArbitrationCaseState,
} from '@/v2/views/shared/format'
import { useCursorList } from '@/v2/views/shared/useCursorList'
import { usePermissions } from '@/v2/shared/permissions'

type Schemas = components['schemas']
export type AdminOrderDetail = Schemas['AdminOrderDetail']
export type ArbitrationCaseView = Schemas['AdminArbitrationCase']
export type ArbitrationEvidenceView = Schemas['AdminArbitrationEvidence']
export type AdminOrderConversationView = Schemas['AdminOrderConversationView']
export type AdminOrderMove = Schemas['AdminOrderMove']

/** 审批中心的两个仲裁动作码（契约 AdminApprovalAction）：裁决与执行各要一张审批单。 */
export type ArbitrationApprovalAction = 'ARBITRATION_RULE' | 'ARBITRATION_EXECUTE'

/** 元 → 分：金额输入框收的是"元"的字符串，换算必须走整数运算，不过浮点。 */
export function yuanTextToMinor(text: string): number | null {
  const raw = text.trim()
  if (!/^\d+(\.\d{1,2})?$/.test(raw)) return null
  const [whole, fraction = ''] = raw.split('.')
  const minor = Number(whole) * 100 + Number(fraction.padEnd(2, '0'))
  return Number.isSafeInteger(minor) && minor > 0 ? minor : null
}

/**
 * 裁决这一步要不要审批单：只有退款两类（与服务端 AdminOrderActions 同一答案——
 * movesFunds 对 RULE_ARBITRATION 只看 requiresRefund）。"放款给卖家"的裁决本身不动钱，
 * 钱是在**执行**那一步才移动的：裁决不要审批单，执行才要。页面若在这里多要一张，
 * 就会出现"页面不让点、服务端其实不需要"的对不上。
 */
export function rulingNeedsApprovalToRule(ruling: string | undefined | null): boolean {
  return ruling === 'REFUND_FULL' || ruling === 'REFUND_PARTIAL'
}

export function useDisputeWorkbench() {
  const { t } = useI18n()
  const { has: hasPermission } = usePermissions()

  // ------------------------------------------------------------------ 队列与页签

  const tab = ref<ArbitrationCaseState>('FILED')
  const keyword = ref('')

  const list = useCursorList<DisputeQueueItem, { state: ArbitrationCaseState; keyword: string }>({
    // 关键词只筛已加载行：队列接口没有关键词参数（契约未声明），不把未登记的参数发给服务端。
    fetchPage: (query) => listSecondhandDisputes({
      state: query.state,
      ...(query.cursor ? { cursor: query.cursor } : {}),
      limit: query.limit,
    }, { skipCache: true }),
    filter: () => ({ state: tab.value, keyword: keyword.value.trim().toLowerCase() }),
    local: (row, filter) => filter.keyword === '' || [row.orderNo, row.claim, row.caseId, row.buyerId, row.sellerId]
      .some((value) => (value ?? '').toLowerCase().includes(filter.keyword)),
    localLabel: t('admin.v2.secondhandDisputes.localFilterLabel'),
  })

  // ------------------------------------------------------------------ 选中案件与全貌

  const selected = ref<DisputeQueueItem | null>(null)
  const detail = ref<AdminOrderDetail | null>(null)
  const detailPhase = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
  const detailError = ref('')
  /** 请求代次：快速连点两件案件时，慢回来的旧详情不得覆盖当前案件（与 useCursorList 同一模式）。 */
  let detailSeq = 0
  /** 当前案件相关的媒体与会话状态，案件切换时统一失效。 */
  const evidenceUrls = ref<Record<string, string>>({})
  const evidenceFailures = ref<Record<string, 'reference' | 'sign'>>({})
  const conversation = ref<AdminOrderConversationView | null>(null)
  const conversationPhase = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
  const conversationError = ref('')
  const conversationReason = ref('')
  let conversationSeq = 0

  /** 当前选中的那件案件在订单详情里的案卷（含举证）；订单详情还没到或案件不在其中时为 null。 */
  const selectedCase = computed<ArbitrationCaseView | null>(() => {
    const caseId = selected.value?.caseId
    if (!caseId || !detail.value) return null
    return detail.value.arbitrations?.find((item) => item.caseId === caseId) ?? null
  })

  async function select(item: DisputeQueueItem | null): Promise<void> {
    selected.value = item
    ++conversationSeq
    conversation.value = null
    conversationPhase.value = 'idle'
    conversationError.value = ''
    conversationReason.value = ''
    resetRulingForm()
    const seq = ++detailSeq
    detail.value = null
    detailError.value = ''
    evidenceUrls.value = {}
    evidenceFailures.value = {}
    if (!item) {
      detailPhase.value = 'idle'
      return
    }
    detailPhase.value = 'loading'
    try {
      const loaded = await getAdminOrderDetail(item.orderId, { skipCache: true })
      if (seq !== detailSeq) return
      detail.value = loaded
      detailPhase.value = 'ready'
      void signEvidence(loaded)
      // 待执行页签：一选中就把"执行"要用的审批单候选备好（裁决与执行各要一张不同的审批单）。
      if (item.state === 'RULED' && rulingMovesFunds(item.ruling)) {
        void loadApprovals('ARBITRATION_EXECUTE')
      }
    } catch (cause) {
      if (seq !== detailSeq) return
      detailError.value = describeActionFailure(cause)
      detailPhase.value = 'error'
    }
  }

  // ------------------------------------------------------------------ 举证签出

  /**
   * 举证只下发媒体引用；图片本体走审核预览签发（每次签发单独落一行审计）。
   * 没有媒体查看权限时不发请求——发了也是整批 403 再被吞掉。
   */
  const canViewMedia = computed(() => hasPermission('media.review'))
  async function signEvidence(loaded: AdminOrderDetail): Promise<void> {
    evidenceUrls.value = {}
    evidenceFailures.value = {}
    if (!canViewMedia.value) return
    const caseId = selected.value?.caseId
    const evidences = loaded.arbitrations?.find((item) => item.caseId === caseId)?.evidences ?? []
    await Promise.all(evidences.map(async (evidence) => {
      // 引用不是合法媒体 ID（契约允许"受控存储路径"）：不拿它去打签发接口，直接如实标记。
      if (!isUuidV7(evidence.fileReference)) {
        evidenceFailures.value = { ...evidenceFailures.value, [evidence.evidenceId]: 'reference' }
        return
      }
      try {
        const signed = await getAdminMediaAuditUrl(evidence.fileReference, { skipCache: true })
        // 详情已换成别的案件：迟到的签名地址不写入（它会挂到别人的举证位上）。
        if (detail.value !== loaded) return
        evidenceUrls.value = { ...evidenceUrls.value, [evidence.evidenceId]: signed.url }
      } catch {
        if (detail.value !== loaded) return
        evidenceFailures.value = { ...evidenceFailures.value, [evidence.evidenceId]: 'sign' }
      }
    }))
  }

  // ------------------------------------------------------------------ 聊天记录

  /** 查看双方私信：理由必填（2~512 字），一次查看落一行操作审计——理由闸先于任何请求。 */
  async function openConversation(): Promise<void> {
    const item = selected.value
    if (!item || conversationPhase.value === 'loading') return
    let reason: string
    try {
      const result = await ElMessageBox.prompt(
        t('admin.v2.secondhandDisputes.conversationGateNote'),
        t('admin.v2.secondhandDisputes.viewConversation'),
        {
          confirmButtonText: t('admin.v2.common.confirm'),
          cancelButtonText: t('admin.v2.common.cancel'),
          inputPlaceholder: t('admin.v2.secondhandDisputes.conversationReasonPlaceholder'),
          inputValidator: (value: string | undefined) => {
            const length = (value ?? '').trim().length
            return (length >= 2 && length <= 512) || t('admin.v2.secondhandDisputes.conversationReasonInvalid')
          },
        },
      )
      reason = String(result.value ?? '').trim()
    } catch {
      return // 取消理由输入：不看就不发请求
    }
    const seq = ++conversationSeq
    conversationReason.value = reason
    conversationPhase.value = 'loading'
    try {
      const loaded = await listOrderConversation(item.orderId, reason, { skipCache: true })
      if (seq !== conversationSeq) return
      conversation.value = loaded
      conversationPhase.value = 'ready'
    } catch (cause) {
      if (seq !== conversationSeq) return
      conversationError.value = describeActionFailure(cause)
      conversationPhase.value = 'error'
    }
  }

  async function loadOlderConversation(): Promise<void> {
    const item = selected.value
    const current = conversation.value
    const cursor = current?.nextCursor
    if (!item || !current?.hasMore || !cursor || conversationPhase.value === 'loading') return
    const seq = ++conversationSeq
    conversationPhase.value = 'loading'
    conversationError.value = ''
    try {
      const loaded = await listOrderConversation(item.orderId, conversationReason.value,
        { skipCache: true }, cursor)
      if (seq !== conversationSeq) return
      const seen = new Set(current.messages.map((message) => message.id))
      conversation.value = {
        ...loaded,
        messages: [...loaded.messages.filter((message) => !seen.has(message.id)), ...current.messages],
      }
      conversationPhase.value = 'ready'
    } catch (cause) {
      if (seq !== conversationSeq) return
      conversationError.value = describeActionFailure(cause)
      conversationPhase.value = 'error'
    }
  }

  // ------------------------------------------------------------------ 审批单

  const approvals = ref<AdminApproval[]>([])
  const approvalsLoading = ref(false)
  const requestingApproval = ref(false)
  let approvalsSeq = 0

  /** 本单 + 本动作 + 已通过复核的审批单：下拉里只出现服务端确认可用的。 */
  async function loadApprovals(action: ArbitrationApprovalAction): Promise<void> {
    const orderId = selected.value?.orderId
    if (!orderId) return
    const seq = ++approvalsSeq
    approvalsLoading.value = true
    approvals.value = []
    try {
      const page = await listApprovals({ state: 'APPROVED', action, targetId: orderId, limit: 100 })
      if (seq !== approvalsSeq) return
      approvals.value = page.items
    } catch {
      // 候选列表只是便利：拉不到时按"没有可用审批单"呈现，服务端仍会逐格校验。
      if (seq === approvalsSeq) approvals.value = []
    } finally {
      if (seq === approvalsSeq) approvalsLoading.value = false
    }
  }

  /**
   * 就地发起审批单：运营不必离开工作台去审批中心填同一张单。
   * 四眼原则在服务端——申请人不能复核自己的单，所以提交后这里仍是"等待复核"。
   */
  async function requestApproval(action: ArbitrationApprovalAction, amountMinor?: number): Promise<boolean> {
    const item = selected.value
    if (!item || requestingApproval.value) return false
    let reason: string
    try {
      const result = await ElMessageBox.prompt(
        t('admin.v2.secondhandDisputes.approvalRequestNote'),
        t('admin.v2.secondhandDisputes.approvalCreate'),
        {
          confirmButtonText: t('admin.v2.common.confirm'),
          cancelButtonText: t('admin.v2.common.cancel'),
          inputPlaceholder: t('admin.v2.secondhandDisputes.approvalReasonPlaceholder'),
          inputValidator: (value: string | undefined) => {
            const length = (value ?? '').trim().length
            return (length >= 2 && length <= 500) || t('admin.v2.secondhandDisputes.reasonTooLong')
          },
        },
      )
      reason = String(result.value ?? '').trim()
    } catch {
      return false
    }
    requestingApproval.value = true
    try {
      await createApproval({
        action,
        targetType: 'SECONDHAND_ORDER',
        targetId: item.orderId,
        // 金额与币种必须成对出现；不涉及资金的执行（继续履行/驳回/调解）不带金额。
        ...(amountMinor !== undefined ? { amountMinor, currency: item.currency } : {}),
        reason,
      })
      ElMessage.success(t('admin.v2.secondhandDisputes.approvalRequested'))
      return true
    } catch (cause) {
      ElMessage.error(describeActionFailure(cause))
      return false
    } finally {
      requestingApproval.value = false
    }
  }

  // ------------------------------------------------------------------ 裁决与执行

  const ruling = ref<ArbitrationRuling | ''>('')
  const refundAmountText = ref('')
  const reason = ref('')
  const approvalId = ref('')
  const otpCode = ref('')
  const submitting = ref(false)

  function resetRulingForm(): void {
    ruling.value = ''
    refundAmountText.value = ''
    reason.value = ''
    approvalId.value = ''
    otpCode.value = ''
    approvals.value = []
  }

  // 裁决结论一变就按"退款才要审批单"换候选（裁决要 ARBITRATION_RULE 的单）；
  // 页签切换不走 watch：它由 changeTab 显式处理，避免与 select/reload 竞争出双重请求。
  watch(ruling, () => {
    approvalId.value = ''
    otpCode.value = ''
    if (tab.value !== 'FILED' || !rulingNeedsApprovalToRule(ruling.value)) {
      approvalsSeq += 1
      approvals.value = []
      approvalsLoading.value = false
      return
    }
    void loadApprovals('ARBITRATION_RULE')
  })

  /** 用户点页签：换一份队列（清空选中、重取）。同一页签重复点击不重复请求。 */
  function changeTab(next: ArbitrationCaseState): void {
    if (tab.value === next) return
    tab.value = next
    void select(null)
    void list.reload()
  }

  /** 部分退款金额（分）；没填或填得不合法时为 null。 */
  const refundAmountMinor = computed<number | null>(() => yuanTextToMinor(refundAmountText.value))

  /** 资金态：钱还在平台担保户时退款随时可判；已放款则只看到账期。 */
  const refundWindowOpen = computed(() => {
    const item = selected.value
    if (!item) return false
    if (!item.escrowReleased) return true
    const until = item.payoutHoldUntil
    return until !== undefined && until !== null && Date.parse(until) > Date.now()
  })

  /** 裁决前就能看出来的两类"点了必被拒"：期外不能判退款、已取货时全额不能超过可退上限。 */
  const rulingBlocked = (choice: ArbitrationRuling): string => {
    const item = selected.value
    if (!item) return ''
    if (choice !== 'CONTINUE_PERFORMANCE' && choice !== 'MEDIATED' && choice !== 'DISMISS_CLAIM'
      && !refundWindowOpen.value) {
      return 'outsideArrivalWindow'
    }
    return ''
  }

  const refundAmountInvalid = computed(() => {
    if (ruling.value !== 'REFUND_PARTIAL') return false
    const minor = refundAmountMinor.value
    if (minor === null) return refundAmountText.value.trim() !== ''
    // 上限缺席（旧单没下发这一格）时不本地拦：服务端仍按同一上限终审，别让页面挡住合法提交
    const ceiling = selected.value?.refundableCeilingMinor
    return ceiling !== undefined && minor > ceiling
  })

  /** 提交裁决前本地把住的入参：返回第一条不满足的校验文案键，'' = 可以提交。 */
  const rulingFormProblem = computed(() => {
    if (!selected.value || !ruling.value) return 'pickRuling'
    const blocked = rulingBlocked(ruling.value)
    if (blocked) return blocked
    if (ruling.value === 'REFUND_PARTIAL' && refundAmountMinor.value === null) return 'refundAmountRequired'
    if (refundAmountInvalid.value) return 'refundAmountInvalid'
    if (reason.value.trim().length < 4) return 'reasonRequired'
    if (rulingNeedsApprovalToRule(ruling.value)) {
      if (approvalId.value.trim() === '') return 'approvalRequired'
      if (otpCode.value.trim() === '') return 'otpRequired'
    }
    return ''
  })

  async function submitRuling(): Promise<void> {
    const item = selected.value
    const choice = ruling.value
    if (!item || !choice || submitting.value || rulingFormProblem.value) return
    const partial = choice === 'REFUND_PARTIAL'
    submitting.value = true
    try {
      await ruleSecondhandDispute(item.orderId, {
        ruling: choice,
        // 只有部分退款由管理员给金额；全额退款的金额由服务端取当前可退上限，请求体不得自带。
        ...(partial ? { refundAmountMinor: refundAmountMinor.value ?? 0, currency: item.currency } : {}),
        ...(rulingNeedsApprovalToRule(choice) ? { approvalId: approvalId.value.trim() } : {}),
        reason: reason.value.trim(),
      }, otpCode.value.trim())
      ElMessage.success(t('admin.v2.secondhandDisputes.rulingSuccess'))
      resetRulingForm()
      // 裁决后案件转入"待执行"：切页签 → 按新页签重取一次 → 就地保持选中，
      // 运营可以马上执行，不用回列表里再找。只 reload 一次（页签切换不另发请求）。
      tab.value = 'RULED'
      await list.reload()
      const next = list.loaded.value.find((row) => row.caseId === item.caseId)
        ?? { ...item, state: 'RULED' as const, ruling: choice }
      await select(next)
    } catch (cause) {
      if (cause instanceof V2ApiError && cause.httpStatus === 409) {
        ElMessage.warning(t('admin.v2.secondhandDisputes.staleCase'))
        await list.reload()
        return
      }
      ElMessage.error(describeActionFailure(cause))
    } finally {
      submitting.value = false
    }
  }

  /** 已裁决案件的执行：动钱的（退款/放款）要审批单与动态码，其余凭理由即可。 */
  const executeFormProblem = computed(() => {
    const item = selected.value
    if (!item || item.state !== 'RULED' || !item.ruling) return 'notRuled'
    if (reason.value.trim().length < 2) return 'executeReasonRequired'
    if (rulingMovesFunds(item.ruling)) {
      if (approvalId.value.trim() === '') return 'approvalRequired'
      if (otpCode.value.trim() === '') return 'otpRequired'
    }
    return ''
  })

  async function executeRuling(): Promise<void> {
    const item = selected.value
    if (!item?.ruling || submitting.value || executeFormProblem.value) return
    submitting.value = true
    try {
      await actOnOrder({
        orderId: item.orderId,
        bizType: 'SECONDHAND',
        action: 'EXECUTE_ARBITRATION',
        caseId: item.caseId,
        reason: reason.value.trim(),
        ...(rulingMovesFunds(item.ruling) ? { approvalId: approvalId.value.trim() } : {}),
      }, otpCode.value.trim())
      ElMessage.success(t('admin.v2.secondhandDisputes.executeSuccess'))
      resetRulingForm()
      await list.reload()
      await select(null)
    } catch (cause) {
      if (cause instanceof V2ApiError && cause.httpStatus === 409) {
        ElMessage.warning(t('admin.v2.secondhandDisputes.staleCase'))
        await list.reload()
        await select(null)
        return
      }
      ElMessage.error(describeActionFailure(cause))
    } finally {
      submitting.value = false
    }
  }

  return {
    tab,
    keyword,
    list,
    changeTab,
    selected,
    detail,
    detailPhase,
    detailError,
    selectedCase,
    canViewMedia,
    evidenceUrls,
    evidenceFailures,
    conversation,
    conversationPhase,
    conversationError,
    loadOlderConversation,
    approvals,
    approvalsLoading,
    requestingApproval,
    ruling,
    refundAmountText,
    refundAmountMinor,
    refundAmountInvalid,
    reason,
    approvalId,
    otpCode,
    submitting,
    refundWindowOpen,
    rulingBlocked,
    rulingFormProblem,
    executeFormProblem,
    select,
    openConversation,
    requestApproval,
    submitRuling,
    executeRuling,
  }
}
