/**
 * 匿名 persona 预设头像的 key → 本地资产映射（匿名功能 §3.3/§4.6）。
 *
 * 契约 {@code AuthorSnapshotPublic.anonymousAvatar} 是 16 枚举 key（服务端派生后随
 * 作者快照下发，客户端"按 key 映射本地资产，不得自选/不得伪造"）。这里用 ES import
 * 把 16 张 png 打进包体（weapp 无运行时文件系统，运行时拼路径取不到图），导出
 * 只读映射与单个查找函数。
 *
 * 查找对**未知 key** 返回 null：契约枚举扩列而本包资产未跟上时，调用方回落字母
 * 头像（anonymous-display 的统一出口已兜），绝不猜一个不存在路径让 <image> 静默裂图。
 */
import axolotl from '../../assets/anon/axolotl.png'
import bear from '../../assets/anon/bear.png'
import cat from '../../assets/anon/cat.png'
import deer from '../../assets/anon/deer.png'
import duck from '../../assets/anon/duck.png'
import fox from '../../assets/anon/fox.png'
import frog from '../../assets/anon/frog.png'
import hamster from '../../assets/anon/hamster.png'
import koala from '../../assets/anon/koala.png'
import lion from '../../assets/anon/lion.png'
import owl from '../../assets/anon/owl.png'
import panda from '../../assets/anon/panda.png'
import penguin from '../../assets/anon/penguin.png'
import rabbit from '../../assets/anon/rabbit.png'
import raccoon from '../../assets/anon/raccoon.png'
import shark from '../../assets/anon/shark.png'

/** 与契约 AuthorSnapshotPublic.anonymousAvatar 枚举一一对应（16 个，顺序即契约枚举序）。 */
export const ANON_AVATAR_KEYS = [
  'fox', 'panda', 'cat', 'owl', 'rabbit', 'bear', 'penguin', 'frog',
  'lion', 'koala', 'shark', 'duck', 'deer', 'raccoon', 'hamster', 'axolotl',
] as const

export type AnonAvatarKey = (typeof ANON_AVATAR_KEYS)[number]

/** key → 打包内 png URL；缺省键缺席即 undefined（查找函数统一收敛成 null）。 */
export const ANON_AVATAR_SRC: Record<AnonAvatarKey, string> = {
  fox, panda, cat, owl, rabbit, bear, penguin, frog,
  lion, koala, shark, duck, deer, raccoon, hamster, axolotl,
}

/**
 * 契约 key → 本地头像 URL。未知/缺席（undefined、空串、契约扩列后的新键）一律
 * 返回 null——null 是调用方的"回落字母头像"信号，不返回臆造路径。
 */
export function anonymousAvatarSrcByKey(key: string | null | undefined): string | null {
  if (!key) return null
  return (ANON_AVATAR_SRC as Record<string, string | undefined>)[key] ?? null
}
