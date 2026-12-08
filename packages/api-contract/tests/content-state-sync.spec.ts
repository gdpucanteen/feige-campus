/**
 * 作者中心状态词表 ↔ 内容域枚举同步守卫。
 *
 * `MyContent.status` 必须下发 ContentStatus 的真实六态（作者要区分草稿/审核中/下架/归档），
 * 不能复用公开读路径折叠后的 ContentState。两处枚举一旦分叉，生成类型仍然编译通过，
 * 但作者中心会把 UNDER_REVIEW 渲染成原样英文或错误标签，因此直接从 Java 枚举现读比对。
 */
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { parse } from 'yaml'

type Json = Record<string, any>

const HERE = dirname(fileURLToPath(import.meta.url))
const ROOT = join(HERE, '..')
const doc = parse(readFileSync(join(ROOT, 'openapi.yaml'), 'utf8')) as Json
const CONTENT_STATUS_JAVA = join(
  HERE, '..', '..', '..',
  'server-v2', 'feige-content', 'src', 'main', 'java',
  'com', 'feige', 'v2', 'content', 'domain', 'ContentStatus.java',
)
const CONTENT_TYPE_JAVA = join(
  HERE, '..', '..', '..',
  'server-v2', 'feige-content', 'src', 'main', 'java',
  'com', 'feige', 'v2', 'content', 'domain', 'ContentType.java',
)

function javaEnumConstants(path: string, enumName: string): string[] {
  // 去掉注释再解析：Javadoc 里会引用 POST/LOST_AND_FOUND 等词，不去掉会把注释当成常量
  const source = readFileSync(path, 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/.*$/gm, '')
  const block = new RegExp(`enum\\s+${enumName}\\s*\\{([\\s\\S]*?);`).exec(source)
  expect(block, `${enumName} 的枚举常量块读不出来`).not.toBeNull()
  return [...block![1].matchAll(/\b([A-Z][A-Z_]*)\b/g)].map((match) => match[1])
}

function javaContentStatuses(): string[] {
  return javaEnumConstants(CONTENT_STATUS_JAVA, 'ContentStatus')
}

function javaContentTypes(): string[] {
  return javaEnumConstants(CONTENT_TYPE_JAVA, 'ContentType')
}

describe('作者中心状态词表', () => {
  it('失物招领输入与公开详情包含寻物或招领事实，归还状态只能由服务端生成', () => {
    const schemas = doc.components.schemas
    expect(schemas.ContentKind.enum).toContain('LOST_AND_FOUND')
    expect(schemas.ContentCreateRequest.properties.lostAndFound.$ref).toBe('#/components/schemas/LostAndFoundInput')
    expect(schemas.LostAndFoundInput.required).toEqual(expect.arrayContaining(['orientation', 'itemCategory', 'occurredAt']))
    expect(schemas.LostAndFoundInput.properties.resolved).toBeUndefined()
    expect(schemas.Content.properties.lostAndFound.$ref).toBe('#/components/schemas/LostAndFoundView')
  })
  it('吐槽投稿与回读、审核、作者中心共享独立类型', () => {
    for (const name of ['ContentKind', 'AdminContentKind', 'MyContentKind']) {
      expect(doc.components.schemas[name].enum).toContain('VENT')
    }
  })
  it('MyContentState 与 Java ContentStatus 六态逐字一致', () => {
    const schema = doc.components.schemas.MyContentState
    expect(schema, 'OpenAPI 缺少 MyContentState').toBeDefined()
    expect([...schema.enum].sort()).toEqual(javaContentStatuses().sort())
  })

  it('MyContent.kind 与 Java ContentType 逐字一致（不能复用折叠后的公开 ContentKind）', () => {
    const schema = doc.components.schemas.MyContentKind
    expect(schema, 'OpenAPI 缺少 MyContentKind').toBeDefined()
    expect([...schema.enum].sort()).toEqual(javaContentTypes().sort())
    expect(doc.components.schemas.MyContent.properties.kind.$ref)
      .toBe('#/components/schemas/MyContentKind')
  })

  it('MyContent.status 引用 MyContentState，而不是折叠后的公开 ContentState', () => {
    expect(doc.components.schemas.MyContent.properties.status.$ref)
      .toBe('#/components/schemas/MyContentState')
  })

  it('公开读路径 ContentState 仍是折叠词汇（两套词汇不可互换）', () => {
    expect([...doc.components.schemas.ContentState.enum].sort())
      .toEqual(['DELETED', 'FOLDED', 'PENDING_REVIEW', 'PUBLISHED', 'REMOVED'])
  })
})


describe('作者全文及审核预约回执契约', () => {
  it('本人全文有独立读取端点，仅返回编辑必要字段，列表继续仅摘要', () => {
    expect(doc.paths['/api/v2/contents/mine/{id}']?.get.operationId).toBe('getMyContent')
    const detail = doc.components.schemas.MyContentDetail
    expect(detail?.required).toEqual(expect.arrayContaining(['id', 'status', 'body', 'revision']))
    expect(detail.properties.body.maxLength).toBe(20000)
    expect(detail.properties.title.maxLength).toBe(200)
    expect(doc.components.schemas.ContentUpdateRequest.properties.title.maxLength).toBe(120)
    expect(detail.properties.authorId).toBeUndefined()
    expect(doc.components.schemas.MyContent.properties.body).toBeUndefined()
  })
  it('作者回执下发真实审核/预约事实，submit包含机审已发布结果', () => {
    const fields = doc.components.schemas.MyContent.properties
    for (const name of ['reviewDueAt', 'scheduledAt', 'publishAt', 'reviewApproved']) expect(fields[name]).toBeDefined()
    expect(doc.components.schemas.MyContentSubmitReceipt.properties.state.$ref).toBe('#/components/schemas/MyContentState')
    expect(doc.components.schemas.MyContentState.enum).toEqual(expect.arrayContaining(['PUBLISHED', 'DRAFT']))
  })
})
