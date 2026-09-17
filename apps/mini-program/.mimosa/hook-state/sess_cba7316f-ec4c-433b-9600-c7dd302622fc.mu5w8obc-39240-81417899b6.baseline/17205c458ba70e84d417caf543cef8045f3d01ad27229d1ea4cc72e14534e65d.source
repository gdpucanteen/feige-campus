/**
 * 跨校发帖表单逻辑测试 — P1-12（标题/话题标签/匿名/可见范围）
 * 后端契约: ContentPublishDTO（title @NotBlank ≤100；topicTags 逗号分隔 ≤120，
 * 最多 5 个、每个 ≤20；isAnonymous=true 覆盖 contentType=2；visibleRange 0=公开/1=仅自己）
 */
import { describe, it, expect } from 'vitest'
import {
  TITLE_MAX_LENGTH,
  TOPIC_TAG_MAX_COUNT,
  VISIBLE_RANGE,
  parseTopicTags,
  buildTopicTagsPayload,
  mergeTopicTags,
  removeTopicTag,
  validatePublishForm,
  buildPublishPayload,
  type PublishFormState,
} from './publish-form'

const makeForm = (overrides: Partial<PublishFormState> = {}): PublishFormState => ({
  title: '出二手自行车',
  contentText: '九成新，校内自提',
  plateId: 3,
  topicInput: '',
  selectedTopics: [],
  isAnonymous: false,
  visibleRange: VISIBLE_RANGE.PUBLIC,
  ...overrides,
})

describe('parseTopicTags 话题输入解析', () => {
  it('支持逗号/全角逗号/井号/全角井号/顿号混合分隔', () => {
    expect(parseTopicTags('考研 #实习，校园、二手#')).toEqual(['考研', '实习', '校园', '二手'])
  })

  it('去空、去重并修剪空白', () => {
    expect(parseTopicTags('  考研 , ,实习, 考研 #实习 ')).toEqual(['考研', '实习'])
  })

  it('最多保留 5 个标签，每个截断到 20 字符', () => {
    const longTag = 'a'.repeat(30)
    const tags = parseTopicTags([longTag, 'b', 'c', 'd', 'e', 'f'].join(','))
    expect(tags).toHaveLength(TOPIC_TAG_MAX_COUNT)
    expect(tags[0]).toHaveLength(20)
  })

  it('空输入返回空数组', () => {
    expect(parseTopicTags('')).toEqual([])
    expect(parseTopicTags('###,,')).toEqual([])
  })
})

describe('话题载荷组装', () => {
  it('buildTopicTagsPayload: 无标签不下发（undefined），有标签逗号拼接', () => {
    expect(buildTopicTagsPayload([])).toBeUndefined()
    expect(buildTopicTagsPayload(['考研', '实习'])).toBe('考研,实习')
  })

  it('mergeTopicTags: 合并已选 chips 与新输入并去重、受上限约束', () => {
    expect(mergeTopicTags(['考研'], '实习 #考研')).toEqual(['考研', '实习'])
    expect(mergeTopicTags(['1', '2', '3', '4', '5'], '6')).toHaveLength(5)
  })

  it('removeTopicTag: 移除指定话题', () => {
    expect(removeTopicTag(['考研', '实习'], '考研')).toEqual(['实习'])
  })
})

describe('validatePublishForm 表单校验（对齐后端 @NotBlank/@Size）', () => {
  it('标题缺失 → 拦截在 title 字段', () => {
    const res = validatePublishForm(makeForm({ title: '   ' }))
    expect(res.ok).toBe(false)
    expect(res.field).toBe('title')
  })

  it(`标题超过 ${TITLE_MAX_LENGTH} 字 → 拦截`, () => {
    const res = validatePublishForm(makeForm({ title: '标'.repeat(TITLE_MAX_LENGTH + 1) }))
    expect(res.ok).toBe(false)
    expect(res.field).toBe('title')
  })

  it('正文缺失 → 拦截在 contentText 字段', () => {
    const res = validatePublishForm(makeForm({ contentText: ' ' }))
    expect(res.ok).toBe(false)
    expect(res.field).toBe('contentText')
  })

  it('合法表单通过', () => {
    expect(validatePublishForm(makeForm()).ok).toBe(true)
  })
})

describe('buildPublishPayload 请求体映射（ContentPublishParams）', () => {
  it('标题 trim、plateId 转字符串、匿名与可见范围正确映射', () => {
    const payload = buildPublishPayload(
      makeForm({ title: '  标题  ', isAnonymous: true, visibleRange: VISIBLE_RANGE.SELF_ONLY }),
      [],
    )
    expect(payload.title).toBe('标题')
    expect(payload.plateId).toBe('3')
    expect(payload.isAnonymous).toBe(true)
    expect(payload.visibleRange).toBe(VISIBLE_RANGE.SELF_ONLY)
    expect(payload).not.toHaveProperty('mediaUrls')
    expect(payload.topicTags).toBeUndefined()
  })

  it('非法 visibleRange 回退为公开(0)', () => {
    const payload = buildPublishPayload(makeForm({ visibleRange: 99 }), [])
    expect(payload.visibleRange).toBe(VISIBLE_RANGE.PUBLIC)
  })

  it('chips + 输入框话题合并进 topicTags（逗号分隔，符合后端格式）', () => {
    const payload = buildPublishPayload(
      makeForm({ selectedTopics: ['考研'], topicInput: '实习, 校园' }),
      [],
    )
    expect(payload.topicTags).toBe('考研,实习,校园')
  })

  it('有图片时 mediaUrls 为 JSON 数组字符串且 mediaType=1（BUG-16 语义保持）', () => {
    const payload = buildPublishPayload(makeForm(), ['https://a/1.jpg', 'https://a/2.jpg'])
    expect(payload.mediaUrls).toBe(JSON.stringify(['https://a/1.jpg', 'https://a/2.jpg']))
    expect(payload.mediaType).toBe(1)
  })
})
