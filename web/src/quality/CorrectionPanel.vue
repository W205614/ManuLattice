<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import type { Action } from '../types'
import CatalogSelect from '../operations/CatalogSelect.vue'
import { factoryPath } from '../api'
import { states, useOperations } from '../operations/useOperations'

const props = defineProps<{ factoryId: string; accountId: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const { read, submit, loading, pending, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'), props.accountId)
const base = '/supplier-corrections'
const internal = computed(() => !props.actions.includes('CORRECTION_REPLY'))
const entry = computed(() => props.actions.includes('CORRECTION_ENTRY'))
const review = computed(() => props.actions.includes('CORRECTION_REVIEW'))
const kinds = { REINSPECT: '复检', SCRAP: '报废', RETURN_SUPPLIER: '退供', REWORK: '返工' }
interface Correction { approvedDispositions?: { id: string; number: string; kind: keyof typeof kinds; quantity: string; reason: string }[]
  id: string; title: string; problem?: string; reply?: string; review?: string; state: string; version: number;
  attachments?: { id: string; name: string; size: number; sha256: string }[] }
const rows = ref<Correction[]>([])
const item = ref<Correction>()
const route = useRoute()
const lotId = ref(typeof route.query.lot === 'string' ? route.query.lot : '')
const title = ref('')
const description = ref('')
const text = ref('')
const disposition = ref('')
const chosenFile = ref<HTMLInputElement>()
const shared = ref(true)
const allowModel = ref(false)
const page = ref(0)

async function load(next = page.value, id = item.value?.id) {
  const loaded = await read(get => Promise.all([get<Correction[]>(base + '?offset=' + next * 100), id ? get<Correction>(base + '/' + id) : undefined]))
  if (loaded) { [rows.value, item.value] = loaded; page.value = next }
}

function select(id: string) {
  item.value = undefined
  text.value = ''
  disposition.value = ''
  shared.value = true
  allowModel.value = false
  void load(page.value, id)
}

async function create() {
  const receipt = await submit(base, { lotId: lotId.value, title: title.value, problem: description.value })
  if (receipt) {
    title.value = ''
    description.value = ''
    lotId.value = ''
    await load(0, receipt.id)
  }
}

async function transition(action: string) {
  if (item.value && await submit(base + '/' + item.value.id + '/' + action,
    { version: item.value.version, text: text.value, dispositionId: action === 'close' ? disposition.value : undefined })) {
    text.value = ''
    disposition.value = ''
    await load()
  }
}

async function upload() {
  const input = chosenFile.value
  const file = input?.files?.[0]
  if (!item.value || !input || !file) return
  const form = new FormData()
  form.set('version', String(item.value.version))
  form.set('file', file)
  form.set('share', String(shared.value))
  form.set('allowModel', String(allowModel.value && file.name.toLowerCase().endsWith('.txt')))
  if (await submit(base + '/' + item.value.id + '/attachments', form)) {
    input.value = ''
    allowModel.value = false
    await load()
  }
}

onMounted(() => void load())
</script>

<template>
  <section class="panel stack">
    <h2>供应商整改</h2>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <p v-if="result" class="notice success" role="status">{{ result }}</p>
    <form v-if="entry" class="member-form stack" @submit.prevent="create">
      <h3>发起整改</h3>
      <CatalogSelect v-model="lotId" label="来料批次" :factory-id="factoryId" path="/supplier-corrections/lots"
        required @session-expired="emit('sessionExpired')" />
      <label>标题<input v-model.trim="title" maxlength="100" required></label>
      <label>发给供应商的问题<textarea v-model.trim="description" maxlength="2000" required></textarea></label>
      <div><button type="submit" :disabled="pending">保存整改草稿</button></div>
    </form>
    <ul v-if="rows.length" class="module-list">
      <li v-for="row in rows" :key="row.id"><button @click="select(row.id)">{{ row.title }} · {{ states[row.state] }}</button></li>
    </ul>
    <p v-else-if="!loading">当前页暂无整改。</p>
    <div class="actions">
      <button :disabled="loading || page === 0" @click="load(page - 1)">上一页</button>
      <button :disabled="loading || rows.length < 100" @click="load(page + 1)">下一页</button>
    </div>
    <template v-if="item">
      <h3>{{ item.title }}</h3>
      <p>{{ item.problem }}</p>
      <p v-if="item.reply">供应商答复 {{ item.reply }}</p>
      <p v-if="item.review">复核意见 {{ item.review }}</p>
      <div v-if="entry && item.state === 'DRAFT'"><button :disabled="pending" @click="transition('publish')">发布给供应商</button></div>
      <form v-if="!internal && item.state === 'AWAITING_SUPPLIER'" class="member-form stack" @submit.prevent="transition('submit')">
        <label>整改说明<textarea v-model.trim="text" maxlength="2000" required></textarea></label>
        <div><button type="submit" :disabled="pending">提交供应商答复</button></div>
      </form>
      <form v-if="review && item.state === 'AWAITING_REVIEW'" class="member-form stack" @submit.prevent="transition('close')">
        <label>复核说明<textarea v-model.trim="text" maxlength="2000" required></textarea></label>
        <label>已批准处置单<select v-model="disposition" required>
          <option value="" disabled>选择该批次的处置记录</option>
          <option v-for="d in item.approvedDispositions" :key="d.id" :value="d.id">{{ d.number }} · {{ kinds[d.kind] }} · {{ d.quantity }} · {{ d.reason }}</option>
        </select></label>
        <p v-if="!item.approvedDispositions?.length" class="notice">请先完成该批次的处置审批，再重新打开整改单结案。</p>
        <div class="actions"><button type="submit" :disabled="pending">结案</button>
          <button type="button" :disabled="pending || !text" @click="transition('return')">退回供应商</button></div>
      </form>
      <ul v-if="item.attachments?.length" class="module-list">
        <li v-for="file in item.attachments" :key="file.id"><a :href="'/api/v1' + factoryPath(factoryId) + base + '/' + item.id + '/attachments/' + file.id">{{ file.name }}</a> · {{ file.size }} 字节</li>
      </ul>
      <form v-if="(entry && item.state !== 'CLOSED') || (!internal && item.state === 'AWAITING_SUPPLIER')" class="member-form stack" @submit.prevent="upload">
        <label>整改附件（TXT/PDF，最多 5 MiB）<input ref="chosenFile" type="file" accept=".txt,.pdf" required></label>
        <label v-if="internal" class="actions"><input v-model="shared" type="checkbox">给供应商查看</label>
        <label v-if="internal" class="actions"><input v-model="allowModel" type="checkbox">允许在模型调查中使用 TXT 片段</label>
        <div><button type="submit" :disabled="pending">上传附件</button></div>
      </form>
    </template>
  </section>
</template>
