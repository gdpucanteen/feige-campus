import { readFileSync } from 'node:fs'
import { expect, it } from 'vitest'
import { parse } from 'yaml'

const contract = parse(readFileSync(new URL('../openapi.yaml', import.meta.url), 'utf8'))

it.each([
  ['/api/v2/admin/users/{subjectId}/sanctions', 'get', 200, 'AdminSchoolUserSanctionPage'],
  ['/api/v2/admin/users/{subjectId}/sanctions', 'post', 201, 'SchoolUserSanctionReceipt'],
  ['/api/v2/admin/users/{subjectId}/sanctions/preview', 'post', 200, 'SchoolUserSanctionPreview'],
  ['/api/v2/admin/users/{subjectId}/sanctions/{sanctionId}/revoke', 'post', 200, 'SchoolUserSanctionReceipt'],
  ['/api/v2/admin/sanction-appeals', 'get', 200, 'AdminSchoolSanctionAppealPage'],
  ['/api/v2/admin/sanction-appeals/{appealId}/decision', 'post', 200, 'AdminSchoolSanctionAppeal'],
  ['/api/v2/me/sanctions', 'get', 200, 'SelfSchoolUserSanctionPage'],
  ['/api/v2/me/sanctions/{sanctionId}/appeals', 'post', 201, 'SchoolUserSanctionReceipt'],
])('%s (%s) documents its success response', (path, method, status, schema) => {
  expect(contract.paths[path]?.[method]?.responses[status]?.content['application/json'].schema)
    .toEqual({ $ref: '#/components/schemas/' + schema })
})

it('documents only the server action directory and public receipt labels', () => {
  const adminActions = contract.components.schemas.AdminSchoolUserSanctionPage.properties.actions
  expect(adminActions.items.$ref).toBe('#/components/schemas/SchoolSanctionActionOption')
  expect(contract.components.schemas.SelfSchoolUserSanction.required).toContain('actionLabels')
  expect(contract.components.schemas.SelfSchoolUserSanction.properties.actionLabels.items.required)
    .toEqual(['actionKey', 'label'])
})

it('documents a fixed OPEN queue and versioned MFA appeal decisions with readable action labels', () => {
  const queue = contract.paths['/api/v2/admin/sanction-appeals'].get
  expect(queue.parameters).toEqual([
    { $ref: '#/components/parameters/SanctionCursor' },
    { $ref: '#/components/parameters/Limit' },
  ])
  const decision = contract.paths['/api/v2/admin/sanction-appeals/{appealId}/decision'].post
  expect(decision.parameters.some((parameter: { $ref?: string }) => parameter.$ref === '#/components/parameters/IdempotencyKey')).toBe(true)
  const request = contract.components.schemas.SchoolUserSanctionAppealDecisionRequest
  expect(request.required).toEqual(['expectedAppealVersion', 'expectedSanctionVersion', 'uphold', 'reviewReason'])
  expect(request.properties.otpCode).toBeDefined()
  const response = contract.components.schemas.AdminSchoolSanctionAppeal
  expect(response.required).toContain('actionLabels')
  expect(response.properties.actionLabels.items.required).toEqual(['actionKey', 'label'])
  expect(response.properties.status.enum).toEqual(['OPEN', 'UPHELD', 'REJECTED'])
  expect(contract.components.schemas.SelfSchoolUserSanction.required).toContain('appealStatus')
  expect(contract.components.schemas.SelfSchoolUserSanction.properties.appealReviewReason)
    .toMatchObject({ description: '仅本人可见的裁决理由' })
})
