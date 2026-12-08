#!/usr/bin/env node
/**
 * 设置键消费方门禁（2026-11-13）
 *
 * 为什么有这条：`ForumSettingRegistry` 里登记一个键，不等于有人读它。二手侧曾有 6 个键
 * "注册表有、状态机不读、页面不暴露"，排障的人照注册表 Javadoc 去调一个没有消费方的旋钮
 * （见 docs/operations/ERRAND-V4-FEE-SHARING-DESIGN.md §12.14）。这个脚本把这件事变成机器可查：
 *
 *   - 每个 `public static final String X = "some.key"` 声明的键，必须在**生产代码**里至少被引用一次，
 *     引用可以是常量名（`ForumSettingRegistry.X`）或字面量（`"some.key"`）；
 *   - 声明文件本身、以及只做"值 → Duration/枚举"换算的适配器不算消费方（否则任何键都能靠适配器过关）；
 *   - 已知未接线的键列在 ALLOWED_UNWIRED 里，带原因；新增的孤儿键直接失败。
 *
 * 判定口径故意保守：宁可让一个真的有人读的键被列进白名单，也不要放过一个新的死键。
 * 白名单条目一旦被发现已经有消费方，只提示、不失败——那是改进，不是回归。
 *
 * 用法：node scripts/v2/check-setting-consumers.mjs [--json]
 */
import { readFileSync, readdirSync, statSync } from 'node:fs'
import { join, dirname, relative } from 'node:path'
import { fileURLToPath } from 'node:url'

const repoRoot = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const registryPath = join(repoRoot, 'server-v2', 'feige-platform', 'src', 'main', 'java',
  'com', 'feige', 'v2', 'platform', 'operation', 'ForumSettingRegistry.java')

/**
 * 只做"键 → 策略对象"换算的适配器：它们读键是机械翻译，不代表业务真的用了这个旋钮。
 * 判断依据：文件中没有任何业务判定，只有范围钳制与默认值。
 */
const ADAPTER_FILES = new Set([
  'TradeDeadlinePolicy.java',
])

/**
 * 经适配器间接接线的键：键的值由适配器换算成 Duration/枚举，再由桥接点取用。
 * 判定条件是"适配器的那个取值方法真的被业务侧调用了"，而不是"适配器读过这个键"——
 * 否则适配器里任何一个没被取用的 accessor 都能把死键伪装成活的。
 */
const ADAPTER_BRIDGES = {
  'commerce.trade.buyerAutoConfirmHours': { adapter: 'TradeDeadlinePolicy.java', accessor: 'buyerAutoConfirmWindow' },
  'commerce.trade.shipDeadlineHours': { adapter: 'TradeDeadlinePolicy.java', accessor: 'shipmentWindow' },
  'commerce.trade.paymentWindowMinutes': { adapter: 'TradeDeadlinePolicy.java', accessor: 'paymentWindow' },
  // V187：退款自动审核窗口从 settlementRetryDelay 拆成独立键，桥接点是 TradeDeadlineSource#refundApproveWindow
  'commerce.trade.refundApproveWindowMinutes': { adapter: 'TradeDeadlinePolicy.java', accessor: 'refundApproveWindow' },
}

/** 已知"有键没人读"的配置。新增条目必须写清原因，否则下次没人敢动它。 */
const ALLOWED_UNWIRED = {
  // 2026-11-14（§12.21）：六个死键已连同注册表条目一并删除，此表当前为空。
  // 以后再有"登记了但没人读"的键，必须在这里写清为什么留，否则门禁直接失败。
  // 2026-11-22：通知中心版式是纯客户端展示配置，消费方在小程序
  // apps/mini-program/src/v2/pages/shared/notify-layout.ts（读 client 下发键）；
  // 本门禁只扫 server-v2 Java 源码，因此登记为已知的服务端无消费者。
  'notifications.layoutMode': 'client-only: consumed by mini-program notify-layout.ts; server only ships it via forum-settings/client',
  // 2026-11-22：个人中心入口版式同样是纯客户端展示配置，消费方在
  // apps/mini-program/src/v2/pages/profile/profile-layout.ts；服务端只负责下发。
  'profile.menuLayout': 'client-only: consumed by mini-program profile-layout.ts; server only ships it via forum-settings/client',
  // 2026-11-22：个人中心入口编排也是纯客户端渲染配置，由 admin 低代码编排器写入，
  // 小程序 profile-layout.ts 解析后交给 profile-menu.ts 渲染；服务端只做结构校验与下发。
  'profile.menuItems': 'client-only: consumed by mini-program profile-layout.ts/profile-menu.ts; server only validates and ships it via forum-settings/client',
}

const jsonMode = process.argv.includes('--json')
const selfTest = process.argv.includes('--selftest')

function walkJava(dir, files = []) {
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry)
    const stat = statSync(full)
    if (stat.isDirectory()) {
      // 测试不算消费方：测试可以为了"钉住默认值"去读一个没人用的键
      if (entry === 'test' || entry === 'build') continue
      walkJava(full, files)
    } else if (entry.endsWith('.java')) {
      files.push(full)
    }
  }
  return files
}

const registrySource = readFileSync(registryPath, 'utf8')
const declared = [...registrySource.matchAll(/public\s+static\s+final\s+String\s+(\w+)\s*=\s*"([^"]+)"/g)]
  .map((m) => ({ constant: m[1], key: m[2] }))

/**
 * 键常量必须同时登记进 ENTRIES，否则 admin 保存会以"未知设置键"400 拒绝：
 * 运营看到输入框、点保存却永远存不进去。V187 的退款窗口首版就是这个状态
 * （常量 + 策略方法 + 页面输入框都齐了，唯独漏了 ENTRIES），因此单独立一条检查。
 */
function unregisteredKeys(text) {
  const entriesStart = text.indexOf('public static final List<Entry> ENTRIES')
  const entriesBlock = entriesStart >= 0 ? text.slice(entriesStart) : ''
  const entryConstants = new Set([...entriesBlock.matchAll(/new Entry\(\s*(\w+)/g)].map((m) => m[1]))
  return [...text.matchAll(/public\s+static\s+final\s+String\s+(\w+)\s*=\s*"([^"]+)"/g)]
    .filter((m) => !entryConstants.has(m[1]))
    .map((m) => ({ constant: m[1], key: m[2] }))
}

function strayEntries(text) {
  const entriesStart = text.indexOf('public static final List<Entry> ENTRIES')
  const entriesBlock = entriesStart >= 0 ? text.slice(entriesStart) : ''
  const declaredConstants = new Set(
    [...text.matchAll(/public\s+static\s+final\s+String\s+(\w+)\s*=\s*"([^"]+)"/g)].map((m) => m[1])
  )
  return [...new Set([...entriesBlock.matchAll(/new Entry\(\s*(\w+)/g)].map((m) => m[1]))]
    .filter((constant) => !declaredConstants.has(constant))
}

const unregistered = unregisteredKeys(registrySource)
const stray = strayEntries(registrySource)

if (selfTest) {
  // 自检：塞一个谁都不读的合成键，门禁必须把它拦下（否则这条门禁只是装饰）
  declared.push({ constant: 'SELFTEST_NEVER_READ_KEY', key: 'selftest.never.read' })
}

const mainFiles = walkJava(join(repoRoot, 'server-v2'))
  .filter((f) => !ADAPTER_FILES.has(f.split(/[\\/]/).pop()))
const sources = mainFiles.map((f) => ({
  file: relative(repoRoot, f),
  base: f.split(/[\\/]/).pop(),
  text: readFileSync(f, 'utf8'),
}))

const orphan = []
const consumeMap = []

for (const { constant, key } of declared) {
  const nameRe = new RegExp(`\\b${constant}\\b`, 'g')
  const literalRe = new RegExp(key.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'g')
  const hits = []
  for (const src of sources) {
    // 声明文件自己不算：它只负责"这个名字对应这个字符串"
    if (src.base === 'ForumSettingRegistry.java') continue
    if (nameRe.test(src.text) || literalRe.test(src.text)) hits.push(src.file)
    nameRe.lastIndex = 0
    literalRe.lastIndex = 0
  }
  if (hits.length === 0) {
    // 适配器间接接线：适配器本身不算消费方，但它的取值方法被业务侧调用就算真接线
    const bridge = ADAPTER_BRIDGES[key]
    const bridged = bridge
      ? sources.some((src) => {
        if (src.base === bridge.adapter) return false
        return new RegExp(`\\b${bridge.accessor}\\s*\\(`, 'g').test(src.text)
      })
      : false
    if (bridged) {
      consumeMap.push({ constant, key, hits: [`(经 ${bridge.adapter}#${bridge.accessor} 桥接)`] })
    } else {
      orphan.push({ constant, key })
    }
  } else {
    consumeMap.push({ constant, key, hits })
  }
}

const result = {
  declaredCount: declared.length,
  wiredCount: consumeMap.length,
  orphans: orphan,
  allowlistedOrphans: orphan.filter((o) => ALLOWED_UNWIRED[o.key]),
  unexplainedOrphans: orphan.filter((o) => !ALLOWED_UNWIRED[o.key]),
  unregistered,
  strayEnteredConstants: stray,
  staleAllowlist: Object.keys(ALLOWED_UNWIRED).filter(
    (key) => consumeMap.some((c) => c.key === key)
  ),
}

if (jsonMode) {
  console.log(JSON.stringify(result, null, 2))
} else {
  console.log(`[check-setting-consumers] 登记键 ${result.declaredCount} 个，有生产消费方 ${result.wiredCount} 个，无消费方 ${orphan.length} 个，未登记 ENTRIES ${unregistered.length} 个`)
  for (const o of result.allowlistedOrphans) {
    console.log(`  已登记未接线（白名单）：${o.key} — ${ALLOWED_UNWIRED[o.key]}`)
  }
  for (const o of result.unexplainedOrphans) {
    console.error(`  未解释的死键：${o.key}（常量 ${o.constant}）— 要么接一个消费方，要么在 ALLOWED_UNWIRED 里写清原因`)
  }
  for (const o of result.unregistered) {
    console.error(`  键没登记进 ENTRIES：${o.key}（常量 ${o.constant}）— admin 保存会以"未知设置键"400 拒绝，运营设不进去`)
  }
  for (const constant of result.strayEnteredConstants) {
    console.error(`  ENTRIES 引用了未声明的常量：${constant} — 键名与常量对不上，改名字时漏改了 ENTRIES`)
  }
  for (const key of result.staleAllowlist) {
    console.log(`  提示：${key} 已有生产消费方，可从 ALLOWED_UNWIRED 移除（不阻断）`)
  }
  if (selfTest) {
    // 自检 1：合成一个没人读的死键
    const caughtDeadKey = result.unexplainedOrphans.some((o) => o.key === 'selftest.never.read')
    // 自检 2：合成一个"只声明常量、没登记 ENTRIES"的键，必须被同一条检查拦下
    const syntheticRegistry = [
      'public static final String SELFTEST_UNREGISTERED = "selftest.unregistered.key";',
      'public static final List<Entry> ENTRIES = List.of(',
      ')',
    ].join('\n')
    const caughtUnregistered = unregisteredKeys(syntheticRegistry).length === 1
    const caught = caughtDeadKey && caughtUnregistered
    console.log(caught
      ? '[check-setting-consumers] selftest 通过：合成的死键、没登记 ENTRIES 的键都被拦下'
      : '[check-setting-consumers] selftest 失败：合成违规没有被拦下')
    process.exit(caught ? 0 : 1)
  }
  if (result.unexplainedOrphans.length === 0 && unregistered.length === 0 && stray.length === 0) {
    console.log('[check-setting-consumers] 通过：没有未解释的死键，所有键都已登记 ENTRIES')
  }
}

process.exit(result.unexplainedOrphans.length === 0 && unregistered.length === 0 && stray.length === 0 ? 0 : 1)
