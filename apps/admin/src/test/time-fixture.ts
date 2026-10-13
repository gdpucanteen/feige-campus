/**
 * 时区无关的时刻断言构造器（2026-10-14 沉淀，§三十五 待办 5 的落地）。
 *
 * 背景：`formatRfc3339` 按本地时区换算展示（FE-1：偏移必须被尊重，不得截断冒充本地时间）。
 * 期望值一旦**手写**成 'YYYY-MM-DD HH:mm' 字面量，就只在构造者本机时区下成立——
 * 本仓已因此红过两次（`format.spec.ts`、`page-release/index.spec.ts` 各一处）。
 *
 * 纪律：**期望值必须由同一个瞬时构造**（本文件是唯一出口），不让任何机器时区
 * 参与断言。第三个使用者直接 import，不要再内联 `new Date(...)` + padStart。
 */

const pad = (n: number) => String(n).padStart(2, '0')

/**
 * RFC3339 串 ⇒ 该绝对时刻在本机时区的 `YYYY-MM-DD HH:mm` 墙上时间。
 * 与 `formatRfc3339` 的输出形状一致，但走 `Date` getter 的独立实现路径
 * （拿被测函数自己构造期望值 = 自证，这里刻意不 import format.ts）。
 */
export function localWallClock(rfc3339: string): string {
  const d = new Date(rfc3339)
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}
