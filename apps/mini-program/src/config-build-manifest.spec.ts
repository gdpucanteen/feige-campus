import { existsSync, readFileSync, readdirSync } from 'node:fs'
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
  const subpackagesBlock = source.match(/subPackages:\s*\[([\s\S]*?)\r?\n[ \t]*\],\r?\n[ \t]*(?:preloadRule|window)/)?.[1] ?? ''
  for (const match of subpackagesBlock.matchAll(/root:\s*'([^']+)'[\s\S]*?pages:\s*\[([\s\S]*?)\]/g)) {
    result.set(match[1], [...match[2].matchAll(/'([^']+)'/g)].map((page) => page[1]))
  }
  return result
}

const sourceRoot = resolve(process.cwd(), 'src')

const collectSourceFiles = (directory: string): string[] => readdirSync(directory, { withFileTypes: true })
  .flatMap((entry) => {
    const path = resolve(directory, entry.name)
    if (entry.isDirectory()) return collectSourceFiles(path)
    return /\.(?:ts|vue)$/.test(entry.name) ? [path] : []
  })

const collectStaticSubpackageTargets = () => collectSourceFiles(sourceRoot)
  .flatMap((file) => [...readFileSync(file, 'utf8').matchAll(/['"]\/(package_[\w-]+)\/(pages\/[\w/-]+)(?:\?[^'"]*)?['"]/g)])
  .map((match) => ({ root: match[1], page: match[2] }))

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

  it('registers every static subpackage navigation target in source and both manifests', () => {
    const runtimePackages = parseSubpackages(appConfigSource)
    const buildPackages = parseSubpackages(configSource)
    const issues = collectStaticSubpackageTargets().flatMap(({ root, page }) => {
      const target = `${root}/${page}`
      return [
        ...(existsSync(resolve(sourceRoot, root, `${page}.vue`)) ? [] : [`${target}: source page is missing`]),
        ...((runtimePackages.get(root) ?? []).includes(page) ? [] : [`${target}: runtime manifest entry is missing`]),
        ...((buildPackages.get(root) ?? []).includes(page) ? [] : [`${target}: build manifest entry is missing`]),
      ]
    })

    expect([...new Set(issues)]).toEqual([])
  })
})
