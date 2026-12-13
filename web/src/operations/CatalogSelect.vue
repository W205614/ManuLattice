<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue'
import { useOperations } from './useOperations'

interface Option {
  id: string
  code?: string
  name?: string
  materialCode?: string
  revision?: number
}
interface Balance {
  lotId: string
  lotNumber: string
  materialCode: string
  locationId: string
  locationCode: string
  available: string
}

const props = defineProps<{
  factoryId: string
  path: string
  label: string
  required?: boolean
  disabled?: boolean
  emptyLabel?: string
  materialId?: string
  published?: boolean
  excludeId?: string
  spareOnly?: boolean
  workId?: string
}>()
const value = defineModel<string>({ required: true })
const emit = defineEmits<{ sessionExpired: [] }>()
const { read, loading, problem } = useOperations(props.factoryId, () => emit('sessionExpired'))
const fieldId = useId()
const size = 20
const query = ref('')
const applied = ref('')
const page = ref(0)
const rows = ref<Option[]>([])
const saved = ref<Option>()
const more = ref(false)
const options = computed(() => saved.value && !rows.value.some(row => row.id === saved.value?.id)
  ? [saved.value, ...rows.value] : rows.value)
const balances = computed(() => props.path === '/inventory/balances')

function labelFor(row: Option) {
  return row.revision === undefined ? [row.code, row.name].filter(Boolean).join(' · ')
    : `${row.materialCode} · 第 ${row.revision} 版`
}

async function load(next = 0) {
  const id = value.value
  const queryParams = new URLSearchParams({ offset: String(next * size), size: String(size + 1), q: applied.value })
  if (props.materialId) queryParams.set('materialId', props.materialId)
  if (props.published) queryParams.set('published', 'true')
  if (balances.value) queryParams.set('availableOnly', 'true')
  if (props.spareOnly) queryParams.set('spareOnly', 'true')
  if (props.workId) queryParams.set('workId', props.workId)
  const path = props.path
  const balanceSource = balances.value
  const response = await read(async get => {
    const fetchOptions = async (params: URLSearchParams): Promise<Option[]> => {
      if (!balanceSource) return get<Option[]>(path + '?' + params)
      const items = await get<Balance[]>(path + '?' + params)
      return items.map(item => ({ id: `${item.lotId}|${item.locationId}`, code: item.lotNumber,
        name: `${item.materialCode} · ${item.locationCode} · 可用 ${item.available}` }))
    }
    const list = await fetchOptions(queryParams)
    const [lotId, locationId] = id.split('|')
    const selectedParams = new URLSearchParams(balanceSource && lotId && locationId
      ? { lotId, locationId, size: '1' } : { id, size: '1' })
    const selected = id && !list.some(row => row.id === id) && saved.value?.id !== id
      ? (await fetchOptions(selectedParams))[0] : undefined
    return { list, selected }
  })
  if (!response) return
  page.value = next
  more.value = response.list.length > size
  rows.value = response.list.slice(0, size).filter(row => row.id !== props.excludeId)
  if (value.value === id) {
    saved.value = response.selected ?? response.list.find(row => row.id === id)
      ?? (saved.value?.id === id ? saved.value : undefined)
  }
}

function search() {
  applied.value = query.value.trim()
  rows.value = []
  more.value = false
  page.value = 0
  void load()
}

watch(() => [props.path, props.materialId, props.published, props.excludeId, props.workId], () => {
  rows.value = []
  saved.value = undefined
  more.value = false
  page.value = 0
  void load()
}, { immediate: true })

watch(value, id => {
  if (!id) saved.value = undefined
  else {
    const entry = rows.value.find(row => row.id === id)
    if (entry) saved.value = entry
    else if (saved.value?.id !== id) void load(page.value)
  }
})
</script>

<template>
  <div class="catalog-field" :aria-busy="loading">
    <label :for="fieldId">{{ label }}</label>
    <div v-if="!disabled" class="catalog-search">
      <input v-model="query" type="search" :aria-label="`搜索${label}`" :placeholder="balances ? '批号、物料或库位编码' : '编码或名称'"
        maxlength="100" @keydown.enter.prevent.stop="search">
      <button type="button" :aria-label="`查询${label}`" @click="search">查询</button>
    </div>
    <select :id="fieldId" v-model="value" :required="required" :disabled="disabled">
      <option value="" :disabled="required">{{ emptyLabel ?? `选择${label}` }}</option>
      <option v-for="row in options" :key="row.id" :value="row.id">{{ labelFor(row) }}</option>
    </select>
    <p v-if="problem" class="error" role="alert">{{ problem }} <button type="button" @click="load(page)">重试</button></p>
    <small v-else-if="loading" role="status">正在查询{{ label }}…</small>
    <small v-else-if="!rows.length && !disabled">没有匹配的{{ label }}。</small>
    <div v-if="!disabled && (page || more)" class="actions" :aria-label="`${label}查询翻页`">
      <button type="button" :disabled="!page || loading" @click="load(page - 1)">上一页</button>
      <button type="button" :disabled="!more || loading" @click="load(page + 1)">下一页</button>
    </div>
  </div>
</template>

<style scoped>
.catalog-field { display: grid; gap: .42rem; min-width: 0; }
.catalog-search { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: .35rem; }
.catalog-field select { min-width: 0; width: 100%; }
</style>
