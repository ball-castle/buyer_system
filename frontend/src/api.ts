import axios from 'axios'

const api = axios.create({ timeout: 15000 })
api.interceptors.request.use(config => {
  const token = localStorage.getItem('token')
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
})
api.interceptors.response.use(response => response, error => {
  if (error.response?.status === 401 && !error.config?.url?.includes('/auth/login')) {
    localStorage.removeItem('token')
    localStorage.removeItem('roles')
    window.dispatchEvent(new Event('auth-expired'))
  }
  return Promise.reject(error)
})
export const messageOf = (error: any) => error.response?.data?.message || error.message || '请求失败'
export default api
