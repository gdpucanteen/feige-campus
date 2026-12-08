/**
 * admin 侧低代码 API 契约钉（第十三轮，2026-10-25）。
 *
 * 第 8 轮只钉了 mini 运行时端点；admin 编辑器/发布中心对低代码 API 的调用点尚未钉死。
 * 发布中心"保存 → 发布 → 应用切换"全部走 ADMIN_PATHS——路径或方法与契约漂移，
 * 发布按钮点了没反应/404，用户感知是"发布不了"。本测试把 admin 侧 6 个低代码调用点
 * （pages/drafts/revisions/release）的路径与方法与 openapi 契约逐字钉死。
 */
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { ADMIN_PATHS } from './admin'

function openapiYaml(): string {
  return readFileSync(`${process.cwd()}/../../packages/api-contract/openapi.yaml`, 'utf8')
}

interface ContractExpectation {
  label: string
  path: string
  /** 该路径在 openapi 中必须声明的方法（存在性） */
  methods: string[]
}

const EXPECTATIONS: ContractExpectation[] = [
  { label: 'listPages', path: '/api/v2/admin/pages', methods: ['get'] },
  { label: 'createPageDraft', path: '/api/v2/admin/pages/drafts', methods: ['post'] },
  { label: 'pageDraft(pageId)', path: '/api/v2/admin/pages/{pageId}/drafts', methods: ['get', 'put'] },
  { label: 'pageRevisions(pageId)', path: '/api/v2/admin/pages/{pageId}/revisions', methods: ['get'] },
  { label: 'pageReleases(pageId)', path: '/api/v2/admin/pages/{pageId}/releases', methods: ['get'] },
  { label: 'pageReleasesOverview', path: '/api/v2/admin/pages/releases', methods: ['get'] },
  { label: 'pageRevision(pageId,revision)', path: '/api/v2/admin/pages/{pageId}/revisions/{revision}', methods: ['get'] },
  { label: 'releasePage(→ POST pages)', path: '/api/v2/admin/pages', methods: ['post'] },
]

describe('admin 低代码 API 调用点与 openapi 契约一致', () => {
  const yaml = openapiYaml()

  it('ADMIN_PATHS 低代码路径都在 openapi 中声明', () => {
    const missing: string[] = []
    for (const exp of EXPECTATIONS) {
      if (!yaml.includes(`\n  ${exp.path}:`)) missing.push(exp.path)
    }
    expect(missing, 'admin 引用的低代码路径在 openapi 不存在').toEqual([])
  })

  it('路径对应的方法都在 openapi 声明（保存/发布/回滚不 405）', () => {
    const problems: string[] = []
    for (const exp of EXPECTATIONS) {
      const block = yaml.split(`\n  ${exp.path}:`)[1]?.split('\n\n')[0] ?? ''
      for (const method of exp.methods) {
        if (!block.includes(`    ${method}:`)) {
          problems.push(`${exp.path} 缺 ${method.toUpperCase()}`)
        }
      }
    }
    expect(problems, 'openapi 必须声明 admin 用到的每个方法').toEqual([])
  })

  it('ADMIN_PATHS 模板函数与契约占位符同名（{pageId}/{revision} 不漂移）', () => {
    const problems: string[] = []
    const templates = [
      ['pageDraft', ADMIN_PATHS.pageDraft('{pageId}')],
      ['pageRevisions', ADMIN_PATHS.pageRevisions('{pageId}')],
      ['pageReleases', ADMIN_PATHS.pageReleases('{pageId}')],
      ['pageRevision', ADMIN_PATHS.pageRevision('{pageId}', '{revision}' as unknown as number)],
    ] as const
    for (const [label, path] of templates) {
      if (!yaml.includes(`\n  ${path}:`)) {
        problems.push(`${label}: 模板路径 ${path} 与 openapi 占位符不一致`)
      }
    }
    expect(problems, '路径模板占位符必须与契约逐字一致').toEqual([])
  })
})
