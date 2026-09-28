/**
 * prod 环境差异项。API 地址 / 客户端版本的单一来源在 `config/index.ts`；
 * staging 等环境用 `TARO_APP_API` 环境变量显式覆盖，不要在这里硬编码。
 */
export default {
  mini: {},
  h5: {},
}
