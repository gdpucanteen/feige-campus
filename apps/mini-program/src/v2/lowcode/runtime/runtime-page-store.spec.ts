/**
 * 运行时页面存储测试（阶段五，工程手册 §7.4/§7.5）。
 * 钉住：发布后新 releaseId 可见、内容未过校验回退旧版本、首次失败安全兜底、
 * 网络失败回退最近已验证版本。
 */
import { describe, expect, it, vi } from 'vitest'
import { instantiateTemplate } from '../../../../../../packages/api-contract/src/lowcode/templates'
import { createRuntimePageStore, type LowcodeRuntimeResponse, type RuntimeTransport } from './runtime-page-store'

function runtimeResponse(pageKey: string, releaseId: string, overrides: Partial<LowcodeRuntimeResponse> = {}): LowcodeRuntimeResponse {
  const schema = instantiateTemplate(pageKey === 'home' ? 'campus-home-v1' : 'activity-detail-v1', { pageKey })
  return { pageKey, releaseId, revision: 1, schema: JSON.stringify(schema), publishedAt: '2026-09-30T00:00:00Z', ...overrides }
}

function transportOf(responses: Record<string, LowcodeRuntimeResponse | Error>): RuntimeTransport {
  return {
    getRuntimePage: vi.fn(async (pageKey: string) => {
      const response = responses[pageKey]
      if (response instanceof Error) throw response
      return response
    }),
  }
}

describe('createRuntimePageStore', () => {
  it('首载成功：loaded 且成为已验证版本', async () => {
    const store = createRuntimePageStore(transportOf({ home: runtimeResponse('home', 'rel_1') }))
    const result = await store.fetch('home')
    expect(result.status).toBe('loaded')
    expect(result.releaseId).toBe('rel_1')
    expect(result.page?.pageKey).toBe('home')
    expect(store.lastVerified('home')?.releaseId).toBe('rel_1')
  })

  it('发布新版本后下一次拉取拿到新 releaseId（换版可见）', async () => {
    const responses = { home: runtimeResponse('home', 'rel_1') }
    const store = createRuntimePageStore(transportOf(responses))
    await store.fetch('home')
    responses.home = runtimeResponse('home', 'rel_2')
    const second = await store.fetch('home')
    expect(second.status).toBe('loaded')
    expect(second.releaseId).toBe('rel_2')
    expect(store.lastVerified('home')?.releaseId).toBe('rel_2')
  })

  it('新版本内容被篡改：回退最近已验证版本并报告问题', async () => {
    const responses = { home: runtimeResponse('home', 'rel_1') }
    const store = createRuntimePageStore(transportOf(responses))
    await store.fetch('home')

    const tampered = runtimeResponse('home', 'rel_2')
    const parsed = JSON.parse(tampered.schema) as Record<string, unknown>
    parsed.actions = [{ id: 'evil', actionType: 'invoke-api', config: {} }]
    tampered.schema = JSON.stringify(parsed)
    responses.home = tampered

    const result = await store.fetch('home')
    expect(result.status).toBe('fallback-stale')
    expect(result.releaseId).toBe('rel_1')
    expect(result.issues.some((i) => i.code === 'ACTION_TYPE_FORBIDDEN')).toBe(true)
    expect(store.lastVerified('home')?.releaseId).toBe('rel_1')
  })

  it('网络失败：回退最近已验证版本（fallback-stale）', async () => {
    const responses: Record<string, LowcodeRuntimeResponse | Error> = { home: runtimeResponse('home', 'rel_1') }
    const store = createRuntimePageStore(transportOf(responses))
    await store.fetch('home')
    responses.home = new Error('network down')
    const result = await store.fetch('home')
    expect(result.status).toBe('fallback-stale')
    expect(result.releaseId).toBe('rel_1')
    expect(result.error).toContain('network down')
  })

  it('首载即失败：安全兜底（fallback-safe，无页面内容）', async () => {
    const store = createRuntimePageStore(transportOf({ home: new Error('offline') }))
    const result = await store.fetch('home')
    expect(result.status).toBe('fallback-safe')
    expect(result.releaseId).toBeNull()
    expect(result.page).toBeNull()
    expect(store.lastVerified('home')).toBeNull()
  })

  it('响应形状不合法 / 非法 JSON / pageKey 不一致都走兜底链', async () => {
    const broken = runtimeResponse('home', 'rel_bad', { schema: 'not-json' })
    // 信封声称 home，内容却是 activity-detail 的 schema → 标识不一致
    const mismatched = { ...runtimeResponse('activity-detail', 'rel_x'), pageKey: 'home' }
    const store = createRuntimePageStore(transportOf({
      home: broken,
      'activity-detail': mismatched,
    }))
    const first = await store.fetch('home')
    expect(first.status).toBe('fallback-safe')
    // 请求 activity-detail 却拿到内部标识为 home 的 schema → 不一致
    const swapped = { ...runtimeResponse('home', 'rel_y'), pageKey: 'activity-detail' }
    const responses = { 'activity-detail': swapped }
    const store2 = createRuntimePageStore(transportOf(responses))
    const second = await store2.fetch('activity-detail')
    expect(second.status).toBe('fallback-safe')
    expect(second.error).toContain('不一致')
  })
})
