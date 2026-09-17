/** P1-3: AI 回复轻量 Markdown 解析器（结构化节点渲染，无 HTML/v-html 注入面） */
import { describe, expect, it } from 'vitest'
import { mdPlainText, parseInline, parseMarkdown } from './markdown'

describe('parseInline 行内解析', () => {
  it('纯文本无标记时返回单个 text 片段', () => {
    expect(parseInline('你好世界')).toEqual([{ type: 'text', text: '你好世界' }])
  })

  it('**加粗** 与 `行内代码` 分别解析', () => {
    expect(parseInline('a**b**c')).toEqual([
      { type: 'text', text: 'a' },
      { type: 'bold', text: 'b' },
      { type: 'text', text: 'c' },
    ])
    expect(parseInline('用 `npm i` 安装')).toEqual([
      { type: 'text', text: '用 ' },
      { type: 'code', text: 'npm i' },
      { type: 'text', text: ' 安装' },
    ])
  })

  it('代码片段内不二次解析加粗（code 优先）', () => {
    expect(parseInline('`**x**`')).toEqual([{ type: 'code', text: '**x**' }])
  })

  it('未闭合标记保持字面不解析不丢字', () => {
    expect(parseInline('a**b')).toEqual([{ type: 'text', text: 'a**b' }])
    expect(parseInline('a`b')).toEqual([{ type: 'text', text: 'a`b' }])
  })

  it('混合与相邻标记', () => {
    expect(parseInline('**高数**与`y=x`题')).toEqual([
      { type: 'bold', text: '高数' },
      { type: 'text', text: '与' },
      { type: 'code', text: 'y=x' },
      { type: 'text', text: '题' },
    ])
  })
})

describe('parseMarkdown 块级解析', () => {
  it('空输入返回空数组', () => {
    expect(parseMarkdown('')).toEqual([])
    expect(parseMarkdown('   \n \n')).toEqual([])
  })

  it('普通段落: 连续文本行合并为一段', () => {
    expect(parseMarkdown('第一行\n第二行')).toEqual([
      { type: 'paragraph', spans: [{ type: 'text', text: '第一行\n第二行' }] },
    ])
  })

  it('围栏代码块: 保留语言与内容原样', () => {
    expect(parseMarkdown('```js\nconst a = 1;\nconst b = 2;\n```')).toEqual([
      { type: 'code', lang: 'js', code: 'const a = 1;\nconst b = 2;' },
    ])
  })

  it('未闭合围栏吃到结尾不丢内容', () => {
    expect(parseMarkdown('```\nabc')).toEqual([{ type: 'code', lang: '', code: 'abc' }])
  })

  it('标题: 1~3 级，超深按 3 级；行内标记继续解析', () => {
    const blocks = parseMarkdown('# 一\n## 二\n#### 四')
    expect(blocks[0]).toMatchObject({ type: 'heading', level: 1 })
    expect(blocks[1]).toMatchObject({ type: 'heading', level: 2 })
    expect(blocks[2]).toMatchObject({ type: 'heading', level: 3 })
    expect(parseMarkdown('# **重点**')[0]).toMatchObject({
      spans: [{ type: 'bold', text: '重点' }],
    })
  })

  it('无序/有序列表: 连续项合并；序号支持 . 、 ) 三种', () => {
    expect(parseMarkdown('- a\n- b')).toEqual([
      { type: 'list', ordered: false, items: [[{ type: 'text', text: 'a' }], [{ type: 'text', text: 'b' }]] },
    ])
    expect(parseMarkdown('1. x\n2、y\n3) z')).toEqual([
      { type: 'list', ordered: true, items: [[{ type: 'text', text: 'x' }], [{ type: 'text', text: 'y' }], [{ type: 'text', text: 'z' }]] },
    ])
  })

  it('列表项内行内标记生效', () => {
    expect(parseMarkdown('- **要点**')[0]).toMatchObject({
      items: [[{ type: 'bold', text: '要点' }]],
    })
  })

  it('引用: 连续 > 行合并为一个引用块', () => {
    expect(parseMarkdown('> 第一\n> 第二')).toEqual([
      { type: 'quote', spans: [{ type: 'text', text: '第一\n第二' }] },
    ])
  })

  it('混合文档: 空行分隔各块且顺序保持', () => {
    const blocks = parseMarkdown('开场\n\n## 步骤\n\n- 做A\n- 做B\n\n```py\nprint(1)\n```\n结尾')
    expect(blocks.map((b) => b.type)).toEqual(['paragraph', 'heading', 'list', 'code', 'paragraph'])
    expect(blocks[4]).toMatchObject({ spans: [{ type: 'text', text: '结尾' }] })
  })

  it('列表后紧跟普通文本: 列表闭合并另起段落（不吞行）', () => {
    const blocks = parseMarkdown('- a\n后续行')
    expect(blocks.map((b) => b.type)).toEqual(['list', 'paragraph'])
    expect(blocks[1]).toMatchObject({ spans: [{ type: 'text', text: '后续行' }] })
  })
})

describe('mdPlainText 纯文本提取', () => {
  it('剥除标记保留文字，块间以空行分隔', () => {
    const src = '# 标题\n\n**加粗**和`代码`\n\n- 甲\n- 乙\n\n```\nraw code\n```'
    expect(mdPlainText(src)).toBe('标题\n\n加粗和代码\n\n甲\n乙\n\nraw code')
  })
})
