/* global process, require, __dirname */
/* eslint-disable no-console -- 探针的产出就是 console 里那几行锚点读数 */
/**
 * 一次性核对 H/G 新样本要用的**夹具锚点**：每条在真文件里必须恰好命中 1 处（行尾按文件自身）。
 * 命中 0 处的"变异"是空操作 —— 门禁会照样绿，样本会照样"被判住"，而那枚判据其实至死没响过。
 * 这里读的是检出树（CRLF），夹具是 cpSync 的字节拷贝 ⇒ 同一份字节，读数可直接搬进样本。
 */
const fs = require('fs')
const path = require('path')

const REPO = path.resolve(__dirname, '..', '..')
const VOCAB = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/AdminStateVocabulary.java'
const READ = 'server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminReadController.java'
const CONTRACT = 'packages/api-contract/openapi.yaml'

const CHECKS = [
  [VOCAB, '            Map.entry("ExportJob.state", EXPORT_JOB_STATE));'],
  [VOCAB, '            Map.entry("Feedback.category", FEEDBACK_CATEGORY),'],
  [VOCAB, '            Map.entry("Board.state", BOARD_STATE),'],
  [VOCAB, 'List.of("ACTIVE", "INACTIVE")'],
  [VOCAB, '    private static final Map<String, List<String>> EMITTED = Map.ofEntries('],
  [READ, 'AdminStateVocabulary.requireEmitted("PageTemplate.state", row.state(), row.recordId()));'],
  [READ, '@RequestParam(required = false) String keyword,\n                                   HttpServletRequest request) {'],
  [READ, 'AdminStateVocabulary.emitOrOmit("Feedback.category", field(row, "category"))'],
  [CONTRACT, "              schema: { $ref: '#/components/schemas/AdminStatsOverview' }"],
  [CONTRACT, '        truncated: { type: boolean }'],
]

let bad = 0
for (const [rel, anchor] of CHECKS) {
  const file = path.join(REPO, rel)
  const raw = fs.readFileSync(file, 'utf8')
  const nl = raw.includes('\r\n') ? '\r\n' : '\n'
  const needle = anchor.split('\n').join(nl)
  const hits = raw.split(needle).length - 1
  const label = anchor.replace(/\n/g, '\\n').slice(0, 62)
  if (hits !== 1) bad += 1
  console.log(`${hits === 1 ? '✔' : '✘'} ${hits} 处｜${path.basename(rel)}｜${label}`)
}
console.log(`[emit-anchors] 行尾 ${nl_probe()}｜核对 ${CHECKS.length} 条｜命中数不为 1 的 ${bad} 条`)
function nl_probe() {
  return fs.readFileSync(path.join(REPO, CONTRACT), 'utf8').includes('\r\n') ? 'CRLF（检出树）' : 'LF'
}
process.exit(bad === 0 ? 0 : 1)
