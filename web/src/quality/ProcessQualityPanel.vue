<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { Action } from '../types'
import CatalogSelect from '../operations/CatalogSelect.vue'
import { states, useOperations } from '../operations/useOperations'

const props = defineProps<{ factoryId: string; accountId: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const { read, submit, loading, pending, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'), props.accountId)
const path = '/production/quality'
const entry = computed(() => props.actions.includes('QUALITY_ENTRY'))
const approval = computed(() => props.actions.includes('QUALITY_APPROVAL'))
interface Inspection { id: string; version: number; state: string; quantity: string; passed?: boolean; evidence?: string; submittedBy?: string;
  operation: string; executionNumber: string; executionId: string; criteria: string; specRevision: number }
interface ExceptionRow { id: string; version: number; state: string; reason: string; executionNumber: string; submittedBy: string }
const inspections = ref<Inspection[]>([])
const exceptions = ref<ExceptionRow[]>([])
const editor = ref<Inspection>()
const evidence = ref('')
const passed = ref(true)
const route = useRoute()
const router = useRouter()
const selected = computed(() => typeof route.query.inspection === 'string' ? route.query.inspection : undefined)
const executionId = ref(typeof route.query.run === 'string' ? route.query.run : '')
const candidateRevision = ref(0)
const reason = ref('')
const offset = ref(0)

async function load(next = offset.value) {
  const id = selected.value
  const loaded = await read(get => Promise.all([
    id ? get<Inspection>(path + '/' + encodeURIComponent(id)).then(row => [row])
      : entry.value || approval.value ? get<Inspection[]>(path + '?offset=' + next) : [],
    id ? [] : get<ExceptionRow[]>(path + '/exceptions?offset=' + next),
  ]))
  if (loaded) {
    [inspections.value, exceptions.value] = loaded
    offset.value = next
  }
}

function edit(row: Inspection) {
  editor.value = row
  evidence.value = row.evidence ?? ''
  passed.value = row.passed ?? true
}

async function save() {
  const row = editor.value
  if (row && await submit(path + '/' + row.id + '/submit', { version: row.version, passed: passed.value, evidence: evidence.value })) {
    editor.value = undefined
    await load()
  }
}

async function decide(row: Inspection | ExceptionRow, action: string, exception = false) {
  if (!await submit(path + (exception ? '/exceptions/' : '/') + row.id + '/' + action, { version: row.version })) return
  if (exception) candidateRevision.value++
  if (action === 'return' && !entry.value && selected.value === row.id) await router.replace({ query: {} })
  else await load()
}

async function requestException() {
  if (await submit(path + '/exceptions', { executionId: executionId.value, reason: reason.value })) {
    executionId.value = ''
    candidateRevision.value++
    reason.value = ''
    await load(0)
  }
}

watch(selected, () => {
  inspections.value = []
  exceptions.value = []
  editor.value = undefined
  void load(0)
}, { immediate: true })
</script>

<template>
  <section class="panel stack">
    <div class="panel-heading">
      <h2>{{ selected ? '过程检验单' : '过程检验与异常结算' }}</h2>
      <button v-if="selected" :disabled="pending" @click="router.replace({ query: {} })">返回过程检验列表</button>
    </div>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <p v-if="result" class="notice success" role="status">{{ result }}</p>
    <template v-if="entry || approval">
      <div v-if="inspections.length" class="table-wrap">
        <table><caption>{{ selected ? '过程检验详情' : '过程检验队列' }}</caption>
          <thead><tr><th>执行批和工序</th><th>规格和数量</th><th>检验</th><th>操作</th></tr></thead>
          <tbody><tr v-for="row in inspections" :key="row.id">
            <th scope="row">{{ row.executionNumber }} · {{ row.operation }}</th>
            <td>版本 {{ row.specRevision }} · {{ row.quantity }}<br>{{ row.criteria }}</td>
            <td>{{ states[row.state] }}{{ row.passed === undefined || row.passed === null ? '' : row.passed ? ' · 合格' : ' · 不合格' }}<br>{{ row.evidence }}</td>
            <td class="actions">
              <button v-if="entry && row.state === 'DRAFT'" :disabled="pending" @click="edit(row)">录入</button>
              <template v-if="approval && row.state === 'PENDING' && row.submittedBy !== accountId">
                <button :disabled="pending" @click="decide(row, 'approve')">批准判定</button>
                <button :disabled="pending" @click="decide(row, 'return')">退回检验</button>
              </template>
            </td>
          </tr></tbody>
        </table>
      </div>
      <p v-if="!selected && !loading && !inspections.length">当前页暂无过程检验。</p>
      <form v-if="editor" class="member-form stack" @submit.prevent="save">
        <h3>录入 {{ editor.executionNumber }} 的过程检验</h3>
        <label>整批判定<select v-model="passed"><option :value="true">合格</option><option :value="false">不合格</option></select></label>
        <label>检验依据<textarea v-model.trim="evidence" required maxlength="2000"></textarea></label>
        <div class="actions"><button type="submit" :disabled="pending">提交过程检验</button><button type="button" @click="editor = undefined">取消</button></div>
      </form>
    </template>
    <form v-if="!selected && (entry || actions.includes('PRODUCTION_EXCEPTION'))" class="member-form stack" @submit.prevent="requestException">
      <h3>申请异常结算</h3>
      <p>可按执行批号或工单号查询有实际停机或已判不合格的在制批次。待审批期间暂停生产，可释放预留和退料。</p>
      <CatalogSelect :key="candidateRevision" v-model="executionId" :factory-id="factoryId" :path="path + '/exception-candidates'"
        label="异常执行批" required :disabled="pending" @session-expired="emit('sessionExpired')" />
      <label>无法继续的原因<textarea v-model.trim="reason" required maxlength="500"></textarea></label>
      <div><button type="submit" :disabled="pending">提交结算申请</button></div>
    </form>
    <ul v-if="exceptions.length" class="module-list">
      <li v-for="row in exceptions" :key="row.id">
        <strong>{{ row.executionNumber }} · {{ row.state === 'EXPIRED' ? '已失效' : row.state === 'CANCELLED' ? '已撤回' : states[row.state] }}</strong> {{ row.reason }}
        <div v-if="row.state === 'PENDING'" class="actions">
          <button v-if="row.submittedBy === accountId && (entry || actions.includes('PRODUCTION_EXCEPTION'))"
            :disabled="pending" @click="decide(row, 'withdraw', true)">撤回结算申请</button>
          <template v-if="approval && row.submittedBy !== accountId">
            <button :disabled="pending" @click="decide(row, 'approve', true)">批准报废结算</button>
            <button :disabled="pending" @click="decide(row, 'return', true)">退回结算申请</button>
          </template>
        </div>
      </li>
    </ul>
    <div v-if="!selected" class="actions">
      <button :disabled="loading || offset === 0" @click="load(offset - 100)">上一页</button>
      <button :disabled="loading || (inspections.length < 100 && exceptions.length < 100)" @click="load(offset + 100)">下一页</button>
    </div>
  </section>
</template>
