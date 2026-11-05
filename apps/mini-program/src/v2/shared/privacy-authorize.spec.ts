/**
 * 微信隐私授权链（V-21）：模块级 pending resolve 状态机。
 * 钉三件事：注册后回调把 pending 置位并广播事件；agree/disagree 都消费 pending 并
 * 以对应事件 resolve（微信据此放行/继续拦截）；无 pending 时 agree/disagree 是安全空操作。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro } = vi.hoisted(() => ({
  taro: {
    eventCenter: { trigger: vi.fn(), on: vi.fn(), off: vi.fn() },
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))

let wxHandler: ((resolve: (data: { event: 'agree' | 'disagree'; buttonId?: string }) => void) => void) | null = null
const wxApi = {
  onNeedPrivacyAuthorization: (handler: typeof wxHandler extends null ? never : NonNullable<typeof wxHandler>) => {
    wxHandler = handler
  },
}

import {
  PRIVACY_NEEDED_EVENT,
  agreePrivacy,
  disagreePrivacy,
  isPrivacyPending,
  registerPrivacyAuthorization,
  resetPrivacyState,
} from './privacy-authorize'

describe('privacy-authorize（V-21）', () => {
  beforeEach(() => {
    resetPrivacyState()
    wxHandler = null
    taro.eventCenter.trigger.mockClear()
    vi.stubGlobal('wx', wxApi)
  })

  it('注册后：微信回调 → pending 置位 + 广播"需要授权"事件', () => {
    registerPrivacyAuthorization()
    expect(wxHandler).not.toBeNull()
    wxHandler!((data) => {
      // resolve 由弹层在用户决定后调用；这里只验证 resolve 被透传保存
      expect(data).toBeTruthy()
    })
    expect(isPrivacyPending()).toBe(true)
    expect(taro.eventCenter.trigger).toHaveBeenCalledWith(PRIVACY_NEEDED_EVENT, true)
  })

  it('agree：消费 pending 并以 agree 事件 resolve（含 buttonId）+ 广播释放', () => {
    registerPrivacyAuthorization()
    let resolved: { event: string; buttonId?: string } | null = null
    wxHandler!((data) => {
      resolved = data
    })
    agreePrivacy('btn-1')
    expect(resolved).toEqual({ event: 'agree', buttonId: 'btn-1' })
    expect(isPrivacyPending()).toBe(false)
    expect(taro.eventCenter.trigger).toHaveBeenLastCalledWith(PRIVACY_NEEDED_EVENT, false)
  })

  it('disagree：以 disagree 事件 resolve——不伪装同意，微信继续拦截', () => {
    registerPrivacyAuthorization()
    let resolved: { event: string } | null = null
    wxHandler!((data) => {
      resolved = data
    })
    disagreePrivacy()
    expect(resolved).toEqual({ event: 'disagree' })
    expect(isPrivacyPending()).toBe(false)
  })

  it('无 pending 时 agree/disagree 为安全空操作；环境无 onNeedPrivacyAuthorization 时注册是空操作', () => {
    expect(() => agreePrivacy()).not.toThrow()
    expect(() => disagreePrivacy()).not.toThrow()
    vi.stubGlobal('wx', {})
    expect(() => registerPrivacyAuthorization()).not.toThrow()
    expect(isPrivacyPending()).toBe(false)
  })
})
