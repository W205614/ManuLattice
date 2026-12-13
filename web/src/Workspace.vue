<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import ModuleIcon from './ModuleIcon.vue'
import { ApiFailure, errorMessage, factoryPath, request } from './api'
import WorkQueue from './WorkQueue.vue'
import ReceiptRecovery from './operations/ReceiptRecovery.vue'
import type { ConfirmedRecovery } from './operations/commandRecovery'
import RecallPanel from './quality/RecallPanel.vue'
import type { FactoryAccess } from './types'
import MembersPanel from './MembersPanel.vue'
import AuditPanel from './AuditPanel.vue'
import MasterPanel from './operations/MasterPanel.vue'
import PurchasePanel from './operations/PurchasePanel.vue'
import InspectionPanel from './operations/InspectionPanel.vue'
import StockPanel from './operations/StockPanel.vue'
import ProductionSetupPanel from './production/ProductionSetupPanel.vue'
import SalesPanel from './production/SalesPanel.vue'
import RunsPanel from './production/RunsPanel.vue'
import FinalPanel from './production/FinalPanel.vue'
import TracePanel from './production/TracePanel.vue'
import ProcessQualityPanel from './quality/ProcessQualityPanel.vue'
import LotQualityPanel from './quality/LotQualityPanel.vue'
import CorrectionPanel from './quality/CorrectionPanel.vue'
import MaintenancePanel from './maintenance/MaintenancePanel.vue'
import ReportPanel from './reporting/ReportPanel.vue'
import InvestigationPanel from './investigation/InvestigationPanel.vue'
import type { Action } from './types'

const props = defineProps<{ factoryId: string; section: string; accountId: string }>()
const emit = defineEmits<{ refreshSession: [] }>()
const scope = ref<FactoryAccess>()
const loading = ref(true)
const problem = ref('')
const confirmedRecovery = ref<ConfirmedRecovery>()
let read: AbortController | undefined
const modules: { section: string; label: string; group: string; actions: Action[] }[] = [
  { section: 'purchase', label: '采购申请', group: '采购与仓储', actions: ['PURCHASE', 'PURCHASE_APPROVAL'] },
  { section: 'orders', label: '采购订单', group: '采购与仓储', actions: ['PURCHASE', 'RECEIVING', 'SUPPLIER_ORDERS'] },
  { section: 'inventory', label: '库存', group: '采购与仓储', actions: ['STOCK_OPERATIONS', 'STOCK_APPROVAL', 'IQC_ENTRY', 'IQC_APPROVAL'] },
  { section: 'corrections', label: '供应商整改', group: '采购与仓储', actions: ['CORRECTION_ENTRY', 'CORRECTION_REVIEW', 'CORRECTION_REPLY'] },
  { section: 'sales', label: '客户订单', group: '生产与交付', actions: ['SALES_ORDERS', 'SALES_VIEW', 'SHIPMENT'] },
  { section: 'production', label: '工单与执行', group: '生产与交付', actions: ['PRODUCTION_PLAN', 'PRODUCTION_EXECUTE', 'PRODUCTION_MATERIAL'] },
  { section: 'maintenance', label: '设备维护', group: '生产与交付', actions: ['MAINTENANCE_VIEW'] },
  { section: 'iqc', label: '来料检验', group: '质量管理', actions: ['IQC_ENTRY', 'IQC_APPROVAL'] },
  { section: 'quality', label: '过程检验与异常结算', group: '质量管理', actions: ['QUALITY_ENTRY', 'QUALITY_APPROVAL', 'PRODUCTION_EXCEPTION'] },
  { section: 'fqc', label: '成品终检', group: '质量管理', actions: ['FQC_ENTRY', 'FQC_APPROVAL'] },
  { section: 'lot-quality', label: '批次隔离与处置', group: '质量管理', actions: ['QUALITY_ENTRY', 'QUALITY_APPROVAL'] },
  { section: 'recalls', label: '质量召回', group: '质量管理', actions: ['QUALITY_ENTRY', 'QUALITY_APPROVAL', 'STOCK_OPERATIONS', 'PRODUCTION_EXECUTE', 'SALES_ORDERS'] },
  { section: 'trace', label: '批次追溯', group: '追溯与分析', actions: ['TRACE'] },
  { section: 'investigations', label: '调查助手', group: '追溯与分析', actions: ['QUALITY_INVESTIGATION', 'DELIVERY_INVESTIGATION'] },
  { section: 'reports', label: '运营报表', group: '追溯与分析', actions: ['OPERATIONS_REPORT'] },
  { section: 'master', label: '主数据', group: '基础与授权', actions: ['MASTER_DATA'] },
  { section: 'production-setup', label: '生产资料', group: '基础与授权', actions: ['SALES_SETUP', 'PRODUCTION_SETUP'] },
  { section: 'members', label: '成员管理', group: '基础与授权', actions: ['MANAGE_MEMBERS'] },
  { section: 'audit', label: '授权审计', group: '基础与授权', actions: ['VIEW_AUDIT'] },
]
const allowed = computed(() => modules.filter(item => item.actions.some(action => scope.value?.allowedActions.includes(action))))
const groups = computed(() => {
  const result = new Map<string, typeof modules>()
  for (const item of allowed.value) {
    if (!result.has(item.group)) result.set(item.group, [])
    result.get(item.group)!.push(item)
  }
  return result
})

function available(section: string) {
  return allowed.value.some(module => module.section === section)
}

const compact = window.matchMedia('(max-width: 900px)')
const mobile = ref(compact.matches)
const navigation = ref<HTMLElement>()
const collapsed = ref(false)
function openMenu() {
  if (navigation.value instanceof HTMLDialogElement) navigation.value.showModal()
}
function closeMenu() {
  if (navigation.value instanceof HTMLDialogElement) navigation.value.close()
}
function resize() {
  closeMenu()
  mobile.value = compact.matches
}
watch(() => props.section, () => {
  closeMenu()
  window.scrollTo(0, 0)
})
onMounted(() => compact.addEventListener('change', resize))
onBeforeUnmount(() => compact.removeEventListener('change', resize))

async function load() {
  read?.abort()
  const controller = new AbortController()
  read = controller
  loading.value = true
  problem.value = ''
  try {
    const data = await request<FactoryAccess>(factoryPath(props.factoryId) + '/workspace', { signal: controller.signal })
    if (!controller.signal.aborted && data.factory.id === props.factoryId) scope.value = data
    else if (!controller.signal.aborted) problem.value = '工厂数据与当前路径不一致，请重试。'
  } catch (failure) {
    if (controller.signal.aborted) return
    if (failure instanceof ApiFailure && failure.status === 401) emit('refreshSession')
    problem.value = errorMessage(failure)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

onMounted(load)
onBeforeUnmount(() => read?.abort())
</script>

<template>
  <div class="workspace" :class="{ collapsed: collapsed && !mobile }">
    <section v-if="loading" class="panel" role="status">正在加载工厂工作台…</section>
    <section v-else-if="problem || !scope" class="panel stack">
      <p class="error" role="alert">{{ problem }}</p>
      <div class="actions">
        <button @click="load">重试</button>
        <button @click="emit('refreshSession')">刷新工厂列表</button>
      </div>
    </section>
    <template v-else>
      <Teleport v-if="mobile" to="#menu-toggle">
        <button class="menu-toggle" aria-label="打开导航" aria-controls="site-menu" aria-haspopup="dialog" @click="openMenu">
          <svg width="23" height="23" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <path d="M3 5h18M3 12h18M3 19h18"/>
          </svg>
        </button>
      </Teleport>
      <component :is="mobile ? 'dialog' : 'aside'" id="site-menu" ref="navigation" class="site-nav" aria-label="应用导航"
        @click.self="closeMenu">
        <div class="nav-inner">
          <div class="nav-heading">
            <strong>工厂运营</strong>
            <button v-if="mobile" aria-label="关闭导航" @click="closeMenu">
              <svg width="20" height="20" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <path d="M5 5l14 14M5 19L19 5"/>
              </svg>
            </button>
            <button v-else :aria-label="collapsed ? '展开导航' : '收起导航'" :title="collapsed ? '展开导航' : '收起导航'"
              aria-controls="factory-apps" :aria-expanded="!collapsed" @click="collapsed = !collapsed">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
                <rect x="2" y="4" width="20" height="16" rx="2"/><path d="M9 4v16"/>
                <path :d="collapsed ? 'M14 9l3 3-3 3' : 'M17 9l-3 3 3 3'"/>
              </svg>
            </button>
          </div>
          <nav id="factory-apps" aria-label="工厂应用">
            <RouterLink :to="{ name: 'factory', params: { factoryId, section: '' } }" title="工作台"
              :class="{ selected: !section || section === 'work-queue' }" @click="closeMenu">
              <ModuleIcon section="home"/><span>工作台</span>
            </RouterLink>
            <div v-for="[group, links] in groups" :key="group" class="nav-group">
              <p>{{ group }}</p>
              <RouterLink v-for="module in links" :key="module.section" :title="module.label"
                :to="{ name: 'factory', params: { factoryId, section: module.section } }" @click="closeMenu">
                <ModuleIcon :section="module.section"/><span>{{ module.label }}</span>
                <small v-if="module.section === 'investigations'" aria-hidden="true">AI</small>
              </RouterLink>
            </div>
          </nav>
        </div>
      </component>
      <main id="business" tabindex="-1">
        <div class="workspace-title">
          <h1>{{ scope.factory.name }}</h1>
          <span class="eyebrow">{{ scope.factory.code }}</span>
          <span class="timezone">{{ scope.factory.timeZone }}</span>
        </div>
        <ReceiptRecovery :factory-id="factoryId" :account-id="accountId" @confirmed="confirmedRecovery = $event" />
        <MembersPanel v-if="section === 'members' && scope.allowedActions.includes('MANAGE_MEMBERS')"
          :factory-id="factoryId" :account-id="accountId" @session-expired="emit('refreshSession')" />
        <AuditPanel v-else-if="section === 'audit' && scope.allowedActions.includes('VIEW_AUDIT')"
          :factory-id="factoryId" :time-zone="scope.factory.timeZone" @session-expired="emit('refreshSession')" />
        <MasterPanel v-else-if="section === 'master' && available(section)" :factory-id="factoryId"
          @session-expired="emit('refreshSession')" />
        <PurchasePanel v-else-if="(section === 'purchase' || section === 'orders') && available(section)"
          :key="section" :factory-id="factoryId" :section="section" :account-id="accountId" :actions="scope.allowedActions"
          :confirmed-recovery="confirmedRecovery"
          @session-expired="emit('refreshSession')" />
        <InspectionPanel v-else-if="section === 'iqc' && available(section)" :factory-id="factoryId"
          :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <StockPanel v-else-if="section === 'inventory' && available(section)" :factory-id="factoryId"
          :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <ProductionSetupPanel v-else-if="section === 'production-setup' && available(section)"
          :factory-id="factoryId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <SalesPanel v-else-if="section === 'sales' && available(section)" :factory-id="factoryId"
          :confirmed-recovery="confirmedRecovery" :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <RunsPanel v-else-if="section === 'production' && available(section)" :factory-id="factoryId"
          :confirmed-recovery="confirmedRecovery" :account-id="accountId" :actions="scope.allowedActions" :time-zone="scope.factory.timeZone" @session-expired="emit('refreshSession')" />
        <FinalPanel v-else-if="section === 'fqc' && available(section)" :factory-id="factoryId"
          :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <TracePanel v-else-if="section === 'trace' && available(section)" :factory-id="factoryId" :can-disposition="available('lot-quality')"
          :can-investigate="scope.allowedActions.includes('QUALITY_INVESTIGATION')"
          @session-expired="emit('refreshSession')" />
        <ProcessQualityPanel v-else-if="section === 'quality' && available(section)" :factory-id="factoryId"
          :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <LotQualityPanel v-else-if="section === 'lot-quality' && available(section)" :factory-id="factoryId"
          :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <RecallPanel v-else-if="section === 'recalls' && available(section)" :factory-id="factoryId"
          :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <CorrectionPanel v-else-if="section === 'corrections' && available(section)" :factory-id="factoryId"
          :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <MaintenancePanel v-else-if="section === 'maintenance' && available(section)" :factory-id="factoryId"
          :account-id="accountId" :actions="scope.allowedActions" :time-zone="scope.factory.timeZone" @session-expired="emit('refreshSession')" />
        <ReportPanel v-else-if="section === 'reports' && available(section)" :factory-id="factoryId"
          :time-zone="scope.factory.timeZone" @session-expired="emit('refreshSession')" />
        <InvestigationPanel v-else-if="section === 'investigations' && available(section)" :factory-id="factoryId"
          :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
        <WorkQueue v-else-if="section==='work-queue' && ['PRODUCTION_PLAN','PRODUCTION_EXECUTE','STOCK_OPERATIONS','SALES_ORDERS',
          'RECEIVING','IQC_ENTRY','IQC_APPROVAL','PURCHASE_APPROVAL','STOCK_APPROVAL','MAINTENANCE_WRITE'].some(action=>scope?.allowedActions.includes(action as Action))"
          key="full" :scope="scope" full @session-expired="emit('refreshSession')" />
        <div v-else-if="section" class="panel" role="alert">当前账号没有此操作权限。</div>
        <WorkQueue v-else key="preview" :scope="scope" @session-expired="emit('refreshSession')" />
      </main>
    </template>
  </div>
</template>
