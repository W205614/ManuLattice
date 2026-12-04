<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { Action } from '../types'
import { useOperations } from '../operations/useOperations'

const props = defineProps<{ factoryId: string; accountId: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const route = useRoute()
const router = useRouter()
const { read, submit, loading, pending, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'), props.accountId)
const quality = props.actions.includes('QUALITY_ENTRY') || props.actions.includes('QUALITY_APPROVAL')
const approver = props.actions.includes('QUALITY_APPROVAL')
const states = { OPEN: '处置中', PENDING: '待审批', CLOSED: '已结案' }
const kinds = { LOT: '在库批次', LINE_SIDE: '线边待退', WIP: '在制执行批目标', SHIPMENT: '已发货明细' }
interface Recall {
  id: string; number: string; state: keyof typeof states; version: number; reason: string
  openedBy: string; submittedBy?: string; sourceLotId: string; sourceLotNumber: string; decisionNote?: string
}
interface Item {
  id: string; kind: keyof typeof kinds; targetId: string; targetNumber: string; quantity: string; unit: string
  version: number; ownerId?: string; owner?: string; completedAt?: string; evidence?: string; workId?: string; executionId?: string
}
type Detail = Recall & { items: Item[] }
const rows = ref<Recall[]>([])
const detail = ref<Detail>()
const sourceLot = ref<{ number: string; materialCode: string }>()
const page = ref(0)
const reason = ref('')
const source = computed(() => typeof route.query.source === 'string' ? route.query.source : '')
const selected = computed(() => typeof route.query.recall === 'string' ? route.query.recall : '')
const editing = ref<{ item: Item; action: 'assign' | 'complete' | 'reopen'; value: string }>()
const decision = ref('')
const canReview = computed(() => approver && detail.value?.state === 'PENDING' &&
  detail.value.openedBy !== props.accountId && detail.value.submittedBy !== props.accountId)
const canWithdraw = computed(() => quality && detail.value?.state === 'PENDING' &&
  detail.value.submittedBy === props.accountId)
const openItems = computed(() => detail.value?.items.filter(item => !item.completedAt).length ?? 0)

async function load(next = page.value) {
  const id = selected.value
  const data = await read(get => Promise.all([
    get<Recall[]>('/recalls?size=21&offset=' + next * 20),
    id ? get<Detail>('/recalls/' + encodeURIComponent(id)) : undefined,
    quality && source.value && !id ? get<{lot: {number: string; materialCode: string}}>('/lot-quality/' + encodeURIComponent(source.value)) : undefined,
  ]))
  if (data) {
    [rows.value, detail.value] = data
    sourceLot.value = data[2]?.lot
    page.value = next
  }
}

async function create() {
  const receipt = await submit('/recalls', { sourceLotId: source.value, reason: reason.value })
  if (receipt) await router.replace({ query: { recall: receipt.id } })
}

async function saveItem() {
  if (!editing.value || !detail.value) return
  const { item, action, value } = editing.value
  const field = { assign: 'owner', complete: 'evidence', reopen: 'reason' }[action]
  if (await submit(`/recalls/${detail.value.id}/items/${item.id}/${action}`, { version: item.version, [field]: value })) {
    editing.value = undefined
    await load()
  }
}

async function advance(action: 'refresh' | 'submit' | 'approve' | 'return' | 'withdraw') {
  if (!detail.value) return
  if (await submit(`/recalls/${detail.value.id}/${action}`, { version: detail.value.version, note: decision.value })) {
    decision.value = ''
    editing.value = undefined
    await load()
  }
}

watch([selected, source], () => {
  detail.value = undefined
  sourceLot.value = undefined
  editing.value = undefined
  reason.value = ''
  decision.value = ''
  void load(0)
}, { immediate: true })
</script>

<template>
  <section class="panel stack">
    <div class="panel-heading"><h2>质量召回</h2><button :disabled="loading || pending" @click="load()">刷新召回单</button></div>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <p v-if="result" class="notice success" role="status">{{ result }}</p>
    <form v-if="quality && sourceLot && !selected" class="member-form stack" @submit.prevent="create">
      <h3>新建批次召回单</h3>
      <p>来源批次 {{ sourceLot.number }} · {{ sourceLot.materialCode }}</p>
      <label>召回原因<textarea v-model.trim="reason" required maxlength="1000"></textarea></label>
      <div><button class="primary" :disabled="pending">发起召回</button></div>
    </form>
    <RouterLink v-else-if="quality && !selected" :to="{name:'factory',params:{factoryId,section:'trace'}}">从批次追溯发起召回</RouterLink>
    <p v-if="loading" role="status">正在读取召回记录…</p>
    <ul v-else-if="rows.length" class="module-list" aria-label="召回单列表">
      <li v-for="row in rows.slice(0,20)" :key="row.id">
        <RouterLink :to="{ query: { recall: row.id } }">{{ row.number }} · {{ row.sourceLotNumber }} · {{ states[row.state] }}</RouterLink>
      </li>
    </ul>
    <p v-else>当前没有可处理的召回单。</p>
    <div v-if="page || rows.length > 20" class="actions">
      <button :disabled="!page || loading" @click="load(page-1)">上一页</button>
      <button :disabled="rows.length<=20 || loading" @click="load(page+1)">下一页</button>
    </div>
    <section v-if="detail" class="member-form stack" aria-label="召回详情">
      <h3>{{ detail.number }} · {{ states[detail.state] }}</h3>
      <p>来源批次 {{ detail.sourceLotNumber }} · {{ detail.reason }}</p>
      <p v-if="detail.decisionNote">审批意见 {{ detail.decisionNote }}</p>
      <div v-if="quality && detail.state==='OPEN'" class="actions">
        <button :disabled="pending" @click="advance('refresh')">刷新影响范围</button>
        <button class="primary" :disabled="pending || !!openItems" @click="advance('submit')">提交结案审批</button>
        <small v-if="openItems">还有 {{ openItems }} 项待处置。</small>
      </div>
      <form v-if="canReview" class="stack" @submit.prevent="advance('approve')">
        <label>审批意见<textarea v-model.trim="decision" required maxlength="1000"></textarea></label>
        <div class="actions">
          <button class="primary" :disabled="pending">批准结案</button>
          <button type="button" :disabled="pending || !decision" @click="advance('return')">退回处置</button>
        </div>
      </form>
      <form v-if="canWithdraw" class="stack" @submit.prevent="advance('withdraw')">
        <label>撤回原因<textarea v-model.trim="decision" required maxlength="1000"></textarea></label>
        <div><button :disabled="pending">撤回结案申请</button></div>
      </form>
      <ul class="module-list" aria-label="召回影响项">
        <li v-for="item in detail.items" :key="item.id" class="stack">
          <div class="panel-heading">
            <strong>{{ kinds[item.kind] }} · {{ item.targetNumber }}</strong>
            <span class="status" :class="{ active: !!item.completedAt }">{{ item.completedAt ? '已处置' : item.owner ? '待处置' : '待分派' }}</span>
          </div>
          <p>发现时 {{ item.quantity }} {{ item.unit }}<template v-if="item.owner"> · 负责人 {{ item.owner }}</template></p>
          <p v-if="item.evidence">处置凭据 {{ item.evidence }}</p>
          <div class="actions">
            <RouterLink v-if="quality && item.kind==='LOT'" :to="{name:'factory',params:{factoryId,section:'lot-quality'},query:{lot:item.targetId}}">打开批次处置</RouterLink>
            <RouterLink v-if="item.workId && item.executionId && ['PRODUCTION_EXECUTE','PRODUCTION_MATERIAL','PRODUCTION_PLAN'].some(action=>actions.includes(action as Action))"
              :to="{name:'factory',params:{factoryId,section:'production'},query:{work:item.workId,run:item.executionId}}">查看执行批</RouterLink>
            <template v-if="detail.state==='OPEN' && !item.completedAt">
              <button v-if="quality" :disabled="pending" @click="editing={item,action:'assign',value:item.owner??''}">分派</button>
              <button v-if="item.ownerId===accountId" :disabled="pending" @click="editing={item,action:'complete',value:''}">记录处置结果</button>
            </template>
            <button v-if="quality && detail.state==='OPEN' && item.completedAt" :disabled="pending"
              @click="editing={item,action:'reopen',value:''}">重新处置</button>
          </div>
          <form v-if="detail.state==='OPEN' && editing?.item.id===item.id" class="stack" @submit.prevent="saveItem">
            <label v-if="editing.action==='assign'">本厂负责人用户名<input v-model.trim="editing.value" required maxlength="64"></label>
            <label v-else-if="editing.action==='reopen'">重新处置原因<textarea v-model.trim="editing.value" required maxlength="1000"></textarea></label>
            <label v-else>处置凭据<textarea v-model.trim="editing.value" required maxlength="1000"></textarea></label>
            <div class="actions"><button class="primary" :disabled="pending">{{ {assign:'保存分派',complete:'保存处置结果',reopen:'确认重新处置'}[editing.action] }}</button>
              <button type="button" @click="editing=undefined">取消</button></div>
          </form>
        </li>
      </ul>
    </section>
  </section>
</template>
