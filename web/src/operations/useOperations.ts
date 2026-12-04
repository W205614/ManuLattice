import { onBeforeUnmount, ref } from 'vue'
import { ApiFailure, errorMessage, factoryPath, request, write } from '../api'
import { forgetRecovery, prepareRecovery } from './commandRecovery'

const pendingIntents = new Map<string, string>()

export function useOperations(factoryId: string, expired: () => void, actor?: string) {
  const base = factoryPath(factoryId)
  const problem = ref('')
  const result = ref('')
  const loading = ref(false)
  const pending = ref(false)
  let active = true
  let controller: AbortController | undefined

  function report(error: unknown, message?: string) {
    if (error instanceof ApiFailure && error.status === 401) expired()
    problem.value = errorMessage(error, message)
  }

  async function read<T>(load: (get: <R>(path: string) => Promise<R>) => Promise<T>): Promise<T | undefined> {
    controller?.abort()
    const requestScope = new AbortController()
    controller = requestScope
    loading.value = true
    problem.value = ''
    try {
      const data = await load(path => request(base + path, { signal: requestScope.signal }))
      if (active && !requestScope.signal.aborted) return data
    } catch (error) {
      if (active && !requestScope.signal.aborted) report(error)
    } finally {
      if (active && !requestScope.signal.aborted) loading.value = false
    }
  }

  async function submit(path: string, body: object = {}, method: 'POST' | 'PUT' = 'POST', idempotent = true,
    documentNumber?: string) {
    if (pending.value) return
    const intentBody = body instanceof FormData
      ? [...body.entries()].map(([name, value]) => [name, value instanceof File ? [value.name, value.size, value.lastModified] : value])
      : body
    const intent = JSON.stringify([actor, factoryId, method, path, intentBody])
    pending.value = true
    problem.value = ''
    result.value = ''
    let recovery: Awaited<ReturnType<typeof prepareRecovery>>
    try {
      if (actor && idempotent && method === 'POST') {
        try {
          recovery = await prepareRecovery(factoryId, actor, path, intent, documentNumber)
        } catch {
          problem.value = '浏览器无法保存回执编号。本次操作尚未发送。'
          return
        }
      }
      const key = idempotent ? recovery?.entry.key ?? pendingIntents.get(intent) ?? crypto.randomUUID() : undefined
      if (key && !recovery) pendingIntents.set(intent, key)
      const receipt = await write<{ id: string; version: number }>(base + path, method, body, key)
      pendingIntents.delete(intent)
      if (!active) return
      result.value = '操作成功。'
      if (actor && recovery) {
        try {
          forgetRecovery(factoryId, actor, recovery.entry)
        } catch {
          result.value = '操作已入账，可在操作回执中再次查询。'
        }
      }
      return receipt
    } catch (error) {
      if (error instanceof ApiFailure && error.status < 500) {
        pendingIntents.delete(intent)
        if (actor && recovery && !recovery.reused && ![401,403,408,429].includes(error.status)) {
          try {
            forgetRecovery(factoryId, actor, recovery.entry)
          } catch {
            report(error, '操作未完成，原回执编号仍可查询。')
            return
          }
        }
      }
      if (!active) return
      report(error, recovery ? '提交结果未知。请在操作回执中查询。' : idempotent
        ? '提交结果未知。保持原表单再次提交可查询同一操作的结果。' : '提交结果未知。请先刷新列表查看记录。')
    } finally {
      if (active) pending.value = false
    }
  }

  onBeforeUnmount(() => {
    active = false
    controller?.abort()
  })
  return { read, submit, loading, pending, problem, result }
}

export const states: Record<string, string> = {
  DRAFT: '草稿', PENDING: '待审批', APPROVED: '已批准', RETURNED: '已退回', SURPLUS: '盘盈待核对',
  PUBLISHED: '已发布', DISABLED: '已停用', SENT: '已发出', PARTIAL: '部分收货', RECEIVED: '已收齐', CLOSED: '已关闭',
  PENDING_INSPECTION: '待检', RELEASED: '已放行', ISOLATED: '已隔离', SPLIT: '已拆分', REVERSED: '已冲销', CANCELLED: '已取消',
  CONFIRMED: '已确认', SHIPPED: '已发完', PLANNED: '待执行', RUNNING: '执行中', DONE: '已完结',
  FINISHED: '已完工', SCRAP_PENDING: '待报废审批', SCRAPPED: '已报废',
  RETURNED_TO_SUPPLIER: '已退供', REWORK_HELD: '已占用待返工', REWORK_CONSUMED: '已投入返工', ABORTED: '已异常结算',
  AWAITING_SUPPLIER: '待供应商提交', AWAITING_REVIEW: '待质量复核', OPEN: '待领取', IN_PROGRESS: '进行中', COMPLETE: '已完成',
}

export const processInspectionBlocks = {
  WAIT_PROCESS_INSPECTION: '待过程检验',
  PROCESS_INSPECTION_FAILED: '过程检验不合格',
}

export interface CatalogEntry { id: string; code: string; name: string; unit?: string; warehouseId?: string }
export interface Document { id: string; number: string; state: string; version: number }
