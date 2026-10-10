import {
  createLowcodePreviewArmInsertMessage,
  createLowcodePreviewMessage,
  createLowcodePreviewSelectMessage,
  type LowcodePreviewArmInsertMessage,
  type LowcodePreviewMessage,
  type LowcodePreviewSelectMessage,
  type LowcodePreviewTheme,
} from '../../../../../../packages/api-contract/src/lowcode/preview-channel-v3'
import type { LowcodePageSchemaV3 } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'

export interface LowcodePreviewPublisherOptions {
  channel: { postMessage(message: unknown): void } | null
  getWindow?: () => { postMessage(message: unknown, targetOrigin: string): void } | null
  sourceId: string
  /** popup postMessage 的目标源；缺省为当前页面 origin（不使用 '*'，跨源页面收不到）。 */
  targetOrigin?: string
}

export interface LowcodePreviewPublisher {
  publish(schema: LowcodePageSchemaV3, theme: LowcodePreviewTheme, global?: Record<string, unknown>): LowcodePreviewMessage
  /** 画布/预览高亮同步；不推进文档 revision。 */
  publishSelection(nodeId: string | null): LowcodePreviewSelectMessage
  /** 调色板拖拽开始/结束时告知画布"正在拖哪个组件"；null 解除预备。 */
  publishArmInsert(componentType: string | null, componentVersion: string | null): LowcodePreviewArmInsertMessage
  getRevision(): number
}

export function createLowcodePreviewPublisher(options: LowcodePreviewPublisherOptions): LowcodePreviewPublisher {
  let revision = 0
  const targetOrigin = options.targetOrigin
    ?? (typeof window !== 'undefined' && window.location ? window.location.origin : '')

  function send(message: LowcodePreviewMessage | LowcodePreviewSelectMessage | LowcodePreviewArmInsertMessage): void {
    // 预览同步是尽力而为：周期发布可能在组件卸载/环境拆除后仍触发一拍，
    // BroadcastChannel 关闭后 postMessage 抛 InvalidStateError——丢这一拍无害，
    // 但作为未处理异常冒出会让整个 vitest 进程退出码 1（2026-10-06 admin 覆盖率轮实录）。
    try {
      options.channel?.postMessage(message)
    } catch {
      // 频道已关闭：静默放弃本拍
    }
    try {
      if (targetOrigin) options.getWindow?.()?.postMessage(message, targetOrigin)
    } catch {
      // 目标窗已销毁：同上
    }
  }

  function publish(schema: LowcodePageSchemaV3, theme: LowcodePreviewTheme, global?: Record<string, unknown>): LowcodePreviewMessage {
    revision += 1
    const message = createLowcodePreviewMessage({ schema, theme, global, sourceId: options.sourceId, revision })
    send(message)
    return message
  }

  function publishSelection(nodeId: string | null): LowcodePreviewSelectMessage {
    const message = createLowcodePreviewSelectMessage({ sourceId: options.sourceId, nodeId })
    send(message)
    return message
  }

  function publishArmInsert(componentType: string | null, componentVersion: string | null): LowcodePreviewArmInsertMessage {
    const message = createLowcodePreviewArmInsertMessage({
      sourceId: options.sourceId,
      componentType,
      componentVersion,
    })
    send(message)
    return message
  }

  return { publish, publishSelection, publishArmInsert, getRevision: () => revision }
}