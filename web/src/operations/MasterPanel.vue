<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { states, useOperations } from './useOperations'
import type { CatalogEntry } from './useOperations'

const props = defineProps<{ factoryId: string }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const { read, submit, pending, loading, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'))
const labels = { materials: '物料', warehouses: '仓库', locations: '库位', suppliers: '供应商', specs: '来料检验规格' }
type Kind = keyof typeof labels
interface Spec { id: string; materialId: string; materialCode: string; revision: number; version: number; state: string; criteria: string }
const section = ref<Kind>('materials')
const entries = ref<CatalogEntry[]>([])
const specs = ref<Spec[]>([])
const materials = ref<CatalogEntry[]>([])
const warehouses = ref<CatalogEntry[]>([])
const selected = ref('')
const editing = ref<Spec>()
const form = reactive({ code: '', name: '', unit: '', materialId: '', criteria: '', warehouseId: '' })
const page = ref(0)
const more = computed(() => (section.value === 'specs' ? specs.value.length : entries.value.length) > 20)

async function reload(next = page.value) {
  const kind = section.value
  const query = '?size=21&offset=' + next * 20
  if (kind === 'specs') {
    const data = await read(get => Promise.all([get<Spec[]>('/master/specs' + query), get<CatalogEntry[]>('/master/materials?size=100')]))
    if (data) [specs.value, materials.value] = data
  } else {
    const data = await read(get => Promise.all([get<CatalogEntry[]>('/master/' + kind + query),
      kind === 'locations' ? get<CatalogEntry[]>('/master/warehouses?size=100') : []]))
    if (data) [entries.value, warehouses.value] = data
  }
  page.value = next
}

function change(kind: Kind) {
  section.value = kind
  entries.value = []
  specs.value = []
  reset()
  void reload(0)
}

function reset() {
  selected.value = ''
  editing.value = undefined
  Object.assign(form, { code: '', name: '', unit: '', materialId: '', criteria: '', warehouseId: '' })
}

function edit(entry: CatalogEntry) {
  selected.value = entry.id
  Object.assign(form, { code: entry.code, name: entry.name, unit: entry.unit ?? '', warehouseId: entry.warehouseId ?? '' })
}

async function save() {
  if (section.value === 'specs') {
    const endpoint = '/master/specs' + (editing.value ? '/' + editing.value.id : '')
    const payload = editing.value
      ? { criteria: form.criteria, version: editing.value.version }
      : { materialId: form.materialId, criteria: form.criteria }
    if (!await submit(endpoint, payload, editing.value ? 'PUT' : 'POST', false)) return
  } else {
    const endpoint = '/master/' + section.value + (selected.value ? '/' + selected.value : '')
    const payload = { code: form.code, name: form.name, ...(section.value === 'materials' ? { unit: form.unit } : {}),
      ...(section.value === 'locations' ? { warehouseId: form.warehouseId } : {}) }
    if (!await submit(endpoint, payload, selected.value ? 'PUT' : 'POST', false)) return
  }
  reset()
  void reload()
}

async function transition(spec: Spec, action: 'publish' | 'disable') {
  if (await submit('/master/specs/' + spec.id + '/' + action, { version: spec.version }, 'POST', false)) {
    reset()
    void reload()
  }
}

onMounted(() => reload())
</script>

<template>
  <section class="panel stack">
    <h2>主数据</h2>
    <div class="actions" aria-label="主数据分类">
      <button v-for="(label, key) in labels" :key="key" :aria-pressed="section === key"
        :disabled="pending" @click="change(key)">{{ label }}</button>
    </div>
    <p v-if="problem" role="alert" class="notice error">{{ problem }}</p>
    <p v-if="result" role="status" class="notice success">{{ result }}</p>
    <form class="member-form stack" @submit.prevent="save">
      <h3>{{ selected || editing ? '编辑' : '新增' }}{{ labels[section] }}</h3>
      <fieldset :disabled="pending" class="form-fields">
        <template v-if="section === 'specs'">
          <label>规格物料
            <select v-model="form.materialId" :disabled="!!editing" required>
              <option value="" disabled>选择物料</option>
              <option v-for="item in materials" :key="item.id" :value="item.id">{{ item.code }} · {{ item.name }}</option>
            </select>
          </label>
          <label>检验要求<textarea v-model.trim="form.criteria" required maxlength="2000"></textarea></label>
        </template>
        <template v-else>
          <label>编码<input v-model.trim="form.code" required :readonly="!!selected" maxlength="32"></label>
          <label>名称<input v-model.trim="form.name" required maxlength="100"></label>
          <label v-if="section === 'materials'">基础单位<input v-model.trim="form.unit" required :readonly="!!selected" maxlength="24"></label>
          <label v-if="section === 'locations'">所属仓库<select v-model="form.warehouseId" :disabled="!!selected" required>
            <option value="" disabled>选择仓库</option>
            <option v-for="warehouse in warehouses" :key="warehouse.id" :value="warehouse.id">{{ warehouse.code }} · {{ warehouse.name }}</option>
          </select></label>
        </template>
      </fieldset>
      <div class="actions">
        <button class="primary" :disabled="pending">保存{{ labels[section] }}</button>
        <button v-if="selected || editing" type="button" :disabled="pending" @click="reset">取消编辑</button>
      </div>
    </form>
    <p v-if="loading" role="status">正在读取主数据…</p>
    <div v-else class="table-scroll" tabindex="0" :aria-label="labels[section]">
      <table v-if="section === 'specs' && specs.length">
        <thead><tr><th>物料</th><th>版次</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="spec in specs.slice(0, 20)" :key="spec.id">
          <th scope="row">{{ spec.materialCode }}</th><td>{{ spec.revision }}</td><td>{{ states[spec.state] }}</td>
          <td class="actions">
            <button v-if="spec.state === 'DRAFT'" :disabled="pending"
              @click="editing = spec; form.materialId = spec.materialId; form.criteria = spec.criteria">编辑规格</button>
            <button v-if="spec.state === 'DRAFT'" :disabled="pending" @click="transition(spec, 'publish')">发布规格</button>
            <button v-if="spec.state === 'PUBLISHED'" :disabled="pending" @click="transition(spec, 'disable')">停用规格</button>
          </td>
        </tr></tbody>
      </table>
      <table v-else-if="section !== 'specs' && entries.length">
        <thead><tr><th>编码</th><th>名称</th><th v-if="section === 'materials'">单位</th><th>操作</th></tr></thead>
        <tbody><tr v-for="entry in entries.slice(0, 20)" :key="entry.id">
          <th scope="row">{{ entry.code }}</th><td>{{ entry.name }}</td>
          <td v-if="section === 'materials'">{{ entry.unit }}</td>
          <td><button :disabled="pending" @click="edit(entry)">编辑{{ labels[section] }}</button></td>
        </tr></tbody>
      </table>
      <p v-else>暂无{{ labels[section] }}。</p>
    </div>
    <div class="actions">
      <button :disabled="loading || pending" @click="reload()">刷新</button>
      <button v-if="page || more" :disabled="!page || loading" @click="reload(page - 1)">上一页</button>
      <button v-if="page || more" :disabled="!more || loading" @click="reload(page + 1)">下一页</button>
    </div>
  </section>
</template>
