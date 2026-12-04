<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiFailure, errorMessage, factoryPath, request } from './api'
import WorkQueue from './WorkQueue.vue'
import ReceiptRecovery from './operations/ReceiptRecovery.vue'
import type { RecoveryIntent } from './operations/commandRecovery'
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
const receiptFormRevision = ref(0)
const receiptSections: Record<RecoveryIntent['kind'], string> = {
  receiving: 'orders', issue: 'production', report: 'production', shipment: 'sales',
}
let read: AbortController | undefined
const modules = [
  { section: 'master', label: '主数据', actions: ['MASTER_DATA'] },
  { section: 'purchase', label: '采购申请', actions: ['PURCHASE', 'PURCHASE_APPROVAL'] },
  { section: 'orders', label: '采购订单', actions: ['PURCHASE', 'RECEIVING', 'SUPPLIER_ORDERS'] },
  { section: 'iqc', label: '来料检验', actions: ['IQC_ENTRY', 'IQC_APPROVAL'] },
  { section: 'inventory', label: '库存', actions: ['STOCK_OPERATIONS', 'STOCK_APPROVAL', 'IQC_ENTRY', 'IQC_APPROVAL'] },
  { section: 'production-setup', label: '生产资料', actions: ['SALES_SETUP', 'PRODUCTION_SETUP'] },
  { section: 'sales', label: '客户订单', actions: ['SALES_ORDERS', 'SALES_VIEW', 'SHIPMENT'] },
  { section: 'production', label: '工单与执行', actions: ['PRODUCTION_PLAN', 'PRODUCTION_EXECUTE', 'PRODUCTION_MATERIAL'] },
  { section: 'fqc', label: '成品终检', actions: ['FQC_ENTRY', 'FQC_APPROVAL'] },
  { section: 'trace', label: '批次追溯', actions: ['TRACE'] },
  { section: 'quality', label: '过程检验与异常结算', actions: ['QUALITY_ENTRY', 'QUALITY_APPROVAL', 'PRODUCTION_EXCEPTION'] },
  { section: 'lot-quality', label: '批次隔离与处置', actions: ['QUALITY_ENTRY', 'QUALITY_APPROVAL'] },
  { section: 'recalls', label: '质量召回', actions: ['QUALITY_ENTRY', 'QUALITY_APPROVAL', 'STOCK_OPERATIONS', 'PRODUCTION_EXECUTE', 'SALES_ORDERS'] },
  { section: 'corrections', label: '供应商整改', actions: ['CORRECTION_ENTRY', 'CORRECTION_REVIEW', 'CORRECTION_REPLY'] },
  { section: 'maintenance', label: '设备维护', actions: ['MAINTENANCE_VIEW'] },
  { section: 'reports', label: '运营报表', actions: ['OPERATIONS_REPORT'] },
  { section: 'investigations', label: '调查助手', actions: ['QUALITY_INVESTIGATION', 'DELIVERY_INVESTIGATION'] },
] satisfies { section: string; label: string; actions: Action[] }[]

function available(section: string) {
  return modules.find(module => module.section === section)?.actions.some(action => scope.value?.allowedActions.includes(action))
}

function refreshReceiptForm(kind: RecoveryIntent['kind']) {
  if (props.section === receiptSections[kind]) receiptFormRevision.value++
}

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
  <main class="workspace">
    <section v-if="loading" class="panel" role="status">正在加载工厂工作台…</section>
    <section v-else-if="problem || !scope" class="panel stack">
      <p class="error" role="alert">{{ problem }}</p>
      <div class="actions">
        <button @click="load">重试</button>
        <button @click="emit('refreshSession')">刷新工厂列表</button>
      </div>
    </section>
    <template v-else>
      <div class="workspace-title">
        <div>
          <p class="eyebrow">{{ scope.factory.code }}</p>
          <h1>{{ scope.factory.name }}</h1>
        </div>
        <span class="timezone">{{ scope.factory.timeZone }}</span>
      </div>
      <nav class="tabs" aria-label="工厂应用">
        <RouterLink :to="{ name: 'factory', params: { factoryId, section: '' } }">工作台</RouterLink>
        <RouterLink v-if="scope.allowedActions.includes('MANAGE_MEMBERS')"
          :to="{ name: 'factory', params: { factoryId, section: 'members' } }">成员管理</RouterLink>
        <RouterLink v-if="scope.allowedActions.includes('VIEW_AUDIT')"
          :to="{ name: 'factory', params: { factoryId, section: 'audit' } }">授权审计</RouterLink>
        <template v-for="module in modules" :key="module.section">
          <RouterLink v-if="available(module.section)" :to="{ name: 'factory', params: { factoryId, section: module.section } }">
            {{ module.label }}
          </RouterLink>
        </template>
      </nav>
      <ReceiptRecovery :factory-id="factoryId" :account-id="accountId" @confirmed="refreshReceiptForm" />
      <MembersPanel v-if="section === 'members' && scope.allowedActions.includes('MANAGE_MEMBERS')"
        :factory-id="factoryId" :account-id="accountId" @session-expired="emit('refreshSession')" />
      <AuditPanel v-else-if="section === 'audit' && scope.allowedActions.includes('VIEW_AUDIT')"
        :factory-id="factoryId" :time-zone="scope.factory.timeZone" @session-expired="emit('refreshSession')" />
      <MasterPanel v-else-if="section === 'master' && available(section)" :factory-id="factoryId"
        @session-expired="emit('refreshSession')" />
      <PurchasePanel v-else-if="(section === 'purchase' || section === 'orders') && available(section)"
        :key="section" :factory-id="factoryId" :section="section" :account-id="accountId" :actions="scope.allowedActions"
        :receipt-revision="receiptFormRevision"
        @session-expired="emit('refreshSession')" />
      <InspectionPanel v-else-if="section === 'iqc' && available(section)" :factory-id="factoryId"
        :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
      <StockPanel v-else-if="section === 'inventory' && available(section)" :factory-id="factoryId"
        :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
      <ProductionSetupPanel v-else-if="section === 'production-setup' && available(section)"
        :factory-id="factoryId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
      <SalesPanel v-else-if="section === 'sales' && available(section)" :factory-id="factoryId"
        :receipt-revision="receiptFormRevision" :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
      <RunsPanel v-else-if="section === 'production' && available(section)" :factory-id="factoryId"
        :receipt-revision="receiptFormRevision" :account-id="accountId" :actions="scope.allowedActions" :time-zone="scope.factory.timeZone" @session-expired="emit('refreshSession')" />
      <FinalPanel v-else-if="section === 'fqc' && available(section)" :factory-id="factoryId"
        :account-id="accountId" :actions="scope.allowedActions" @session-expired="emit('refreshSession')" />
      <TracePanel v-else-if="section === 'trace' && available(section)" :factory-id="factoryId" :can-disposition="!!available('lot-quality')"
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
      <WorkQueue v-else-if="section==='work-queue' && ['PRODUCTION_PLAN','PRODUCTION_EXECUTE','STOCK_OPERATIONS','SALES_ORDERS','IQC_ENTRY','IQC_APPROVAL'].some(action=>scope?.allowedActions.includes(action as Action))"
        key="full" :scope="scope" full @session-expired="emit('refreshSession')" />
      <div v-else-if="section" class="panel" role="alert">当前账号没有此操作权限。</div>
      <WorkQueue v-else key="preview" :scope="scope" @session-expired="emit('refreshSession')" />
    </template>
  </main>
</template>
