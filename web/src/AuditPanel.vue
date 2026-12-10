<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiFailure, errorMessage, factoryPath, request } from './api'
import type { AuditEvent } from './types'

const props = defineProps<{ factoryId: string; timeZone: string }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const items = ref<AuditEvent[]>([])
const loading = ref(true)
const problem = ref('')
const page = ref(0)
const more = ref(false)
const pageSize = 20
const dateTime = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'medium', timeZone: props.timeZone })
const scenarios: Record<string, string> = { QUALITY: '质量异常', DELIVERY: '交期风险' }
const usageStates: Record<string, string> = { MEASURED: '已计量', NOT_CALLED: '未调用', UNKNOWN: '用量未知' }
interface UsageRow {
  date: string; scenario: string; model: string | null; currency: string | null
  investigations: number; measured: number; notCalled: number; unknownUsage: number
  inputTokens: string | null; cachedInputTokens: string | null; outputTokens: string | null
  estimatedCost: string | null; upperBounds: number; unknownCost: number
}
interface InvestigationAudit {
  scenario: string; status: string; model?: string; usageState?: string; elapsedMs?: number
  usage?: { inputTokens: number; cachedInputTokens?: number; outputTokens: number
    estimate?: { amount: number; kind: string; tariff: { currency: string; source: string; asOf: string } } }
}
const usageRange = ref({ from: '', to: '' })
const usageRows = ref<UsageRow[]>()
const usageLoading = ref(false)
const usageProblem = ref('')
let usageRead: AbortController | undefined

async function loadUsage() {
  usageRead?.abort()
  const controller = new AbortController()
  usageRead = controller
  usageLoading.value = true
  usageProblem.value = ''
  const dates = new URLSearchParams()
  if (usageRange.value.from) dates.set('from', usageRange.value.from)
  if (usageRange.value.to) dates.set('to', usageRange.value.to)
  try {
    const data = await request<{ from: string; to: string; rows: UsageRow[] }>(
      `${factoryPath(props.factoryId)}/audit/investigation-usage?${dates}`, { signal: controller.signal })
    if (controller.signal.aborted) return
    usageRange.value = { from: data.from, to: data.to }
    usageRows.value = data.rows
  } catch (failure) {
    if (controller.signal.aborted) return
    if (failure instanceof ApiFailure && failure.status === 401) emit('sessionExpired')
    usageProblem.value = errorMessage(failure)
  } finally {
    if (!controller.signal.aborted) usageLoading.value = false
  }
}

function investigationDetails(event: AuditEvent): InvestigationAudit[] {
  return event.action === 'INVESTIGATION_REVIEWED' ? [JSON.parse(event.summary) as InvestigationAudit] : []
}

const actions: Record<string, string> = {
  FACTORY_INITIALIZED: '初始化工厂',
  MEMBER_CREATED: '创建成员',
  MEMBER_LINKED: '添加已有账号',
  MEMBER_ROLES_CHANGED: '更新授权',
  MEMBER_REVOKED: '撤销授权',
  INVESTIGATION_REVIEWED: 'Agent 调查',
}
let read: AbortController | undefined

async function load(index = page.value) {
  read?.abort()
  const controller = new AbortController()
  read = controller
  loading.value = true
  problem.value = ''
  try {
    const data = await request<AuditEvent[]>(
      `${factoryPath(props.factoryId)}/audit?offset=${index * pageSize}&size=${pageSize + 1}`,
      { signal: controller.signal },
    )
    if (controller.signal.aborted) return
    items.value = data.slice(0, pageSize)
    more.value = data.length > pageSize
    page.value = index
  } catch (failure) {
    if (controller.signal.aborted) return
    if (failure instanceof ApiFailure && failure.status === 401) emit('sessionExpired')
    problem.value = errorMessage(failure)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

onMounted(() => load())
onBeforeUnmount(() => { read?.abort(); usageRead?.abort() })
</script>

<template>
  <section class="panel">
    <h2>授权审计</h2>
    <details @toggle="!usageRows && !usageLoading && !usageProblem && loadUsage()">
      <summary>Agent 调查用量与费用</summary>
      <form class="form-fields" @submit.prevent="loadUsage()">
        <label>开始日期<input v-model="usageRange.from" type="date"></label>
        <label>结束日期<input v-model="usageRange.to" type="date"></label>
        <button type="submit" :disabled="usageLoading">查询用量</button>
      </form>
      <p v-if="usageLoading" role="status">正在汇总调查用量…</p>
      <p v-else-if="usageProblem" role="alert" class="error">{{ usageProblem }}</p>
      <p v-else-if="usageRows && !usageRows.length">所选日期没有调查记录。</p>
      <div v-else-if="usageRows" class="table-scroll" tabindex="0" role="region" aria-label="Agent 调查用量汇总">
        <table>
          <thead><tr><th>日期</th><th>场景</th><th>模型</th><th>调查次数</th><th>已知 Token</th><th>估算费用</th></tr></thead>
          <tbody><tr v-for="row in usageRows" :key="JSON.stringify([row.date,row.scenario,row.model,row.currency])">
            <td>{{ row.date }}</td><td>{{ scenarios[row.scenario] }}</td><td>{{ row.model ?? '未知' }}</td>
            <td>{{ row.investigations }} 次 · 已计量 {{ row.measured }} · 未调用 {{ row.notCalled }} · 未知 {{ row.unknownUsage }}</td>
            <td>输入 {{ row.inputTokens ?? '—' }} · 缓存 {{ row.cachedInputTokens ?? '—' }} · 输出 {{ row.outputTokens ?? '—' }}</td>
            <td>
              {{ row.estimatedCost === null ? (row.unknownCost ? '未知' : '未调用') : `${row.currency} ${row.estimatedCost}` }}
              <span v-if="row.upperBounds"> · {{ row.upperBounds }} 笔含未缓存上界</span>
              <span v-if="row.unknownCost && row.estimatedCost !== null"> · {{ row.unknownCost }} 笔费用未知</span>
            </td>
          </tr></tbody>
        </table>
      </div>
    </details>
    <p v-if="loading" role="status">正在加载审计记录…</p>
    <div v-else-if="problem" class="stack">
      <p role="alert" class="error">{{ problem }}</p>
      <div><button @click="load()">重试</button></div>
    </div>
    <p v-else-if="!items.length">暂无审计记录。</p>
    <template v-else>
      <div class="table-scroll" tabindex="0" aria-label="授权审计列表">
        <table>
          <thead><tr><th>时间</th><th>账号</th><th>动作</th><th>对象与请求</th></tr></thead>
          <tbody>
            <tr v-for="event in items" :key="event.id">
              <td>{{ dateTime.format(new Date(event.occurredAt)) }}</td>
              <td>{{ event.actorUsername }}</td>
              <td>{{ actions[event.action] ?? event.action }}</td>
              <td><details>
                <summary>查看详情</summary>
                <dl class="audit-details">
                  <dt>对象</dt><dd>{{ event.objectId }}</dd>
                  <dt>版本</dt><dd>{{ event.objectVersion }}</dd>
                  <dt>请求 ID</dt><dd>{{ event.requestId }}</dd>
                  <template v-for="info in investigationDetails(event)" :key="event.id">
                    <dt>调查</dt><dd>{{ scenarios[info.scenario] }} · {{ info.status }}</dd>
                    <dt>模型</dt><dd>{{ info.model ?? '未知' }}</dd>
                    <dt>耗时</dt><dd>{{ info.elapsedMs == null ? '未知' : `${info.elapsedMs} ms` }}</dd>
                    <dt>用量</dt><dd>
                      {{ info.usageState ? usageStates[info.usageState] : '历史记录' }}
                      <span v-if="info.usage && (info.usageState || info.usage.inputTokens || info.usage.outputTokens)">
                        · 输入 {{ info.usage.inputTokens }} · 缓存 {{ info.usage.cachedInputTokens ?? '未知' }} · 输出 {{ info.usage.outputTokens }}
                      </span>
                    </dd>
                    <dt>估算费用</dt><dd v-if="info.usage?.estimate">
                      {{ info.usage.estimate.tariff.currency }} {{ info.usage.estimate.amount }}
                      {{ info.usage.estimate.kind === 'UNCACHED_UPPER_BOUND' ? '（未缓存上界）' : '' }}
                      · {{ info.usage.estimate.tariff.source }} · {{ info.usage.estimate.tariff.asOf }}
                    </dd><dd v-else>{{ info.usageState === 'NOT_CALLED' ? '未调用' : '未知' }}</dd>
                  </template>
                  <dt>变更记录</dt><dd>{{ event.summary }}</dd>
                </dl>
              </details></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="page > 0 || more" class="actions pagination">
        <button :disabled="page === 0" @click="load(page - 1)">上一页</button>
        <button :disabled="!more" @click="load(page + 1)">下一页</button>
      </div>
    </template>
  </section>
</template>
