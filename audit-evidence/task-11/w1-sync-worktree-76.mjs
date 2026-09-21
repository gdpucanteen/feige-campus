/**
 * 把主树里"在飞"的工作区状态整份复刻到隔离树，供变异跑使用。
 *
 * <p>为什么不在主树上直接改：这一轮的变异会临时改 `rest/admin` 与门禁自身，而主树是多人共享的
 * 工作树（别人正在 commit），任何一次崩溃都会把半改的文件留在别人脚下。
 *
 * <p>为什么连别人的在飞改动一起复制：门禁的分母跨了 openapi / server-v2 / apps/admin 三处，
 * 只带上我自己那几个文件会让隔离树的分母与主树不同，"跨树读数逐字相同"这一条就没有意义了。
 *
 * 用法：node w1-sync-worktree-76.mjs <主树> <隔离树>
 */
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { argv } from 'node:process'

const [, , MAIN, WORKTREE] = argv
if (!MAIN || !WORKTREE || !existsSync(join(WORKTREE, '.git'))) {
  throw new Error('用法：node w1-sync-worktree-76.mjs <主树> <隔离树>（隔离树必须已 git worktree add）')
}

// -z 让含中文的路径原样回来（core.quotepath 只管转义显示，-z 才是无歧义的分隔）
const raw = execFileSync('git', ['-c', 'core.quotepath=off', 'status', '--porcelain=v1', '-z'],
  { cwd: MAIN, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })
const entries = raw.split('\0').filter(Boolean).map((record) => ({
  status: record.slice(0, 2).trim(),
  path: record.slice(3),
}))

let copied = 0
let removed = 0
const skipped = []
for (const entry of entries) {
  const source = join(MAIN, entry.path)
  const target = join(WORKTREE, entry.path)
  if (entry.status === '??' ? !existsSync(source) : !existsSync(source)) {
    // 主树里已删除：隔离树里也要没有，否则门禁会读到一棵已经不存在的文件
    if (existsSync(target)) {
      rmSync(target)
      removed += 1
    }
    continue
  }
  if (statSync(source).isDirectory()) {
    skipped.push(entry.path)
    continue
  }
  mkdirSync(dirname(target), { recursive: true })
  // 逐字节复制而不是走 text：迁移脚本里的 BLOB/二进制这轮碰不到，但读法统一成 buffer 最省心智
  writeFileSync(target, readFileSync(source))
  copied += 1
}

const dirty = entries.filter((entry) => entry.status !== '').length
console.log(`[sync] 主树在飞条目 ${dirty}（跳过目录/子模块 ${skipped.length}）⇒ 复制 ${copied} 份、删除 ${removed} 份`)
if (skipped.length) console.log(`[sync] 未复制：${skipped.join(', ')}`)
const left = execFileSync('git', ['-c', 'core.quotepath=off', 'status', '--porcelain=v1'],
  { cwd: WORKTREE, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })
console.log(`[sync] 隔离树现在自称 dirty 的行数：${left.split('\n').filter(Boolean).length}`)
console.log(`[sync] 隔离树 HEAD：${execFileSync('git', ['rev-parse', '--short', 'HEAD'], { cwd: WORKTREE, encoding: 'utf8' }).trim()}`)
