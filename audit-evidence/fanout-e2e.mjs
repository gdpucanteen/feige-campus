/* eslint-disable */
/**
 * fanout 双副本实测（IM 打磨 R-1 验证）：副本 A(8082) 与副本 B(8083) 各连一个 WS 用户，
 * A 建会话并向 B 发消息，断言 B 的 WS 收到 chat.message（跨副本扇出：A 本地未命中 → Redis
 * 广播 → B 订阅侧命中本地连接推送并补记 delivered_at）。
 * 用法：node fanout-e2e.mjs <jwtSecret> <userA> <userB>
 */
import { createHmac, randomBytes } from 'node:crypto'
import crypto from 'node:crypto'
import { createRequire } from 'node:module'

const require = createRequire('C:/Users/Admin/Desktop/feige-campus/node_modules/.pnpm/ws@8.21.1/node_modules/ws/package.json')
const WebSocket = require('ws')

const [secret, userA, userB, sidA, sidB] = process.argv.slice(2)

/** UUIDv7（PublicId 校验版本位=7）：48 位毫秒时间戳 + ver/variant + 随机。 */
function uuidV7() {
  const ts = Date.now()
  const b = crypto.randomBytes(16)
  b[0] = (ts / 2 ** 40) & 0xff
  b[1] = (ts / 2 ** 32) & 0xff
  b[2] = (ts / 2 ** 24) & 0xff
  b[3] = (ts / 2 ** 16) & 0xff
  b[4] = (ts / 2 ** 8) & 0xff
  b[5] = ts & 0xff
  b[6] = (b[6] & 0x0f) | 0x70
  b[8] = (b[8] & 0x3f) | 0x80
  const h = b.toString('hex')
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`
}
const ISSUER = 'feige-campus-v2'

function b64url(input) {
  return Buffer.from(input).toString('base64url')
}

/** 与 JwtTokenAdapter 同形：HS256 + issuer feige-campus-v2 + claims sub/sid/tnl/tnv/pv/role/dev。 */
function signToken(accountId) {
  const now = Math.floor(Date.now() / 1000)
  const header = b64url(JSON.stringify({ alg: 'HS256', typ: 'JWT' }))
  const payload = b64url(JSON.stringify({
    iss: ISSUER,
    jti: uuidV7(),
    sub: accountId,
    sid: accountId === userA ? sidA : sidB,
    tnl: 1,
    tnv: 1,
    pv: 1,
    role: 'STUDENT',
    dev: 'fanout-e2e',
    iat: now,
    exp: now + 600,
  }))
  const sig = createHmac('sha256', secret).update(`${header}.${payload}`).digest('base64url')
  return `${header}.${payload}.${sig}`
}

function connect(port, token, label) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`ws://127.0.0.1:${port}/api/v2/ws/chat`, [token])
    const state = { ws, label, frames: [] }
    const timer = setTimeout(() => reject(new Error(`${label} 握手超时`)), 10_000)
    ws.on('open', () => { clearTimeout(timer); console.log(`[${label}] WS open @${port}`); resolve(state) })
    ws.on('message', (raw) => {
      const text = raw.toString()
      state.frames.push(text)
      console.log(`[${label}] <- ${text.slice(0, 160)}`)
    })
    ws.on('error', (err) => { clearTimeout(timer); reject(err) })
    ws.on('close', (code, reason) => console.log(`[${label}] close ${code} ${String(reason).slice(0, 60)}`))
  })
}

async function main() {
  const tokenA = signToken(userA)
  const tokenB = signToken(userB)
  const baseA = 'http://127.0.0.1:8082'

  const a = await connect(8082, tokenA, 'A')
  const b = await connect(8083, tokenB, 'B')
  await new Promise((r) => setTimeout(r, 500))

  // A 建/复用与 B 的会话（准入/租户闸在服务端 open 链路）
  const createRes = await fetch(`${baseA}/api/v2/dm/conversations`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tokenA}`, 'X-Client-Version': '2.0.0', 'Idempotency-Key': uuidV7().replaceAll('-', '') },
    body: JSON.stringify({ peerUserId: userB, source: 'PROFILE' }),
  })
  console.log('create status', createRes.status)
  if (createRes.status !== 200 && createRes.status !== 201) {
    console.log('create body', (await createRes.text()).slice(0, 300))
    throw new Error('建会话失败')
  }
  const conversation = await createRes.json()
  console.log('conversation', conversation.id)

  // A 通过 WS 帧发送（走副本 A 的本地投递判定：B 不在 A → 广播 → 副本 B 订阅侧推送）
  const clientMessageId = uuidV7()
  a.ws.send(JSON.stringify({ type: 'chat.send', conversationId: conversation.id, clientMessageId, body: 'fanout-cross-replica-1' }))

  // 等 B 收到 chat.message（跨副本扇出）
  // A 的 ack 里拿 messageId（服务端 ID），按它匹配 B 的 chat.message 帧
  // （推送载荷没有 clientMessageId——服务端 ID 是两侧的公共键）
  const got = await new Promise((resolve) => {
    const timer = setTimeout(() => resolve(false), 8_000)
    const poll = setInterval(() => {
      const ackFrame = a.frames.find((f) => f.includes(clientMessageId) && f.includes('chat.ack'))
      if (!ackFrame) return
      const messageId = JSON.parse(ackFrame).messageId
      const hit = b.frames.some((f) => f.includes('"type":"chat.message"') && f.includes(messageId))
      if (hit) { clearInterval(poll); clearTimeout(timer); console.log(`messageId=${messageId}`); resolve(true) }
    }, 200)
  })

  console.log('=== RESULT ===')
  console.log('B received cross-replica push:', got)
  console.log('A got ack:', a.frames.some((f) => f.includes(clientMessageId) && f.includes('chat.ack')))

  a.ws.close(); b.ws.close()
  if (!got) process.exit(1)
}

main().catch((err) => { console.error('FANOUT-E2E FAIL:', err.message); process.exit(1) })
