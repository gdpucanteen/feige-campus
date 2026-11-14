/**
 * 占位（placeholder）只有一份来源：原生。
 *
 * <p>历史上（7.补.42）观察到「Taro H5 的输入框没有内层 `<input>`，原生 placeholder 不渲染」，
 * 于是 5 个页面共 16 个字段各叠了一层自绘的 `.feige-field-ph`。7.补.79 在当前构建
 * （Taro 4.3 + webpack 5）复测发现前提已不成立：
 *
 * ```
 * document.querySelectorAll('input,textarea')   // 拿到真实 <input class="weui-input"> / <textarea class="taro-textarea">
 * input.getBoundingClientRect()                 // 49,121,283,21   文字起点 x=49
 * .feige-field-ph.getBoundingClientRect()       // 73,121,259,20   叠层起点 x=73
 * ```
 *
 * 两串「搜索姓名、电话、地址」在同一行相距 24px 压在一起（360×780 实拍）。
 *
 * <p>所以约定：
 * 1. 页面**不再**自绘占位叠层（`.feige-field-ph` 归零）；
 * 2. 占位色只在 `design-tokens.scss` 收口一次；
 * 3. 该规则必须写成**类选择器**（`.weui-input::placeholder`）。Taro 的 postcss 会把裸元素
 *    选择器改写成自定义元素（源码 `input::placeholder` → 产物 `taro-input-core::placeholder`），
 *    而占位是画在**内层真实 input** 上的，改写后规则一条都不命中——这个坑实测踩过两次。
 *
 * <p>管不到什么：weapp 侧的原生占位色由各页 `placeholder-class` 决定（wxss 不支持
 * `::placeholder`），本门禁只守 H5 的单一来源与规则写法。
 */
import { describe, expect, it } from 'vitest'
import fs from 'node:fs'
import path from 'node:path'

const repoRoot = path.resolve(__dirname, '../../../../../')
const v2Root = path.join(repoRoot, 'apps/mini-program/src/v2')
const tokensFile = path.join(v2Root, 'shared/design-tokens.scss')

function walkVue(dir: string): string[] {
  const out: string[] = []
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) out.push(...walkVue(full))
    else if (entry.name.endsWith('.vue')) out.push(full)
  }
  return out
}

const vueFiles = walkVue(v2Root)
const tokens = fs.readFileSync(tokensFile, 'utf8')

describe('占位只有一份来源（原生）', () => {
  it('没有页面再叠自绘占位层', () => {
    const offenders = vueFiles
      .filter((f) => fs.readFileSync(f, 'utf8').includes('feige-field-ph'))
      .map((f) => path.relative(v2Root, f).replace(/\\/g, '/'))
    expect(offenders).toEqual([])
  })

  it('令牌里也没有留下自绘层的定义（否则下一个人会照抄）', () => {
    // 只认「选择器定义」（`.feige-field-ph {`），注释里提历史不算
    expect(tokens).not.toMatch(/\.feige-field-ph\s*\{/)
  })

  it('占位色规则用类选择器，别被 Taro 改写成自定义元素', () => {
    expect(tokens).toMatch(/\.weui-input::placeholder/)
    expect(tokens).toMatch(/\.taro-textarea::placeholder/)
    // 裸元素写法会被改写成 taro-input-core::placeholder，一条都不命中
    expect(tokens).not.toMatch(/^\s*input::placeholder/m)
  })
})
