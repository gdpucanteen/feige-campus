import type { components } from '@api-schema'
import { getMyMediaStatus } from '../../services/api/content'
import { V2ApiError } from '../../services/api/client'

type Media = components['schemas']['Media']
type MediaStatus = components['schemas']['MediaStatus']

export type ForumImageState = 'uploading' | 'failed' | 'pending' | 'done' | 'rejected' | 'deleted' | 'unknown' | 'checking' | 'unsupported'

export function forumImageState(receipt: Media | MediaStatus): ForumImageState {
  switch (receipt.state) {
    case 'AVAILABLE':
      return ('attachable' in receipt ? receipt.attachable : receipt.mimeType?.startsWith('image/')) ? 'done' : 'unsupported'
    case 'SCANNING':
    case 'UPLOADED':
      return 'pending'
    case 'REJECTED': return 'rejected'
    case 'DELETED': return 'deleted'
    default: return 'unknown'
  }
}

export async function readForumImageState(mediaId: string): Promise<ForumImageState> {
  try {
    const receipt = await getMyMediaStatus(mediaId)
    return receipt.id === mediaId ? forumImageState(receipt) : 'unknown'
  } catch (cause) {
    return cause instanceof V2ApiError && cause.httpStatus === 404 ? 'deleted' : 'unknown'
  }
}

export const imageStateLabels = {
  pending: 'mini.forumImage.pending', done: 'mini.forumImage.ready',
  rejected: 'mini.forumImage.rejected', deleted: 'mini.forumImage.deleted',
  unknown: 'mini.forumImage.unknown', checking: 'mini.forumImage.checking',
  unsupported: 'mini.forumImage.unsupported', uploading: 'mini.common.uploading',
  failed: 'mini.publish.failedRetry',
} as const

export interface ForumImageSource {
  filePath: string
  file?: File
}

/** Taro H5 用 blob URL 预览，服务端登记使用原始 File 的名称、MIME 和字节。 */
export function selectedForumImage(chosen: { tempFilePath: string; originalFileObj?: unknown }): ForumImageSource {
  return { filePath: chosen.tempFilePath, file: chosen.originalFileObj as File | undefined }
}

export function forumUploadInput({ filePath, file }: ForumImageSource) {
  return { filePath, purpose: 'FORUM_IMAGE' as const,
    ...(file ? { file, fileName: file.name || undefined, mimeType: file.type || undefined } : {}) }
}
