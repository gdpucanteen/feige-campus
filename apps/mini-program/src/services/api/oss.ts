/** OSS API (OssController - 2端点) */
import Taro from '@tarojs/taro'
import { BASE_URL, type CommonResult, ApiError } from './core'

export const ossApi = {
  uploadImage: async (filePath: string, folder?: string) => {
    const { useAuthStore } = await import('@/stores/auth')
    const auth = useAuthStore()
    const qs = folder ? `?folder=${encodeURIComponent(folder)}` : ''
    return new Promise<string>((resolve, reject) => {
      Taro.uploadFile({
        url: `${BASE_URL}/v1/upload/image${qs}`,
        filePath, name: 'file',
        header: { Authorization: `Bearer ${auth.accessToken || ''}` },
        success: (res) => {
          // 修复 C18: JSON.parse 加try/catch，防止非JSON响应崩溃
          try {
            const data = JSON.parse(res.data) as CommonResult<string>
            if (data.code === 200) resolve(data.data)
            else reject(new ApiError(data.code, data.message))
          } catch (e) {
            console.error('图片上传响应解析失败:', e)
            reject(new ApiError(500, '上传失败，服务器返回了非预期格式的数据'))
          }
        },
        fail: reject,
      })
    })
  },
  uploadVideo: async (filePath: string, folder?: string) => {
    const { useAuthStore } = await import('@/stores/auth')
    const auth = useAuthStore()
    const qs = folder ? `?folder=${encodeURIComponent(folder)}` : ''
    return new Promise<string>((resolve, reject) => {
      Taro.uploadFile({
        url: `${BASE_URL}/v1/upload/video${qs}`,
        filePath, name: 'file',
        header: { Authorization: `Bearer ${auth.accessToken || ''}` },
        success: (res) => {
          // 修复 C18: JSON.parse 加try/catch
          try {
            const data = JSON.parse(res.data) as CommonResult<string>
            if (data.code === 200) resolve(data.data)
            else reject(new ApiError(data.code, data.message))
          } catch (e) {
            console.error('视频上传响应解析失败:', e)
            reject(new ApiError(500, '上传失败，服务器返回了非预期格式的数据'))
          }
        },
        fail: reject,
      })
    })
  },
}
