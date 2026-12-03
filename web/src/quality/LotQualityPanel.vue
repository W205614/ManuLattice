<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import type { Action } from '../types'
import { states, useOperations } from '../operations/useOperations'

const props = defineProps<{ factoryId: string; accountId: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const route = useRoute()
const { read, submit, loading, pending, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'), props.accountId)
const base = '/lot-quality'
const kinds = { REINSPECT: '复检', SCRAP: '报废', RETURN_SUPPLIER: '退供', REWORK: '返工' }
type Kind = keyof typeof kinds
interface Lot { id: string; number: string; state: string; quantity: string; unit: string; materialCode: string;
  version: number; executionId?: string; supplierId?: string }
interface Disposition { id: string; kind: Kind; state: string; version: number; quantity: string; reason: string;
  decisionReason?: string; incomingInspectionId?: string; finalInspectionId?: string; newExecutionId?: string }
interface Detail { lot: Lot; dispositions: Disposition[]; issues: { id: string; executionNumber: string; state: string; consumed: string; lineRemaining: string }[];
  shipments: { id: string; number: string; quantity: string }[] }
const rows = ref<Lot[]>([])
const active = ref<Lot>()
const detail = ref<Detail>()
const showReleased = ref(false)
const page = ref(0)
const kind = ref<Kind>('REINSPECT')
const reason = ref('')
const review = ref('')
const passed = ref(true)
const approved = computed(() => props.actions.includes('QUALITY_APPROVAL'))
const maySubmit = computed(() => props.actions.includes('QUALITY_ENTRY'))
const queue = computed(() => detail.value?.dispositions.find(row => row.state === 'PENDING'))

async function load(next = page.value, selected = active.value?.id) {
  const fresh = await read(get => Promise.all([get<Lot[]>(base + '?released=' + showReleased.value + '&offset=' + next * 100),
    selected ? get<Detail>(base + '/' + selected) : undefined]))
  if (fresh) {
    rows.value = fresh[0]
    active.value = fresh[1]?.lot
    detail.value = fresh[1]
    page.value = next
  }
}

async function select(row: Lot) {
  active.value = undefined
  detail.value = undefined
  kind.value = 'REINSPECT'
  passed.value = true
  reason.value = ''
  review.value = ''
  await load(page.value, row.id)
}

async function save() {
  const lot = active.value
  if (!lot) return
  const path = base + '/' + lot.id
  const receipt = lot.state === 'RELEASED'
    ? await submit(path + '/isolate', { version: lot.version, reason: reason.value })
    : await submit(path + '/dispositions', { kind: kind.value, reason: reason.value, passed: kind.value === 'REINSPECT' ? passed.value : null })
  if (receipt) { reason.value = ''; await load() }
}

async function decide(action: string) {
  if (active.value && queue.value && await submit(base + '/' + active.value.id + '/dispositions/' + queue.value.id + '/' + action,
    { version: queue.value.version, reason: review.value })) {
    review.value = ''
    await load()
  }
}

watch(() => route.query.lot, lot => {
  active.value = undefined
  detail.value = undefined
  reason.value = ''
  review.value = ''
  kind.value = 'REINSPECT'
  passed.value = true
  void load(0, typeof lot === 'string' ? lot : undefined)
}, { immediate: true })
</script>

<template>
  <section class="panel stack">
    <h2>批次隔离与处置</h2>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <p v-if="result" class="notice success" role="status">{{ result }}</p>
    <label class="actions"><input v-model="showReleased" type="checkbox" @change="load(0)">查看已放行批次</label>
    <div class="table-scroll" tabindex="0" aria-label="待处置批次"><table>
      <thead><tr><th>批次</th><th>物料</th><th>状态</th><th>在库量</th></tr></thead>
      <tbody><tr v-for="lot in rows" :key="lot.id">
        <th scope="row"><button @click="select(lot)">{{ lot.number }}</button></th>
        <td>{{ lot.materialCode }}</td><td>{{ states[lot.state] }}</td><td>{{ lot.quantity }} {{ lot.unit }}</td>
      </tr></tbody>
    </table></div>
    <p v-if="!loading && !rows.length">当前页暂无批次。</p>
    <div class="actions">
      <button :disabled="loading || page === 0" @click="load(page - 1)">上一页</button>
      <button :disabled="loading || rows.length < 100" @click="load(page + 1)">下一页</button>
    </div>
    <template v-if="active && detail">
      <h3>{{ active.number }} · 影响和处置记录</h3>
      <p>{{ active.materialCode }} · {{ states[active.state] }} · 在库 {{ active.quantity }} {{ active.unit }}</p>
      <div class="actions">
        <RouterLink :to="{ name: 'factory', params: { factoryId, section: 'trace' }, query: { type: 'lot', id: active.id } }">查看完整下游追溯</RouterLink>
        <RouterLink :to="{ name: 'factory', params: { factoryId, section: 'recalls' }, query: { source: active.id } }">从此批次发起召回</RouterLink>
        <RouterLink v-if="active.supplierId && actions.includes('CORRECTION_ENTRY')"
          :to="{ name: 'factory', params: { factoryId, section: 'corrections' }, query: { lot: active.id } }">发起供应商整改</RouterLink>
        <RouterLink v-if="actions.includes('QUALITY_INVESTIGATION')"
          :to="{ name: 'factory', params: { factoryId, section: 'investigations' }, query: { scenario: 'QUALITY', target: active.id } }">调查批次影响</RouterLink>
      </div>
      <ul v-if="detail.issues.length || detail.shipments.length">
        <li v-for="issue in detail.issues" :key="issue.id">{{ issue.executionNumber }} · {{ states[issue.state] }} · 实耗 {{ issue.consumed }} · 线边待退 {{ issue.lineRemaining }}</li>
        <li v-for="shipment in detail.shipments" :key="shipment.id">{{ shipment.number }} · 已发 {{ shipment.quantity }}</li>
      </ul>
      <form v-if="!queue && (active.state === 'RELEASED' || (active.state === 'ISOLATED' && maySubmit))"
        class="member-form stack" @submit.prevent="save">
        <template v-if="active.state === 'ISOLATED'">
          <label>处置类型<select v-model="kind">
            <option value="REINSPECT">复检</option><option value="SCRAP">报废</option>
            <option v-if="active.supplierId" value="RETURN_SUPPLIER">退供</option>
            <option v-if="active.executionId" value="REWORK">返工</option>
          </select></label>
          <label v-if="kind === 'REINSPECT'">复检判定<select v-model="passed"><option :value="true">合格</option><option :value="false">不合格</option></select></label>
        </template>
        <label>{{ active.state === 'RELEASED' ? '隔离原因' : '处置依据' }}<textarea v-model.trim="reason" required :maxlength="active.state === 'RELEASED' ? 500 : 2000"></textarea></label>
        <div><button type="submit" :disabled="pending">{{ active.state === 'RELEASED' ? '再隔离批次' : '提交处置' }}</button></div>
      </form>
      <form v-if="queue && approved" class="member-form stack" @submit.prevent="decide('return')">
        <p>待审核 {{ kinds[queue.kind] }} {{ queue.quantity }} {{ active.unit }}</p>
        <label>退回原因<input v-model.trim="review" maxlength="500" required></label>
        <div class="actions"><button type="button" :disabled="pending" @click="decide('approve')">批准处置</button>
          <button type="submit" :disabled="pending">退回处置</button></div>
      </form>
      <ul v-if="detail.dispositions.length" class="module-list">
        <li v-for="row in detail.dispositions" :key="row.id">
          {{ kinds[row.kind] }} · {{ states[row.state] }} · {{ row.quantity }} {{ active.unit }} · {{ row.reason }}
          <span v-if="row.decisionReason"> · {{ row.decisionReason }}</span>
          <div>处置单 {{ row.id }}</div>
          <RouterLink v-if="row.newExecutionId" :to="{ name: 'factory', params: { factoryId, section: 'trace' }, query: { type: 'execution', id: row.newExecutionId } }">返工执行记录</RouterLink>
        </li>
      </ul>
    </template>
  </section>
</template>
