/**
 * 请求字段护栏（从 index.ts 拆出）：
 * 小程序/H5 的 apiClient 只需要这两个运行期常量，若从根 index 引入，
 * 会把 index 里 `export * from './lowcode/templates'` 的 30 套模板目录一起打进公共包。
 */

export const FORBIDDEN_TENANT_FIELDS = ['schoolId', 'school_id', 'targetSchoolId'] as const

export const FORBIDDEN_PAGINATION_FIELDS = [
  'page',
  'pageNum',
  'pageSize',
  'size',
  'offset',
  'total',
  'pageToken',
  'nextPageToken',
] as const
