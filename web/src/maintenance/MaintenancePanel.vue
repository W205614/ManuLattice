<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import type { Action } from '../types'
import { states, useOperations } from '../operations/useOperations'
import CatalogSelect from '../operations/CatalogSelect.vue'

const props = defineProps<{ factoryId: string; accountId: string; timeZone: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const route = useRoute()
const { read, submit, loading, pending, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'), props.accountId)
const base = '/maintenance'
const labels = { INSPECTION: '点检', SERVICE: '保养', REPAIR: '故障报修' }
const writable = computed(() => props.actions.includes('MAINTENANCE_WRITE'))
const canSpare = computed(() => props.actions.includes('MAINTENANCE_SPARES'))
const showIntervals = computed(() => writable.value || props.actions.includes('PRODUCTION_PLAN') || props.actions.includes('MAINTENANCE_REPORT'))
interface Task { id: string; deviceId: string; deviceCode: string; kind: keyof typeof labels; state: string; version: number;
  description: string; dueDate?: string; assignee?: string; completion?: string }
interface Downtime { id: string; kind: string; version: number; start: string; end?: string }
interface Impact { stepId: string; executionId: string; executionNumber: string; state: string; bookingId?: string }
const tasks = ref<Task[]>([])
const current = ref<Task>()
const intervals = ref<Downtime[]>([])
const impact = ref<Impact[]>()
const page = ref(0)
const task = reactive({ kind: 'REPAIR' as keyof typeof labels, deviceId: '', description: '', dueDate: '', intervalDays: '' })
const stop = reactive({ start: '', end: '' })
const spare = reactive({ balance: '', quantity: '' })
const note = ref('')

async function load(next = page.value, id = current.value?.id) {
  const response = await read(get => Promise.all([
    get<Task[]>(base + '?offset=' + next * 100),
    id ? get<Task>(base + '/' + id) : undefined,
    id && showIntervals.value ? get<Downtime[]>(base + '/' + id + '/downtime') : [],
  ]))
  if (response) {
    [tasks.value, current.value, intervals.value] = response
    page.value = next
  }
}

function select(id?: string, next = page.value) {
  current.value = undefined
  intervals.value = []
  impact.value = undefined
  note.value = ''
  Object.assign(stop, { start: '', end: '' })
  Object.assign(spare, { balance: '', quantity: '' })
  void load(next, id)
}

async function create() {
  const receipt = await submit(base, { ...task, dueDate: task.kind === 'REPAIR' ? null : task.dueDate,
    intervalDays: task.kind === 'REPAIR' || !task.intervalDays ? null : Number(task.intervalDays) })
  if (receipt) { task.description = ''; await load(0, receipt.id) }
}

async function command(path: string, body: object) {
  if (await submit(base + path, body)) await load()
}

async function issueSpare(task: Task) {
  const [lotId, locationId] = spare.balance.split('|')
  if (await submit(base + '/' + task.id + '/spares', { version: task.version, lotId, locationId, quantity: spare.quantity })) {
    spare.balance = ''
    spare.quantity = ''
    await load()
  }
}

async function plan() {
  if (current.value) await command('/' + current.value.id + '/downtime',
    { start: new Date(stop.start).toISOString(), end: new Date(stop.end).toISOString() })
}

async function inspect(row: Downtime) {
  impact.value = await read(get => get<Impact[]>(base + '/downtime/' + row.id + '/impact'))
}

const displayTime = new Intl.DateTimeFormat('zh-CN', { timeZone: props.timeZone, dateStyle: 'short', timeStyle: 'short' })
watch(() => route.query.task, id => {
  select(typeof id === 'string' ? id : undefined, 0)
}, { immediate: true })
</script>

<template>
  <section class="panel stack">
    <h2>设备维护</h2>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <p v-if="result" class="notice success" role="status">{{ result }}</p>
    <form v-if="writable || actions.includes('MAINTENANCE_REPORT')" class="member-form stack" @submit.prevent="create">
      <CatalogSelect v-model="task.deviceId" :factory-id="factoryId" path="/production/catalog/devices" label="设备" required @session-expired="emit('sessionExpired')" />
      <label v-if="writable">计划类型<select v-model="task.kind"><option v-for="(label, kind) in labels" :key="kind" :value="kind">{{ label }}</option></select></label>
      <label>维护内容<textarea v-model.trim="task.description" maxlength="500" required></textarea></label>
      <template v-if="task.kind !== 'REPAIR'">
        <label>到期日<input v-model="task.dueDate" type="date" required></label>
        <label>重复间隔（天）<input v-model="task.intervalDays" type="number" min="1" max="365"></label>
      </template>
      <div><button :disabled="pending" type="submit">创建维护任务</button></div>
    </form>
    <div class="table-scroll"><table>
      <thead><tr><th>设备</th><th>任务</th><th>到期日</th><th>状态</th></tr></thead>
      <tbody><tr v-for="row in tasks" :key="row.id">
        <td>{{ row.deviceCode }}</td><th scope="row"><button @click="select(row.id)">{{ labels[row.kind] }} · {{ row.description }}</button></th>
        <td>{{ row.dueDate?.slice(0, 10) ?? '—' }}</td><td>{{ states[row.state] }}</td>
      </tr></tbody></table></div>
    <p v-if="!loading && !tasks.length">暂无设备维护任务。</p>
    <div class="actions"><button :disabled="loading || page === 0" @click="load(page - 1)">上一页</button>
      <button :disabled="loading || tasks.length < 100" @click="load(page + 1)">下一页</button></div>
    <template v-if="current">
      <h3>{{ current.deviceCode }} · {{ labels[current.kind] }} · {{ current.description }}</h3>
      <p v-if="current.completion">{{ current.completion }}</p>
      <div v-if="writable && current.state === 'OPEN'"><button :disabled="pending" @click="command('/' + current.id + '/claim', { version: current.version })">领取维护</button></div>
      <form v-if="writable && current.state === 'IN_PROGRESS' && current.assignee === accountId" class="member-form stack"
        @submit.prevent="command('/' + current.id + '/complete', { version: current.version, note })">
        <label>维护结果<textarea v-model.trim="note" required maxlength="500"></textarea></label>
        <div><button :disabled="pending">完成维护</button></div>
      </form>
      <template v-if="writable && current.state !== 'COMPLETE'">
        <div><button :disabled="pending" @click="command('/' + current.id + '/downtime', {})">记录实际停机</button></div>
        <form class="member-form stack" @submit.prevent="plan">
          <h4>安排计划停机（浏览器本地时区）</h4>
          <label>开始<input v-model="stop.start" type="datetime-local" required></label>
          <label>结束<input v-model="stop.end" type="datetime-local" required></label>
          <div><button :disabled="pending">登记计划停机</button></div>
        </form>
      </template>
      <form v-if="canSpare && current.state === 'IN_PROGRESS'" class="member-form stack"
        @submit.prevent="issueSpare(current)">
        <h4>领用备件</h4>
        <CatalogSelect :key="current.version" v-model="spare.balance" :factory-id="factoryId" path="/inventory/balances"
          label="备件批次与库位" spare-only required @session-expired="emit('sessionExpired')" />
        <label>用量<input v-model.trim="spare.quantity" pattern="[1-9][0-9]{0,18}" required></label>
        <div><button :disabled="pending">登记备件消耗</button></div>
      </form>
      <ul v-if="intervals.length" class="module-list">
        <li v-for="row in intervals" :key="row.id">
          {{ row.kind === 'ACTUAL' ? '实际停机' : '计划停机' }} · {{ displayTime.format(new Date(row.start)) }}
          至 {{ row.end ? displayTime.format(new Date(row.end)) : '尚未恢复' }}
          <button @click="inspect(row)">查看影响</button>
          <button v-if="writable && !row.end" :disabled="pending" @click="command('/downtime/' + row.id + '/resume', { version: row.version })">恢复设备</button>
        </li>
      </ul>
      <div v-if="impact" class="stack"><h4>停机影响清单</h4>
        <ul v-if="impact.length"><li v-for="row in impact" :key="row.stepId">
          <RouterLink v-if="actions.includes('TRACE')" :to="{ name: 'factory', params: { factoryId, section: 'trace' }, query: { type: 'execution', id: row.executionId } }">{{ row.executionNumber }}</RouterLink>
          <span v-else>{{ row.executionNumber }}</span>
          · {{ states[row.state] }}<span v-if="row.bookingId"> · 预约 {{ row.bookingId }}</span>
        </li></ul><p v-else>此段停机未影响已记录的预约和工序。</p>
      </div>
    </template>
  </section>
</template>
