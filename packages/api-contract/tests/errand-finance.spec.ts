import { readFileSync } from 'node:fs'
import { expect, it } from 'vitest'
import { parse } from 'yaml'

const contract = parse(readFileSync(new URL('../openapi.yaml', import.meta.url), 'utf8'))
const root = '/api/v2/admin/errand/orders/{id}/finance'

it('documents all three funding paths for the domain-registered amount', () => {
  const paid = contract.components.schemas.AdminErrandFinanceSummary.properties.paidMinor.description
  for (const path of ['DIRECT', 'SOURCE_TICKET', 'SELLER_ADVANCE']) expect(paid).toContain(path)
})

it.each([
  ['', 'AdminErrandFinanceSummary'],
  ['/facts', 'AdminErrandFinancePage'],
  ['/actions/{auditLogId}', 'AdminErrandFinanceAction'],
])('binds the financial GET %s to its restricted projection', (path, name) => {
  const op = contract.paths[root + path].get
  expect(op.responses[200].content['application/json'].schema.$ref).toBe('#/components/schemas/' + name)
  expect(op.description).toContain('trade.orders')
  expect(contract.components.schemas[name].additionalProperties).toBe(false)
})

it('bounds each detail request and limits audit results to the public receipt', () => {
  const params = contract.paths[root + '/facts'].get.parameters
  expect(params.find((p: { name: string }) => p.name === 'kind').schema.enum)
    .toEqual(['PAYMENTS', 'REFUNDS', 'SETTLEMENTS', 'LEDGER', 'RIDERS', 'AUDIT'])
  expect(params.find((p: { name: string }) => p.name === 'limit').schema.maximum).toBe(100)
  expect(Object.keys(contract.components.schemas.AdminErrandFinanceAction.properties).sort())
    .toEqual(['action', 'auditLogId', 'occurredAt', 'outcome'])
})
