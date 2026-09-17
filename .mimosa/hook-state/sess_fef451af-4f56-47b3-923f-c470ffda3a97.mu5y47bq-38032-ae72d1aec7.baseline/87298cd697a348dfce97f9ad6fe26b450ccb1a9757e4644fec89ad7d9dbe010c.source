/**
 * 肥哥校园 — 场景: 内容混合写路径 (content-write)
 *
 * 覆盖社区核心写操作 (发帖/评论/点赞)，与真实用户行为混合:
 *
 *   POST /v1/content/publish        发帖   — 限流 3/300s per user (最严格的写接口)
 *   POST /v1/comment/publish        评论   — 限流 10/60s per user
 *   POST /v1/content/{id}/like      点赞   — 限流 30/60s per user (toggle 语义)
 *
 * 数据安全与清理约定 (务必遵守):
 *   1. 所有发布内容 title / 评论文本带 `[perf]` 前缀 — 事后按关键字统一清理
 *      (管理端 GET /v1/admin/contents?keyword=[perf] 定位 → DELETE /v1/admin/contents/{id}/moderate-delete，
 *       或运维 SQL 软删，见 README 第 7 节清理 SOP)
 *   2. 评论目标是既有帖子 (setup 从匿名首页流取真实 contentId)，不改写既有内容
 *   3. 点赞为 toggle，不产生持久数据
 *   4. 必须在预发布/独立测试环境运行；禁止对生产环境执行本场景
 *
 * 限流自律设计 (避免压测流量被 429 淹没、避免撑爆 DB):
 *   - 发帖: 每个 VU (每 token) 客户端侧冷却 PUBLISH_COOLDOWN_MS(默认 115s > 300s/3)，
 *     冷却期内自动降级为评论/点赞 — 发帖吞吐 = 3 × token 数 / 5min，属服务端有意约束
 *   - 评论: 客户端侧冷却 COMMENT_COOLDOWN_MS(默认 7s < 60s/10)
 *   - 偶发 429 落 perf_rate_limited，不计入错误率
 *
 * 运行:
 *   TEST_USER_TOKENS="tok1,tok2,tok3" k6 run scripts/perf/scenarios/content-write.js
 *   TEST_USER_TOKENS="tok1" PROFILE=smoke k6 run scripts/perf/scenarios/content-write.js
 */

import { group } from 'k6'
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
  perfTag,
  config,
} from '../lib/helpers.js'

installResponseCallback()

// --- 客户端限流自律 (模块级变量在 k6 中按 VU 隔离，即每 VU 独立一份) ---
const PUBLISH_COOLDOWN_MS = Number(__ENV.PUBLISH_COOLDOWN_MS || 115000) // > 300s/3
const COMMENT_COOLDOWN_MS = Number(__ENV.COMMENT_COOLDOWN_MS || 7000) // < 60s/10
const vuState = { lastPublishAt: 0, lastCommentAt: 0 }

export const options = buildOptions({
  kind: 'write',
  suite: 'content-write',
  profiles: {
    smoke: {
      stages: [
        { duration: '5s', target: 1 },
        { duration: '25s', target: 1 },
        { duration: '5s', target: 0 },
      ],
    },
    // 基准负载: 8 VU / 3 token。写接口限流是主要约束，加 VU 只会推高 429，不会推高吞吐
    load: {
      stages: [
        { duration: '1m', target: 4 },
        { duration: '30s', target: 8 },
        { duration: '2m', target: 8 },
        { duration: '30s', target: 0 },
      ],
    },
    stress: {
      stages: [
        { duration: '1m', target: 10 },
        { duration: '2m', target: 30 },
        { duration: '1m', target: 50 },
        { duration: '30s', target: 0 },
      ],
    },
  },
  extraThresholds: {
    'http_req_duration{name:comment_publish}': [config.profile === 'stress' ? 'p(95)<3000' : 'p(95)<1500'],
    'perf_rate_limited': [config.profile === 'stress' ? 'rate<0.40' : 'rate<0.10'],
  },
})

/** setup: 校验 token + 从匿名首页流取评论/点赞目标帖 */
export function setup() {
  const { tokens, source } = resolveTokens()
  if (tokens.length === 0) {
    throw new Error('[perf] 缺少登录态: 请设置 TEST_USER_TOKENS (获取方式见 scripts/perf/README.md)')
  }
  const res = apiGet('/v1/content/home', {
    params: { page: 1, pageSize: 20, requestType: 'recommend' },
    name: 'setup_home_targets',
  })
  const body = safeJson(res)
  const contentIds =
    body && body.code === 200 && body.data && Array.isArray(body.data.list)
      ? body.data.list.map((c) => c && c.contentId).filter(Boolean)
      : []
  if (contentIds.length === 0) {
    throw new Error('[perf] setup 失败: 首页无可用帖子作为评论/点赞目标，请确认预发环境有种子数据')
  }
  console.info(
    `[perf] content-write: ${tokens.length} token (source=${source}), ` +
      `${contentIds.length} 个评论/点赞目标帖, PROFILE=${config.profile}`
  )
  return { tokensCsv: tokens.join(','), contentIds }
}

export default function (data) {
  const tokens = data.tokensCsv.split(',')
  const token = pickToken(tokens)
  const contentIds = data.contentIds
  const now = Date.now()

  // 混合写比例: 发帖 25% (受冷却自律) / 评论 45% / 点赞 30%
  const wantPublish = Math.random() < 0.25
  if (wantPublish && now - vuState.lastPublishAt >= PUBLISH_COOLDOWN_MS) {
    group('write_publish_post', () => {
      vuState.lastPublishAt = Date.now()
      const res = apiPost(
        '/v1/content/publish',
        {
          title: `${perfTag()} 负载测试帖子`,
          contentText: '[perf] k6 自动化性能测试内容，可安全清理，请勿 interaction。',
          plateId: '',
          contentType: 0,
        },
        { token, name: 'publish_post' }
      )
      checkBusiness(res, { name: 'publish_post' })
    })
    thinkTime(2, 4)
    return
  }

  const targetId = randomOf(contentIds)
  if (Math.random() < 0.6 && now - vuState.lastCommentAt >= COMMENT_COOLDOWN_MS) {
    group('write_comment', () => {
      vuState.lastCommentAt = Date.now()
      const res = apiPost(
        '/v1/comment/publish',
        {
          contentId: targetId,
          commentText: `${perfTag()} 压测评论`,
          isMain: 1,
        },
        { token, name: 'comment_publish' }
      )
      checkBusiness(res, { name: 'comment_publish' })
    })
  } else {
    group('write_like', () => {
      // toggle 语义: 连续点赞/取消均为合法操作
      const res = apiPost(`/v1/content/${targetId}/like`, null, { token, name: 'like_content' })
      checkBusiness(res, { name: 'like_content' })
    })
  }

  thinkTime(2, 4)
}
