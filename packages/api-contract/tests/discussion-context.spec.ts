import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { parse } from 'yaml'

const spec = parse(readFileSync(new URL('../openapi.yaml', import.meta.url), 'utf8'))
const events = parse(readFileSync(new URL('../events/notification.yaml', import.meta.url), 'utf8')).events

it('私聊详情与历史定位提供请求额度、双向分页和对端读到的消息', () => {
  expect(spec.paths['/api/v2/dm/conversations/{id}']?.get.operationId).toBe('getDmConversation')
  expect(spec.paths['/api/v2/dm/conversations/{id}/messages/{messageId}/context']?.get.operationId)
    .toBe('getDmMessageContext')
  const schemas = spec.components.schemas
  expect(schemas.DmConversation.properties.requestRole.enum).toEqual(['NONE', 'OPENER', 'RECIPIENT'])
  expect(schemas.DmMessageContext.properties.items.maxItems).toBe(41)
  expect(schemas.DmReadState.properties.peerReadThroughMessageId.$ref).toMatch(/UuidV7$/)
  expect(schemas.DmUnreadSummary.properties.unreadConversations.minimum).toBe(0)
})

it('到期商品会话摘要只承载标题、价格和币种，旧会话响应可省略', () => {
  const { DmConversation, ExpiredListingSummary } = spec.components.schemas
  expect(DmConversation.properties.listingHistory.$ref).toBe('#/components/schemas/ExpiredListingSummary')
  expect(DmConversation.required).not.toContain('listingHistory')
  expect(ExpiredListingSummary.additionalProperties).toBe(false)
  expect(ExpiredListingSummary.required).toEqual(['title', 'priceAmountMinor', 'currency'])
  expect(Object.keys(ExpiredListingSummary.properties)).toEqual(ExpiredListingSummary.required)
})

describe('评论定位与互动通知契约', () => {
  it('保留实际目标、匿名公开作者和有界双向游标', () => {
    const schemas = spec.components.schemas
    expect(schemas.Comment.properties.replyTarget.properties.author.$ref).toMatch(/AuthorSnapshotPublic$/)
    expect(schemas.Comment.properties.replyTarget.properties.excerpt.maxLength).toBe(120)
    expect(schemas.CommentContext.properties.items.maxItems).toBe(41)
    const operation = spec.paths['/api/v2/comments/{id}/context'].get
    expect(operation.parameters.filter((p: { name?: string }) => p.name).map((p: { schema: { maximum: number } }) => p.schema.maximum))
      .toEqual([20, 20])
    expect(schemas.CommentCreateRequest.properties.mentions.maxItems).toBe(10)
    expect(schemas.CommentReplyRequest.properties.mentions.maxItems).toBe(10)
  })

  it('事件旧字段可重放，成员级标读与分类全读各按自己的事实', () => {
    const issued = events['notification.issued']
    expect(issued.eventVersion).toBe(1)
    expect(issued.payload.required).toEqual(['recipientId', 'action', 'targetId', 'scopedIdempotencyKey'])
    expect(issued.payload.properties.route.maxLength).toBe(255)
    const schemas = spec.components.schemas
    expect(schemas.Notification.properties.memberIds.maxItems).toBe(schemas.NotificationReadBatchRequest.properties.notificationIds.maxItems)
    for (const path of ['/api/v2/notifications/read-all', '/api/v2/notifications/platform/read-all']) {
      expect(spec.paths[path].put.parameters).toContainEqual(expect.objectContaining({ in: 'query', name: 'category' }))
    }
  })
})
