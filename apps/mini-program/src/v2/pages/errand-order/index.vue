<template>
  <view class="v2-errand">
    <view v-if="state === 'loading'" class="v2-errand__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-errand__phase v2-errand__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-errand__retry" @tap="load">重试</button>
    </view>

    <view v-else class="v2-errand__body">
      <!-- 列表模式：我发布的 / 我接的；详情模式（?id=）不显示 tab -->
      <view v-if="view === 'list'" class="v2-errand__tabs">
        <text
          v-for="tab in TABS"
          :key="tab.key"
          class="v2-errand__tab"
          :class="{ 'v2-errand__tab--active': activeTab === tab.key }"
          @tap="switchTab(tab.key)"
        >{{ tab.label }}</text>
      </view>

      <!-- 骑手 tab 资格闸门：先查资格，未入驻/未通过不给看可接订单，如实给出去入驻入口 -->
      <view v-if="showGate" class="v2-errand__card">
        <text class="v2-errand__section">{{ riderGate === 'not-onboarded' ? '你还没有入驻骑手' : '骑手资格未通过' }}</text>
        <text v-for="reason in riderGateReasons" :key="reason" class="v2-errand__meta">{{ reason }}</text>
        <button class="v2-errand__primary" @tap="goRiderOnboarding">去入驻</button>
      </view>

      <template v-else-if="showCards">
        <view v-for="item in visibleOrders" :key="item.id" class="v2-errand__card">
          <text class="v2-errand__state">{{ STATE_LABELS[item.state] ?? item.state }}</text>
          <text class="v2-errand__meta">服务：{{ SERVICE_LABELS[item.serviceType ?? ''] ?? '跑腿' }} · 悬赏：{{ formatMoney(item.rewardAmountMinor, item.currency) }}</text>
          <text v-if="item.pickupLocation" class="v2-errand__meta">取件：{{ item.pickupLocation }}</text>
          <text v-if="item.dropoffLocation" class="v2-errand__meta">送件：{{ item.dropoffLocation }}</text>
          <text v-if="item.pickupCode" class="v2-errand__meta">取件码：{{ item.pickupCode }}（仅双方可见）</text>
          <text class="v2-errand__meta">创建时间：{{ formatDateTime(item.createdAt) }}</text>

          <!-- 发布者：未完成前可取消（二次确认；原因按契约枚举固定为发布者取消） -->
          <button
            v-if="roleFor() === 'PUBLISHER' && publisherCanCancel(item)"
            class="v2-errand__ghost"
            :disabled="pendingOrderId !== ''"
            @tap="handleCancel(item)"
          >{{ pendingOrderId === item.id ? '处理中…' : '取消订单' }}</button>

          <!-- 骑手：OPEN 才是可接单态（接单广场 / 我接的都一样；并发抢单由服务端 CAS 裁决） -->
          <button
            v-if="(roleFor() === 'RIDER' || activeTab === 'OPEN') && item.state === 'OPEN'"
            class="v2-errand__primary"
            :disabled="pendingOrderId !== ''"
            @tap="handleAccept(item)"
          >{{ pendingOrderId === item.id ? '处理中…' : '接单' }}</button>

          <!-- 骑手：ACCEPTED → 取件（取件码必填） -->
          <view v-if="roleFor() === 'RIDER' && item.state === 'ACCEPTED'" class="v2-errand__actions">
            <input v-model="pickupFormOf(item.id).code" class="v2-errand__input" placeholder="取件码" />
            <button class="v2-errand__primary" :disabled="pendingOrderId !== '' || !pickupFormOf(item.id).code.trim()" @tap="handlePickup(item)">
              {{ pendingOrderId === item.id ? '处理中…' : '确认取件' }}
            </button>
          </view>

          <!-- 骑手：PICKED_UP → 送达（凭证必须真实上传，拒绝手填 mediaId） -->
          <view v-if="roleFor() === 'RIDER' && item.state === 'PICKED_UP'" class="v2-errand__actions">
            <view class="v2-errand__proofs">
              <text v-for="path in proofPreviewsByOrder[item.id] ?? []" :key="path" class="v2-errand__proof">已选凭证：{{ path.split('/').pop() }}</text>
              <text v-if="(proofIdsByOrder[item.id] ?? []).length === 0" class="v2-errand__meta">至少上传 1 张送达凭证</text>
            </view>
            <button class="v2-errand__option-btn" :disabled="proofUploadingOrderId === item.id" @tap="handleChooseProof(item)">
              {{ proofUploadingOrderId === item.id ? '上传中…' : '拍照/选图上传凭证' }}
            </button>
            <button
              class="v2-errand__primary"
              :disabled="pendingOrderId !== '' || (proofIdsByOrder[item.id] ?? []).length === 0"
              @tap="handleDeliver(item)"
            >{{ pendingOrderId === item.id ? '处理中…' : '确认送达' }}</button>
          </view>

          <!-- 骑手：DELIVERED → 完成 -->
          <button
            v-if="roleFor() === 'RIDER' && item.state === 'DELIVERED'"
            class="v2-errand__primary"
            :disabled="pendingOrderId !== ''"
            @tap="handleComplete(item)"
          >{{ pendingOrderId === item.id ? '处理中…' : '完成订单' }}</button>

          <text v-if="feedbackOrderId === item.id" :class="actionOk ? 'v2-errand__ok' : 'v2-errand__error'">{{ feedback }}</text>
        </view>
      </template>

      <view v-if="showEmpty" class="v2-errand__empty">
        {{ emptyText }}
      </view>
      <view v-if="more" class="v2-errand__more" @tap="loadMore">{{ loadingMore ? '正在加载更多…' : '加载更多' }}</view>
      <view v-else-if="moreError" class="v2-errand__more v2-errand__more--error" @tap="switchTab(activeTab)">{{ moreError }} · 点击重试</view>

      <!-- 接单广场的接单结果：卡片已从广场移除，反馈落在广场级 -->
      <view v-if="squareFeedbackVisible" :class="actionOk ? 'v2-errand__ok' : 'v2-errand__error'">
        <text>{{ feedback }}</text>
      </view>

      <view v-if="view === 'detail'" class="v2-errand__more" @tap="load">刷新订单状态</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：跑腿订单（我发布的/我接的/接单广场 + 订单动作）。
 * 契约约束：
 *  - 没有"发布跑腿订单"端点：列表展示我发布/我接的单，不做发布入口；
 *  - 接单广场 = GET /errand/orders/open（本校 OPEN 待接单池，游标分页，items 复用 ErrandOrder）：
 *    任何登录用户可读，但本页复用骑手 tab 的资格闸门（未入驻先去入驻）；
 *  - 骑手 tab 先查骑手资格（/errand/riders/me/eligibility），未入驻/未通过时如实给出去入驻入口；
 *  - 送达凭证 proofMediaIds 必须来自真实上传（chooseMedia → /media 直传 → complete），不接受手填 mediaId；
 *  - 角色与动作可操作性全部来自服务端返回的订单状态（state），客户端不做本地裁决；
 *  - 抢单并发由服务端 CAS 裁决，ERRAND_ALREADY_TAKEN 等稳定码有专门文案；广场接单成功后
 *    把该单从广场移除并提示切到"我接的"查看。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { uploadMediaFile } from '../../services/api/media'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import {
  TRADE_PATHS,
  acceptErrandOrder,
  cancelErrandOrder,
  completeErrandOrder,
  deliverErrandOrder,
  getMyRiderEligibility,
  listErrandOrders,
  listOpenErrandOrders,
  pickupErrandOrder,
} from '../../services/api/trade'
import type { ErrandOrder, RiderEligibility } from '../../services/api/trade'
import { errorTextOf, formatDateTime, formatMoney, type PagePhase } from '../shared/page-utils'

type OrderCancelInput = components['schemas']['OrderCancelRequest']

const PAGE_LIMIT = 20
const RIDER_ONBOARDING_URL = '/v2/pages/rider-onboarding/index'
const PROOF_MAX_COUNT = 3

const TABS = [
  { key: 'PUBLISHER', label: '我发布的' },
  { key: 'RIDER', label: '我接的' },
  { key: 'OPEN', label: '接单广场' },
] as const
type TabKey = (typeof TABS)[number]['key']

const STATE_LABELS: Record<string, string> = {
  CREATED: '已创建',
  AWAITING_PAYMENT: '待支付',
  PAID: '已支付',
  OPEN: '待接单',
  ACCEPTED: '已接单',
  PICKED_UP: '已取件',
  DELIVERED: '已送达',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
}

const SERVICE_LABELS: Record<string, string> = {
  PICKUP_PACKAGE: '代取快递',
  DELIVER_PACKAGE: '代寄快递',
  BUY_ERRAND: '代买',
  QUEUE: '排队代办',
  OTHER: '其他跑腿',
}

const state = ref<PagePhase>('success')
const errorText = ref('')
const feedback = ref('')
const actionOk = ref(false)
const feedbackOrderId = ref('')
const pendingOrderId = ref('')

const view = ref<'list' | 'detail'>('list')
const activeTab = ref<TabKey>('PUBLISHER')
const role = ref<'PUBLISHER' | 'RIDER'>('PUBLISHER')

const publisherOrders = ref<ErrandOrder[]>([])
const riderOrders = ref<ErrandOrder[]>([])
const openOrders = ref<ErrandOrder[]>([])
const cursor = ref<string | null>(null)
const more = ref(false)
const loadingMore = ref(false)
const moreError = ref('')

// 骑手资格闸门：ok=可接单；not-onboarded=未入驻；ineligible=已入驻但资格未通过
const riderGate = ref<'unknown' | 'ok' | 'not-onboarded' | 'ineligible'>('unknown')
const riderGateReasons = ref<string[]>([])

// 详情模式（?id=）：契约没有单个跑腿订单 GET，按 id 从列表游标翻页定位
const order = ref<ErrandOrder | null>(null)

/** 每张 ACCEPTED 卡独立的取件码表单：共享单例会在多张卡之间互相串写输入。
 *  返回响应式对象（而非原语）以支持模板内 `v-model="pickupFormOf(id).code"`。 */
const pickupForms = reactive<Record<string, { code: string }>>({})
function pickupFormOf(orderId: string): { code: string } {
  if (!pickupForms[orderId]) pickupForms[orderId] = { code: '' }
  return pickupForms[orderId]
}
const proofIdsByOrder = ref<Record<string, string[]>>({})
const proofPreviewsByOrder = ref<Record<string, string[]>>({})
const proofUploadingOrderId = ref('')

const routerParams = (): Record<string, string | undefined> =>
  (Taro.getCurrentInstance?.().router?.params ?? {}) as Record<string, string | undefined>

const orderIdParam = computed(() => routerParams().id ?? '')
const roleParam = computed(() => (routerParams().role === 'RIDER' ? 'RIDER' : 'PUBLISHER'))

const visibleOrders = computed<ErrandOrder[]>(() => {
  if (view.value === 'detail') return order.value ? [order.value] : []
  if (activeTab.value === 'RIDER') return riderGate.value === 'ok' ? riderOrders.value : []
  if (activeTab.value === 'OPEN') return riderGate.value === 'ok' ? openOrders.value : []
  return publisherOrders.value
})

/** 骑手 tab 闸门卡片：未入驻/资格未通过时取代订单列表（接单广场同样受闸门约束）。 */
const showGate = computed(() =>
  view.value === 'list' && (activeTab.value === 'RIDER' || activeTab.value === 'OPEN') && riderGate.value !== 'ok')

/** 当前是否处于接单广场 tab（接单动作成功后要从广场移除该单）。 */
const squareMode = computed(() => view.value === 'list' && activeTab.value === 'OPEN')

/** 广场级反馈键：接单成功后卡片已移除，反馈不再挂在卡片上。 */
const SQUARE_FEEDBACK_KEY = '__square__'
const squareFeedbackVisible = computed(() => squareMode.value && feedbackOrderId.value === SQUARE_FEEDBACK_KEY)

/** 订单卡片可见：详情模式、发布者 tab，或骑手/广场 tab 且资格通过。 */
const showCards = computed(() => {
  if (showGate.value) return false
  if (view.value === 'detail') return true
  if (activeTab.value === 'PUBLISHER') return true
  return riderGate.value === 'ok'
})

const showEmpty = computed(() => state.value !== 'loading' && state.value !== 'error' && !showGate.value && visibleOrders.value.length === 0)

const emptyText = computed(() => {
  if (view.value === 'detail') return '订单不存在或已不在你的订单列表中'
  if (activeTab.value === 'PUBLISHER') return '暂无我发布的跑腿订单'
  if (activeTab.value === 'RIDER') return '暂无我接的跑腿订单'
  return '接单广场暂无可接订单'
})

function roleFor(): 'PUBLISHER' | 'RIDER' {
  if (view.value === 'detail') return role.value
  // 接单广场（OPEN）里的动作视角同样是骑手
  return activeTab.value === 'PUBLISHER' ? 'PUBLISHER' : 'RIDER'
}

/** 服务端状态裁决：终态与骑手已接单后发布者不可取消。 */
function publisherCanCancel(target: ErrandOrder): boolean {
  return ['CREATED', 'AWAITING_PAYMENT', 'PAID', 'OPEN'].includes(target.state)
}

function setCardFeedback(orderId: string, ok: boolean, text: string): void {
  actionOk.value = ok
  feedback.value = text
  feedbackOrderId.value = orderId
}

function replaceOrder(updated: ErrandOrder): void {
  if (order.value?.id === updated.id) order.value = updated
  for (const list of [publisherOrders, riderOrders]) {
    const index = list.value.findIndex((item) => item.id === updated.id)
    if (index >= 0) list.value.splice(index, 1, updated)
  }
}

// ---------- 骑手资格 ----------

async function ensureRiderEligibility(): Promise<void> {
  riderGate.value = 'unknown'
  riderGateReasons.value = []
  try {
    const eligibility: RiderEligibility = await getMyRiderEligibility()
    if (eligibility.eligible) {
      riderGate.value = 'ok'
    } else {
      riderGate.value = 'ineligible'
      riderGateReasons.value = eligibility.reasons ?? ['暂未通过骑手资格审核']
    }
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 404) {
      // 未入驻：/me/eligibility 404 = 还没有骑手档案
      riderGate.value = 'not-onboarded'
    } else {
      riderGate.value = 'ineligible'
      riderGateReasons.value = [errorTextOf(cause, '骑手资格查询失败')]
    }
  }
}

function goRiderOnboarding(): void {
  void Taro.navigateTo({ url: RIDER_ONBOARDING_URL })
}

// ---------- 加载 ----------

// 页面级代际守卫：PUBLISHER/RIDER/OPEN 共用同一根游标与 state，快速切 Tab 时
// 迟到的旧响应不得写入（否则会把 RIDER 的游标喂给 PUBLISHER 列表，翻页错乱）。
let listGeneration = 0

async function loadOrders(roleFilter: 'PUBLISHER' | 'RIDER', nextCursor?: string): Promise<void> {
  // 首屏加载才翻整页 loading；游标加载只挂 loadingMore，避免"加载更多"整页闪烁、丢滚动位置
  const generation = ++listGeneration
  if (!nextCursor) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  try {
    const page = await listErrandOrders({ role: roleFilter, limit: PAGE_LIMIT, ...(nextCursor ? { cursor: nextCursor } : {}) })
    if (generation !== listGeneration) return
    const target = roleFilter === 'RIDER' ? riderOrders : publisherOrders
    target.value = nextCursor ? [...target.value, ...page.items] : page.items
    cursor.value = page.nextCursor
    more.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
  } catch (cause) {
    if (generation !== listGeneration) return
    if (nextCursor) {
      // 游标加载失败：行内可重试，不把已渲染的列表整个翻成 error 态
      moreError.value = errorTextOf(cause, '加载更多失败')
    } else {
      errorText.value = errorTextOf(cause, '订单加载失败')
      state.value = 'error'
    }
  }
}

/** 接单广场：本校 OPEN 待接单池（游标分页同款装载逻辑）。 */
async function loadOpenOrders(nextCursor?: string): Promise<void> {
  const generation = ++listGeneration
  if (!nextCursor) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  try {
    const page = await listOpenErrandOrders({ limit: PAGE_LIMIT, ...(nextCursor ? { cursor: nextCursor } : {}) })
    if (generation !== listGeneration) return
    openOrders.value = nextCursor ? [...openOrders.value, ...page.items] : page.items
    cursor.value = page.nextCursor
    more.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
  } catch (cause) {
    if (generation !== listGeneration) return
    if (nextCursor) {
      moreError.value = errorTextOf(cause, '加载更多失败')
    } else {
      errorText.value = errorTextOf(cause, '接单广场加载失败')
      state.value = 'error'
    }
  }
}

function loadMore(): Promise<void> {
  if (!cursor.value || loadingMore.value) return Promise.resolve()
  loadingMore.value = true
  const filter = view.value === 'detail' ? role.value : activeTab.value
  const task = filter === 'OPEN' ? loadOpenOrders(cursor.value) : loadOrders(filter, cursor.value)
  return task.finally(() => {
    loadingMore.value = false
  })
}

/**
 * 契约没有"单个跑腿订单 GET"端点：详情按 id 从"我的订单"列表（role 过滤 + 游标翻页）定位，
 * 不发明契约外路径。
 */
async function locateOrder(id: string): Promise<ErrandOrder | null> {
  let pageCursor: string | null = null
  for (let page = 0; page < 5; page += 1) {
    const result = await listErrandOrders({ role: role.value, limit: 50, ...(pageCursor ? { cursor: pageCursor } : {}) })
    const hit = result.items.find((item) => item.id === id)
    if (hit) return hit
    if (!result.hasMore || !result.nextCursor) return null
    pageCursor = result.nextCursor
  }
  return null
}

async function loadExisting(): Promise<void> {
  if (!orderIdParam.value) {
    state.value = 'empty'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  role.value = roleParam.value
  view.value = 'detail'
  try {
    order.value = await locateOrder(orderIdParam.value)
    state.value = order.value ? 'success' : 'empty'
  } catch (cause) {
    errorText.value = errorTextOf(cause, '订单加载失败')
    state.value = 'error'
  }
}

function switchTab(tab: TabKey): Promise<void> {
  activeTab.value = tab
  view.value = 'list'
  if (tab === 'PUBLISHER') return loadOrders('PUBLISHER')
  // 骑手 tab 与接单广场共用同一道资格闸门：未入驻/未通过时停在闸门卡片，不去拉列表
  return ensureRiderEligibility().then(() => {
    if (riderGate.value !== 'ok') return Promise.resolve()
    return tab === 'OPEN' ? loadOpenOrders() : loadOrders('RIDER')
  })
}

async function load(): Promise<void> {
  feedback.value = ''
  feedbackOrderId.value = ''
  pendingOrderId.value = ''
  if (orderIdParam.value) {
    await loadExisting()
    return
  }
  view.value = 'list'
  if (activeTab.value === 'RIDER' || activeTab.value === 'OPEN') {
    await switchTab(activeTab.value)
    return
  }
  await loadOrders('PUBLISHER')
}

// ---------- 动作 ----------

async function runAction(
  target: ErrandOrder,
  action: () => Promise<ErrandOrder>,
  okText: string,
  fallbackError: string,
): Promise<void> {
  if (pendingOrderId.value !== '') return
  pendingOrderId.value = target.id
  try {
    const updated = await action()
    replaceOrder(updated)
    // 广场里接单成功：该单已不属于 OPEN 池，从广场移除并给广场级反馈
    if (squareMode.value) removeFromSquare(target.id)
    setCardFeedback(squareMode.value ? SQUARE_FEEDBACK_KEY : target.id, true, okText)
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.code === 'ERRAND_ALREADY_TAKEN') {
      setCardFeedback(target.id, false, '手慢了，该单已被其他骑手接走')
    } else if (cause instanceof V2ApiError && cause.code === 'TRADE_STATE_TRANSITION_DENIED') {
      setCardFeedback(target.id, false, '订单状态已变化，请刷新后查看最新状态')
    } else if (cause instanceof V2ApiError && cause.code === 'ERRAND_RIDER_NOT_ELIGIBLE') {
      setCardFeedback(target.id, false, '骑手资格未通过，请先完成入驻或资质提交')
    } else {
      setCardFeedback(target.id, false, errorTextOf(cause, fallbackError))
    }
  } finally {
    pendingOrderId.value = ''
  }
}

function removeFromSquare(orderId: string): void {
  openOrders.value = openOrders.value.filter((item) => item.id !== orderId)
}

/** 广场接单成功文案明确指向"我接的"；?id= 详情与"我接的"里的接单维持原文案。 */
function handleAccept(target: ErrandOrder): Promise<void> {
  return runAction(
    target,
    () => acceptErrandOrder(target.id, { skipRetry: true }),
    squareMode.value ? '接单成功，请切换到"我接的"查看进度' : '接单成功',
    '接单失败，请稍后重试',
  )
}

function handlePickup(target: ErrandOrder): Promise<void> {
  const form = pickupFormOf(target.id)
  if (!form.code.trim()) return Promise.resolve()
  return runAction(
    target,
    () => pickupErrandOrder(target.id, { pickupCode: form.code.trim() }, { skipRetry: true }),
    '取件成功',
    '取件失败，请核对取件码',
  )
}

function handleComplete(target: ErrandOrder): Promise<void> {
  return runAction(target, () => completeErrandOrder(target.id, { skipRetry: true }), '订单已完成', '完成失败，请稍后重试')
}

async function handleCancel(target: ErrandOrder): Promise<void> {
  const confirmed = await Taro.showModal({ title: '取消订单', content: '取消后悬赏金额将按平台规则退回，确定取消吗？' })
  if (!confirmed.confirm) return
  const body: OrderCancelInput = { reason: 'PUBLISHER_CANCEL' }
  await runAction(target, () => cancelErrandOrder(target.id, body, { skipRetry: true }), '订单已取消', '取消失败，请稍后重试')
}

// ---------- 送达凭证（真实上传） ----------

/** 选图后立即走 /media 三步直传，拿真实 mediaId；失败如实反馈，绝不进入手填兜底。 */
function handleChooseProof(target: ErrandOrder): void {
  const existing = proofIdsByOrder.value[target.id] ?? []
  Taro.chooseMedia({
    count: Math.max(1, PROOF_MAX_COUNT - existing.length),
    mediaType: ['image'],
    sizeType: ['compressed'],
    success: (result) => {
      void uploadProofs(target, result.tempFiles.map((file) => file.tempFilePath))
    },
    fail: () => setCardFeedback(target.id, false, '未选择图片'),
  })
}

async function uploadProofs(target: ErrandOrder, filePaths: string[]): Promise<void> {
  if (filePaths.length === 0 || proofUploadingOrderId.value !== '') return
  proofUploadingOrderId.value = target.id
  try {
    const uploaded: string[] = []
    const previews: string[] = []
    for (const filePath of filePaths) {
      const media = await uploadMediaFile({ filePath, purpose: 'ERRAND_PROOF' })
      uploaded.push(media.id)
      previews.push(filePath)
    }
    proofIdsByOrder.value = {
      ...proofIdsByOrder.value,
      [target.id]: [...(proofIdsByOrder.value[target.id] ?? []), ...uploaded],
    }
    proofPreviewsByOrder.value = {
      ...proofPreviewsByOrder.value,
      [target.id]: [...(proofPreviewsByOrder.value[target.id] ?? []), ...previews],
    }
    setCardFeedback(target.id, true, '凭证已上传，请确认送达')
  } catch (cause) {
    setCardFeedback(target.id, false, errorTextOf(cause, '凭证上传失败，请重试'))
  } finally {
    proofUploadingOrderId.value = ''
  }
}

function handleDeliver(target: ErrandOrder): Promise<void> {
  const proofMediaIds = proofIdsByOrder.value[target.id] ?? []
  if (proofMediaIds.length === 0) {
    setCardFeedback(target.id, false, '请先上传送达凭证')
    return Promise.resolve()
  }
  return runAction(
    target,
    async () => {
      const updated = await deliverErrandOrder(target.id, { proofMediaIds }, { skipRetry: true })
      // 送达后清掉本地暂存，防止把旧凭证重复提交给下一单
      const ids = { ...proofIdsByOrder.value }
      const previews = { ...proofPreviewsByOrder.value }
      delete ids[target.id]
      delete previews[target.id]
      proofIdsByOrder.value = ids
      proofPreviewsByOrder.value = previews
      return updated
    },
    '送达已登记',
    '送达登记失败，请稍后重试',
  )
}

defineExpose({
  state,
  errorText,
  feedback,
  actionOk,
  feedbackOrderId,
  view,
  activeTab,
  role,
  order,
  publisherOrders,
  riderOrders,
  openOrders,
  visibleOrders,
  showGate,
  showCards,
  showEmpty,
  emptyText,
  squareMode,
  squareFeedbackVisible,
  SQUARE_FEEDBACK_KEY,
  riderGate,
  riderGateReasons,
  cursor,
  more,
  moreError,
  pickupFormOf,
  proofIdsByOrder,
  proofPreviewsByOrder,
  pendingOrderId,
  orderIdParam,
  STATE_LABELS,
  publisherCanCancel,
  roleFor,
  load,
  loadExisting,
  loadOrders,
  loadOpenOrders,
  loadMore,
  switchTab,
  ensureRiderEligibility,
  goRiderOnboarding,
  handleAccept,
  handlePickup,
  handleDeliver,
  handleComplete,
  handleCancel,
  handleChooseProof,
  uploadProofs,
  TRADE_PATHS,
})

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-errand {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase { padding: 120rpx 0; text-align: center; color: #666; &--error { color: #d03050; } }
  &__body { display: flex; flex-direction: column; gap: 24rpx; }
  &__tabs { display: flex; gap: 16rpx; }
  &__tab {
    flex: 1; text-align: center; padding: 16rpx 0; border-radius: 12rpx;
    background: #fff; font-size: 28rpx; color: #4e5969; border: 2rpx solid #e5e6eb;
    &--active { background: #4f46e5; border-color: #4f46e5; color: #fff; }
  }
  &__card {
    background: #fff; border-radius: 16rpx; padding: 32rpx;
    display: flex; flex-direction: column; gap: 16rpx;
  }
  &__section { font-size: 32rpx; font-weight: 700; color: #1f2329; }
  &__state { font-size: 36rpx; font-weight: 700; color: #1f2329; }
  &__meta { font-size: 26rpx; color: #646a73; }
  &__input {
    height: 80rpx; padding: 0 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__actions { display: flex; flex-direction: column; gap: 16rpx; }
  &__proofs { display: flex; flex-direction: column; gap: 8rpx; }
  &__proof { font-size: 24rpx; color: #4f46e5; }
  &__option-btn {
    height: 76rpx; line-height: 76rpx; background: #fff; color: #4f46e5;
    border: 2rpx solid #4f46e5; border-radius: 12rpx; font-size: 28rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__primary {
    height: 84rpx; line-height: 84rpx; background: #4f46e5; color: #fff;
    border-radius: 12rpx; font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__ghost {
    height: 84rpx; line-height: 84rpx; background: #fff; color: #d03050;
    border: 2rpx solid #d03050; border-radius: 12rpx; font-size: 30rpx;
  }
  &__empty { text-align: center; color: #8f959e; font-size: 26rpx; padding: 48rpx 0; background: #fff; border-radius: 16rpx; }
  &__more { padding: 24rpx 0; text-align: center; color: #8f959e; font-size: 24rpx;
    &--error { color: #d03050; }
  }
  &__error { font-size: 26rpx; color: #d03050; }
  &__ok { font-size: 26rpx; color: #18a058; }
  &__retry { margin-top: 16rpx; }
}
</style>
