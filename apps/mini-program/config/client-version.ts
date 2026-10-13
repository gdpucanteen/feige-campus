/**
 * `X-Client-Version`（版本闸门）的客户端版本号组成规则（P3-2）。
 *
 * 背景：原先恒为 `package.json` 的 `2.0.0`，而服务端默认下限也是 `2.0.0`
 * （`application.yml` `minimum-client-version`）——于是这个闸门**永远放行**，
 * 想用它强制升级（426 CLIENT_UPGRADE_REQUIRED）时无从下手：客户端版本根本不会变。
 *
 * 服务端比较口径（必须先读它再决定怎么拼）：`V2GatewayGateFilter.compare` 是
 * **点分数字段逐一比较**，且 `segments()` 用 `split("[-+]", 2)[0]` 砍掉 `-`/`+` 之后的部分：
 *   - `2.0.0+build.7` → 数字段 `[2,0,0]` ⇒ 与 `2.0.0` **同版**（构建元数据被忽略，拼了也白拼）；
 *   - `2.0.0.7`       → 数字段 `[2,0,0,7]` ⇒ 大于 `[2,0,0]`，闸门可据此放行/拦截。
 * 另外非数字段会让 `Integer.parseInt` 抛异常，服务端按"旧客户端"处理 ⇒ **每个请求 426**。
 * 所以构建段只能是纯数字，宁可不加也不能加错。
 */
export function resolveClientVersion(packageVersion: string, build?: string | null): string {
  const segment = (build ?? '').trim()
  // 只接受纯数字：带点/字母/git 短 SHA 都会被服务端判为"解析不了 ⇒ 旧客户端 ⇒ 全站 426"。
  if (!/^[0-9]+$/.test(segment)) return packageVersion
  return `${packageVersion}.${segment}`
}

/** 与服务端同口径的点分数字段解析（测试钉死"拼出来的版本一定能被服务端解析"）。 */
export function numericSegments(version: string): number[] {
  const numeric = version.split(/[-+]/, 2)[0]
  return numeric.split('.').map((part) => Number.parseInt(part, 10))
}
