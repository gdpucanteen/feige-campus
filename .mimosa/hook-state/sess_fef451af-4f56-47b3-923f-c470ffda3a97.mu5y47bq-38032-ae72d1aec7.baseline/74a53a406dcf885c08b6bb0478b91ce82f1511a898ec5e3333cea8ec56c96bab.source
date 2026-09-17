/** User Address API (UserAddressController - 5端点) */
import { request } from './core'

export interface UserAddressItem {
  id: string
  userId?: string
  contactName: string
  contactPhone: string
  address: string
  isDefault: number
}

export const addressApi = {
  list: () => request<UserAddressItem[]>({ url: '/v1/address/list' }),
  create: (data: { contactName: string; contactPhone: string; address: string; isDefault?: boolean }) =>
    request<UserAddressItem>({ url: '/v1/address', method: 'POST', params: { ...data, isDefault: data.isDefault ? true : false } }),
  update: (id: string, data: { contactName: string; contactPhone: string; address: string }) =>
    request<void>({ url: `/v1/address/${id}`, method: 'PUT', params: { ...data } }),
  remove: (id: string) => request<void>({ url: `/v1/address/${id}`, method: 'DELETE' }),
  setDefault: (id: string) => request<void>({ url: `/v1/address/${id}/default`, method: 'PUT' }),
}
