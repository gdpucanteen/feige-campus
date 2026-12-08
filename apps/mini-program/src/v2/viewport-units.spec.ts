/**
 * J-4 回归护栏：小程序 v2 里的整屏容器必须同时给出 `100vh` 与 `100dvh`。
 *
 * 背景：`100vh` 是**最大**视口高度，iOS Safari 地址栏展开时可视区变小而 vh 不变，
 * 页面底部一截被压到屏幕外（底栏/提交按钮点不到）；`100dvh` 跟随动态视口。
 * 写法约定：先 `min-height: 100vh;` 再 `min-height: 100dvh;`（旧浏览器丢后者，行为同改前）。
 *
 * 本用例直接扫源码，防止新增页面又只写 vh；不做视觉断言（无真机条件下无法验证实际视口）。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const V2_ROOT = path.dirname(fileURLToPath(import.meta.url))

function collectStyleFiles(dir: string, out: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) {
      // 跳过依赖/构建产物目录，避免扫到 node_modules 里的第三方样式
      if (entry.name === 'node_modules' || entry.name === 'dist') continue
      collectStyleFiles(full, out)
    } else if (entry.name.endsWith('.vue') || entry.name.endsWith('.scss')) {
      out.push(full)
    }
  }
  return out
}

describe('J-4 整屏高度单位', () => {
  it('每处 min-height: 100vh 都有 100dvh 兜底（同声明块或紧邻下一行）', () => {
    const offenders: string[] = []
    for (const file of collectStyleFiles(V2_ROOT)) {
      const lines = fs.readFileSync(file, 'utf8').split('\n')
      lines.forEach((line, index) => {
        if (!/min-height:\s*100vh/.test(line)) return
        // 同行双声明（压缩写法的 .a { min-height: 100vh; min-height: 100dvh; }）
        if (/100dvh/.test(line)) return
        const context = lines.slice(index, index + 3).join('\n')
        if (/100dvh/.test(context)) return
        offenders.push(`${path.relative(V2_ROOT, file)}:${index + 1}`)
      })
    }
    expect(offenders).toEqual([])
  })

  it('全局外壳保留 @supports (height: 100dvh) 覆盖（page/body/taro_page）', () => {
    const appScss = fs.readFileSync(path.join(V2_ROOT, '..', 'app.scss'), 'utf8')
    expect(appScss).toContain('@supports (height: 100dvh)')
    expect(appScss).toMatch(/min-height:\s*100dvh/)
  })

  it('J-5 全局关闭浏览器默认点按高亮（weapp 忽略该属性）', () => {
    const appScss = fs.readFileSync(path.join(V2_ROOT, '..', 'app.scss'), 'utf8')
    expect(appScss).toContain('-webkit-tap-highlight-color')
    expect(appScss).toMatch(/-webkit-tap-highlight-color:\s*rgba\(0,\s*0,\s*0,\s*0\)/)
  })
})
