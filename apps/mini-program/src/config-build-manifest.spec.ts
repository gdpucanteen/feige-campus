import { existsSync, readFileSync, readdirSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * V2-only 构建清单守卫：
 *  - app.config.ts 注册的每个页面都必须有对应源码文件；
 *  - 源码里所有静态 `/v2/pages/...` 导航目标都必须已注册且文件存在；
 *  - tabBar 入口必须落在注册页面集合内。
 */
const appConfigSource = readFileSync(
  resolve(process.cwd(), 'src', 'app.config.ts'),
  'utf8',
)

const sourceRoot = resolve(process.cwd(), 'src')

const collectSourceFiles = (directory: string): string[] => readdirSync(directory, { withFileTypes: true })
  .flatMap((entry) => {
    const path = resolve(directory, entry.name)
    if (entry.isDirectory()) return collectSourceFiles(path)
    return /\.(?:ts|vue)$/.test(entry.name) ? [path] : []
  })

const registeredPages = [...appConfigSource.matchAll(/'([\w/-]+)'/g)]
  .map((match) => match[1])
  .filter((page) => page.startsWith('v2/pages/'))

const collectStaticNavigationTargets = () => collectSourceFiles(sourceRoot)
  .flatMap((file) => [...readFileSync(file, 'utf8').matchAll(/['"`]\/(v2\/pages\/[\w/-]+)(?:\?[^'"`]*)?['"`]/g)])
  .map((match) => match[1])

describe('mini-program build manifest (V2-only)', () => {
  it('注册的每个页面都有对应源码文件', () => {
    expect(registeredPages.length).toBeGreaterThan(0)
    const missing = registeredPages.filter((page) => !existsSync(resolve(sourceRoot, `${page}.vue`)))
    expect(missing).toEqual([])
  })

  it('不残留 V1 页面/分包注册', () => {
    expect(appConfigSource).not.toMatch(/package_/)
    expect(appConfigSource).not.toMatch(/'pages\//)
    expect(appConfigSource).not.toMatch(/subPackages/)
  })

  it('静态导航目标 /v2/pages/** 均已注册且文件存在', () => {
    const issues = [...new Set(collectStaticNavigationTargets())].flatMap((target) => {
      const page = target
      return [
        ...(registeredPages.includes(page) ? [] : [`${target}: runtime manifest entry is missing`]),
        ...(existsSync(resolve(sourceRoot, `${page}.vue`)) ? [] : [`${target}: source page is missing`]),
      ]
    })
    expect(issues).toEqual([])
  })

  it('tabBar 入口均为已注册的主包页面', () => {
    const tabBarBlock = appConfigSource.match(/tabBar:\s*\{[\s\S]*?\n {2}\},/)?.[0] ?? ''
    const tabPages = [...tabBarBlock.matchAll(/pagePath: '([^']+)'/g)].map((match) => match[1])
    expect(tabPages.length).toBe(3)
    for (const page of tabPages) {
      expect(registeredPages).toContain(page)
    }
  })
})
