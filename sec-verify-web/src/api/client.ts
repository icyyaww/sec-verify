import axios from 'axios'
import { ElMessage } from 'element-plus'

/** Axios 实例，基础路径指向后端 API */
const client = axios.create({
  baseURL: '/api/v1',
  timeout: 60000,
  headers: {
    'Content-Type': 'application/json',
  },
})

// 响应拦截器：统一处理错误
client.interceptors.response.use(
  (response) => {
    const data = response.data
    // 后端统一包装 R<T>，code !== 200 视为业务错误
    if (data && data.code !== undefined && data.code !== 200) {
      ElMessage.error(data.message || '请求失败')
      return Promise.reject(new Error(data.message || '请求失败'))
    }
    return response
  },
  (error) => {
    const msg =
      error.response?.data?.message ||
      error.message ||
      '网络异常，请稍后重试'
    ElMessage.error(msg)
    return Promise.reject(error)
  },
)

export default client
