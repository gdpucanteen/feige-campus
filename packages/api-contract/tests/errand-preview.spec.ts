import { readFileSync } from 'node:fs'
import { expect, it } from 'vitest'
import { parse } from 'yaml'

const api = parse(readFileSync(new URL('../openapi.yaml', import.meta.url), 'utf8'))
const op = api.paths['/api/v2/admin/errand/orders/{id}/action-preview'].get

it('binds approval-free errand execution to the server preview version and revision', () => {
  const request = api.components.schemas.AdminOrderActionRequest
  expect(request.properties.expectedVersion).toMatchObject({ type: 'integer', format: 'int64', minimum: 0 })
  expect(request.properties.impactRevision).toMatchObject({ type: 'string', pattern: '^[a-f0-9]{64}$' })
})

it('shares one finite action vocabulary between the preview request and response', () => {
  const action = op.parameters.find((p: { name: string }) => p.name === 'action')
  expect(action.schema).toEqual(api.components.schemas.AdminErrandActionPreview.properties.action)
  const names = api.components.schemas.AdminErrandPreviewAction.enum
  expect(names).toHaveLength(10)
  expect(names.filter((name: string) => name.includes('DISPUTE'))).toEqual([
    'ERRAND_CONFIRM_DISPUTE_UPHOLD', 'ERRAND_CONFIRM_DISPUTE_REJECT',
    'ERRAND_POSTSALE_DISPUTE_UPHOLD', 'ERRAND_POSTSALE_DISPUTE_REJECT',
  ])
  expect(op.responses[200].headers['Cache-Control'].schema.const).toBe('no-store')
})

it('keeps nullable posted money and domain receipt distinct from submission', () => {
  const leg = api.components.schemas.AdminErrandActionImpact
  expect(leg.properties.posted.anyOf).toContainEqual({ type: 'null' })
  expect(leg.properties.domainReceipt.type).toBe('boolean')
  expect(leg.properties.disposition.enum).toContain('REGISTERED_NO_NEW')
})

it('exposes the frozen preview and all four dispute decisions in the approval contract', () => {
  const schemas = api.components.schemas
  expect(schemas.AdminApproval.properties.errandCommitment.anyOf).toEqual([
    { $ref: '#/components/schemas/AdminErrandActionPreview' }, { type: 'null' },
  ])
  for (const action of schemas.AdminErrandPreviewAction.enum.filter((value: string) => value.includes('DISPUTE'))) {
    expect(schemas.AdminApprovalAction.enum).toContain(action)
  }
})
