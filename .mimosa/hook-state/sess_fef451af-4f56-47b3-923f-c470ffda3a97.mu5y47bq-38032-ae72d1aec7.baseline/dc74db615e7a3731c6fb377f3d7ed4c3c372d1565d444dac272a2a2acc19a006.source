/**
 * 肥哥校园 — 场景: 登录态读路径 (authenticated-read)
 *
 * 覆盖登录用户"我的"页签与消息中心的常规读路径 (JWT Bearer 认证):
 *
 *   GET /v1/user/me                 我的信息
 *   GET /v1/remind/page             通知列表
 *   GET /v1/remind/unread           未读通知数
 *   GET /v1/chat/list               会话列表 (限流 30/min per user)
 *   GET /v1/score/records           积分流水
 *   GET /v1/score/balance           积分余额
 *   GET /v1/collect-folder/list     收藏夹列表
 *   GET /v1/content/my-collects     我的收藏帖子
 *   GET /v1/common/unread-count     未读聚合 (限流 30/min per user)
 *
 * 需要环境变量: TEST_USER_TOKENS (逗号分隔多个账号 access token，推荐 >=3 个，
 * 以分摊 user 维度限流桶) 或 TEST_REFRESH_TOKENS (setup 时自动换发)。
 *
 * 运行:
 *   TEST_USER_TOKENS="eyJ..." k6 run scripts/perf/scenarios/authenticated-read.js
 *   TEST_REFRESH_TOKENS="rt1,rt2" PROFILE=smoke k6 run scripts/perf/scenarios/authenticated-read.js
 */

import { group, check } from 'k6'
import {
  installResponseCallback,
  apiGet,
  checkBusiness,
  resolveTokens,
  pickToken,
  buildOptions,
  thinkTime,
  config,
} from '../lib/helpers.js'

installResponseCallback()

export const options = buildOptions({
  kind: 'read',
  suite: 'authenticated-read',
  profiles: {
    smoke: {
      stages: [
        { duration: '5s', target: 1 },
        { duration: '25s', target: 1 },
        { duration: '5s', target: 0 },
      ],
    },
    // 基准负载: 15 VU；峰值请求速率受 user 限流约束 (30/min per token)，
    // 3 个 token ≈ 90 req/min 上限，迭代内 8 个请求 + 思考时间 ≈ 每 VU 每 20~30s 一轮，不会顶限流
    load: {
      stages: [
        { duration: '1m', target: 8 },
        { duration: '30s', target: 15 },
        { duration: '2m', target: 15 },
        { duration: '30s', target: 0 },
      ],
    },
    stress: {
      stages: [
        { duration: '1m', target: 20 },
        { duration: '2m', target: 50 },
        { duration: '1m', target: 80 },
        { duration: '30s', target: 0 },
      ],
    },
  },
  extraThresholds: {
    'http_req_duration{name:unread_count}': [config.profile === 'stress' ? 'p(95)<2000' : 'p(95)<500'],
    'perf_rate_limited': [config.profile === 'stress' ? 'rate<0.30' : 'rate<0.05'],
  },
})

/** setup: 校验 token 可用性 — 401 直接给出明确指引 */
export function setup() {
  const { tokens, source } = resolveTokens()
  if (tokens.length === 0) {
    throw new Error(
      '[perf] 缺少登录态: 请设置 TEST_USER_TOKENS (或 TEST_USER_TOKEN / TEST_REFRESH_TOKENS)。' +
        '获取方式见 scripts/perf/README.md 第 3 节'
    )
  }
  console.info(`[perf] authenticated-read: ${tokens.length} 个 token (source=${source}), PROFILE=${config.profile}`)
  const res = apiGet('/v1/user/me', { token: tokens[0], name: 'setup_me' })
  check(res, {
    'setup: token[0] 有效 (HTTP 2xx)': (r) => r.status >= 200 && r.status < 300,
  })
  if (res.status === 401) {
    throw new Error('[perf] token[0] 已失效 (401)，请重新获取后再跑登录态场景')
  }
  // setup 返回值会序列化后传给每个 VU 的 default 函数，token 以 CSV 传递最稳妥
  return { tokensCsv: tokens.join(','), tokenCount: tokens.length }
}

export default function (data) {
  const tokens = data && data.tokensCsv
    ? data.tokensCsv.split(',')
    : config.tokens
  const t = pickToken(tokens)

  group('01_my_profile', () => {
    const res = apiGet('/v1/user/me', { token: t, name: 'user_me' })
    checkBusiness(res, { name: 'user_me' })
  })

  thinkTime(1, 2)

  group('02_notifications', () => {
    let res = apiGet('/v1/remind/page', {
      token: t,
      name: 'remind_page',
      params: { page: 1, pageSize: 10 },
    })
    checkBusiness(res, { name: 'remind_page' })
    thinkTime(0.5, 1.5)
    res = apiGet('/v1/remind/unread', { token: t, name: 'remind_unread' })
    checkBusiness(res, { name: 'remind_unread' })
  })

  thinkTime(1, 2)

  group('03_messages', () => {
    const res = apiGet('/v1/chat/list', {
      token: t,
      name: 'chat_list',
      params: { page: 1, pageSize: 20 },
    })
    checkBusiness(res, { name: 'chat_list' })
  })

  thinkTime(1, 2)

  group('04_score', () => {
    let res = apiGet('/v1/score/records', {
      token: t,
      name: 'score_records',
      params: { page: 1, pageSize: 10 },
    })
    checkBusiness(res, { name: 'score_records' })
    thinkTime(0.5, 1.5)
    res = apiGet('/v1/score/balance', { token: t, name: 'score_balance' })
    checkBusiness(res, { name: 'score_balance' })
  })

  thinkTime(1, 2)

  group('05_collects', () => {
    let res = apiGet('/v1/collect-folder/list', { token: t, name: 'collect_folders' })
    checkBusiness(res, { name: 'collect_folders' })
    thinkTime(0.5, 1.5)
    res = apiGet('/v1/content/my-collects', {
      token: t,
      name: 'my_collects',
      params: { page: 1, pageSize: 10 },
    })
    checkBusiness(res, { name: 'my_collects' })
  })

  thinkTime(1, 2)

  group('06_unread_aggregate', () => {
    const res = apiGet('/v1/common/unread-count', { token: t, name: 'unread_count' })
    checkBusiness(res, { name: 'unread_count' })
  })

  thinkTime(1.5, 3)
}
