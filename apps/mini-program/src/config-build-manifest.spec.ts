import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

const configSource = readFileSync(
  resolve(process.cwd(), 'config', 'index.ts'),
  'utf8',
)
const appConfigSource = readFileSync(
  resolve(process.cwd(), 'src', 'app.config.ts'),
  'utf8',
)

const parseSubpackages = (source: string) => {
  const result = new Map<string, string[]>()
  const subpackagesBlock = source.match(/subPackages:\s*\[([\s\S]*?)\n\s*\],\n\s*(?:preloadRule|window)/)?.[1] ?? ''
  for (const match of subpackagesBlock.matchAll(/root:\s*'([^']+)'[\s\S]*?pages:\s*\[([\s\S]*?)\]/g)) {
    result.set(match[1], [...match[2].matchAll(/'([^']+)'/g)].map((page) => page[1]))
  }
  return result
}

describe('mini-program build manifest', () => {
  it('includes the published finance detail page in the trade subpackage', () => {
    expect(configSource).toContain("'pages/secondhand/finance-detail'")
  })

  it('includes all published misc pages in the build manifest', () => {
    const runtimePackages = parseSubpackages(appConfigSource)
    const buildPackages = parseSubpackages(configSource)

    for (const [root, pages] of runtimePackages) {
      for (const page of pages) {
        expect(buildPackages.get(root) ?? []).toContain(page)
      }
    }
  })
})
