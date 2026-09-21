/* global require */
/* eslint-disable no-console -- 搬家脚本的产出就是那两行读数 */
/**
 * 把 L8 在 `9389610e` 一侧带进来的三枚 lint 错误搬掉（落在我独占的那个文件里，就得由我消）：
 *  ① `PRIMITIVE_TYPES` 与 ② 第四刀那五枚 const 都是**声明在使用之后** —— 今天不炸（用到时已初始化完），
 *     但 `no-use-before-define` 报得对：把一段判据的事实源挪到别处时，"它得在使用点之前"这件事
 *     不该靠调用顺序来保证。这里只做**整块搬家（连同解释它的注释）**，一个字不改写。
 *  ③ `[\w<>,.\[\]?\s]` 里那枚 `\[` 是多余转义。
 * 每一步都断言"摘出来的那一块在原处恰好出现 1 次、插进去之后全文仍只 1 次"，
 * 且搬完必须 `node --check` 过、门禁读数一格不动（由调用方复跑核对）。
 */
const fs = require('fs')

const FILE = 'C:/Users/Admin/AppData/Local/fg-L7-campus/scripts/v2/check-contract-sync.mjs'
const raw = fs.readFileSync(FILE, 'utf8')
const eol = raw.includes('\r\n') ? '\r\n' : '\n'
let text = raw.replace(/\r\n/g, '\n')

const cut = (block, label) => {
  const hits = text.split(block).length - 1
  if (hits !== 1) throw new Error(`${label}：待摘的块命中 ${hits} 处（要求恰 1）⇒ 不动文件`)
  text = text.replace(block, () => '')
}
const pasteBefore = (anchor, block, label) => {
  const hits = text.split(anchor).length - 1
  if (hits !== 1) throw new Error(`${label}：插入锚点命中 ${hits} 处（要求恰 1）⇒ 不动文件`)
  text = text.replace(anchor, () => `${block}${anchor}`)
}

// ① PRIMITIVE_TYPES：挪到用它的 `recordComponents` 之前
const prim = "const PRIMITIVE_TYPES = new Set(['boolean', 'int', 'long', 'double', 'float', 'short', 'byte', 'char'])\n"
const primAnchor = '/** record 头 → 分量表（**按声明顺序**，第三刀要靠序位对齐构造实参）。读不出来返回 null。 */'
if (!text.includes(primAnchor)) throw new Error('recordComponents 的注释锚点读不到 ⇒ 前提变了')
cut(prim, 'PRIMITIVE_TYPES')
pasteBefore(primAnchor, prim, 'PRIMITIVE_TYPES 归位')

// ② 第四刀的五枚 const + 两段解释：整块挪到 H 段开头（contractEmissionDeref 之前）
const scaleBlock = text.match(/^const SCALED_SUFFIX[\s\S]*?^const PAGE_DIVIDE = [^\n]*\n/m)
if (!scaleBlock) throw new Error('第四刀那五枚 const 的整块读不出来 ⇒ 前提变了')
cut(scaleBlock[0], '第四刀 const 块')
pasteBefore('/** 就地解引用：$ref 落到 components.schemas，非 $ref 的节点原样返回（内联对象也算一个 schema）。 */',
  scaleBlock[0], '第四刀 const 块归位')

// ③ 多余转义
const esc = 'source.matchAll(/\\bstatic\\s+[\\w<>,.\\[\\]?\\s]+?\\s(\\w+)\\s*\\(([^)]*)\\)\\s*\\{/g)'
if (text.split(esc).length - 1 !== 1) throw new Error(`no-useless-escape 的锚点命中 ${text.split(esc).length - 1} 处`)
text = text.replace(esc, 'source.matchAll(/\\bstatic\\s+[\\w<>,.[\\]?\\s]+?\\s(\\w+)\\s*\\(([^)]*)\\)\\s*\\{/g)')

// 摘块留下的空行**不做全局清理**：本文件里合法的三连空行分隔有好几处，写成 /\n{3,}/g 全文件压
// 就是一次没人看得见的重排。留下的那一行由 eslint 的 empty-line 规则判（它没报就是可以留）。
fs.writeFileSync(FILE, text.replace(/\n/g, eol), 'utf8')
const back = fs.readFileSync(FILE, 'utf8').replace(/\r\n/g, '\n')
for (const probe of ['const PRIMITIVE_TYPES', 'const SCALED_SUFFIX', 'const PAGE_DIVIDE', '[\\w<>,.[\\]?']) {
  if (!back.includes(probe)) throw new Error(`回读缺「${probe}」`)
}
console.log(`[move-const] 搬家完成｜行数 ${raw.split(/\r?\n/).length} → ${back.split('\n').length}｜行尾 ${eol === '\r\n' ? 'CRLF' : 'LF'}`)
console.log(`[move-const] 顺序核对：SCALED_SUFFIX @${back.split('\n').findIndex((l) => l.startsWith('const SCALED_SUFFIX')) + 1} < noteRow 里的使用 @${back.split('\n').findIndex((l) => l.includes('SCALED_SUFFIX.test(prop)')) + 1}`)
