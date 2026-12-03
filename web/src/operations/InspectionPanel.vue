<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { states, useOperations } from './useOperations'
import type { Document } from './useOperations'
import type { Action } from '../types'

const props = defineProps<{ factoryId: string; accountId: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const route = useRoute()
const { read, submit, pending, loading, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'), props.accountId)
interface Inspection extends Document {
  lotNumber: string; materialCode: string; quantity: string; released: string | null; isolated: string | null;
  evidence: string | null; criteria: string; specRevision: number; submittedBy: string | null;
  decisionReason: string | null; supplierLot: string;
}
const allowEntry = props.actions.includes('IQC_ENTRY')
const allowApproval = props.actions.includes('IQC_APPROVAL')
const rows = ref<Inspection[]>([])
const detail = ref<Inspection>()
const onlyWaiting = ref(allowApproval && !allowEntry)
const page = ref(0)
const shown = computed(() => rows.value.slice(0, 20))
const form = reactive({ released: '', isolated: '', evidence: '' })
const returning = ref(false)
const reason = ref('')

function display(row?: Inspection) {
  detail.value = row
  if (row) Object.assign(form, { released: row.released ?? '', isolated: row.isolated ?? '', evidence: row.evidence ?? '' })
}

async function reload(next = page.value, id = detail.value?.id) {
  const data = await read(get => Promise.all([
    get<Inspection[]>('/inspections?size=21&offset=' + 20 * next + (onlyWaiting.value ? '&pendingOnly=true' : '')),
    id ? get<Inspection>('/inspections/' + id) : undefined,
  ]))
  if (!data) return
  rows.value = data[0]
  display(data[1])
  page.value = next
}

async function select(id: string) {
  display()
  returning.value = false
  reason.value = ''
  const row = await read(get => get<Inspection>('/inspections/' + id))
  if (row) display(row)
}

async function act(action: string, body: object = {}) {
  if (!detail.value || !await submit('/inspections/' + detail.value.id + '/' + action,
    { version: detail.value.version, ...body })) return
  if (action === 'return' && !allowEntry) detail.value = undefined
  returning.value = false
  await reload()
}

watch(() => route.query.inspection, id => {
  display()
  returning.value = false
  reason.value = ''
  void reload(0, typeof id === 'string' ? id : undefined)
}, { immediate: true })
</script>

<template>
  <section class="panel stack">
    <div class="panel-heading">
      <h2>来料检验</h2>
      <div class="actions">
        <label v-if="allowApproval" class="actions">
          <input v-model="onlyWaiting" type="checkbox" :disabled="pending" @change="reload(0)">仅待审批
        </label>
        <button :disabled="loading || pending" @click="reload()">刷新</button>
      </div>
    </div>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <p v-if="result" class="notice success" role="status">{{ result }}</p>
    <p v-if="loading" role="status">正在读取来料检验…</p>
    <div v-else-if="shown.length" class="table-scroll" tabindex="0" aria-label="来料检验单">
      <table>
        <thead><tr><th>检验单</th><th>供应商批号</th><th>仓储批次</th><th>数量</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="row in shown" :key="row.id">
          <th scope="row">{{ row.number }}</th><td>{{ row.supplierLot }}</td><td>{{ row.lotNumber }}</td>
          <td>{{ row.quantity }}</td><td>{{ states[row.state] }}</td>
          <td><button :disabled="pending" @click="select(row.id)">查看{{ row.number }}</button></td>
        </tr></tbody>
      </table>
    </div>
    <p v-else>暂无符合条件的检验单。</p>
    <div v-if="page || rows.length > 20" class="actions">
      <button :disabled="!page || loading" @click="reload(page - 1)">上一页</button>
      <button :disabled="rows.length <= 20 || loading" @click="reload(page + 1)">下一页</button>
    </div>
    <section v-if="detail" class="member-form stack" aria-label="检验详情">
      <h3>{{ detail.number }} · {{ states[detail.state] }}</h3>
      <p>{{ detail.materialCode }} · {{ detail.lotNumber }} · 待检 {{ detail.quantity }}</p>
      <p>规格第 {{ detail.specRevision }} 版 · {{ detail.criteria }}</p>
      <p v-if="detail.decisionReason">{{ detail.decisionReason }}</p>
      <form v-if="allowEntry && detail.state === 'DRAFT'" class="stack" @submit.prevent="act('submit', form)">
        <fieldset :disabled="pending" class="form-fields">
          <label>合格数量<input v-model.trim="form.released" inputmode="numeric" pattern="0|[1-9][0-9]{0,18}" required></label>
          <label>隔离数量<input v-model.trim="form.isolated" inputmode="numeric" pattern="0|[1-9][0-9]{0,18}" required></label>
          <label>检验结果与证据<textarea v-model.trim="form.evidence" maxlength="2000" required></textarea></label>
        </fieldset>
        <div class="actions">
          <button type="button" :disabled="pending || !form.evidence || !form.released || !form.isolated"
            @click="act('save', form)">保存检验草稿</button>
          <button class="primary" :disabled="pending">提交检验审批</button>
        </div>
      </form>
      <template v-else-if="detail.evidence">
        <p>合格 {{ detail.released }} · 隔离 {{ detail.isolated }}</p>
        <p>{{ detail.evidence }}</p>
      </template>
      <div v-if="allowApproval && detail.state === 'PENDING' && detail.submittedBy !== accountId" class="actions">
        <button class="primary" :disabled="pending" @click="act('approve')">批准检验</button>
        <button :disabled="pending" @click="returning = true">退回检验</button>
      </div>
      <form v-if="returning" class="stack" @submit.prevent="act('return', { reason })">
        <label>退回原因<textarea v-model.trim="reason" required maxlength="500"></textarea></label>
        <div class="actions"><button :disabled="pending">确认退回检验</button>
          <button type="button" :disabled="pending" @click="returning = false">取消</button></div>
      </form>
    </section>
  </section>
</template>
