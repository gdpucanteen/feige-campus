import fs from 'node:fs'
const file = 'C:/Users/Admin/Desktop/feige-audit-33e6eeeb/apps/mini-program/src/v2/shared/pull-refresh-gesture.ts'
const source = fs.readFileSync(file, 'utf8')
function stripComments(source) {
  return source
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n')
    .filter((line) => !line.trim().startsWith('//'))
    .join('\n')
}
const stripped = stripComments(source)
const hardcoded = stripped.split('\n')
  .map((line) => line.replace(/\s+\/\/.*$/, ''))
  .filter((line) => /[\u4e00-\u9fff]/.test(line) && !line.trim().startsWith('//'))
console.log(JSON.stringify(hardcoded, null, 2))
const raw = source.split('\n').find((l) => l.includes('被 Taro'))
console.log('raw=', JSON.stringify(raw))
console.log('afterTrailingStrip=', JSON.stringify((raw || '').replace(/\s+\/\/.*$/, '')))
console.log('codes=', [...(raw || '')].map(c => c.codePointAt(0).toString(16)).join(','))
const lf = source.replace(/\r\n/g, '\n')
const lfHardcoded = stripComments(lf).split('\n')
  .map((line) => line.replace(/\s+\/\/.*$/, ''))
  .filter((line) => /[\u4e00-\u9fff]/.test(line) && !line.trim().startsWith('//'))
console.log('lfHardcoded=', JSON.stringify(lfHardcoded))
