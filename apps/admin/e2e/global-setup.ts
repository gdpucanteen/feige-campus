import { provisionE2eState } from './support/provision'

/**
 * 14.3 浏览器验收：在任何用例之前准备本次运行的独立合成账号与批量用户。
 * 产物写进系统临时目录；失败时直接抛错让整套用例失败，而不是带着半套夹具跑。
 */
export default async function globalSetup(): Promise<void> {
  await provisionE2eState()
}
