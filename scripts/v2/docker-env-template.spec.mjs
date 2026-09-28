import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

const scriptDirectory = dirname(fileURLToPath(import.meta.url))
const templatePath = resolve(scriptDirectory, '../../docker-v2/.env.example')

test('docker compose storage profile variables are declared in the shipped env template', () => {
  const template = readFileSync(templatePath, 'utf8')
  const declaredKeys = new Set(
    [...template.matchAll(/^\s*([A-Z][A-Z0-9_]*)=/gm)].map((match) => match[1]),
  )

  assert.equal(declaredKeys.has('OSS_ACCESS_KEY'), true)
  assert.equal(declaredKeys.has('OSS_SECRET_KEY'), true)
})
