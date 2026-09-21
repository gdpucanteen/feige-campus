/* global process, require */
/* eslint-disable no-console -- 一次性脚手架：只为跨树复跑搭 node_modules 接点 */
/**
 * 给 pristine 检出树接上"跑门禁所需的最小运行条件"。
 * 为什么不整仓 pnpm install：那会写几千个文件、且 lockfile 的改动不该由量具做。
 * 这里只链接 `packages/api-contract/node_modules`（门禁 `require('yaml')` 的唯一外部依赖）。
 * 用 node 的 symlinkSync 而不是 `cmd /c mklink`：后者在 git-bash 下必坏（既有教训）。
 */
const fs = require('fs')
const path = require('path')

const [,, SRC, DST] = process.argv
if (!SRC || !DST) {
  console.error('用法：node link-minimal.cjs <真树的 packages/api-contract/node_modules> <pristine 树同路径>')
  process.exit(2)
}
if (!fs.existsSync(SRC)) {
  console.error(`源不存在：${SRC}`)
  process.exit(2)
}
fs.mkdirSync(path.dirname(DST), { recursive: true })
if (fs.existsSync(DST)) fs.rmSync(DST, { recursive: true, force: true })
fs.symlinkSync(path.resolve(SRC), DST, 'junction')
console.log(`已接：${DST} → ${path.resolve(SRC)}`)
console.log(`可解析 yaml：${fs.existsSync(path.join(DST, 'yaml', 'package.json'))}`)
