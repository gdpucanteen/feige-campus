import { base64UrlDecode, currentAccessToken } from '../services/api/client'

/** 本地草稿的归属分区与异步会话分别计算。服务端从验签身份校验所有权。 */
export function forumDraftScope(): { owner: string; session: string } {
  try {
    const token = currentAccessToken()
    if (token) {
      const claims = JSON.parse(base64UrlDecode(token.split('.')[1] ?? ''))
      const school = claims.tnl ?? claims.tenantId
      if (typeof claims.sub === 'string' && claims.sub && (typeof school === 'number' || typeof school === 'string') && String(school)) {
        const owner = encodeURIComponent(JSON.stringify([claims.sub, String(school)]))
        return { owner, session: JSON.stringify([owner, claims.sid, claims.tnv, claims.pv, claims.role, claims.dev]) }
      }
    }
  } catch { /* Unreadable storage or claims cannot establish a private draft owner. */ }
  return { owner: '', session: '' }
}

export function forumDraftOwner(): string {
  return forumDraftScope().owner
}

/** 捕获稳定身份，普通续期可继续；编写者离开或换号后终止后续写入。 */
export function forumWriteOptions(stillEditing: () => boolean) {
  const session = forumDraftScope().session
  return { assertCurrent() {
    if (!stillEditing() || forumDraftScope().session !== session) throw new Error('Forum editing session changed')
  } }
}
