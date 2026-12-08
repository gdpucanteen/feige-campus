/**
 * 内容状态标签用例：契约五值标签、域外取值回显、公开态判定、详情路径构造。
 * 「全端只有一处构造点/一处字面量」这类跨文件棘轮见 consistency-ratchet.spec.ts。
 */
import { describe, expect, it } from 'vitest'
import { contentDetailPath, contentStateLabel, isPublicContentState } from './content-status'

describe('v2 内容状态标签', () => {
  it('契约五值全部有中文标签（公开读路径词汇，非领域六值）', () => {
    expect(contentStateLabel('PENDING_REVIEW')).toBe('审核中')
    expect(contentStateLabel('PUBLISHED')).toBe('已发布')
    expect(contentStateLabel('FOLDED')).toBe('已折叠')
    expect(contentStateLabel('REMOVED')).toBe('已下架')
    expect(contentStateLabel('DELETED')).toBe('已删除')
  })

  it('领域枚举名不是客户端词汇：DRAFT/ARCHIVED 如实回显，不冒充审核中', () => {
    // 交付层会把 DRAFT/ARCHIVED 折成 PENDING_REVIEW/REMOVED；若客户端真收到原始名，
    // 说明契约与交付层不一致，此时"回显原文"比"猜一个标签"更利于定位。
    expect(contentStateLabel('DRAFT')).toBe('DRAFT')
    expect(contentStateLabel('ARCHIVED')).toBe('ARCHIVED')
  })

  it('缺失与空串返回空标签，不显示占位状态名', () => {
    expect(contentStateLabel(null)).toBe('')
    expect(contentStateLabel(undefined)).toBe('')
    expect(contentStateLabel('')).toBe('')
  })

  it('只有 PUBLISHED 是公开可读态', () => {
    expect(isPublicContentState('PUBLISHED')).toBe(true)
    expect(isPublicContentState('PENDING_REVIEW')).toBe(false)
    expect(isPublicContentState('REMOVED')).toBe(false)
    expect(isPublicContentState('DELETED')).toBe(false)
    expect(isPublicContentState(null)).toBe(false)
    expect(isPublicContentState(undefined)).toBe(false)
  })

  it('详情路径唯一构造点', () => {
    expect(contentDetailPath('ct-1')).toBe('/v2/pages/content-detail/index?id=ct-1')
    expect(contentDetailPath('ct-1', 'cm-1')).toBe('/v2/pages/content-detail/index?id=ct-1&commentId=cm-1')
    expect(contentDetailPath('ct-1', undefined, 'actors')).toBe('/v2/pages/content-detail/index?id=ct-1&focus=actors')
  })
})
