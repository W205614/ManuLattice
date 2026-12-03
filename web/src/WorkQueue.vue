<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { roleLabels } from './types'
import type { Action, FactoryAccess } from './types'
import { useOperations } from './operations/useOperations'

const props = defineProps<{ scope: FactoryAccess }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const { id: factoryId, timeZone } = props.scope.factory
const accountActions = props.scope.allowedActions
const { read, loading, problem } = useOperations(factoryId, () => emit('sessionExpired'))
const localTime = new Intl.DateTimeFormat('zh-CN', { timeZone, dateStyle: 'short', timeStyle: 'short', hourCycle: 'h23' })

interface Production { id: string; number: string; workId: string; operation?: string; startsAt?: string; status: keyof typeof statuses }
interface Delivery { id: string; number: string; customer: string; dueDate: string; overdue: boolean }
interface Incoming { id: string; number: string; lotNumber: string; materialCode: string; state: 'DRAFT' | 'PENDING' }
interface Downtime { id: string; taskId: string; code: string; name: string; kind: 'PLANNED' | 'ACTUAL'; startsAt: string }
interface Queue { production: Production[]; deliveries: Delivery[]; incoming: Incoming[]; downtime: Downtime[] }

const statuses = { REPORT: '工序执行中', FINISH: '待完工入库', SCHEDULE: '待预约', MISSED: '预约已过期', BOOKED: '已预约' }
const shortcuts = [
  { action: 'PRODUCTION_EXECUTE', section: 'production', label: '查看工单与执行批' },
  { action: 'PRODUCTION_PLAN', section: 'production', label: '查看工单与排产' },
  { action: 'TRACE', section: 'trace', label: '按单号或批号追溯' },
  { action: 'STOCK_OPERATIONS', section: 'inventory', label: '查询批次和库存' },
  { action: 'RECEIVING', section: 'orders', label: '查看采购到货' },
  { action: 'IQC_ENTRY', section: 'iqc', label: '录入来料检验' },
  { action: 'IQC_APPROVAL', section: 'iqc', label: '审核来料检验' },
  { action: 'SALES_ORDERS', section: 'sales', label: '查看客户订单' },
  { action: 'PURCHASE', section: 'purchase', label: '提交采购申请' },
  { action: 'PURCHASE_APPROVAL', section: 'purchase', label: '审核采购申请' },
  { action: 'STOCK_APPROVAL', section: 'inventory', label: '审核库存盘点' },
  { action: 'MAINTENANCE_WRITE', section: 'maintenance', label: '查看维护任务' },
  { action: 'OPERATIONS_REPORT', section: 'reports', label: '查看运营报表' },
  { action: 'MANAGE_MEMBERS', section: 'members', label: '创建账号与管理成员授权' },
  { action: 'VIEW_AUDIT', section: 'audit', label: '查询本厂授权记录' },
  { action: 'SUPPLIER_ORDERS', section: 'orders', label: '查看发给本方的采购订单' },
  { action: 'CORRECTION_REPLY', section: 'corrections', label: '查看供应商整改' },
] satisfies { action: Action; section: string; label: string }[]
const availableShortcuts = shortcuts.filter(item => accountActions.includes(item.action))
const canQueue = accountActions.some(action => ['PRODUCTION_PLAN', 'PRODUCTION_EXECUTE', 'SALES_ORDERS', 'SHIPMENT', 'IQC_ENTRY', 'IQC_APPROVAL'].includes(action))
const queue = ref<Queue>()
const items = computed(() => {
  if (!queue.value) return []
  const { production, deliveries, incoming, downtime } = queue.value
  return [
    ...downtime.map(row => ({ id: row.id, title: `${row.code} · ${row.name}`, context: '开始于 ' + localTime.format(new Date(row.startsAt)),
      status: row.kind === 'ACTUAL' ? '实际停机' : '计划停机', priority: row.kind === 'ACTUAL', section: 'maintenance', query: { task: row.taskId } })),
    ...deliveries.map(row => ({ id: row.id, title: `${row.number} · ${row.customer}`, context: '承诺日期 ' + row.dueDate,
      status: row.overdue ? '逾期待发' : '今日到期', priority: row.overdue, section: 'sales', query: { order: row.id } })),
    ...production.map(row => ({ id: row.id, title: row.number, context: [row.operation, row.startsAt && localTime.format(new Date(row.startsAt))].filter(Boolean).join(' · '),
      status: statuses[row.status], priority: row.status === 'MISSED', section: 'production', query: { work: row.workId, run: row.id } })),
    ...incoming.map(row => ({ id: row.id, title: `${row.number} · ${row.materialCode}`, context: row.lotNumber,
      status: row.state === 'PENDING' ? '待检验审批' : '待录入检验', priority: false, section: 'iqc', query: { inspection: row.id } })),
  ]
})

async function load() {
  const next = await read(get => get<Queue>('/work-queue'))
  if (next) queue.value = next
}

onMounted(() => { if (canQueue) void load() })
</script>

<template>
  <div class="overview task-overview">
    <section v-if="canQueue" class="panel work-queue">
      <div class="panel-heading">
        <h2>待办与异常</h2>
        <button :disabled="loading" @click="load">刷新待办</button>
      </div>
      <p v-if="loading" role="status">正在读取待办…</p>
      <p v-else-if="problem" class="notice error" role="alert">{{ problem }}</p>
      <ul v-else-if="items.length" class="queue-items" aria-label="待办与异常">
        <li v-for="item in items" :key="item.id">
          <RouterLink :to="{ name: 'factory', params: { factoryId, section: item.section }, query: item.query }">
            <span><strong>{{ item.title }}</strong><small v-if="item.context">{{ item.context }}</small></span>
            <span class="status" :class="{ urgent: item.priority }">{{ item.status }}</span>
          </RouterLink>
        </li>
      </ul>
      <p v-else>当前暂无待处理记录。</p>
    </section>
    <section class="panel stack work-shortcuts">
      <h2>当前岗位</h2>
      <ul v-if="scope.roles.length" class="role-list">
        <li v-for="role in scope.roles" :key="role">{{ roleLabels[role] }}</li>
      </ul>
      <p v-else>暂无岗位。</p>
      <template v-if="availableShortcuts.length">
        <h3>常用操作</h3>
        <ul class="module-list">
          <li v-for="item in availableShortcuts" :key="item.action">
            <RouterLink :to="{ name: 'factory', params: { factoryId, section: item.section } }">
              {{ item.label }} <span aria-hidden="true">→</span>
            </RouterLink>
          </li>
        </ul>
      </template>
    </section>
  </div>
</template>

<style scoped>
.task-overview { grid-template-columns: minmax(0, 2fr) minmax(13rem, 1fr); align-items: start; }
.task-overview:not(:has(.work-queue)) { grid-template-columns: minmax(0, 30rem); }
.work-shortcuts h2 { margin: 0; }
.queue-items { list-style: none; margin: 0; padding: 0; }
.queue-items li { border-top: 1px solid var(--line); }
.queue-items a { display: flex; justify-content: space-between; align-items: center; gap: .55rem; padding: .75rem .2rem; text-decoration: none; }
.queue-items a:hover strong { text-decoration: underline; }
.queue-items small { display: block; margin-top: .28rem; }
.queue-items .status { flex-shrink: 0; font-size: .86rem; }
.queue-items .urgent { background: #f7e9e6; border-color: #eacbc4; color: var(--red); }
@media (max-width: 740px) { .task-overview { grid-template-columns: minmax(0, 1fr); } }
</style>
