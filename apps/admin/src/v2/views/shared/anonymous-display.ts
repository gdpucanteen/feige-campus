/**
 * 匿名 persona 展示映射（管理后台，匿名功能 D 组）。
 *
 * 契约事实（packages/api-contract/generated/typescript/schema.d.ts）：
 *  - `AuthorSnapshotPublic.anonymousAvatar` 是 16 键枚举（fox/panda/cat/owl/rabbit/bear/penguin/
 *    frog/lion/koala/shark/duck/deer/raccoon/hamster/axolotl），客户端"按 key 映射本地资产，
 *    不得自选/不得伪造"——所以这里只做 key → 本地 png 的穷举映射，没有任何随机或拼接。
 *  - `anonymousName` 仅匿名内容且 persona 可得时出现，否则缺席；客户端必须容忍缺席。
 *  - `AdminCommentRow`（content-review 治理评论列表）现契约只有 `anonymous: boolean`，
 *    没有 persona 两键——本模块的入参按可选字段消费，键缺席时如实回退，不编造 persona。
 *
 * 判定口径：`masked`（访问策略脱敏）或 `anonymousName` 在场即按匿名渲染；
 * `anonymous` 布尔标志在场（评论行/快照）同样算——三种形状共用这一个谓词。
 */
import axolotlPng from '../../assets/anon/axolotl.png'
import bearPng from '../../assets/anon/bear.png'
import catPng from '../../assets/anon/cat.png'
import deerPng from '../../assets/anon/deer.png'
import duckPng from '../../assets/anon/duck.png'
import foxPng from '../../assets/anon/fox.png'
import frogPng from '../../assets/anon/frog.png'
import hamsterPng from '../../assets/anon/hamster.png'
import koalaPng from '../../assets/anon/koala.png'
import lionPng from '../../assets/anon/lion.png'
import owlPng from '../../assets/anon/owl.png'
import pandaPng from '../../assets/anon/panda.png'
import penguinPng from '../../assets/anon/penguin.png'
import rabbitPng from '../../assets/anon/rabbit.png'
import raccoonPng from '../../assets/anon/raccoon.png'
import sharkPng from '../../assets/anon/shark.png'

/** 与契约 `AuthorSnapshotPublic.anonymousAvatar` 枚举一比一的 16 键；漏键/多键以编译期对齐。 */
export const ANON_AVATAR_KEYS = [
  'fox', 'panda', 'cat', 'owl', 'rabbit', 'bear', 'penguin', 'frog',
  'lion', 'koala', 'shark', 'duck', 'deer', 'raccoon', 'hamster', 'axolotl',
] as const

export type AnonAvatarKey = typeof ANON_AVATAR_KEYS[number]

const ANON_AVATAR_SRC: Record<AnonAvatarKey, string> = {
  fox: foxPng,
  panda: pandaPng,
  cat: catPng,
  owl: owlPng,
  rabbit: rabbitPng,
  bear: bearPng,
  penguin: penguinPng,
  frog: frogPng,
  lion: lionPng,
  koala: koalaPng,
  shark: sharkPng,
  duck: duckPng,
  deer: deerPng,
  raccoon: raccoonPng,
  hamster: hamsterPng,
  axolotl: axolotlPng,
}

/** 三类契约形状（列表快照/详情作者/评论行）共有的匿名相关可选字段。 */
export type AnonAuthorLike = {
  masked?: boolean | null
  anonymous?: boolean | null
  anonymousName?: string | null
  anonymousAvatar?: string | null
}

/**
 * 头像 key → 本地资产地址；key 缺席、域外值（后端注册表扩键而前端资产未跟上）一律 null，
 * 由调用方回退到不带头像的展示，绝不拼一个 404 的 src 出来。
 */
export function anonymousAvatarSrc(key: string | null | undefined): string | null {
  if (typeof key !== 'string' || key === '') return null
  return (ANON_AVATAR_KEYS as readonly string[]).includes(key)
    ? ANON_AVATAR_SRC[key as AnonAvatarKey]
    : null
}

/**
 * 该作者是否按匿名渲染：masked（策略脱敏）或 persona 昵称在场即真；
 * 评论行只有 `anonymous: true` 一枚标志时也算。入参缺席恒 false（不猜）。
 */
export function isAnonAuthor(author: AnonAuthorLike | null | undefined): boolean {
  if (!author) return false
  return Boolean(author.masked) || Boolean(author.anonymous) || Boolean(author.anonymousName)
}

/** persona 昵称在场（非空白）则用 persona，否则回退调用方给的兜底文案（不返回空串让 UI 破相）。 */
export function anonNameOr(author: AnonAuthorLike | null | undefined, fallback: string): string {
  const name = author?.anonymousName
  return typeof name === 'string' && name.trim() !== '' ? name : fallback
}
