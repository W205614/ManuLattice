<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useOperations } from '../operations/useOperations'

const props = defineProps<{ factoryId: string; timeZone: string }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const { read, loading, problem } = useOperations(props.factoryId, () => emit('sessionExpired'))
type Ratio = { numerator: string; denominator: string }
interface Report { asOf: string; timeZone: string; delivery: Ratio; incoming: (Ratio & { unit: string })[];
  stock: { materialCode: string; unit: string; available: string }[];
  downtime: { deviceId: string; deviceCode: string; seconds: string }[];
  cost: { currency: string | null; cost: string; missingPrices: string }[] }
const labels = { delivery: '按期交付', incoming: '来料一次合格', stock: '可用库存', downtime: '设备停机', cost: '实际材料成本' }
type Metric = keyof typeof labels
const columns: Record<Metric, [string, string][]> = {
  delivery: [['number', '客户订单'], ['dueDate', '承诺日期'], ['quantity', '订单量'], ['shippedOnTime', '截止承诺日已发']],
  incoming: [['number', '来料检验'], ['materialCode', '物料'], ['unit', '单位'], ['approvedAt', '首次批准'], ['released', '合格量'], ['quantity', '检验量']],
  stock: [['number', '库存批次'], ['materialCode', '物料'], ['available', '可用量'], ['unit', '单位'], ['locationCode', '库位']],
  downtime: [['deviceCode', '设备'], ['kind', '停机类型'], ['start', '区间开始'], ['end', '区间结束']],
  cost: [['executionNumber', '执行批'], ['lotNumber', '领用批次'], ['quantity', '实耗量'], ['unitPrice', '冻结单价'], ['currency', '币种'], ['cost', '成本']],
}
const date = new Intl.DateTimeFormat('en-CA', { timeZone: props.timeZone, year: 'numeric', month: '2-digit', day: '2-digit' })
const dateTime = new Intl.DateTimeFormat('zh-CN', { timeZone: props.timeZone, dateStyle: 'short', timeStyle: 'short' })
const parts = date.formatToParts(new Date())
const today = ['year', 'month', 'day'].map(kind => parts.find(part => part.type === kind)?.value).join('-')
const from = ref(today.slice(0, 7) + '-01')
const through = ref(today)
const applied = ref('')
const report = ref<Report>()
const metric = ref<Metric>()
const details = ref<Record<string, string | number | null>[]>([])
const page = ref(0)

function clearReport() {
  report.value = undefined
  metric.value = undefined
  details.value = []
  problem.value = ''
}
watch([from, through], clearReport)

async function query() {
  clearReport()
  const filter = new URLSearchParams({ from: from.value, through: through.value }).toString()
  const found = await read(get => get<Report>('/reports?' + filter))
  if (found) { report.value = found; applied.value = filter; metric.value = undefined; details.value = [] }
}

async function drill(kind: Metric, next = 0) {
  metric.value = undefined
  details.value = []
  const found = await read(get => get<Record<string, string | number | null>[]>('/reports/' + kind + '?' + applied.value + '&offset=' + next * 100))
  if (found) { metric.value = kind; details.value = found; page.value = next }
}

function ratio(value: Ratio) {
  return value.denominator === '0' ? '无样本' : `${value.numerator} / ${value.denominator} · ${(100 * Number(value.numerator) / Number(value.denominator)).toFixed(1)}%`
}

function cell(key: string, value?: string | number | null) {
  if (value === null || value === undefined) return '—'
  if (['start', 'end', 'approvedAt'].includes(key)) return dateTime.format(new Date(value))
  if (key === 'kind') return value === 'ACTUAL' ? '实际停机' : '计划停机'
  return value
}

onMounted(() => void query())
</script>

<template>
  <section class="panel stack">
    <h2>运营报表</h2>
    <form class="form-fields" @submit.prevent="query">
      <label>开始日期<input v-model="from" type="date" :disabled="loading" required></label>
      <label>截止日期<input v-model="through" type="date" :disabled="loading" :min="from" required></label>
      <button type="submit" :disabled="loading">查询报表</button>
    </form>
    <p v-if="loading" role="status">正在读取报表…</p>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <template v-if="report">
      <p>统计区间 {{ from }} 至 {{ through }} · 工厂时区 {{ report.timeZone }} · 查询时点 {{ dateTime.format(new Date(report.asOf)) }}</p>
      <div class="table-scroll"><table>
        <thead><tr><th>指标</th><th>结果</th><th>明细</th></tr></thead>
        <tbody>
          <tr><th scope="row">按期交付</th><td>
            <strong>{{ ratio(report.delivery) }}</strong>
            <meter v-if="report.delivery.denominator !== '0'" aria-label="按期交付率" :value="Number(report.delivery.numerator)" :max="Number(report.delivery.denominator)" />
            <small>按承诺日全量交付的订单行 / 已到期订单行</small>
          </td><td><button @click="drill('delivery')">查看交付明细</button></td></tr>
          <tr><th scope="row">来料一次合格</th><td>
            <div v-for="row in report.incoming" :key="row.unit" class="unit-rate">
              <strong>{{ ratio(row) }}（{{ row.unit }}）</strong>
              <meter :aria-label="'来料一次合格率（' + row.unit + '）'" :value="Number(row.numerator)" :max="Number(row.denominator)" />
            </div>
            <span v-if="!report.incoming.length">无样本</span>
            <small>首次合格量 / 检验量，按基础单位分组</small>
          </td><td><button @click="drill('incoming')">查看来料检验明细</button></td></tr>
          <tr><th scope="row">可用库存（当前）</th><td>
            <ul v-if="report.stock.length"><li v-for="row in report.stock" :key="row.materialCode">{{ row.materialCode }} · {{ row.available }} {{ row.unit }}</li></ul>
            <span v-else>无可用库存</span></td><td><button @click="drill('stock')">查看库存明细</button></td></tr>
          <tr><th scope="row">设备停机</th><td>
            <ul v-if="report.downtime.length"><li v-for="row in report.downtime" :key="row.deviceId">{{ row.deviceCode }} · {{ (Number(row.seconds) / 60).toFixed(2) }} 分钟</li></ul>
            <span v-else>无停机记录</span></td><td><button @click="drill('downtime')">查看停机明细</button></td></tr>
          <tr><th scope="row">实际材料成本估算</th><td>
            <ul v-if="report.cost.length"><li v-for="row in report.cost" :key="row.currency ?? 'missing'">
              {{ row.currency ? row.currency + ' ' + row.cost : '估算不全，缺单价 ' + row.missingPrices + ' 行' }}</li></ul>
            <span v-else>无实耗记录</span></td><td><button @click="drill('cost')">查看实耗明细</button></td></tr>
        </tbody>
      </table></div>
      <template v-if="metric">
        <h3>{{ labels[metric] }}明细</h3>
        <p v-if="!details.length">当前页暂无明细。</p>
        <div v-else class="table-scroll"><table>
          <thead><tr><th v-for="[key, label] in columns[metric]" :key="key">{{ label }}</th></tr></thead>
          <tbody><tr v-for="(row, index) in details" :key="index">
            <td v-for="[key] in columns[metric]" :key="key">{{ cell(key, row[key]) }}</td>
          </tr></tbody>
        </table></div>
        <div class="actions"><button :disabled="loading || page === 0" @click="drill(metric, page - 1)">上一页</button>
          <button :disabled="loading || details.length < 100" @click="drill(metric, page + 1)">下一页</button></div>
      </template>
    </template>
  </section>
</template>

<style scoped>
meter { display: block; width: min(100%, 22rem); height: .85rem; accent-color: var(--green); }
small { display: block; margin-top: .25rem; color: var(--muted); }
.unit-rate + .unit-rate { margin-top: .65rem; }
</style>
