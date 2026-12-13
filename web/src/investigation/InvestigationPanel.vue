<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ApiFailure, errorMessage, factoryPath, request, write } from '../api'
import type { Action } from '../types'

const props = defineProps<{ factoryId: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const route = useRoute()
const scenarios = { QUALITY: '质量异常调查', DELIVERY: '交期风险解释' }
type Scenario = keyof typeof scenarios
const can = computed(() => (Object.keys(scenarios) as Scenario[]).filter(kind =>
  props.actions.includes(kind === 'QUALITY' ? 'QUALITY_INVESTIGATION' : 'DELIVERY_INVESTIGATION')))
const scenario = ref<Scenario>(can.value[0]!)
const reference = ref('')
const isId = computed(() => /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(reference.value))
interface OrderLine { id: string; materialCode: string; quantity: string; shipped: string; closeReason?: string }
const lines = ref<OrderLine[]>([])
const lineId = ref('')
const selectedLine = computed(() => lines.value.find(line => line.id === lineId.value))
const lookupOrder = computed(() => scenario.value === 'DELIVERY' && !isId.value && !lines.value.length)
type Status = 'COMPLETED' | 'STALE' | 'UNAVAILABLE' | 'BUSY' | 'TIMEOUT' | 'INVALID_MODEL' | 'INSUFFICIENT_EVIDENCE'
interface Source { sourceId: string; version: string; excerpt: string; path: string }
interface Note { text: string; references: { sourceId: string; excerpt: string }[] }
interface Result { investigationId: string; scenario: Scenario; status: Status; capturedAt: string; truncated: boolean;
  facts: { id: string; text: string; sourceIds: string[] }[]; questions: Note[]; suggestions: Note[]; sources: Source[];
  usage: { inputTokens: number; cachedInputTokens: number | null; outputTokens: number } | null
  model: string | null; elapsedMs: number; usageState: 'MEASURED' | 'NOT_CALLED' | 'UNKNOWN' }
const messages: Partial<Record<Status, string>> = {
  STALE: '调查期间证据发生变化，请刷新业务记录后重新调查。',
  UNAVAILABLE: '调查服务当前不可用。仍可在工作台查阅记录和办理业务。',
  BUSY: '当前有两项调查正在运行，请稍后发起。',
  TIMEOUT: '调查超时。仍可在工作台查看该对象。',
  INVALID_MODEL: '调查结果的事实或引用校验未通过。',
  INSUFFICIENT_EVIDENCE: '当前授权范围内的证据不足。',
}
const result = ref<Result>()
const problem = ref('')
const loading = ref(false)
const selected = computed(() => new Map(result.value?.sources.map((source, index) => [source.sourceId, index + 1])))

watch(scenario, () => { reference.value = '' }, { flush: 'sync' })
watch([scenario, reference], () => { lines.value = []; lineId.value = '' }, { flush: 'sync' })
watch([scenario, reference, lineId], () => { result.value = undefined; problem.value = '' })
watch([() => route.query.scenario, () => route.query.target], ([kind, target]) => {
  scenario.value = can.value.find(value => value === kind) ?? can.value[0]!
  reference.value = typeof target === 'string' ? target : ''
}, { immediate: true })

function businessPage(path: string) {
  const [resource, id, subId] = path.slice(1).split('/')
  const base = factoryPath(props.factoryId)
  if (resource === 'sales-orders' && props.actions.includes('SALES_VIEW')) return base + '/sales?order=' + id
  if (resource === 'trace' && subId && props.actions.includes('TRACE')) return base + '/trace?type=' + id + '&id=' + subId.replace('?', '&')
  if (resource === 'inspections' && props.actions.some(action => action === 'IQC_ENTRY' || action === 'IQC_APPROVAL'))
    return base + '/iqc?inspection=' + id
  if (resource === 'lot-quality' && props.actions.some(action => action === 'QUALITY_ENTRY' || action === 'QUALITY_APPROVAL'))
    return base + '/lot-quality?lot=' + id
  return '/api/v1' + base + path
}

async function investigate() {
  const kind = scenario.value
  const target = reference.value
  const current = () => kind === scenario.value && target === reference.value
  const base = factoryPath(props.factoryId)
  loading.value = true
  problem.value = ''
  result.value = undefined
  try {
    const query = new URLSearchParams({ number: target, size: '1' })
    if (lookupOrder.value) {
      const [order] = await request<{ id: string }[]>(base + '/sales-orders?' + query)
      if (!current()) return
      if (!order) {
        problem.value = '未找到该客户订单，请核对完整订单号。'
        return
      }
      const detail = await request<{ lines: OrderLine[] }>(base + '/sales-orders/' + order.id)
      if (current()) lines.value = detail.lines
      return
    }
    let targetId = isId.value ? target : lineId.value
    if (kind === 'QUALITY' && !isId.value) {
      const lot = await request<{ targetId: string }>(base + '/trace/lot?' + query)
      if (!current()) return
      targetId = lot.targetId
    }
    const response = await write<Result>(base + '/investigations', 'POST', { scenario: kind, targetId })
    if (current()) result.value = response
  } catch (error) {
    if (error instanceof ApiFailure && error.status === 401) emit('sessionExpired')
    if (current()) problem.value = errorMessage(error)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <section class="panel stack">
    <h2>调查助手</h2>
    <p>按当前工厂权限核对业务事实和来源。模型仅提供核实建议，放行、补料和排产仍由对应岗位办理。</p>
    <form class="investigation-fields" @submit.prevent="investigate">
      <label>场景<select v-model="scenario" :disabled="loading"><option v-for="kind in can" :key="kind" :value="kind">{{ scenarios[kind] }}</option></select></label>
      <label>{{ scenario === 'QUALITY' ? '批号或批次 ID' : '客户订单号或订单行 ID' }}
        <input v-model.trim="reference" required maxlength="100" :disabled="loading" placeholder="输入完整编号或扫描">
      </label>
      <label v-if="lines.length" class="order-line">订单行
        <select v-model="lineId" required :disabled="loading">
          <option disabled value="">选择订单行</option>
          <option v-for="(line, index) in lines" :key="line.id" :value="line.id">
            {{ index + 1 }} · {{ line.materialCode }}
          </option>
        </select>
      </label>
      <button type="submit" class="primary" :disabled="loading">{{ lookupOrder ? '查找订单行' : '发起调查' }}</button>
    </form>
    <p v-if="selectedLine" class="selection">
      {{ selectedLine.materialCode }} · 订购 {{ selectedLine.quantity }} · 已发 {{ selectedLine.shipped }}{{ selectedLine.closeReason ? ' · 短交关闭' : '' }}
    </p>
    <p v-if="loading" role="status">正在整理证据和核对引用…</p>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <template v-if="result">
      <p>调查时间 <time :datetime="result.capturedAt">{{ new Date(result.capturedAt).toLocaleString('zh-CN') }}</time></p>
      <p v-if="result.truncated" class="notice">部分证据超过本次调查上限。请打开业务记录复核完整范围。</p>
      <p v-if="messages[result.status]" class="notice" role="status">{{ messages[result.status] }}</p>
      <template v-if="result.status === 'COMPLETED'">
        <h3>已确认事实</h3>
        <ul><li v-for="fact in result.facts" :key="fact.id">{{ fact.text }}
          <a v-for="sourceId in fact.sourceIds" :key="sourceId" :href="'#investigation-source-' + selected.get(sourceId)">[{{ selected.get(sourceId) }}]</a>
        </li></ul>
        <template v-for="[title, entries] in [['待核实', result.questions], ['人工下一步', result.suggestions]] as [string, Note[]][]" :key="title">
          <template v-if="entries.length">
            <h3>{{ title }}</h3>
            <ul><li v-for="item in entries" :key="item.text">{{ item.text }}
              <a v-for="ref in item.references" :key="ref.sourceId + ref.excerpt"
                :href="'#investigation-source-' + selected.get(ref.sourceId)">[{{ selected.get(ref.sourceId) }}]</a>
            </li></ul>
          </template>
        </template>
        <h3>引用与版本</h3>
        <ol><li v-for="(source, index) in result.sources" :id="'investigation-source-' + (index + 1)" :key="source.sourceId">
          {{ source.excerpt }}
          <p>版本 {{ source.version }} · <a :href="businessPage(source.path)" target="_blank" rel="noopener">查看授权业务记录</a></p>
        </li></ol>
      </template>
    </template>
  </section>
</template>

<style scoped>
.selection { background: var(--green-soft); border-radius: .42rem; padding: .55rem .8rem; }
.investigation-fields { display: flex; flex-wrap: wrap; align-items: end; gap: .75rem; }
.investigation-fields label { flex: 1 1 12rem; }
.investigation-fields .order-line { flex: 2 1 20rem; }
.investigation-fields button { flex: 0 0 auto; padding-inline: 1.5rem; }
</style>
