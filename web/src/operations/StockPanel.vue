<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { states, useOperations } from './useOperations'
import type { CatalogEntry, Document } from './useOperations'
import type { Action } from '../types'

const props = defineProps<{ factoryId: string; accountId: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const { read, submit, loading, pending, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'), props.accountId)
const warehouse = props.actions.includes('STOCK_OPERATIONS')
const approver = props.actions.includes('STOCK_APPROVAL')
const lotStates = ['PENDING_INSPECTION', 'RELEASED', 'ISOLATED', 'SPLIT', 'REVERSED', 'SCRAPPED']
interface Balance {
  lotId: string; lotNumber: string; materialCode: string; locationId: string; locationCode: string;
  state: string; onHand: string; reserved: string; available: string; version: number;
}
interface Count extends Document { lotNumber: string; locationCode: string; baseline: string; observed: string; submittedBy: string; decisionReason?: string }
interface Lot {
  id: string; number: string; state: string; parentId: string | null; supplierLot: string | null; receiptId: string | null; executionId?: string;
  children: Document[]; movements: { id: string; documentId: string; kind: string; locationCode: string;
    onHandDelta: string; reservedDelta: string; originDocumentId: string | null }[];
  stateEvents: { previousState: string; resultState: string; documentId: string }[];
}
const tab = ref<'stock' | 'counts'>(approver && !warehouse ? 'counts' : 'stock')
const balances = ref<Balance[]>([])
const counts = ref<Count[]>([])
const locations = ref<CatalogEntry[]>([])
const lot = ref<Lot>()
const lotPage = ref(0)
const state = ref('')
const locationId = ref('')
const page = ref(0)
const selected = ref<Balance>()
const command = ref<'transfer' | 'count' | ''>('')
const form = reactive({ quantity: '', destinationId: '' })
const returned = ref<Count>()
const reason = ref('')

async function reload(next = page.value) {
  const params = new URLSearchParams({ size: '21', offset: String(next * 20) })
  if (tab.value === 'counts') {
    const rows = await read(get => get<Count[]>('/inventory/counts?' + params))
    if (rows) counts.value = rows
  } else {
    if (state.value) params.set('state', state.value)
    if (locationId.value) params.set('locationId', locationId.value)
    const data = await read(get => Promise.all([
      get<Balance[]>('/inventory/balances?' + params),
      get<CatalogEntry[]>('/master/locations?size=100'),
    ]))
    if (data) [balances.value, locations.value] = data
  }
  page.value = next
}

function switchTab(value: 'stock' | 'counts') {
  tab.value = value
  lot.value = undefined
  command.value = ''
  returned.value = undefined
  void reload(0)
}

async function inspect(id: string, next = 0) {
  const detail = await read(get => get<Lot>('/inventory/lots/' + id + '?size=20&offset=' + 20 * next))
  if (detail) {
    lot.value = detail
    lotPage.value = next
  }
}

function open(balance: Balance, action: 'transfer' | 'count') {
  selected.value = balance
  command.value = action
  Object.assign(form, { quantity: '', destinationId: '' })
}

async function apply() {
  const row = selected.value
  if (!row) return
  const completed = command.value === 'transfer'
    ? await submit('/inventory/transfers', { lotId: row.lotId, sourceId: row.locationId, ...form })
    : await submit('/inventory/counts', { lotId: row.lotId, locationId: row.locationId, version: row.version, observed: form.quantity })
  if (!completed) return
  command.value = ''
  await reload()
  if (lot.value) await inspect(lot.value.id, lotPage.value)
}

async function reverse(id: string) {
  if (!await submit('/inventory/transfers/' + id + '/reverse')) return
  await reload()
  if (lot.value) await inspect(lot.value.id, lotPage.value)
}

async function decide(count: Count, action: 'approve' | 'return') {
  if (!await submit('/inventory/counts/' + count.id + '/' + action, { version: count.version, reason: reason.value })) return
  returned.value = undefined
  reason.value = ''
  await reload()
}

onMounted(() => reload())
</script>

<template>
  <section class="panel stack">
    <div class="panel-heading">
      <h2>库存</h2>
      <div class="actions">
        <button :aria-pressed="tab === 'stock'" :disabled="pending" @click="switchTab('stock')">库存余额</button>
        <button v-if="warehouse || approver" :aria-pressed="tab === 'counts'" :disabled="pending" @click="switchTab('counts')">盘点单</button>
        <button :disabled="loading || pending" @click="reload()">刷新</button>
      </div>
    </div>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <p v-if="result" class="notice success" role="status">{{ result }}</p>
    <form v-if="tab === 'stock'" class="form-fields" @submit.prevent="reload(0)">
      <label>批次状态<select v-model="state"><option value="">全部状态</option>
        <option v-for="entry in lotStates" :key="entry" :value="entry">{{ states[entry] }}</option>
      </select></label>
      <label>库存库位<select v-model="locationId"><option value="">全部库位</option>
        <option v-for="location in locations" :key="location.id" :value="location.id">{{ location.code }} · {{ location.name }}</option>
      </select></label>
      <button :disabled="loading || pending">筛选库存</button>
    </form>
    <p v-if="loading" role="status">正在读取库存…</p>
    <div v-else-if="tab === 'stock' && balances.length" class="table-scroll" tabindex="0" aria-label="库存余额">
      <table><thead><tr><th>仓储批次</th><th>物料</th><th>库位</th><th>批次状态</th><th>在库</th><th>预留</th><th>可用</th><th>操作</th></tr></thead>
        <tbody><tr v-for="row in balances.slice(0, 20)" :key="row.lotId + row.locationId">
          <th scope="row">{{ row.lotNumber }}</th><td>{{ row.materialCode }}</td><td>{{ row.locationCode }}</td>
          <td>{{ states[row.state] }}</td><td>{{ row.onHand }}</td><td>{{ row.reserved }}</td><td>{{ row.available }}</td>
          <td class="actions"><button :disabled="pending" @click="inspect(row.lotId)">查看流水</button>
            <template v-if="warehouse && row.state === 'RELEASED'">
              <button :disabled="pending || row.available === '0'" @click="open(row, 'transfer')">调拨</button>
              <button :disabled="pending" @click="open(row, 'count')">盘点</button>
            </template>
          </td>
        </tr></tbody>
      </table>
    </div>
    <div v-else-if="tab === 'counts' && counts.length" class="table-scroll" tabindex="0" aria-label="盘点单">
      <table><thead><tr><th>盘点单号</th><th>批次与库位</th><th>账面 / 实盘</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="count in counts.slice(0, 20)" :key="count.id">
          <th scope="row">{{ count.number }}</th><td>{{ count.lotNumber }} · {{ count.locationCode }}</td>
          <td>{{ count.baseline }} / {{ count.observed }}</td><td>{{ states[count.state] }} <span v-if="count.decisionReason">{{ count.decisionReason }}</span></td>
          <td class="actions" v-if="approver && count.state === 'PENDING' && count.submittedBy !== accountId">
            <button :disabled="pending" @click="decide(count, 'approve')">批准盘点</button>
            <button :disabled="pending" @click="returned = count; reason = ''">退回盘点</button>
          </td><td v-else></td>
        </tr></tbody>
      </table>
    </div>
    <p v-else>暂无符合条件的数据。</p>
    <div v-if="page || (tab === 'stock' ? balances.length : counts.length) > 20" class="actions">
      <button :disabled="!page || loading" @click="reload(page - 1)">上一页</button>
      <button :disabled="(tab === 'stock' ? balances.length : counts.length) <= 20 || loading" @click="reload(page + 1)">下一页</button>
    </div>
    <form v-if="command && selected" class="member-form stack" @submit.prevent="apply">
      <h3>{{ selected.lotNumber }} · {{ selected.locationCode }}</h3>
      <fieldset :disabled="pending" class="form-fields">
        <label v-if="command === 'transfer'">目的库位<select v-model="form.destinationId" required>
          <option value="" disabled>选择库位</option>
          <option v-for="location in locations.filter(item => item.id !== selected?.locationId)" :key="location.id"
            :value="location.id">{{ location.code }} · {{ location.name }}</option>
        </select></label>
        <label>{{ command === 'transfer' ? '调拨数量' : '实盘数量' }}
          <input v-model.trim="form.quantity" inputmode="numeric" pattern="0|[1-9][0-9]{0,18}" required>
        </label>
      </fieldset>
      <div class="actions"><button class="primary" :disabled="pending">{{ command === 'transfer' ? '确认调拨' : '提交盘点' }}</button>
        <button type="button" :disabled="pending" @click="command = ''">取消</button></div>
    </form>
    <form v-if="returned" class="member-form stack" @submit.prevent="decide(returned, 'return')">
      <label>退回原因<textarea v-model.trim="reason" required maxlength="500"></textarea></label>
      <div class="actions"><button :disabled="pending">确认退回盘点</button>
        <button type="button" :disabled="pending" @click="returned = undefined">取消</button></div>
    </form>
    <section v-if="lot" class="member-form stack">
      <h3>{{ lot.number }} · {{ states[lot.state] }}</h3>
      <p v-if="lot.receiptId">供应商批号 {{ lot.supplierLot }} · 收货记录 {{ lot.receiptId }}</p>
      <p v-if="lot.executionId">生产执行批 {{ lot.executionId }}</p>
      <RouterLink v-if="props.actions.includes('TRACE')" :to="{name:'factory',params:{factoryId,section:'trace'},query:{type:'lot',id:lot.id}}">追溯批次</RouterLink>
      <button v-if="lot.parentId" class="link" @click="inspect(lot.parentId)">查看父批次</button>
      <div v-if="lot.children.length" class="actions">
        <button v-for="child in lot.children" :key="child.id" @click="inspect(child.id)">查看 {{ child.number }} · {{ states[child.state] }}</button>
      </div>
      <ul v-if="lot.stateEvents.length"><li v-for="event in lot.stateEvents" :key="event.documentId">
        {{ states[event.previousState] }} → {{ states[event.resultState] }}
      </li></ul>
      <div class="table-scroll" tabindex="0" aria-label="库存流水">
        <table><thead><tr><th>动作</th><th>库位</th><th>库存变化</th><th>预留变化</th><th>操作</th></tr></thead>
          <tbody><tr v-for="entry in lot.movements" :key="entry.id">
            <th scope="row">{{ entry.kind }}</th><td>{{ entry.locationCode }}</td><td>{{ entry.onHandDelta }}</td><td>{{ entry.reservedDelta }}</td>
            <td><button v-if="warehouse && entry.kind === 'TRANSFER_IN' && !entry.originDocumentId" :disabled="pending"
              @click="reverse(entry.documentId)">逆向调拨</button></td>
          </tr></tbody>
        </table>
      </div>
      <div v-if="lotPage || lot.movements.length === 20" class="actions">
        <button :disabled="!lotPage || loading" @click="inspect(lot.id, lotPage - 1)">上一页流水</button>
        <button :disabled="lot.movements.length < 20 || loading" @click="inspect(lot.id, lotPage + 1)">下一页流水</button>
      </div>
    </section>
  </section>
</template>
