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
