export type TaroConfigRecord = Record<string, unknown>

type MergeFunction = (...configs: object[]) => object

/**
 * 环境配置合并守卫：dev/prod 里的空平台对象（如 `h5: {}`）不得抹掉 baseConfig
 * 的平台字段（webpackChain、compile.include 等），compile 列表逐项合并而不是整体覆盖。
 */
export function mergeTaroConfig<T extends TaroConfigRecord>(
  merge: MergeFunction,
  baseConfig: T,
  environmentConfig: TaroConfigRecord,
): T {
  const merged = merge(baseConfig, environmentConfig) as TaroConfigRecord
  const baseH5 = asRecord(baseConfig.h5)
  const mergedH5 = asRecord(merged.h5)
  const environmentH5 = asRecord(environmentConfig.h5)

  return {
    ...merged,
    h5: {
      ...baseH5,
      ...mergedH5,
      ...environmentH5,
      compile: {
        ...asRecord(baseH5.compile),
        ...asRecord(mergedH5.compile),
        ...asRecord(environmentH5.compile),
      },
    },
  } as unknown as T
}

function asRecord(value: unknown): Record<string, unknown> {
  return value !== null && typeof value === 'object'
    ? (value as Record<string, unknown>)
    : {}
}
