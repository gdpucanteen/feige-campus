/**
 * 肥哥校园 — 场景: 二手交易只读+下单流程 (secondhand-flow)
 *
 * ╔══════════════════════════════════════════════════════════════════════════╗
 * ║  资金安全声明 (必须阅读)                                                    ║
 * ║                                                                            ║
 * ║  1. 本场景【绝不产生真实资金动作】: 全流程止步于 POST /v1/secondhand/order    ║
 * ║     (创建订单, orderState=1 待支付)。不调用任何支付回调端点                   ║
 * ║     (/v1/payment/paySuccess 等会触发业务履约，本脚本永不触碰)。               ║
 * ║  2. 未拉起支付的预订 (orderPayNumber 为空) 由服务端定时任务                   ║
 * ║     releaseExpiredOrders 每 10 分钟扫描、30 分钟后自动释放回在售               ║
 * ║     (SecondhandServiceImpl.releaseExpiredOrders) — 预留商品无需人工清理。     ║
 * ║  3. POST /v1/payment/create 仅在 PERF_PAYMENT_CREATE=true 时执行 (见第 05 组) ║
 * ║     创建的微信 prepay 单在用户未支付前不发生扣款，但会让商品进入                ║
 * ║     「在途支付」保护态 — 不再自动释放，必须按 README 清理 SOP 手工处理。        ║
 * ║     只允许在支付沙箱/mock 环境开启，默认关闭。                                 ║
 * ║  4. 只对标题带 [perf] 前缀的种子商品执行 want/下单；绝不触碰真实商品的状态。    ║
 * ╚══════════════════════════════════════════════════════════════════════════╝
 *
 * 流程 (买家视角):
 *   GET  /v1/secondhand            二手列表浏览 (限流宽松)
 *   GET  /v1/secondhand/{id}       商品详情 (浏览计数 + 浏览历史)
 *   POST /v1/secondhand/{id}/want  我想要 (限流 20/60s per user, 幂等)
 *   POST /v1/secondhand/order      下单 {itemId} (限流 5/60s per user; 金额服务端取)
 *   [可选] POST /v1/payment/create 支付创建 (PERF_PAYMENT_CREATE=true 才执行, 见上)
 *
 * 种子数据:
 *   卖家 = tokens[0]，买家 = tokens[1..] (不能自购，故完整流程需要 >=2 个 token)。
 *   setup 自动检索 [perf] 在售商品；不足 3 件时自动以卖家身份补发 (限流 10/60s，间隔 6.5s)。
 *   也可单独只播种: SEED_ONLY=1 SEED_COUNT=5 k6 run ... (只发商品，不跑流程)
 *
 * 运行:
 *   TEST_USER_TOKENS="SELLER_TOKEN,BUYER_TOKEN" k6 run scripts/perf/scenarios/secondhand-flow.js
 *   SEED_ONLY=1 TEST_USER_TOKENS="SELLER_TOKEN" k6 run scripts/perf/scenarios/secondhand-flow.js
 */

import { group, check, sleep } from 'k6'
import {
  installResponseCallback,
  apiGet,
  apiPost,
  safeJson,
  checkBusiness,
  resolveTokens,
  pickToken,
  buildOptions,
  thinkTime,
  randomOf,
  randomInt,
  perfTag,
  orderContention,
  skippedOps,
} from '../lib/helpers.js'

// 下单竞争 ("已被预订或已售出"=VALIDATION_ERROR→400 / 支付冲突→409) 属预期业务态，
// 从 http_req_failed 排除，由 perf_order_contention 单独观察
installResponseCallback([400, 409])

const SEED_ONLY = __ENV.SEED_ONLY === '1'
const SEED_COUNT = Number(__ENV.SEED_COUNT || 3)
const PAYMENT_CREATE_ENABLED = __ENV.PERF_PAYMENT_CREATE === 'true'
const PAY_APP_ID = __ENV.PERF_PAY_APP_ID || 'perf-sandbox-appid'

function seedOptions() {
  return {
    scenarios: {
      default: {
        executor: 'per-vu-iterations',
        vus: 1,
        iterations: SEED_COUNT,
        maxDuration: '10m',
        tags: { suite: 'secondhand-seed' },
      },
    },
    thresholds: {
      'http_req_failed{scope:business}': ['rate<0.01'],
      'perf_business_error': ['rate<0.01'],
    },
    tags: { suite: 'secondhand-seed' },
  }
}

export const options = SEED_ONLY
  ? seedOptions()
  : buildOptions({
      kind: 'write',
      suite: 'secondhand-flow',
      profiles: {
        smoke: {
          stages: [
            { duration: '5s', target: 1 },
            { duration: '25s', target: 1 },
            { duration: '5s', target: 0 },
          ],
        },
        // 基准负载: 4 买家 VU。下单限流 5/60s per buyer token — 2 个买家 token
        // 的下单吞吐上限即 ~10/min，迭代内含浏览/详情/想要，自然间隔足以自律
        load: {
          stages: [
            { duration: '1m', target: 2 },
            { duration: '30s', target: 4 },
            { duration: '2m', target: 4 },
            { duration: '30s', target: 0 },
          ],
        },
        stress: {
          stages: [
            { duration: '1m', target: 8 },
            { duration: '2m', target: 20 },
            { duration: '1m', target: 40 },
            { duration: '30s', target: 0 },
          ],
        },
      },
      extraThresholds: {
        'http_req_duration{name:sh_list}': [config_profile() === 'stress' ? 'p(95)<2000' : 'p(95)<800'],
        'http_req_duration{name:sh_detail}': [config_profile() === 'stress' ? 'p(95)<2500' : 'p(95)<1000'],
        'http_req_duration{name:sh_order}': [config_profile() === 'stress' ? 'p(95)<3000' : 'p(95)<1500'],
        'perf_order_contention': [config_profile() === 'stress' ? 'rate<0.60' : 'rate<0.20'],
        'perf_rate_limited': [config_profile() === 'stress' ? 'rate<0.30' : 'rate<0.10'],
      },
    })

// helpers.config 在 buildOptions 调用后才稳定，此处用函数取值规避初始化顺序问题
function config_profile() {
  return __ENV.PROFILE || 'load'
}

// ===========================================================================
// setup: 检索/补种 [perf] 在售商品
// ===========================================================================

function publishSeedItem(sellerToken) {
  const kinds = ['books', 'digital', 'daily', 'sports']
  const res = apiPost(
    '/v1/secondhand',
    {
      orderTitle: `${perfTag()} 压测二手商品 #${randomInt(100, 999)}`,
      orderContent: '[perf] k6 自动化性能测试商品，可安全清理',
      orderCost: randomInt(1, 50) + 0.5,
      orderKind: randomOf(kinds),
      negotiable: 1,
      conditionLevel: randomInt(1, 5),
    },
    { token: sellerToken, name: 'sh_seed_publish' }
  )
  const body = safeJson(res)
  if (res.status === 200 && body && body.code === 200 && body.data && body.data.id) {
    return body.data.id
  }
  console.error(`[perf] 种子商品发布失败: status=${res.status} body=${JSON.stringify(body).slice(0, 200)}`)
  return null
}

export function setup() {
  const { tokens, source } = resolveTokens()
  if (tokens.length === 0) {
    throw new Error('[perf] 缺少登录态: 请设置 TEST_USER_TOKENS (格式: 卖家token,买家token1,买家token2...，见 README)')
  }
  const sellerToken = tokens[0]
  const buyerTokens = tokens.slice(1)

  if (SEED_ONLY) {
    console.info(`[perf] SEED_ONLY 模式: 以卖家 tokens[0] 播种 ${SEED_COUNT} 件 [perf] 商品 (间隔 6.5s 遵守限流 10/60s)`)
    return { tokensCsv: tokens.join(','), perfItemIds: [], seedOnly: true, buyerCount: buyerTokens.length }
  }

  // 检索现有 [perf] 在售商品
  const res = apiGet('/v1/secondhand', {
    token: sellerToken,
    name: 'setup_sh_list',
    params: { page: 1, pageSize: 50, sort: 'latest' },
  })
  const body = safeJson(res)
  let perfItemIds = []
  if (body && body.code === 200 && body.data && Array.isArray(body.data.list)) {
    perfItemIds = body.data.list
      .filter((it) => it && typeof it.orderTitle === 'string' && it.orderTitle.includes('[perf]') && it.orderState === 0)
      .map((it) => it.id)
  }

  // 不足则补种 (受限于 10/60s 限流，最多补 3 件；更多请用 SEED_ONLY 预先播种)
  const need = Math.min(3, 3 - perfItemIds.length)
  if (need > 0) {
    console.info(`[perf] [perf] 在售商品不足，补种 ${need} 件 (卖家=tokens[0]，限流间隔 6.5s)`)
    for (let i = 0; i < need; i++) {
      const id = publishSeedItem(sellerToken)
      if (id) perfItemIds.push(id)
      sleep(6.5)
    }
  }

  if (perfItemIds.length === 0) {
    console.warn('[perf] 无可用 [perf] 商品，本场景将只执行浏览/详情只读组 (不触碰真实商品)')
  }
  if (buyerTokens.length === 0) {
    console.warn('[perf] 仅提供 1 个 token: 无法下单 (禁止自购)，流程止步于浏览/详情/想要')
  }
  console.info(
    `[perf] secondhand-flow: ${tokens.length} token (source=${source}), ` +
      `${perfItemIds.length} 件 [perf] 在售商品, PROFILE=${config_profile()}` +
      (PAYMENT_CREATE_ENABLED ? '，[警告] PERF_PAYMENT_CREATE=true: 将调用支付创建(仅限沙箱)!' : '')
  )
  return {
    tokensCsv: tokens.join(','),
    perfItemIds,
    seedOnly: false,
    buyerCount: buyerTokens.length,
  }
}

// ===========================================================================
// SEED_ONLY: 只播种不压测
// ===========================================================================

export function seedFunction() {
  const tokens = config_tokens()
  const sellerToken = tokens[0]
  group('seed_publish', () => {
    publishSeedItem(sellerToken)
    sleep(6.5) // 发布限流 10/60s → 间隔 6.5s
  })
}

// ===========================================================================
// 主流程
// ===========================================================================

export default function (data) {
  if (data.seedOnly) {
    seedFunction()
    return
  }
  const tokens = data.tokensCsv.split(',')
  const sellerToken = tokens[0]
  const buyerTokens = tokens.slice(1)
  const isBuyer = buyerTokens.length > 0
  const buyerToken = isBuyer ? pickToken(buyerTokens) : null
  const perfItemIds = data.perfItemIds

  // ---- 01 浏览二手列表 ----
  let listedItemIds = []
  group('01_browse_list', () => {
    const res = apiGet('/v1/secondhand', {
      token: sellerToken,
      name: 'sh_list',
      params: { page: 1, pageSize: 20, sort: 'latest' },
    })
    checkBusiness(res, { name: 'sh_list' })
    const body = safeJson(res)
    if (body && body.code === 200 && body.data && Array.isArray(body.data.list)) {
      listedItemIds = body.data.list.map((it) => it && it.id).filter(Boolean)
    }
  })
  thinkTime(1, 2)

  // ---- 02 商品详情 ----
  // 只读路径允许兜底到任意列表商品 (详情接口无状态副作用，仅浏览计数/历史)；
  // 但 want/下单 (03/04/05 组) 只允许 [perf] 商品
  let detailItemId = perfItemIds.length > 0 ? randomOf(perfItemIds) : listedItemIds[0] || null
  group('02_detail', () => {
    if (!detailItemId) {
      skippedOps.add(1)
      return
    }
    const res = apiGet(`/v1/secondhand/${detailItemId}`, { token: sellerToken, name: 'sh_detail' })
    checkBusiness(res, { name: 'sh_detail' })
  })
  thinkTime(1, 2)

  // ---- 03 我想要 (幂等) ----
  group('03_want', () => {
    if (!isBuyer || perfItemIds.length === 0) {
      skippedOps.add(1)
      return
    }
    const res = apiPost(`/v1/secondhand/${randomOf(perfItemIds)}/want`, null, {
      token: buyerToken,
      name: 'sh_want',
    })
    checkBusiness(res, { name: 'sh_want' })
  })
  thinkTime(1, 2)

  // ---- 04 下单 (止步于此，绝不支付) ----
  group('04_create_order_no_payment', () => {
    if (!isBuyer || perfItemIds.length === 0) {
      skippedOps.add(1)
      return
    }
    const res = apiPost('/v1/secondhand/order', { itemId: randomOf(perfItemIds) }, {
      token: buyerToken,
      name: 'sh_order',
    })
    const body = safeJson(res)
    const isContention =
      res.status === 400 || res.status === 409 ||
      (body && body.code !== 200 && /已被预订|已售出|抢购|支付中/.test(String(body.message || '')))
    if (isContention) {
      // 并发竞争同一批 [perf] 商品属预期现象，单独计数不算失败
      orderContention.add(true)
      return
    }
    orderContention.add(false)
    checkBusiness(res, { name: 'sh_order' })
    check(res, { 'order created (HTTP 2xx)': (r) => r.status >= 200 && r.status < 300 })
  })
  thinkTime(1, 2)

  // ---- 05 支付创建 (默认关闭！仅限沙箱，见文件头资金安全声明第 3 条) ----
  group('05_payment_create_OPT_IN', () => {
    if (!PAYMENT_CREATE_ENABLED) {
      skippedOps.add(1)
      return
    }
    if (!isBuyer || perfItemIds.length === 0) {
      skippedOps.add(1)
      return
    }
    console.warn('[perf] PERF_PAYMENT_CREATE=true — 正在创建支付单 (仅限沙箱环境！商品将进入在途支付保护态，需按 README 清理 SOP 手工处理)')
    const res = apiPost(
      '/v1/payment/create',
      {
        bizType: 'secondhand',
        bizId: randomOf(perfItemIds),
        appId: PAY_APP_ID,
        description: '[perf] k6 压测支付创建(未支付，无资金动作)',
      },
      { token: buyerToken, name: 'pay_create' }
    )
    checkBusiness(res, { name: 'pay_create' })
    // 注意: 本场景到此为止。没有"取消支付"端点 (后端无此 API)，
    // 且存在在途支付单的商品不会自动释放 — 必须按 README 第 7 节清理
  })

  thinkTime(2, 4)
}

// --- token 读取辅助 (SEED_ONLY 分支使用) ---
function config_tokens() {
  const raw = __ENV.TEST_USER_TOKENS || __ENV.TEST_USER_TOKEN || ''
  return raw.split(',').map((s) => s.trim()).filter(Boolean)
}
