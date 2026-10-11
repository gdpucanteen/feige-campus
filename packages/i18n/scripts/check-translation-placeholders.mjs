#!/usr/bin/env node
/**
 * I18N-0xx: 翻译占位检测门禁。
 *
 * 背景：`check-missing.mjs` 只校验“键是否齐全”，不校验“值是否真的是译文”。
 * 结果是一批键在 ja-JP / zh-TW 里被机械复制成 zh-CN 原文（键齐但没翻），
 * 界面在日文/繁中下直接显示简体中文——键门禁全绿、用户却看到错语言。
 *
 * 本门禁按语言分别判定“疑似未翻译（占位）”：
 *   - en-US：值里出现 CJK（汉字/假名/谚文）即为占位——英文译文不该有 CJK。
 *   - ja-JP：值与 zh-CN **完全相同**、含 CJK、且**不含假名**、长度 ≥ 6 ⇒ 占位。
 *     允许短“汉字词”（保存 / 判定 / 未保存）——这些是日语与中文本就同形，
 *     短词做不出可靠判别；长句若仍与中文一字不差、又没有一个假名，则必然是没翻。
 *   - zh-TW：用 OpenCC `s2tw` 做“不动点”判定——值必须经 s2tw 后保持不变。
 *     若 s2tw 会改动它，说明里面还残留**简体字**或未规范化的字形（如「组件」「请输入」），
 *     即该值没有真正转成繁体。s2tw 是上下文感知的，故「准入/批准/公里」等
 *     简繁同形词不会被误判（它们是 s2tw 的不动点）。
 *
 * 退出码非 0 即有占位。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import OpenCC from 'opencc-js'

// 繁体（台湾）转换器：用作 zh-TW 的“简体残留”探针（上下文感知，不会误伤简繁同形词）。
const toTw = OpenCC.Converter({ from: 'cn', to: 'tw' })

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const localesDir = path.join(__dirname, '..', 'src', 'locales')
// zh-CN 是源语言，逐语言判定“疑似未翻译”的目标只有这三种。
const TARGETS = ['en-US', 'ja-JP', 'zh-TW']
const MODULES = [
  'common', 'content', 'user', 'errand', 'trade', 'social',
  'payment', 'course', 'ai', 'validation', 'admin',
]

const HAS_CJK = /[\u4e00-\u9fff\u3040-\u30ff\uac00-\ud7af]/
const HAS_KANA = /[\u3040-\u30ff]/
// 只数汉字：技术复合词（"CPU使用率"）里汉字少，整句译文里汉字多——用它区分真假阳性。
const countHan = (s) => (s.match(/[\u4e00-\u9fff]/g) || []).length

function flatten(obj, prefix = '', out = {}) {
  for (const key of Object.keys(obj)) {
    const value = obj[key]
    const full = prefix ? `${prefix}.${key}` : key
    if (value && typeof value === 'object' && !Array.isArray(value)) flatten(value, full, out)
    else out[full] = value
  }
  return out
}

function loadModule(lang, mod) {
  const file = path.join(localesDir, lang, `${mod}.json`)
  if (!fs.existsSync(file)) return null
  return flatten(JSON.parse(fs.readFileSync(file, 'utf8')))
}

let violations = 0
for (const mod of MODULES) {
  const zh = loadModule('zh-CN', mod)
  if (!zh) continue
  for (const lang of TARGETS) {
    const target = loadModule(lang, mod)
    if (!target) continue
    for (const key of Object.keys(zh)) {
      const zv = zh[key]
      const tv = target[key]
      if (typeof zv !== 'string' || typeof tv !== 'string') continue
      if (lang === 'en-US') {
        if (HAS_CJK.test(tv)) {
          console.error(`  [${lang}/${mod}] ${key}: 英文译文含 CJK → "${tv}"`)
          violations += 1
        }
      } else if (lang === 'ja-JP') {
        // ja-JP：长“汉字串”且与 zh-CN 一字不差 ⇒ 占位（短同形词 / 技术复合词豁免）
        if (tv === zv && HAS_CJK.test(zv) && !HAS_KANA.test(tv) && countHan(tv) >= 6) {
          console.error(`  [${lang}/${mod}] ${key}: 日语译文与中文完全相同且无假名 → "${tv}"`)
          violations += 1
        }
      } else {
        // zh-TW：含简体残留（非 s2tw 不动点）⇒ 占位
        const normalized = toTw(tv)
        if (normalized !== tv) {
          console.error(`  [${lang}/${mod}] ${key}: 繁体译文含简体字残留 → "${tv}"（应为「${normalized}」）`)
          violations += 1
        }
      }
    }
  }
}

if (violations > 0) {
  console.error(`\n❌ 检测到 ${violations} 处疑似未翻译占位（en-US / ja-JP / zh-TW）。`)
  process.exit(1)
}
console.log('✅ 未检测到翻译占位（en-US 无 CJK；ja-JP 无整句中文残留；zh-TW 无简体字残留）')
