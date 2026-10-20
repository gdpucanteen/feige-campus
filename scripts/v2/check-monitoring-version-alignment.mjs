#!/usr/bin/env node

/**
 * R-18 建议 B：CI 里 promtool/amtool 的校验镜像 tag 必须与运行栈（docker compose）一致。
 *
 * 背景：2026-10-20 审计 R-18 发现 CI 用 prom/prometheus:v2.54.0 + prom/alertmanager:v0.27.0 校验，
 * 而 compose 运行 v3.13.0 / v0.34.1——校验面与运行面跨 major/minor 漂移，校验通过不代表运行配置可装载。
 * 建议 A 已在 2026-10-20 把 CI tag 对齐；本门禁防止再次漂移（例如 Dependabot 只升 compose 或只升 CI）。
 *
 * 判据：
 *   - ci-v2.yml 中出现的 prom/prometheus:<tag> 与 prom/alertmanager:<tag> 必须存在；
 *   - docker-v2/docker-compose.yml 中对应镜像 tag 必须存在；
 *   - 同一组件在 CI 内的所有出现必须同一 tag（4 处 promtool 不能升一半）；
 *   - 两文件的 tag 必须逐字相等（不是"看起来像同一版本"）；
 *   - CI 中不得再出现 R-18 审计登记的旧 tag（v2.54.0 / v0.27.0）。
 *
 * 用法：node scripts/v2/check-monitoring-version-alignment.mjs [--selftest]
 * 退出码：0 通过；1 漂移；2 输入文件读不到。
 */
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const CI_FILE = join(ROOT, '.github', 'workflows', 'ci-v2.yml')
const COMPOSE_FILE = join(ROOT, 'docker-v2', 'docker-compose.yml')
const COMPONENTS = ['prom/prometheus', 'prom/alertmanager']
const FORBIDDEN_TAGS = { 'prom/prometheus': ['v2.54.0'], 'prom/alertmanager': ['v0.27.0'] }

const IMAGE_RE = /(prom\/prometheus|prom\/alertmanager):([A-Za-z0-9._-]+)/g

/** @param {string} text @returns {Record<string, string[]>} component -> unique tags in order of appearance */
export function collectTags(text) {
    const tags = Object.fromEntries(COMPONENTS.map((c) => [c, []]))
    for (const match of text.matchAll(IMAGE_RE)) {
        const [, component, tag] = match
        if (!tags[component].includes(tag)) tags[component].push(tag)
    }
    return tags
}

/**
 * @param {{ci: Record<string,string[]>, compose: Record<string,string[]>}} input
 * @returns {string[]} problems
 */
export function compareTagSets({ ci, compose }) {
    const problems = []
    for (const component of COMPONENTS) {
        const ciTags = ci[component] ?? []
        const composeTags = compose[component] ?? []
        if (ciTags.length === 0) problems.push(`${component}: ci-v2.yml 中找不到该镜像（校验步骤被删？）`)
        if (composeTags.length === 0) problems.push(`${component}: docker-compose.yml 中找不到该镜像（运行栈被删？）`)
        if (new Set(ciTags).size > 1) {
            problems.push(`${component}: ci-v2.yml 内出现多个 tag（${ciTags.join(', ')}）——同一组件不能只升一半`)
        }
        if (new Set(composeTags).size > 1) {
            problems.push(`${component}: docker-compose.yml 内出现多个 tag（${composeTags.join(', ')}）`)
        }
        const ciTag = ciTags[0]
        const composeTag = composeTags[0]
        if (ciTag && composeTag && ciTag !== composeTag) {
            problems.push(`${component}: CI 校验 tag=${ciTag} 与运行 tag=${composeTag} 不一致（R-18 漂移）`)
        }
        for (const forbidden of FORBIDDEN_TAGS[component] ?? []) {
            if (ciTags.includes(forbidden)) problems.push(`${component}: CI 仍在使用 R-18 登记的旧 tag ${forbidden}`)
        }
    }
    return problems
}

function selfTest() {
    const cases = [
        {
            name: 'aligned',
            input: {
                ci: { 'prom/prometheus': ['v3.13.0'], 'prom/alertmanager': ['v0.34.1'] },
                compose: { 'prom/prometheus': ['v3.13.0'], 'prom/alertmanager': ['v0.34.1'] },
            },
            expectedProblems: 0,
        },
        {
            name: 'drift',
            input: {
                ci: { 'prom/prometheus': ['v2.54.0'], 'prom/alertmanager': ['v0.27.0'] },
                compose: { 'prom/prometheus': ['v3.13.0'], 'prom/alertmanager': ['v0.34.1'] },
            },
            expectedProblems: 4,
        },
        {
            name: 'half-upgraded',
            input: {
                ci: { 'prom/prometheus': ['v3.13.0', 'v2.54.0'], 'prom/alertmanager': ['v0.34.1'] },
                compose: { 'prom/prometheus': ['v3.13.0'], 'prom/alertmanager': ['v0.34.1'] },
            },
            expectedProblems: 2,
        },
        {
            name: 'missing-ci',
            input: {
                ci: { 'prom/prometheus': [], 'prom/alertmanager': ['v0.34.1'] },
                compose: { 'prom/prometheus': ['v3.13.0'], 'prom/alertmanager': ['v0.34.1'] },
            },
            expectedProblems: 1,
        },
    ]
    let failed = 0
    for (const testCase of cases) {
        const problems = compareTagSets(testCase.input)
        if (problems.length !== testCase.expectedProblems) {
            failed++
            console.error(`SELFTEST FAIL ${testCase.name}: expected ${testCase.expectedProblems} problems, got ${problems.length}: ${problems.join(' | ')}`)
        }
    }
    if (failed > 0) {
        console.error(`[check-monitoring-version-alignment] selftest 失败：${failed}/${cases.length}`)
        process.exit(1)
    }
    console.log(`[check-monitoring-version-alignment] selftest 通过：${cases.length} 组夹具（对齐/漂移/半升级/缺失）`)
}

function main() {
    if (process.argv.includes('--selftest')) {
        selfTest()
        return
    }
    let ciText
    let composeText
    try {
        ciText = readFileSync(CI_FILE, 'utf8')
        composeText = readFileSync(COMPOSE_FILE, 'utf8')
    } catch (error) {
        console.error(`[check-monitoring-version-alignment] 读不到输入文件：${error.message}`)
        process.exit(2)
    }
    const problems = compareTagSets({ ci: collectTags(ciText), compose: collectTags(composeText) })
    if (problems.length > 0) {
        console.error('[check-monitoring-version-alignment] 监控校验镜像与运行栈版本不一致：')
        for (const problem of problems) console.error(`  - ${problem}`)
        process.exit(1)
    }
    console.log('[check-monitoring-version-alignment] 通过：CI promtool/amtool 校验镜像 tag 与 compose 运行镜像逐字一致')
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
    main()
}
