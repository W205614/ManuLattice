<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ModuleIcon from './ModuleIcon.vue'
import { roleLabels } from './types'
import type { Action, FactoryAccess } from './types'
import { processInspectionBlocks, useOperations } from './operations/useOperations'

const props = defineProps<{ scope: FactoryAccess; full?: boolean }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const { id: factoryId, timeZone } = props.scope.factory
const accountActions = props.scope.allowedActions
const { read, loading, problem } = useOperations(factoryId, () => emit('sessionExpired'))
const localTime = new Intl.DateTimeFormat('zh-CN', { timeZone, dateStyle: 'short', timeStyle: 'short', hourCycle: 'h23' })

interface Production { id: string; number: string; workId: string; operation?: string; startsAt?: string; status: keyof typeof statuses }
interface Order { id: string; number: string; customer: string; dueDate: string }
interface Delivery extends Order { overdue: boolean; upcoming: boolean }
interface Receiving { id: string; number: string; supplier: string; remaining: string; state: 'SENT' | 'PARTIAL' }
interface Incoming { id: string; number: string; lotNumber: string; materialCode: string; state: 'DRAFT' | 'PENDING' }
interface ProcessInspection { id: string; executionNumber: string; operation: string; state: 'DRAFT' | 'PENDING' }
interface FinalInspection { id: string; number: string; lotNumber: string; executionNumber: string; state: 'DRAFT' | 'PENDING' | 'SCRAP_PENDING' }
interface Downtime { id: string; taskId: string; code: string; name: string; kind: 'PLANNED' | 'ACTUAL'; startsAt: string }
interface Recall { id: string; number: string; state: string; lotNumber: string; pendingItems: number }
interface PurchaseApproval { id: string; number: string; supplier: string }
interface CountApproval { id: string; number: string; lotNumber: string }
interface Maintenance { id: string; code: string; description: string; state: 'OPEN' | 'IN_PROGRESS'; dueDate?: string }
interface QueueItem {
  production: Production; deliveries: Delivery; receiving: Receiving; shipping: Order; incoming: Incoming
  processInspection: ProcessInspection; finalInspection: FinalInspection; downtime: Downtime; recalls: Recall
  purchaseApproval: PurchaseApproval; countApproval: CountApproval; maintenance: Maintenance
}
type Queue = { [K in keyof QueueItem]: (QueueItem[K] & { total: number })[] }

const statuses = { ...processInspectionBlocks, REPORT: '工序执行中', FINISH: '待完工入库', SCHEDULE: '待预约', MISSED: '预约已过期', BOOKED: '已预约' }
const finalStatuses = { DRAFT: '待录入终检', PENDING: '待审批终检', SCRAP_PENDING: '待审批成品报废' }
const shortcuts = [
  { action: 'PRODUCTION_EXECUTE', section: 'production', label: '查看工单与执行批' },
  { action: 'PRODUCTION_PLAN', section: 'production', label: '查看工单与排产' },
  { action: 'DELIVERY_INVESTIGATION', section: 'investigations', label: '调查订单交期风险' },
  { action: 'QUALITY_INVESTIGATION', section: 'investigations', label: '调查批次质量影响' },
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
const categories = [
  { key: 'purchaseApproval', label: '采购审批', actions: ['PURCHASE_APPROVAL'] },
  { key: 'countApproval', label: '盘点审批', actions: ['STOCK_APPROVAL'] },
  { key: 'maintenance', label: '维护任务', actions: ['MAINTENANCE_WRITE'] },
  { key: 'production', label: '生产执行', actions: ['PRODUCTION_PLAN', 'PRODUCTION_EXECUTE'] },
  { key: 'receiving', label: '待收货', actions: ['RECEIVING'] },
  { key: 'shipping', label: '可发货', actions: ['SHIPMENT'] },
  { key: 'deliveries', label: '交付风险', actions: ['PRODUCTION_PLAN', 'SALES_ORDERS', 'SHIPMENT'] },
  { key: 'incoming', label: '来料检验', actions: ['IQC_ENTRY', 'IQC_APPROVAL'] },
  { key: 'processInspection', label: '过程检验', actions: ['QUALITY_ENTRY', 'QUALITY_APPROVAL'] },
  { key: 'finalInspection', label: '成品终检', actions: ['FQC_ENTRY', 'FQC_APPROVAL'] },
  { key: 'downtime', label: '设备停机', actions: ['PRODUCTION_PLAN'] },
  { key: 'recalls', label: '质量召回', actions: ['QUALITY_ENTRY', 'QUALITY_APPROVAL', 'STOCK_OPERATIONS', 'PRODUCTION_EXECUTE', 'SALES_ORDERS'] },
] satisfies { key: keyof Queue; label: string; actions: Action[] }[]
const allowedCategories = categories.filter(category => category.actions.some(action => accountActions.includes(action)))
const canQueue = allowedCategories.length > 0
const route = useRoute()
const router = useRouter()
const category = computed<keyof Queue>({
  get: () => allowedCategories.find(item => item.key === route.query.category)?.key ?? allowedCategories[0]?.key ?? 'production',
  set: key => { void router.replace({ query: { category: key } }) },
})
const queue = ref<Queue>()
const page = ref(0)
const count = ref(0)
const hasMore = ref(false)
const pageSize = 20
const items = computed(() => {
  if (!queue.value) return []
  const { production, deliveries, receiving, shipping, incoming, processInspection, finalInspection,
    downtime, recalls, purchaseApproval, countApproval, maintenance } = queue.value
  const rows = [
    ...purchaseApproval.map(row => ({ id: row.id, title: `${row.number} · ${row.supplier}`, context: '采购申请',
      status: '待审批采购', priority: false, section: 'purchase', query: { application: row.id } })),
    ...countApproval.map(row => ({ id: row.id, title: `${row.number} · ${row.lotNumber}`, context: '库存盘点',
      status: '待审批盘点', priority: false, section: 'inventory', query: { count: row.id } })),
    ...maintenance.map(row => ({ id: row.id, title: `${row.code} · ${row.description}`,
      context: row.dueDate ? '计划日期 ' + row.dueDate : '维护任务', status: row.state === 'OPEN' ? '待领取' : '进行中',
      priority: false, section: 'maintenance', query: { task: row.id } })),
    ...downtime.map(row => ({ id: row.id, title: `${row.code} · ${row.name}`, context: '开始于 ' + localTime.format(new Date(row.startsAt)),
      status: row.kind === 'ACTUAL' ? '实际停机' : '计划停机', priority: row.kind === 'ACTUAL', section: 'maintenance', query: { task: row.taskId } })),
    ...deliveries.map(row => ({ id: row.id, title: `${row.number} · ${row.customer}`, context: '承诺日期 ' + row.dueDate,
      status: row.overdue ? '逾期待发' : row.upcoming ? '排产或停机风险' : '今日到期', priority: row.overdue || row.upcoming, section: 'sales', query: { order: row.id } })),
    ...receiving.map(row => ({ id: row.id, title: `${row.number} · ${row.supplier}`, context: '待收 ' + row.remaining,
      status: row.state === 'PARTIAL' ? '部分收货' : '待收货', priority: false, section: 'orders', query: { order: row.id } })),
    ...shipping.map(row => ({ id: 'shipping:'+row.id, title: `${row.number} · ${row.customer}`, context: '承诺日期 ' + row.dueDate,
      status: '有放行成品可发货', priority: false, section: 'sales', query: { order: row.id } })),
    ...production.map(row => ({ id: row.id, title: row.number, context: [row.operation, row.startsAt && localTime.format(new Date(row.startsAt))].filter(Boolean).join(' · '),
      status: statuses[row.status], priority: row.status === 'MISSED' || row.status === 'PROCESS_INSPECTION_FAILED',
      section: 'production', query: { work: row.workId, run: row.id } })),
    ...incoming.map(row => ({ id: row.id, title: `${row.number} · ${row.materialCode}`, context: row.lotNumber,
      status: row.state === 'PENDING' ? '待检验审批' : '待录入检验', priority: false, section: 'iqc', query: { inspection: row.id } })),
    ...processInspection.map(row => ({ id: row.id, title: row.executionNumber, context: row.operation,
      status: row.state === 'PENDING' ? '待审批过程检验' : '待录入过程检验', priority: false,
      section: 'quality', query: { inspection: row.id } })),
    ...finalInspection.map(row => ({ id: row.id, title: `${row.number} · ${row.executionNumber}`, context: row.lotNumber,
      status: finalStatuses[row.state], priority: false, section: 'fqc', query: { inspection: row.id } })),
    ...recalls.map(row => ({ id: row.id, title: `${row.number} · ${row.lotNumber}`, context: '质量召回',
      status: row.state === 'PENDING' ? '待审批' : row.pendingItems ? `${row.pendingItems} 项待处置` : '待提交结案',
      priority: true, section: 'recalls', query: { recall: row.id } })),
  ]
  return props.full ? rows : rows.sort((a, b) => Number(b.priority) - Number(a.priority))
})

async function load(nextPage = page.value) {
  if (props.full) {
    const selected = category.value
    const next = await read(get => get<{ total: number; hasMore: boolean; items: Queue[keyof Queue] }>(
      `/work-queue/${selected}?offset=${nextPage * pageSize}&size=${pageSize}`,
    ))
    if (!next) return
    queue.value = { production: [], deliveries: [], receiving: [], shipping: [], incoming: [], processInspection: [],
      finalInspection: [], downtime: [], recalls: [], purchaseApproval: [], countApproval: [], maintenance: [], [selected]: next.items }
    count.value = next.total
    page.value = nextPage
    hasMore.value = next.hasMore
    return
  }
  const next = await read(get => get<Queue>('/work-queue'))
  if (next) queue.value = next
}

onMounted(() => { if (canQueue) void load() })
watch(category, () => {
  if (props.full && canQueue) {
    queue.value = undefined
    hasMore.value = false
    page.value = 0
    void load(0)
  }
})
</script>

<template>
  <div v-if="!full && queue && !problem && !loading" class="category-summary" aria-label="按类别查看待办">
    <RouterLink v-for="entry in allowedCategories" :key="entry.key"
      :to="{ name: 'factory', params: { factoryId, section: 'work-queue' }, query: { category: entry.key } }">
      <span>{{ entry.label }}</span>
      <strong>{{ queue[entry.key][0]?.total ?? 0 }}</strong>
    </RouterLink>
  </div>
  <div class="overview task-overview" :class="{ 'full-queue': full }">
    <section v-if="canQueue" class="panel work-queue">
      <div class="panel-heading">
        <h2>{{ full ? '全部待办' : '待办与异常' }}</h2>
        <div class="actions">
          <RouterLink v-if="!full" :to="{ name: 'factory', params: { factoryId, section: 'work-queue' } }">查看全部待办</RouterLink>
          <RouterLink v-else :to="{ name: 'factory', params: { factoryId, section: '' } }">返回工作台</RouterLink>
          <button :disabled="loading" @click="load()">刷新待办</button>
        </div>
      </div>
      <div v-if="full" class="actions">
        <label>待办类别<select v-model="category">
          <option v-for="entry in allowedCategories" :key="entry.key" :value="entry.key">{{ entry.label }}</option>
        </select></label>
        <p v-if="category==='deliveries'">含到期未发和未来 7 天内存在排产或停机风险的订单。</p>
        <p v-if="!loading && !problem" role="status">共 {{ count }} 条</p>
      </div>
      <p v-if="!full && queue && !problem && !loading && allowedCategories.some(entry => (queue?.[entry.key][0]?.total ?? 0) > 8)" class="preview-hint">
        各类最多预览 8 条。选择上方类别可查看全部记录。
      </p>
      <p v-if="loading" role="status">正在读取待办…</p>
      <p v-else-if="problem" class="notice error" role="alert">{{ problem }}</p>
      <ul v-else-if="items.length" class="queue-items" aria-label="待办与异常">
        <li v-for="item in items" :key="item.id">
          <RouterLink :to="{ name: 'factory', params: { factoryId, section: item.section }, query: item.query }">
            <ModuleIcon :section="item.section"/>
            <span class="task-label"><strong>{{ item.title }}</strong><small v-if="item.context">{{ item.context }}</small></span>
            <span class="status" :class="{ urgent: item.priority }">{{ item.status }}</span>
          </RouterLink>
        </li>
      </ul>
      <p v-else class="empty-queue">当前暂无待处理记录。</p>
      <div v-if="full && (page || hasMore)" class="actions" aria-label="待办分页">
        <button :disabled="!page || loading" @click="load(page-1)">上一页</button>
        <button :disabled="!hasMore || loading" @click="load(page+1)">下一页</button>
      </div>
    </section>
    <section v-if="!full" class="panel stack work-shortcuts">
      <h2>当前岗位</h2>
      <ul v-if="scope.roles.length" class="role-list">
        <li v-for="role in scope.roles" :key="role">{{ roleLabels[role] }}</li>
      </ul>
      <p v-else>暂无岗位。</p>
      <template v-if="availableShortcuts.length">
        <h3>常用操作</h3>
        <ul class="module-list">
          <li v-for="item in availableShortcuts" :key="item.action">
            <RouterLink :to="{ name: 'factory', params: { factoryId, section: item.section },
              query: item.action === 'DELIVERY_INVESTIGATION' ? { scenario: 'DELIVERY' } : undefined }">
              <ModuleIcon :section="item.section"/>{{ item.label }} <span aria-hidden="true">→</span>
            </RouterLink>
          </li>
        </ul>
      </template>
    </section>
  </div>
</template>

<style scoped>
.category-summary {
  display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 9rem), 1fr));
  border-radius: .7rem; color: white; background: linear-gradient(115deg, #103c35, #196253);
  padding: .72rem; gap: .35rem;
}
.category-summary a {
  display: flex; align-items: center; justify-content: space-between; gap: .6rem; padding: .6rem 1rem;
  border-radius: .42rem; color: inherit; text-decoration: none; background-color: #ffffff0c;
}
.category-summary a:hover { background-color: #ffffff21; }
.category-summary a:focus-visible { outline-color: white; }
.category-summary a span { color: #d5eee6; font-size: .92rem; }
.category-summary a strong { font-size: 1.7rem; line-height: 1.3; }
.task-overview { grid-template-columns: minmax(0, 2fr) minmax(14rem, 1fr); align-items: start; }
.task-overview:not(:has(.work-queue)), .task-overview.full-queue { grid-template-columns: minmax(0, 1fr); }
.task-overview:not(:has(.work-queue)) .module-list {
  display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 16rem), 1fr)); gap: .75rem;
}
.task-overview:not(:has(.work-queue)) .module-list li { border: 1px solid var(--line); border-radius: .45rem; padding: .7rem; }
.work-shortcuts h2, .module-list li + li { margin: 0; }
.module-list li + li { padding-top: 0; }
.module-list a { align-items: center; justify-content: flex-start; gap: .6rem; text-decoration: none; min-height: 2.9rem; }
.module-list a span { margin-left: auto; }
.module-list a:hover { text-decoration: underline; }
.preview-hint, .empty-queue { color: var(--muted); font-size: .9rem; margin-bottom: .6rem; }
.empty-queue { text-align: center; background: #f5f9f7; padding: 1.8rem .5rem; margin-bottom: 0; }
.queue-items { list-style: none; margin: 1rem 0 0; padding: 0; }
.queue-items li { border-top: 1px solid var(--line); }
.queue-items a { display: flex; align-items: center; gap: .8rem; padding: .95rem .35rem; text-decoration: none; }
.queue-items a:hover { background: #f4f9f7; }
.queue-items a:hover strong { text-decoration: underline; }
.queue-items .task-label { overflow-wrap: anywhere; color: #16342d; }
.queue-items small { display: block; margin-top: .22rem; font-size: .87rem; }
.queue-items .status { margin-left: auto; text-align: center; flex-shrink: 0; font-size: .82rem; background: #edf6f1; border: 0; }
.queue-items .urgent { background: #fff1ee; color: var(--red); font-weight: 600; }
@media (max-width: 740px) {
  .task-overview { grid-template-columns: minmax(0, 1fr); }
  .category-summary { grid-template-columns: repeat(auto-fit, minmax(6.3rem, 1fr)); gap: .3rem; padding: .5rem; }
  .category-summary a { padding: .45rem; min-height: 2.75rem; gap: .3rem; overflow-wrap: anywhere; }
  .category-summary a span { font-size: .85rem; }
  .category-summary a strong { font-size: 1.2rem; }
  .queue-items a { padding-inline: 0; gap: .5rem; }
  .queue-items .module-icon { display: none; }
  .queue-items .status { max-width: 7rem; }
  .work-queue .panel-heading { gap: .35rem; }
}
</style>
