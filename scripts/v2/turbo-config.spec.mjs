import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const turboConfig = JSON.parse(
  readFileSync(resolve(process.cwd(), 'turbo.json'), 'utf8'),
)

test('type-check waits for the package build task', () => {
  const dependencies = turboConfig.tasks['type-check']?.dependsOn ?? []

  assert.ok(
    dependencies.includes('build'),
    'type-check must depend on the package-local build to avoid concurrent dist writes',
  )
})

test('mini-program build cache contains only WeChat artifacts', () => {
  const miniConfig = JSON.parse(
    readFileSync(resolve(process.cwd(), 'apps/mini-program/turbo.json'), 'utf8'),
  )
  assert.deepEqual(miniConfig.tasks.build.outputs, ['dist-weapp/**'])
})
