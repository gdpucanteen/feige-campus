import { describe, expect, it } from 'vitest'
import { instantiateTemplate } from '../src/lowcode/templates'
import {
  LOWCODE_PREVIEW_CHANNEL_NAME,
  createLowcodePreviewAbsoluteMoveMessage,
  createLowcodePreviewArmInsertMessage,
  createLowcodePreviewInsertMessage,
  createLowcodePreviewMessage,
  createLowcodePreviewMoveMessage,
  createLowcodePreviewResizeMessage,
  createLowcodePreviewSelectMessage,
  createLowcodePreviewTapMessage,
  getLowcodePreviewState,
  isLowcodePreviewAbsoluteMoveMessage,
  isLowcodePreviewArmInsertMessage,
  isLowcodePreviewInsertMessage,
  isLowcodePreviewMessage,
  isLowcodePreviewMoveMessage,
  isLowcodePreviewResizeMessage,
  isLowcodePreviewSelectMessage,
  isLowcodePreviewTapMessage,
  type LowcodePreviewMessage,
} from '../src/lowcode/preview-channel-v3'

const schema = instantiateTemplate('campus-home-v1')
const validMessage: LowcodePreviewMessage = createLowcodePreviewMessage({
  schema,
  theme: 'dark',
  sourceId: 'editor-1',
  revision: 4,
  global: { pageBackground: '#09090b', fontFamily: 'Inter' },
})

describe('V3 lowcode preview channel', () => {
  it('validates and normalizes a complete schema snapshot', () => {
    expect(LOWCODE_PREVIEW_CHANNEL_NAME).toBe('feige-lowcode-v3-preview')
    expect(isLowcodePreviewMessage(validMessage)).toBe(true)
    expect(getLowcodePreviewState(validMessage, 3, 'editor-1')).toMatchObject({
      pageKey: 'home',
      theme: 'dark',
      revision: 4,
      global: { pageBackground: '#09090b', fontFamily: 'Inter' },
    })
  })

  it.each([
    ['stale revision', validMessage, 4, 'editor-1'],
    ['wrong source', validMessage, 3, 'editor-2'],
  ])('rejects %s at the session boundary', (_, message, currentRevision, sourceId) => {
    expect(isLowcodePreviewMessage(message)).toBe(true)
    expect(getLowcodePreviewState(message, currentRevision, sourceId)).toBeNull()
  })

  it.each([
    ['wrong page key', { ...validMessage, pageKey: 'missing' }],
    ['invalid theme', { ...validMessage, theme: 'system' }],
    ['unsafe schema', { ...validMessage, schema: { ...schema, pageKey: '' } }],
  ])('rejects %s as malformed', (_, message) => {
    expect(isLowcodePreviewMessage(message)).toBe(false)
    expect(getLowcodePreviewState(message, 0, 'editor-1')).toBeNull()
  })

  it('接收端不整篇深拷贝：schema 复用消息对象，global 独立一份（P2-7）', () => {
    const state = getLowcodePreviewState(validMessage, 3, 'editor-1')
    expect(state).not.toBeNull()
    expect(state!.schema).toBe(validMessage.schema)
    expect(state!.global).not.toBe(validMessage.global)
    state!.global.pageBackground = '#000000'
    expect(validMessage.global.pageBackground).toBe('#09090b')
  })

  it('creates an immutable snapshot rather than sharing editor state', () => {
    const snapshot = createLowcodePreviewMessage({ schema, theme: 'light', sourceId: 'editor-1', revision: 1 })
    schema.pageMeta.title = 'changed after publish'
    expect(snapshot.schema.pageMeta.title).toBe('校园首页')
  })

  it('select message round-trips and rejects malformed payloads', () => {
    const select = createLowcodePreviewSelectMessage({ sourceId: 'editor-1', nodeId: 'home-title' })
    expect(isLowcodePreviewSelectMessage(select)).toBe(true)
    expect(isLowcodePreviewTapMessage(select)).toBe(false)
    expect(isLowcodePreviewSelectMessage({ ...select, nodeId: 1 })).toBe(false)
    expect(isLowcodePreviewSelectMessage({ ...select, sourceId: '' })).toBe(false)
    expect(isLowcodePreviewSelectMessage({ type: 'lowcode-v3-select' })).toBe(false)

    const clear = createLowcodePreviewSelectMessage({ sourceId: 'editor-1', nodeId: null })
    expect(isLowcodePreviewSelectMessage(clear)).toBe(true)
    expect(clear.nodeId).toBeNull()
  })

  it('tap message round-trips and rejects malformed payloads', () => {
    const tap = createLowcodePreviewTapMessage({ sourceId: 'editor-1', nodeId: 'home-title', regionId: 'header-region' })
    expect(isLowcodePreviewTapMessage(tap)).toBe(true)
    expect(isLowcodePreviewSelectMessage(tap)).toBe(false)
    expect(isLowcodePreviewTapMessage({ ...tap, nodeId: '' })).toBe(false)
    expect(isLowcodePreviewTapMessage({ ...tap, regionId: '' })).toBe(false)
    expect(isLowcodePreviewTapMessage({ ...tap, type: 'lowcode-v3-document' })).toBe(false)
    expect(isLowcodePreviewTapMessage(undefined)).toBe(false)
  })

  it('tap additive（画布加选）为可选布尔；普通点选消息形状不变', () => {
    const base = { sourceId: 'editor-1', nodeId: 'home-title', regionId: 'header-region' }
    expect(createLowcodePreviewTapMessage(base)).toEqual({ type: 'lowcode-v3-tap', ...base })

    const additive = createLowcodePreviewTapMessage({ ...base, additive: true })
    expect(additive.additive).toBe(true)
    expect(isLowcodePreviewTapMessage(additive)).toBe(true)
    expect(isLowcodePreviewTapMessage({ ...additive, additive: 'yes' })).toBe(false)
  })

  it('move message round-trips and rejects malformed payloads', () => {
    const move = createLowcodePreviewMoveMessage({
      sourceId: 'editor-1', nodeId: 'badge', targetParentId: 'header-region', beforeNodeId: 'home-title',
    })
    expect(isLowcodePreviewMoveMessage(move)).toBe(true)
    expect(isLowcodePreviewMoveMessage({ ...move, beforeNodeId: null })).toBe(true)
    expect(isLowcodePreviewMoveMessage({ ...move, nodeId: '' })).toBe(false)
    expect(isLowcodePreviewMoveMessage({ ...move, targetParentId: '' })).toBe(false)
    expect(isLowcodePreviewMoveMessage({ ...move, beforeNodeId: '' })).toBe(false)
    expect(isLowcodePreviewMoveMessage({ ...move, type: 'lowcode-v3-tap' })).toBe(false)
  })

  it('resize message round-trips; 至少一个维度且仅接受 px', () => {
    const resize = createLowcodePreviewResizeMessage({ sourceId: 'editor-1', nodeId: 'box', width: '320px', height: null })
    expect(isLowcodePreviewResizeMessage(resize)).toBe(true)
    expect(isLowcodePreviewResizeMessage({ ...resize, width: null, height: '120px' })).toBe(true)
    expect(isLowcodePreviewResizeMessage({ ...resize, width: null, height: null })).toBe(false)
    expect(isLowcodePreviewResizeMessage({ ...resize, width: '80%' })).toBe(false)
    expect(isLowcodePreviewResizeMessage({ ...resize, width: 'abc' })).toBe(false)
    expect(isLowcodePreviewResizeMessage({ ...resize, nodeId: '' })).toBe(false)
    expect(isLowcodePreviewResizeMessage({ ...resize, type: 'lowcode-v3-move' })).toBe(false)
  })

  it('absolute-move message round-trips; 至少一个维度且仅接受 px（3.2 自由坐标）', () => {
    const move = createLowcodePreviewAbsoluteMoveMessage({ sourceId: 'editor-1', nodeId: 'box', left: '120px', top: null })
    expect(isLowcodePreviewAbsoluteMoveMessage(move)).toBe(true)
    expect(isLowcodePreviewAbsoluteMoveMessage({ ...move, left: null, top: '88px' })).toBe(true)
    expect(isLowcodePreviewAbsoluteMoveMessage({ ...move, left: null, top: null })).toBe(false)
    expect(isLowcodePreviewAbsoluteMoveMessage({ ...move, left: '50%' })).toBe(false)
    expect(isLowcodePreviewAbsoluteMoveMessage({ ...move, left: -20 })).toBe(false)
    expect(isLowcodePreviewAbsoluteMoveMessage({ ...move, nodeId: '' })).toBe(false)
    expect(isLowcodePreviewAbsoluteMoveMessage({ ...move, type: 'lowcode-v3-resize' })).toBe(false)
  })

  it('arm-insert message round-trips; 预备/解除都成对，半设置拒收', () => {
    const armed = createLowcodePreviewArmInsertMessage({
      sourceId: 'editor-1', componentType: 'badge', componentVersion: '1.0.0',
    })
    expect(isLowcodePreviewArmInsertMessage(armed)).toBe(true)
    expect(isLowcodePreviewArmInsertMessage({ ...armed, componentType: null, componentVersion: null })).toBe(true)
    // 半设置 = 画布会拿旧版本去插新类型（或反过来），不是合法状态
    expect(isLowcodePreviewArmInsertMessage({ ...armed, componentType: null })).toBe(false)
    expect(isLowcodePreviewArmInsertMessage({ ...armed, componentVersion: null })).toBe(false)
    expect(isLowcodePreviewArmInsertMessage({ ...armed, componentType: '' })).toBe(false)
    expect(isLowcodePreviewArmInsertMessage({ ...armed, sourceId: '' })).toBe(false)
    expect(isLowcodePreviewArmInsertMessage({ ...armed, type: 'lowcode-v3-select' })).toBe(false)
  })

  it('insert message round-trips; 落点语义与 move 同一套（区域 id 或容器节点 id）', () => {
    const inserted = createLowcodePreviewInsertMessage({
      sourceId: 'editor-1', componentType: 'badge', componentVersion: '1.0.0',
      targetParentId: 'banner-region', beforeNodeId: null,
    })
    expect(isLowcodePreviewInsertMessage(inserted)).toBe(true)
    expect(isLowcodePreviewInsertMessage({ ...inserted, targetParentId: 'home-banner', beforeNodeId: 'home-title' })).toBe(true)
    expect(isLowcodePreviewInsertMessage({ ...inserted, componentType: '' })).toBe(false)
    expect(isLowcodePreviewInsertMessage({ ...inserted, componentVersion: '' })).toBe(false)
    expect(isLowcodePreviewInsertMessage({ ...inserted, targetParentId: '' })).toBe(false)
    // 空串锚点不是"追加末尾"，null 才是：混用会把插入位置读错
    expect(isLowcodePreviewInsertMessage({ ...inserted, beforeNodeId: '' })).toBe(false)
    expect(isLowcodePreviewInsertMessage({ ...inserted, type: 'lowcode-v3-move' })).toBe(false)
  })
})