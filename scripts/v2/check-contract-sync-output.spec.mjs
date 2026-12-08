import test from 'node:test'
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { cpSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const repo = join(dirname(fileURLToPath(import.meta.url)), '..', '..')

test('contract gate preserves every finding and its final verdict through a slow output pipe', { timeout: 60000 }, async () => {
  const fixture = mkdtempSync(join(tmpdir(), 'contract-output-'))
  let child
  let resumeTimer
  let fallbackTimer
  try {
    for (const relative of [
      'scripts/v2/check-contract-sync.mjs',
      'packages/api-contract/openapi.yaml',
      'packages/api-contract/package.json',
      'packages/api-contract/src',
      'packages/api-contract/node_modules/yaml',
      'server-v2/feige-kernel/src/main/java',
      'server-v2/feige-web/src/main/java',
      'apps/admin/src/v2',
      'apps/mini-program/src/v2',
    ]) {
      const target = join(fixture, relative)
      mkdirSync(dirname(target), { recursive: true })
      cpSync(join(repo, relative), target, { recursive: true, dereference: true })
    }
    const count = 1500
    writeFileSync(join(fixture, 'apps/admin/src/v2/api/output-probe.ts'),
      Array.from({ length: count }, (_, index) =>
        `apiClient.get('/api/v2/output-probe-${index}')`).join('\n'))
    child = spawn(process.execPath, ['scripts/v2/check-contract-sync.mjs'], {
      cwd: fixture, stdio: ['ignore', 'pipe', 'pipe'], timeout: 30000, killSignal: 'SIGKILL',
    })
    let stdout = ''
    let stderr = ''
    child.stderr.setEncoding('utf8')
    child.stderr.on('data', (chunk) => { stderr += chunk })
    child.stderr.pause()
    fallbackTimer = setTimeout(() => child.stderr.resume(), 5000)
    child.stdout.setEncoding('utf8')
    child.stdout.once('data', () => {
      // Emulate a busy CI reader after the gate has finished computing findings.
      resumeTimer = setTimeout(() => child.stderr.resume(), 250)
    })
    child.stdout.on('data', (chunk) => { stdout += chunk })
    const result = await new Promise((resolve, reject) => {
      child.once('error', reject)
      child.once('close', (code, signal) => resolve({ code, signal }))
    })
    assert.equal(result.signal, null)
    assert.equal(result.code, 1)
    assert.match(stdout, /契约 \d+ 个操作/)
    const findings = [...stderr.matchAll(/^\s+✗ ([A-Z][A-Z0-9_]+):/gm)]
    const verdict = /\[check-contract-sync\] 失败：(\d+) 项未登记差异/.exec(stderr)
    assert.ok(verdict, `Missing final failure verdict; only received ${stderr.length} stderr characters`)
    assert.equal(findings.length, Number(verdict[1]), 'all reported findings must arrive before the verdict')
    assert.equal(findings.filter((finding) => finding[1] === 'CLIENT_UNBOUND').length, count)
  } finally {
    clearTimeout(resumeTimer)
    clearTimeout(fallbackTimer)
    if (child && child.exitCode === null && child.signalCode === null) child.kill('SIGKILL')
    rmSync(fixture, { recursive: true, force: true })
  }
})
