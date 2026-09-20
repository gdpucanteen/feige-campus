/**
 * 样式顺序自检：单类修饰规则不许写在基类之前。
 *
 * 为什么用源码顺序而不是渲染断言：SFC 的 `<style>` 块不会进 jsdom，`getComputedStyle`
 * 在这里恒为空 ⇒ 渲染层测不出来。同分时后写的规则胜是 CSS 的判定规则本身，
 * 直接对源文件断言顺序才是有效钉子（真浏览器复核另见台账 §29.10 的缺口登记）。
 *
 * 覆盖面如实说明：只认"整行就是一个单类选择器"的规则块（本项目 v2 页面的写法），
 * 复合选择器/嵌套写法会被跳过——这不是全量 CSS 审计，是防我自己踩过的这一个坑。
 */
import { readdirSync, readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const VIEWS = resolve(dirname(fileURLToPath(import.meta.url)), '..')

function vueFiles(dir: string): string[] {
  const out: string[] = []
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = resolve(dir, entry.name)
    if (entry.isDirectory()) out.push(...vueFiles(full))
    else if (entry.name.endsWith('.vue')) out.push(full)
  }
  return out
}

interface Rule {
  selector: string
  props: Set<string>
  index: number
}

/** 去掉注释后，按"行首单类选择器 + 一个块"收集规则，块顺序即源码顺序。 */
function rulesOf(source: string): Rule[] {
  const css = (source.match(/<style[^>]*>([\s\S]*?)<\/style>/g) ?? []).join('\n')
    .replace(/<style[^>]*>|<\/style>/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
  const rules: Rule[] = []
  for (const match of css.matchAll(/^\.([A-Za-z0-9_-]+)\s*\{([^}]*)\}/gm)) {
    const props = new Set((match[2].match(/^\s*[a-z-]+\s*:/gm) ?? []).map((line) => line.replace(/[:\s]/g, '')))
    rules.push({ selector: '.' + match[1], props, index: match.index ?? 0 })
  }
  return rules
}

describe('v2 管理端样式顺序', () => {
  it('确实扫到了页面文件（分母不能是空）', () => {
    expect(vueFiles(VIEWS).length).toBeGreaterThan(10)
  })

  it('修饰类规则不早于同属性的基类规则', () => {
    const offenders: string[] = []
    for (const file of vueFiles(VIEWS)) {
      const rules = rulesOf(readFileSync(file, 'utf8'))
      for (const mod of rules) {
        const baseName = mod.selector.replace(/--[A-Za-z0-9-]+$/, '')
        if (baseName === mod.selector) continue
        for (const base of rules.filter((rule) => rule.selector === baseName)) {
          const shared = [...mod.props].filter((prop) => base.props.has(prop))
          if (shared.length > 0 && mod.index < base.index) {
            offenders.push(`${file.split(/[\\/]/).slice(-3).join('/')}: ${mod.selector} 写在 ${baseName} 之前，${shared.join('/')} 会被基类覆盖`)
          }
        }
      }
    }
    expect(offenders, '同分选择器靠源码顺序定胜负：' + offenders.join('\n')).toEqual([])
  })
})
