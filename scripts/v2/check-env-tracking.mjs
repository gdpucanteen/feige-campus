#!/usr/bin/env node

/**
 * R-10 环境文件跟踪门禁（2026-10-20 权威审计）。
 *
 * 背景：.gitignore 写了「本地 env 不入库」，但 .env.development / .env.production /
 * .mvn-settings-local.xml 三个文件实际被 git 跟踪——规则与实况相反，未来填入真实值
 * 会直接入库。修法分两步：`git rm --cached` 解除跟踪（保留本地文件）+ 本门禁防止回潮。
 *
 * 判据（只看 git index，不看工作区是否还有本地副本）：
 *   - 允许：*.example / *.sample / *.template（模板必须入库）
 *   - 拒绝：路径段为 .env 或 .env.<后缀> 的本地文件、.mvn-settings-local.xml
 *   - 例外：docker-v2/.env.example、apps 下任意子目录的 .env.example 等模板
 *
 * 用法：node scripts/v2/check-env-tracking.mjs [--selftest]
 */
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { dirname, join } from 'node:path'

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..', '..')

/** @param {string} path */
export function isTrackedLocalEnv(path) {
    const normalized = path.replaceAll('\\', '/')
    const base = normalized.split('/').pop() ?? ''
    if (base === '.env.example' || base.endsWith('.env.example')) return false
    if (base.endsWith('.example') || base.endsWith('.sample') || base.endsWith('.template')) return false
    if (base === '.mvn-settings-local.xml') return true
    if (base === '.env') return true
    return base.startsWith('.env.')
}

function trackedPaths() {
    const result = spawnSync('git', ['ls-files', '-z'], { cwd: ROOT, encoding: 'utf8' })
    if (result.status !== 0) {
        throw new Error(`git ls-files 失败: ${result.stderr || result.status}`)
    }
    return result.stdout.split('\0').filter(Boolean)
}

function selfTest() {
    const cases = [
        ['.env', true],
        ['.env.production', true],
        ['apps/admin/.env.production', true],
        ['docker-v2/.env', true],
        ['.mvn-settings-local.xml', true],
        ['.env.example', false],
        ['docker-v2/.env.example', false],
        ['apps/admin/.env.example', false],
        ['env.example', false],
        ['server-v2/src/main/resources/application.yml', false],
        ['docs/envs.md', false],
    ]
    let failed = 0
    for (const [input, expected] of cases) {
        const actual = isTrackedLocalEnv(input)
        if (actual !== expected) {
            failed++
            console.error(`SELFTEST FAIL ${input}: expected ${expected}, got ${actual}`)
        }
    }
    if (failed > 0) {
        console.error(`[check-env-tracking] selftest 失败：${failed} 项`)
        process.exit(1)
    }
    console.log(`[check-env-tracking] selftest 通过：${cases.length} 项断言（含模板/嵌套/本地三态）`)
}

function main() {
    if (process.argv.includes('--selftest')) {
        selfTest()
        return
    }
    const offenders = trackedPaths().filter(isTrackedLocalEnv)
    if (offenders.length > 0) {
        console.error('[check-env-tracking] 以下本地环境文件被 git 跟踪（应改为本地文件，模板走 *.example）：')
        for (const path of offenders) console.error(`  - ${path}`)
        console.error('修法：git rm --cached <path>（保留工作区文件），确认 .gitignore 覆盖后再提交。')
        process.exit(1)
    }
    console.log('[check-env-tracking] 通过：git index 中没有本地 env/本地 Maven settings（模板除外）')
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
    main()
}
