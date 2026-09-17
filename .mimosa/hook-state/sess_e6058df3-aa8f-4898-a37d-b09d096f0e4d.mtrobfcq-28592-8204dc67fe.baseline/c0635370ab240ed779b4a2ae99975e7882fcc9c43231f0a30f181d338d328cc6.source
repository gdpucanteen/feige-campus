/** 教务系统导入 API (EduSystemController - 正方教务系统) */
import { request } from './core'

export interface CaptchaResult {
  sessionId: string
  captchaBase64: string | null
  hasCaptcha: boolean
  // ===== 诊断字段（后端返回，联调时用于确认真实登录页结构，正常流程不使用） =====
  finalLoginUrl?: string
  formAction?: string
  inputFields?: string[]
  hasExecution?: boolean
  rsaHint?: boolean
}

export interface EduLoginRequest {
  username: string
  password: string
  captcha?: string
  sessionId: string
  xnm?: string
  xqm?: string
}

export const eduSystemApi = {
  /** 获取教务系统登录验证码 */
  getCaptcha: () =>
    request<CaptchaResult>({ url: '/v1/edu-system/captcha' }),
  /** 登录教务系统并导入课表 */
  loginImport: (data: EduLoginRequest) =>
    request<Record<string, unknown>[]>({
      url: '/v1/edu-system/login-import',
      method: 'POST',
      data: data as unknown as Record<string, unknown>,
    }),
}
