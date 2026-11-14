/**
 * 低代码输入面门禁（源码级）：输入框/地址选择器/表单按钮必须走 --feige-field-* / --feige-on-cta，
 * 且 input/textarea 都要上抛输入事件。
 *
 * 原因：这些缺省值不在页面 CSS 里，check-ui-tokens 扫不到；一旦回退成 #ffffff，
 * 深色页面上就是一块白底，后台皮肤也救不回来。
 */
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

const DIR = join(process.cwd(), 'src', 'v2', 'lowcode', 'render', 'components')
const read = (name: string): string => readFileSync(join(DIR, name), 'utf8')

describe('低代码输入面令牌门禁', () => {
  it('LowcodeFormInput：input 与 textarea 都绑定 @input，缺省面走 field 令牌', () => {
    const source = read('LowcodeFormInput.vue')
    expect(source).toMatch(/<textarea[\s\S]*?@input="onInput"/)
    expect(source).toMatch(/<input[\s\S]*?@input="onInput"/)
    expect(source).toContain("props.bgColor || 'var(--feige-field-bg)'")
    expect(source).not.toContain('surface-muted')
  })

  it('LowcodeAddressPicker：缺省背景/描边走 field 令牌，不得写死白色', () => {
    const source = read('LowcodeAddressPicker.vue')
    expect(source).toContain("bgColor: 'var(--feige-field-bg)'")
    expect(source).toContain("borderColor: 'var(--feige-field-border)'")
    expect(source).not.toMatch(/bgColor:\s*'#ffffff'/)
    // 空选项/未匹配值必须兜底，不能直接 options[0].label
    expect(source).toContain('options[selectedIndex.value]?.label')
  })

  it('LowcodeFormButton：缺省字色走 on-cta，不得写死白色', () => {
    const source = read('LowcodeFormButton.vue')
    expect(source).toContain("props.textColor || 'var(--feige-on-cta)'")
    expect(source).not.toMatch(/style\.color\s*=\s*props\.textColor \|\| '#ffffff'/)
  })
})
