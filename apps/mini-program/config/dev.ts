/**
 * dev 环境差异项。API 地址 / 客户端版本的单一来源在 `config/index.ts`
 * （按 TARO_ENV/NODE_ENV 与环境变量解析），此处不再注入 defineConstants，
 * 避免"后到者覆盖环境变量"的旧问题复发。
 */
export default {
  logger: { quiet: false },
  mini: {},
  h5: {},
}
