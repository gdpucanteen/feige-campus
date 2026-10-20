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
 *   - ja-JP：值为以下任一 ⇒ 占位：
 *       (a) 与 zh-CN **完全相同**、含 CJK、**不含假名**，且汉字数 ≥ 6
 *           ——长句若与中文一字不差、又没有一个假名，必然是没翻；
 *       (b) 与 zh-CN **完全相同**、**不含假名**，且以「成功 / 失败 / 完成」结尾、汉字数 ≥ 3
 *           ——这是**动补结构**（保存成功 / 更新失败），中文里是「动 + 结果」的句子，
 *           日语不这样表达（应作「保存しました」「更新に失敗しました」）。此类**不适用短词豁免**：
 *           豁免只针对「保存 / 判定 / 未保存」这类中日同形的**名词**，
 *           而动补结构无论多短都是漏译。（2026-10-12 第十九轮 P3 补）
 *       (c) 含**简体专有字**（`SIMPLIFIED_ONLY_CHARS`）——抓「含假名、非逐字相同，
 *           却夹带中文词」的漏译（真实案例「跑腿配送」「権限セットごとに分组」）。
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
  'payment', 'course', 'ai', 'validation', 'admin', 'mini',
]

const HAS_CJK = /[\u4e00-\u9fff\u3040-\u30ff\uac00-\ud7af]/
const HAS_KANA = /[\u3040-\u30ff]/
// 只数汉字：技术复合词（"CPU使用率"）里汉字少，整句译文里汉字多——用它区分真假阳性。
const countHan = (s) => (s.match(/[\u4e00-\u9fff]/g) || []).length
// 动补结构尾（中文「动 + 结果」）：日语不这样表达，短词豁免对它不适用。
const VERB_RESULT_TAIL = /(成功|失败|完成)$/

/**
 * 简体中文专用字：日语**从不使用**这些字形（日语另有标准字形，或该字根本不见于日语汉字表）。
 * 用途：ja-JP 的第三道探针，抓「含假名、与 zh-CN 非逐字相同，却夹带中文词」的漏译
 * （真实案例：「跑腿配送」「権限セットごとに分组」）——前两类判据（逐字相同 / 无假名长串）对它无效。
 * 维护约定：本表为**经验性高置信表**；新增条目后必须跑一次本门禁，
 * 确认对现存语料零误报（首次构建时即以此法剔除了「称/据/丑/冲/胆/触/辞/准/淀」等
 * 在日语中另有合法用法的假阳性字）。
 */
const SIMPLIFIED_ONLY_CHARS = new Set(
  (
    '跑腿组户这们请输认让说过图门电车见时间对现从个东头发无关长问应该团议员单传处备变边举义艺觉奖库广历归还环极价课扩乐类离联领论卖满难迁亲轻权荣软扫设胜实势释术态讨铁听统围为伟卫闻稳务误乡详响项谢兴许压亚严颜阳养样药页亿忆优邮鱼语预园圆远愿杂灾赞脏则泽赠张帐贞针诊阵郑证织职执纸质钟种众诸驻专转庄资总纵钻层场偿尘陈惩迟错达带贷弹导岛敌递缔顶订动冻读队顿夺恶儿尔罚烦饭范贩访纺飞废费纷奋丰风妇复盖刚钢纲构购顾关观馆惯贯规轨贵产仅伤伪侧侦债倾书买临丽习乔乌丝网积级纪纯纳纽线练细终经绍绝继绩维绿缓编缘缩罗罢肃脉脑脸舰节苹获营萧虑虽蚀蚁蜡蝇衅补闭闲阶际陆险隐雏雾韩韦顺顽颁颂频颗题额颠飘饥饮饰饱饿验骂骄骆骗骤鲁鲜鸟鸡鸦鹤鹰齿龄龙龟赵趋跃轮载较辑辖辗辩辽运进违连迹选逻遗邻酝鉴钉钓钥钱铃铅铐铜银铺链销锁锅锋锦键镇镜闯闷闹阅阴贝计训讯记讲讳讶评识诉词译试诗询谁调谈谊谋谎谐谓谚谜谱疯储础聪丛凑灿苍缠尝荡邓涤窜岗档垫够赶巩沟钩衬筹冯讽凤'
  ).split(''),
)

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
        // ja-JP：长“汉字串”且与 zh-CN 一字不差 ⇒ 占位；动补结构（〜成功/〜失败/〜完成）
        // 无论长短一律不豁免（短同形名词 / 技术复合词才豁免）。
        const verbatim = tv === zv && HAS_CJK.test(zv) && !HAS_KANA.test(tv)
        const longHan = countHan(tv) >= 6
        const verbResult = VERB_RESULT_TAIL.test(tv) && countHan(tv) >= 3
        if (verbatim && (longHan || verbResult)) {
          console.error(`  [${lang}/${mod}] ${key}: 日语译文与中文完全相同且无假名 → "${tv}"`)
          violations += 1
        }
        // 第三道探针：夹带「简体专有字」（多为整词漏译，如「跑腿」「分组」）。
        const cnOnly = [...new Set(tv.split('').filter((c) => SIMPLIFIED_ONLY_CHARS.has(c)))]
        if (cnOnly.length > 0) {
          console.error(`  [${lang}/${mod}] ${key}: 日语译文含简体专有字「${cnOnly.join('')}」→ "${tv}"`)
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
