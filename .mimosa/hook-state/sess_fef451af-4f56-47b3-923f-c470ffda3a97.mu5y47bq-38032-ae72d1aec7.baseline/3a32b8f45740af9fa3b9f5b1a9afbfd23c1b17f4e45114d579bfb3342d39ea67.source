/**
 * 肥哥校园 — 场景: 匿名浏览热路径 (browse)
 *
 * 覆盖未登录用户打开小程序首页到浏览内容的最常用读路径，只打匿名可用的公开 GET
 * (与 SecurityConfig permitAll + @PublicApi 清单一一对应，见 lib/helpers.js 头注):
 *
 *   GET /v1/content/home            首页内容列表 (requestType=hot 为热帖tab / recommend 为默认推荐tab)
 *                                   — @PublicApi，IP 限流 60/min；首页第一页 hot/recommend 有 60s Redis 缓存，
 *                                     翻页(page>1)走 DB，是真正考验数据库的路径
 *   GET /v1/content/plates          板块列表          — @PublicApi
 *   GET /v1/content/schools         学校列表          — @PublicApi
 *   GET /v1/announcement/list       公告列表          — permitAll
 *   GET /v1/sensitive-words/list    启动期敏感词      — @PublicApi
 *
 * 登录态才能访问的"浏览热路径"(二手列表 GET /v1/secondhand、课表 GET /v1/course/import/list)
 * 放在本脚本的可选组 `05_authed_browse` 中：仅当提供 TEST_USER_TOKENS 时执行，否则跳过并计数。
 * 这样匿名运行本脚本仍是纯公开流量，不产生 401 噪音。
 *
 * 运行:
 *   k6 run scripts/perf/scenarios/browse.js
 *   k6 run -e PROFILE=smoke scripts/perf/scenarios/browse.js
 *   BASE_URL=https://staging.example.com k6 run -e PROFILE=stress scripts/perf/scenarios/browse.js
 */

import { group, check } from 'k6'
import {
  installResponseCallback,
  apiGet,
  safeJson,
  checkBusiness,
  config,
  buildOptions,
  randomOf,
  thinkTime,
  skippedOps,
} from '../lib/helpers.js'

installResponseCallback()

export const options = buildOptions({
  kind: 'read',
  suite: 'browse',
  profiles: {
    // 冒烟: 单 VU 单次旅程，验证脚本本身与端点连通性 (~35s)
    smoke: {
      stages: [
        { duration: '5s', target: 1 },
        { duration: '25s', target: 1 },
        { duration: '5s', target: 0 },
      ],
    },
    // 基准负载: 峰值 20 匿名 VU。注意 home 接口 IP 限流 60/min，
    // 单出口 IP 跑更高并发必然命中限流 — 如需放量请在多个出口 IP 或关闭限流的预发环境执行
    load: {
      stages: [
        { duration: '1m', target: 10 },
        { duration: '30s', target: 20 },
        { duration: '2m', target: 20 },
        { duration: '30s', target: 0 },
      ],
    },
    // 压力: 观察拐点与降级行为 (首页 Redis 缓存击穿 / DB filesort 表现)，阈值放宽
    stress: {
      stages: [
        { duration: '1m', target: 30 },
        { duration: '2m', target: 80 },
        { duration: '1m', target: 120 },
        { duration: '30s', target: 0 },
      ],
    },
  },
  extraThresholds: {
    // 关键单端点阈值 (name tag 与下方请求一一对应)
    'http_req_duration{name:home_p1_recommend}': [config.profile === 'stress' ? 'p(95)<2000' : 'p(95)<800'],
    'http_req_duration{name:home_p1_hot}': [config.profile === 'stress' ? 'p(95)<2000' : 'p(95)<800'],
    'http_req_duration{name:home_plate_p2}': [config.profile === 'stress' ? 'p(95)<2500' : 'p(95)<1200'],
    'perf_rate_limited': [config.profile === 'stress' ? 'rate<0.30' : 'rate<0.05'],
  },
})

/** setup: 匿名拉取板块列表，给板块内浏览挑真实 plateId */
export function setup() {
  const res = apiGet('/v1/content/plates', { name: 'setup_plates' })
  const body = safeJson(res)
  const plateIds = (body && body.code === 200 && Array.isArray(body.data))
    ? body.data.map((p) => p && (p.plateId || p.id)).filter(Boolean).slice(0, 10)
    : []
  if (plateIds.length === 0) {
    console.warn('[perf] setup: 板块列表为空或失败，板块内浏览将退化为全站首页')
  }
  return { plateIds }
}

export default function (data) {
  // ---- 01 首页信息流 ----
  group('01_home_feed', () => {
    // 推荐 tab 第一页 (匿名命中 60s Redis 缓存桶)
    let res = apiGet('/v1/content/home', {
      name: 'home_p1_recommend',
      params: { page: 1, pageSize: 10, requestType: 'recommend' },
    })
    check(res, { 'home recommend HTTP OK': (r) => r.status >= 200 && r.status < 300 })
    checkBusiness(res, { name: 'home_p1_recommend' })
    thinkTime(1, 2)

    // 热帖 tab 第一页 (独立缓存桶)
    res = apiGet('/v1/content/home', {
      name: 'home_p1_hot',
      params: { page: 1, pageSize: 10, requestType: 'hot' },
    })
    checkBusiness(res, { name: 'home_p1_hot' })
    thinkTime(1, 2)

    // 推荐流翻页 (page>1 无缓存，走 DB — 真实用户下滑行为)
    res = apiGet('/v1/content/home', {
      name: 'home_p2_recommend',
      params: { page: 2, pageSize: 10, requestType: 'recommend' },
    })
    checkBusiness(res, { name: 'home_p2_recommend' })
  })

  thinkTime(1, 3)

  // ---- 02 板块与学校 (启动期) ----
  group('02_plates_schools', () => {
    let res = apiGet('/v1/content/plates', { name: 'plates' })
    checkBusiness(res, { name: 'plates' })
    thinkTime(0.5, 1.5)
    res = apiGet('/v1/content/schools', { name: 'schools' })
    checkBusiness(res, { name: 'schools' })
  })

  // ---- 03 板块内浏览 (分页) ----
  group('03_plate_feed', () => {
    const plateId = data.plateIds && data.plateIds.length > 0 ? randomOf(data.plateIds) : ''
    let res = apiGet('/v1/content/home', {
      name: 'home_plate_p1',
      params: { page: 1, pageSize: 10, plateId, requestType: '' },
    })
    checkBusiness(res, { name: 'home_plate_p1' })
    thinkTime(1, 2)
    res = apiGet('/v1/content/home', {
      name: 'home_plate_p2',
      params: { page: 2, pageSize: 10, plateId, requestType: '' },
    })
    checkBusiness(res, { name: 'home_plate_p2' })
  })

  thinkTime(1, 3)

  // ---- 04 公告与启动引导 ----
  group('04_announcement_bootstrap', () => {
    let res = apiGet('/v1/announcement/list', {
      name: 'announcement_list',
      params: { page: 1, pageSize: 10 },
    })
    checkBusiness(res, { name: 'announcement_list' })
    thinkTime(0.5, 1.5)
    res = apiGet('/v1/sensitive-words/list', { name: 'sensitive_words' })
    checkBusiness(res, { name: 'sensitive_words' })
  })

  // ---- 05 登录态浏览热路径 (可选: 二手列表 / 课表) ----
  // 这两个端点在当前后端要求登录 (无 @PublicApi/permitAll)，匿名流量无法覆盖；
  // 提供了 TEST_USER_TOKENS 时作为登录态补充组执行，否则跳过并计数。
  group('05_authed_browse_optional', () => {
    if (!config.hasAuth) {
      skippedOps.add(1)
      return
    }
    const token = config.tokens[(__VU - 1) % config.tokens.length]
    let res = apiGet('/v1/secondhand', {
      token,
      name: 'secondhand_list',
      params: { page: 1, pageSize: 10, sort: 'latest' },
    })
    checkBusiness(res, { name: 'secondhand_list' })
    thinkTime(1, 2)
    res = apiGet('/v1/course/import/list', { token, name: 'course_list' })
    checkBusiness(res, { name: 'course_list' })
  })

  thinkTime(1, 3)
}
