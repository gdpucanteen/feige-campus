/**
 * 低代码运行时端点契约钉（第八轮，2026-10-24）。
 *
 * 用户侧闭环的最后一段：发布中心"发布/应用" → 前端 lowcode 宿主拉取 → 渲染。
 * 这段由三块拼成，任何一块断链前端都会静默 404/兜底（假闭环）：
 *   1. 前端调用点 URL（apps/mini-program/src/v2/services/api/lowcode.ts）
 *   2. openapi 契约端点（packages/api-contract/openapi.yaml）
 *   3. 后端实现（server-v2 V2LowcodeRuntimeController，由契约同步门禁另行比对）
 *
 * 本测试钉住前两块 + 实时更新语义（skipCache），后端实现归契约/集成测试线。
 */
import { readFileSync } from 'node:fs'
import { describe, expect, it, vi } from 'vitest'

const RUNTIME_PATH = '/api/v2/lowcode/pages/{pageKey}/runtime'

function openapiYaml(): string {
  return readFileSync(`${process.cwd()}/../../packages/api-contract/openapi.yaml`, 'utf8')
}

function lowcodeApiSource(): string {
  return readFileSync(`${process.cwd()}/src/v2/services/api/lowcode.ts`, 'utf8')
}

describe('低代码运行时端点契约钉', () => {
  it('openapi 契约声明了运行时端点（GET，当前 PUBLISHED 语义）', () => {
    const yaml = openapiYaml()
    const block = yaml.split('\n').find((line) => line.trim() === `${RUNTIME_PATH}:`)
    expect(block, 'openapi.yaml 缺少 /api/v2/lowcode/pages/{pageKey}/runtime').toBeTruthy()
    const segment = yaml.slice(yaml.indexOf(RUNTIME_PATH), yaml.indexOf(RUNTIME_PATH) + 300)
    expect(segment, '端点下应有 get 方法').toMatch(/\n\s+get:\s*\n/)
    expect(segment, '端点语义应为当前 PUBLISHED 版本').toContain('当前线上发布版本')
  })

  it('前端调用点 URL 模板与契约路径一致（模板字面量比对）', () => {
    const source = lowcodeApiSource()
    const m = source.match(/`(\/api\/v2\/lowcode\/pages\/\$\{encodeURIComponent\(pageKey\)\}\/runtime)`/)
    expect(m, 'lowcode.ts 应存在运行时 URL 模板').not.toBeNull()
    const template = m?.[1] ?? ''
    expect(template).toBe(`/api/v2/lowcode/pages/\${encodeURIComponent(pageKey)}/runtime`)
    expect(template.replace('${encodeURIComponent(pageKey)}', '{pageKey}')).toBe(RUNTIME_PATH)
  })

  it('运行时拉取跳过应用层缓存 + 强制 no-cache（发布后下一次请求可见的实时口径）', async () => {
    const getMock = vi.fn().mockResolvedValue({ pageKey: 'home', releaseId: 'rel_1', revision: 1, schema: '{}', publishedAt: '2026-10-24T00:00:00Z' })
    vi.doMock('./client', () => ({ apiClient: { get: getMock } }))
    vi.doMock('./content', () => ({ getMediaDownloadUrl: vi.fn().mockResolvedValue({ url: '', expiresAt: '' }) }))
    const { fetchLowcodeRuntimePage } = await import('./lowcode')
    await fetchLowcodeRuntimePage('home')
    const [, , options] = getMock.mock.calls[0] ?? []
    expect(options?.skipCache).toBe(true)
    expect(options?.headers?.['Cache-Control']).toBe('no-cache')
    vi.doUnmock('./client')
    vi.doUnmock('./content')
  })
})
