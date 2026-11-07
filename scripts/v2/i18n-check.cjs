/* global require, process */
/* eslint-disable no-console */
/**
 * i18n 三语对账（P2 修复 2026-11-07）：
 *
 * 此前版本三个假信心缺口：
 *   1. 硬编码绝对路径（换机器即 ERR）——改为相对本脚本定位仓库根；
 *   2. 只统计每个文件第一个顶层键的 children 数——深层缺键完全不响；
 *   3. mods 漏 `mini`（组局/评论等 C 端键所在命名空间不进检查）。
 *
 * 现口径：对每个模块做**叶子键全量 parity**（深扁平化路径集合逐语言差集）+
 * `{x}` 占位符集合比对；发现缺失/多余/占位符失配时逐条打印并以退出码 1 失败
 * （供 CI 直接消费）。某语言目录缺模块文件时按"缺失"对账。
 */
const fs = require('fs')
const path = require('path')

const base = path.join(__dirname, '..', '..', 'packages', 'i18n', 'src', 'locales')
if (!fs.existsSync(base)) {
    console.error('[i18n-check] locales 目录不存在: ' + base)
    process.exit(1)
}
// 只认 BCP-47 形态的目录名（zh-CN/en-US/ja-JP/zh-TW…），排除 .mimosa 等工具状态目录
const langs = fs.readdirSync(base)
    .filter((entry) => /^[a-z]{2}(-[A-Z]{2})?$/.test(entry) && fs.statSync(path.join(base, entry)).isDirectory())
    .sort()
// 模块 = 基准语言（zh-CN）目录下的全部顶层 json（新增模块自动进检查，不再手工维护清单）
const mods = fs.readdirSync(path.join(base, 'zh-CN'))
    .filter((file) => file.endsWith('.json'))
    .map((file) => file.slice(0, -'.json'.length))
    .sort()

/** 深扁平化为叶子路径集合（"mini.tpl.party" 形态）。 */
function flatten(value, prefix, out) {
    for (const key of Object.keys(value)) {
        if (key.startsWith('@')) continue // '@review' 等元数据键不参与对账
        const node = value[key]
        const at = prefix ? prefix + '.' + key : key
        if (node !== null && typeof node === 'object' && !Array.isArray(node)) {
            flatten(node, at, out)
        } else {
            out.add(at)
        }
    }
    return out
}

/** 文案里的 {x} 占位符集合。 */
function placeholders(text) {
    return new Set(String(text).match(/\{[a-zA-Z0-9]+\}/g) || [])
}

let failures = 0
console.log('Module      | ' + langs.join(' | '))
console.log('------------|' + langs.map(() => '------').join('|'))

for (const mod of mods) {
    const trees = {}
    const leaves = {}
    for (const lang of langs) {
        const file = path.join(base, lang, mod + '.json')
        let tree
        try {
            tree = JSON.parse(fs.readFileSync(file, 'utf8'))
        } catch {
            tree = null
        }
        trees[lang] = tree
        leaves[lang] = tree ? flatten(tree, '', new Set()) : null
    }
    const baseline = 'zh-CN'
    if (!leaves[baseline]) {
        console.log(`${mod.padEnd(11)} | zh-CN 基准文件缺失或非法`)
        failures += 1
        continue
    }
    console.log(`${mod.padEnd(11)} | ` + langs.map((lang) => String(leaves[lang] ? leaves[lang].size : 'ERR')).join(' | '))

    for (const lang of langs) {
        if (lang === baseline) continue
        if (!leaves[lang]) {
            console.log(`  [${lang}] ${mod}.json 缺失或非法`)
            failures += 1
            continue
        }
        for (const key of leaves[baseline]) {
            if (!leaves[lang].has(key)) {
                console.log(`  [${lang}] 缺键 ${mod}:${key}`)
                failures += 1
            }
        }
        for (const key of leaves[lang]) {
            if (!leaves[baseline].has(key)) {
                console.log(`  [${lang}] 多余键 ${mod}:${key}（基准无此键）`)
                failures += 1
            }
        }
        // 占位符 parity：同键三语的 {x} 集合必须一致
        const flatBaseline = {}
        const stack = [[trees[baseline], '']]
        while (stack.length) {
            const [node, prefix] = stack.pop()
            for (const key of Object.keys(node)) {
                const at = prefix ? prefix + '.' + key : key
                const child = node[key]
                if (child !== null && typeof child === 'object' && !Array.isArray(child)) {
                    stack.push([child, at])
                } else {
                    flatBaseline[at] = child
                }
            }
        }
        const flatLang = {}
        const stackLang = [[trees[lang], '']]
        while (stackLang.length) {
            const [node, prefix] = stackLang.pop()
            for (const key of Object.keys(node)) {
                const at = prefix ? prefix + '.' + key : key
                const child = node[key]
                if (child !== null && typeof child === 'object' && !Array.isArray(child)) {
                    stackLang.push([child, at])
                } else {
                    flatLang[at] = child
                }
            }
        }
        for (const key of Object.keys(flatBaseline)) {
            if (!(key in flatLang)) continue
            const expected = placeholders(flatBaseline[key])
            const actual = placeholders(flatLang[key])
            const same = expected.size === actual.size && [...expected].every((token) => actual.has(token))
            if (!same) {
                console.log(`  [${lang}] 占位符失配 ${mod}:${key} 基准 ${[...expected].join(',')} 实际 ${[...actual].join(',') || '（无）'}`)
                failures += 1
            }
        }
    }
}

if (failures > 0) {
    console.log(`\n[i18n-check] 失败：${failures} 处差异`)
    process.exit(1)
}
console.log(`\n[i18n-check] 通过：${mods.length} 模块 × ${langs.length} 语言叶子键与占位符全量一致`)
