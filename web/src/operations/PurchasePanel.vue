<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { states, useOperations } from './useOperations'
import type { Document } from './useOperations'
import CatalogSelect from './CatalogSelect.vue'
import type { Action } from '../types'
import { useRoute, useRouter } from 'vue-router'
import type { ConfirmedRecovery } from './commandRecovery'

const props = defineProps<{ factoryId: string; section: 'purchase' | 'orders'; accountId: string; actions: Action[]; confirmedRecovery?: ConfirmedRecovery }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const { read, submit, loading, pending, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'), props.accountId)
const applications = props.section === 'purchase'
const endpoint = applications ? '/purchase-applications' : '/purchase-orders'
const route = useRoute()
const router = useRouter()
const canBuy = props.actions.includes('PURCHASE')
const canApprove = props.actions.includes('PURCHASE_APPROVAL')
const canReceive = props.actions.includes('RECEIVING')

interface Line { id: string; materialId: string; materialCode: string; quantity: string; unitPrice: string; received?: string; remaining?: string; demandQuantity?: string }
interface Order extends Document {
  supplierId?: string; supplierName: string; currency: string; reason?: string; demandLineId?: string; submittedBy?: string; decisionReason?: string;
  closedReason?: string; lines: Line[]; receipts?: (Document & { reversalReason?: string })[];
}
interface DraftLine { materialId: string; quantity: string; unitPrice: string }
interface ReceiptLine { orderLineId: string; locationId: string; quantity: string; supplierLot: string }
const rows = ref<Order[]>([])
const detail = ref<Order>()
const page = ref(0)
const pendingOnly = ref(canApprove && !canBuy)
const visible = computed(() => rows.value.slice(0, 20))
const editing = ref(false)
const editorId = ref('')
const form = reactive({ supplierId: '', currency: 'CNY', reason: '', demandLineId: '', lines: [] as DraftLine[] })
const deliveries = ref<ReceiptLine[]>([])
const reason = ref('')
const reasonAction = ref<{ path: string; version: number; label: string }>()

async function reload(next = page.value) {
  const id = detail.value?.id
  const loaded = await read(async get => {
    const [rows, current] = await Promise.all([
      get<Order[]>(endpoint + '?size=21&offset=' + next * 20 + (pendingOnly.value ? '&pendingOnly=true' : '')),
      id ? get<Order>(endpoint + '/' + id) : undefined,
    ])
    return { rows, current }
  })
  if (!loaded) return
  rows.value = loaded.rows
  detail.value = loaded.current
  page.value = next
}

async function select(id?: string) {
  detail.value = undefined
  editing.value = false
  reasonAction.value = undefined
  deliveries.value = []
  if (!id) { await reload(); return }
  const selected = await read(get => get<Order>(endpoint + '/' + id))
  if (selected) detail.value = selected
}

function view(id: string) {
  if (applications || route.query.order === id) return select(id)
  return router.push({ query: { ...route.query, order: id } })
}

function edit(row?: Order) {
  Object.assign(form, {
    supplierId: row?.supplierId ?? '', currency: row?.currency ?? 'CNY', reason: row?.reason ?? '',
    demandLineId: row?.demandLineId ?? (typeof route.query.demandLine === 'string' ? route.query.demandLine : ''),
    lines: row?.lines.map(line => ({ materialId: line.materialId, quantity: line.quantity, unitPrice: line.unitPrice }))
      ?? [{ materialId: '', quantity: '', unitPrice: '' }],
  })
  editorId.value = row?.id ?? ''
  editing.value = true
}

async function save() {
  const version = detail.value?.version
  const application = { ...form, demandLineId: form.demandLineId || undefined }
  const receipt = editorId.value && version
    ? await submit(endpoint + '/' + editorId.value, { version, application }, 'PUT', false)
    : await submit(endpoint, application, 'POST', false)
  if (!receipt) return
  await select(receipt.id)
  await reload(0)
}

async function action(command: string, current: Order) {
  if (!await submit(endpoint + '/' + current.id + '/' + command, { version: current.version })) return
  await reload()
}

function askReason(path: string, version: number, label: string) {
  reason.value = ''
  reasonAction.value = { path, version, label }
}

async function applyReason() {
  const action = reasonAction.value
  if (!action || !await submit(action.path, { version: action.version, reason: reason.value })) return
  if (applications && !canBuy) detail.value = undefined
  reasonAction.value = undefined
  await reload()
}

function addDelivery() {
  deliveries.value.push({ orderLineId: '', locationId: '', quantity: '', supplierLot: '' })
}

async function receive() {
  if (!detail.value || !await submit(endpoint + '/' + detail.value.id + '/receipts',
    { version: detail.value.version, lines: deliveries.value }, 'POST', true, detail.value.number)) return
  deliveries.value = []
  await reload()
}

onMounted(async () => {
  await reload()
  if (applications && canBuy && route.query.demandLine) edit()
  else if (applications && typeof route.query.application === 'string') await select(route.query.application)
  if (!applications && typeof route.query.order === 'string') await select(route.query.order)
})
watch(() => route.query.order, id => {
  if (!applications) void select(typeof id === 'string' ? id : undefined)
})
watch(() => props.confirmedRecovery, recovery => {
  if (applications || recovery?.kind !== 'receiving' || recovery.documentId !== detail.value?.id) return
  deliveries.value = []
  void reload()
})
</script>

<template>
  <section class="panel stack">
    <div class="panel-heading">
      <h2>{{ applications ? '采购申请' : '采购订单' }}</h2>
      <div class="actions">
        <label v-if="applications && canApprove" class="actions">
          <input v-model="pendingOnly" type="checkbox" :disabled="pending" @change="reload(0)">仅待审批
        </label>
        <button :disabled="loading || pending" @click="reload()">刷新</button>
        <button v-if="applications && canBuy" class="primary" :disabled="pending" @click="edit()">新建采购申请</button>
      </div>
    </div>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <p v-if="result" class="notice success" role="status">{{ result }}</p>
    <form v-if="editing" class="member-form stack" @submit.prevent="save">
      <h3>{{ editorId ? '编辑采购申请' : '新建采购申请' }}</h3>
      <fieldset :disabled="pending" class="stack form-fields">
        <CatalogSelect v-model="form.supplierId" :factory-id="factoryId" path="/master/suppliers" label="申请供应商" required @session-expired="emit('sessionExpired')" />
        <label>币种<input v-model.trim="form.currency" pattern="[A-Z]{3}" maxlength="3" required></label>
        <label>关联订单需求（可选）<input v-model.trim="form.demandLineId" maxlength="36"></label>
        <label>申请原因<textarea v-model.trim="form.reason" maxlength="500" required></textarea></label>
      </fieldset>
      <fieldset v-for="(line,index) in form.lines" :key="index" :disabled="pending" class="form-fields">
        <CatalogSelect v-model="line.materialId" :factory-id="factoryId" path="/master/materials" label="采购物料" required @session-expired="emit('sessionExpired')" />
        <label>申请数量<input v-model.trim="line.quantity" inputmode="numeric" pattern="[1-9][0-9]{0,18}" required></label>
        <label>单价<input v-model.trim="line.unitPrice" inputmode="decimal" maxlength="21" required></label>
        <button v-if="form.lines.length > 1" type="button" @click="form.lines.splice(index,1)">移除采购行</button>
      </fieldset>
      <div class="actions">
        <button type="button" :disabled="pending || form.lines.length === 100"
          @click="form.lines.push({ materialId: '', quantity: '', unitPrice: '' })">添加采购行</button>
        <button class="primary" :disabled="pending">保存采购申请</button>
        <button type="button" :disabled="pending" @click="editing = false">取消编辑</button>
      </div>
    </form>
    <p v-if="loading" role="status">正在读取采购单据…</p>
    <div v-else-if="visible.length" class="table-scroll" tabindex="0" aria-label="采购单据">
      <table>
        <thead><tr><th>单号</th><th>供应商</th><th>单据状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="row in visible" :key="row.id">
          <th scope="row">{{ row.number }}</th><td>{{ row.supplierName }}</td><td>{{ states[row.state] }}</td>
          <td><button :disabled="pending" @click="view(row.id)">查看{{ row.number }}</button></td>
        </tr></tbody>
      </table>
    </div>
    <p v-else>暂无符合条件的采购单据。</p>
    <div v-if="page || rows.length > 20" class="actions">
      <button :disabled="!page || loading || pending" @click="reload(page - 1)">上一页</button>
      <button :disabled="rows.length <= 20 || loading || pending" @click="reload(page + 1)">下一页</button>
    </div>
    <section v-if="detail && !editing" class="member-form stack" aria-label="采购详情">
      <h3>{{ detail.number }} · {{ states[detail.state] }}</h3>
      <p v-if="detail.reason">{{ detail.reason }}</p>
      <p v-if="detail.demandLineId">来源订单行 {{ detail.demandLineId }}</p>
      <p v-if="detail.decisionReason || detail.closedReason">{{ detail.decisionReason || detail.closedReason }}</p>
      <div class="table-scroll" tabindex="0" aria-label="采购行">
        <table>
          <thead><tr><th>物料</th><th>数量</th><th v-if="detail.demandLineId">来源需求</th><th>单价</th><th v-if="!applications">已收 / 待收</th></tr></thead>
          <tbody><tr v-for="line in detail.lines" :key="line.id">
            <th scope="row">{{ line.materialCode }}</th><td>{{ line.quantity }}</td>
            <td v-if="detail.demandLineId">{{ line.demandQuantity }}</td><td>{{ line.unitPrice }} {{ detail.currency }}</td>
            <td v-if="!applications">{{ line.received }} / {{ line.remaining }}</td>
          </tr></tbody>
        </table>
      </div>
      <div class="actions">
        <template v-if="applications">
          <template v-if="canBuy && detail.state === 'DRAFT'">
            <button :disabled="pending" @click="edit(detail)">编辑草稿</button>
            <button class="primary" :disabled="pending" @click="action('submit', detail)">提交采购审批</button>
          </template>
          <template v-if="canApprove && detail.state === 'PENDING' && detail.submittedBy !== accountId">
            <button class="primary" :disabled="pending" @click="action('approve', detail)">批准采购申请</button>
            <button :disabled="pending" @click="askReason(endpoint + '/' + detail.id + '/return', detail.version, '退回申请')">退回申请</button>
          </template>
          <button v-if="canBuy && detail.state === 'APPROVED'" :disabled="pending" @click="action('order', detail)">生成采购订单</button>
        </template>
        <template v-else>
          <button v-if="canBuy && detail.state === 'DRAFT'" class="primary" :disabled="pending"
            @click="action('send', detail)">发送采购订单</button>
          <template v-if="['SENT','PARTIAL'].includes(detail.state)">
            <button v-if="canBuy" :disabled="pending"
              @click="askReason(endpoint + '/' + detail.id + '/close', detail.version, '关闭采购订单')">关闭采购订单</button>
            <button v-if="canReceive && !deliveries.length" :disabled="pending" @click="addDelivery">登记到货</button>
          </template>
        </template>
      </div>
      <form v-if="deliveries.length" class="stack" @submit.prevent="receive">
        <fieldset v-for="(line,index) in deliveries" :key="index" :disabled="pending" class="form-fields">
          <label>到货采购行<select v-model="line.orderLineId" required>
            <option value="" disabled>选择采购行</option>
            <option v-for="item in detail.lines.filter(row => row.remaining !== '0')" :key="item.id" :value="item.id">
              {{ item.materialCode }} · 待收 {{ item.remaining }}
            </option>
          </select></label>
          <CatalogSelect v-model="line.locationId" :factory-id="factoryId" path="/master/locations" label="收货库位" required @session-expired="emit('sessionExpired')" />
          <label>供应商批号<input v-model.trim="line.supplierLot" maxlength="100" required></label>
          <label>到货数量<input v-model.trim="line.quantity" inputmode="numeric" pattern="[1-9][0-9]{0,18}" required></label>
          <button v-if="deliveries.length > 1" type="button" @click="deliveries.splice(index,1)">移除此到货行</button>
        </fieldset>
        <div class="actions">
          <button type="button" :disabled="pending || deliveries.length === 100" @click="addDelivery">添加到货行</button>
          <button class="primary" :disabled="pending">确认收货</button>
          <button type="button" :disabled="pending" @click="deliveries = []">取消到货登记</button>
        </div>
      </form>
      <ul v-if="detail.receipts?.length" class="role-list" aria-label="历史收货">
        <li v-for="receipt in detail.receipts" :key="receipt.id">
          {{ receipt.number }}
          <template v-if="receipt.reversalReason">已冲销 · {{ receipt.reversalReason }}</template>
          <button v-else-if="canReceive" :disabled="pending"
            @click="askReason('/receipts/' + receipt.id + '/reverse', receipt.version, '冲销收货')">冲销{{ receipt.number }}</button>
        </li>
      </ul>
      <form v-if="reasonAction" class="stack" @submit.prevent="applyReason">
        <label>操作原因<textarea v-model.trim="reason" maxlength="500" :disabled="pending" required></textarea></label>
        <div class="actions">
          <button class="primary" :disabled="pending">{{ reasonAction.label }}</button>
          <button type="button" :disabled="pending" @click="reasonAction = undefined">取消</button>
        </div>
      </form>
    </section>
  </section>
</template>
