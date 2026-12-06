<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import type { Action } from '../types'
import { states, useOperations } from '../operations/useOperations'
import type { CatalogEntry } from '../operations/useOperations'
import CatalogSelect from '../operations/CatalogSelect.vue'

const props = defineProps<{ factoryId: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const { read, submit, loading, pending, problem, result } = useOperations(props.factoryId, () => emit('sessionExpired'))
const labels = { customers: '客户', operations: '工序', boms: 'BOM', routes: '工艺路线', devices: '设备与班次', finalSpecs: '终检规格', processSpecs: '过程检验规格' }
type Kind = keyof typeof labels
const tabs = computed(() => props.actions.includes('PRODUCTION_SETUP')
  ? (Object.keys(labels) as Kind[]).filter(kind => kind !== 'customers' || props.actions.includes('SALES_SETUP'))
  : ['customers'] as Kind[])
const kind = ref<Kind>(tabs.value[0] ?? 'customers')
const path = '/production/catalog/'
interface ComponentRow { materialId: string; units: string }
interface StepRow { operationId: string; setupMinutes: number; unitMinutes: number; processSpecId: string }
interface ShiftRow { weekday: number; start: string; end: string }
interface Entry extends CatalogEntry {
  materialId?: string; material_id?: string; materialCode?: string; revision?: number; state?: string; version?: number;
  criteria?: string; enabled?: boolean; components?: ComponentRow[]; steps?: (Omit<StepRow, 'processSpecId'> & { processSpecId?: string | null })[];
  capabilities?: string[]; shifts?: ShiftRow[];
}
const entries = ref<Entry[]>([])
const item = ref<Entry>()
const page = ref(0)
const form = reactive({ code: '', name: '', materialId: '', criteria: '', enabled: true,
  components: [] as ComponentRow[], steps: [] as StepRow[], capabilities: [] as string[], shifts: [] as ShiftRow[] })
const versioned = computed(() => ['boms', 'routes', 'finalSpecs', 'processSpecs'].includes(kind.value))

function reset(record?: Entry) {
  item.value = record
  Object.assign(form, { code: record?.code ?? '', name: record?.name ?? '', materialId: record?.materialId ?? record?.material_id ?? '',
    criteria: record?.criteria ?? '', enabled: record?.enabled ?? true,
    components: record?.components ?? [{ materialId: '', units: '1' }],
    steps: record?.steps?.map(step => ({ ...step, processSpecId: step.processSpecId ?? '' }))
      ?? [{ operationId: '', setupMinutes: 0, unitMinutes: 1, processSpecId: '' }],
    capabilities: record?.capabilities ?? [], shifts: record?.shifts ?? [{ weekday: 1, start: '08:00', end: '17:00' }] })
}

async function load(next = page.value) {
  const current = kind.value
  const loaded = await read(get => get<Entry[]>(path + current + '?size=21&offset=' + next * 20))
  if (loaded) {
    entries.value = loaded
    page.value = next
  }
}

async function choose(next: Kind) {
  kind.value = next
  reset()
  await load(0)
}

async function edit(entry: Entry) {
  const detail = await read(get => get<Entry>(path + kind.value + '/' + entry.id))
  if (detail) reset(detail)
}

async function save() {
  const base = path + kind.value
  let body: object
  if (versioned.value) {
    const details = kind.value === 'boms' ? { components: form.components }
      : kind.value === 'routes' ? { steps: form.steps.map(step => ({ ...step, processSpecId: step.processSpecId || null })) } : { criteria: form.criteria }
    body = { materialId: form.materialId, version: item.value?.version ?? 0, ...details }
  } else if (kind.value === 'devices') {
    body = { code: form.code.toUpperCase(), name: form.name, enabled: form.enabled, capabilities: form.capabilities, shifts: form.shifts,
      version: item.value?.version ?? 0 }
  } else body = { code: form.code.toUpperCase(), name: form.name }
  if (await submit(base + (item.value ? '/' + item.value.id : ''), body, item.value ? 'PUT' : 'POST', false)) {
    reset()
    await load(0)
  }
}

async function transition(entry: Entry, action: string) {
  if (await submit(path + kind.value + '/' + entry.id + '/' + action, { version: entry.version }, 'POST', false)) {
    reset()
    await load()
  }
}

onMounted(() => { reset(); void load() })
</script>

<template>
  <section class="panel stack">
    <h2>生产资料</h2>
    <div class="actions">
      <button v-for="tab in tabs" :key="tab" :aria-pressed="kind === tab" :disabled="pending" @click="choose(tab)">{{ labels[tab] }}</button>
    </div>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <p v-if="result" class="notice success" role="status">{{ result }}</p>
    <form class="member-form stack" @submit.prevent="save">
      <h3>{{ item ? '编辑' : '新建' }}{{ labels[kind] }}</h3>
      <fieldset :disabled="pending" class="form-fields">
        <CatalogSelect v-if="versioned" v-model="form.materialId" :factory-id="factoryId" path="/master/materials" label="适用成品"
          :disabled="!!item" required @update:model-value="form.steps.forEach(step => step.processSpecId = '')"
          @session-expired="emit('sessionExpired')" />
        <template v-else>
          <label>编码<input v-model.trim="form.code" required :readonly="!!item" maxlength="32"
            pattern="[A-Za-z0-9][A-Za-z0-9_.\-]{0,31}" title="以字母或数字开头，可用字母、数字、下划线、点和连字符"></label>
          <label>名称<input v-model.trim="form.name" required maxlength="100"></label>
        </template>
        <label v-if="kind === 'finalSpecs' || kind === 'processSpecs'">{{ kind === 'finalSpecs' ? '终检要求' : '过程检验要求' }}<textarea v-model.trim="form.criteria" required maxlength="2000"></textarea></label>
      </fieldset>
      <template v-if="kind === 'boms'">
        <fieldset v-for="(part, index) in form.components" :key="index" :disabled="pending" class="form-fields">
          <CatalogSelect v-model="part.materialId" :factory-id="factoryId" path="/master/materials" label="投入物料"
            :exclude-id="form.materialId" required @session-expired="emit('sessionExpired')" />
          <label>单位消耗<input v-model.trim="part.units" pattern="[1-9][0-9]{0,18}" required></label>
          <button v-if="form.components.length > 1" type="button" @click="form.components.splice(index, 1)">移除物料</button>
        </fieldset>
        <div><button type="button" :disabled="pending" @click="form.components.push({ materialId: '', units: '1' })">添加投入物料</button></div>
      </template>
      <template v-if="kind === 'routes'">
        <fieldset v-for="(step, index) in form.steps" :key="index" :disabled="pending" class="form-fields">
          <CatalogSelect v-model="step.operationId" :factory-id="factoryId" :path="path + 'operations'"
            :label="`第 ${index + 1} 道工序`" required @session-expired="emit('sessionExpired')" />
          <label>准备分钟<input v-model.number="step.setupMinutes" type="number" min="0" max="1440" required></label>
          <label>单位分钟<input v-model.number="step.unitMinutes" type="number" min="1" max="1440" required></label>
          <CatalogSelect v-if="form.materialId" v-model="step.processSpecId" :factory-id="factoryId" :path="path + 'processSpecs'"
            label="过程检验规格" empty-label="无需过程检验" :material-id="form.materialId" published @session-expired="emit('sessionExpired')" />
          <button v-if="form.steps.length > 1" type="button" @click="form.steps.splice(index, 1)">移除工序</button>
        </fieldset>
        <div><button type="button" :disabled="pending" @click="form.steps.push({ operationId: '', setupMinutes: 0, unitMinutes: 1, processSpecId: '' })">添加工序</button></div>
      </template>
      <template v-if="kind === 'devices'">
        <fieldset :disabled="pending" class="form-fields"><legend>设备能力</legend>
          <label class="actions"><input v-model="form.enabled" type="checkbox">启用设备</label>
          <div v-for="(capability, index) in form.capabilities" :key="index" class="stack">
            <CatalogSelect :model-value="capability" @update:model-value="value => form.capabilities[index] = value"
              :factory-id="factoryId" :path="path + 'operations'"
              :label="`设备工序 ${index + 1}`" required @session-expired="emit('sessionExpired')" />
            <button type="button" @click="form.capabilities.splice(index, 1)">移除设备工序</button>
          </div>
          <div><button type="button" @click="form.capabilities.push('')">添加设备工序</button></div>
        </fieldset>
        <fieldset v-for="(shift, index) in form.shifts" :disabled="pending" :key="index" class="form-fields">
          <label>星期<select v-model.number="shift.weekday">
            <option v-for="weekday in 7" :key="weekday" :value="weekday">{{ weekday }}</option>
          </select></label>
          <label>班次开始<input v-model="shift.start" type="time" required></label>
          <label>班次结束<input v-model="shift.end" type="time" required></label>
          <button v-if="form.shifts.length > 1" type="button" @click="form.shifts.splice(index, 1)">移除班次</button>
        </fieldset>
        <div><button type="button" :disabled="pending || form.shifts.length === 21"
          @click="form.shifts.push({ weekday: 1, start: '08:00', end: '17:00' })">添加班次</button></div>
      </template>
      <div class="actions">
        <button class="primary" :disabled="pending || loading">保存{{ labels[kind] }}</button>
        <button v-if="item" type="button" :disabled="pending" @click="reset()">取消编辑</button>
      </div>
    </form>
    <p v-if="loading" role="status">正在读取资料…</p>
    <div v-else class="table-scroll" tabindex="0" aria-label="生产资料">
      <table v-if="entries.length">
        <thead><tr><th>资料</th><th v-if="versioned || kind === 'devices'">状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="entry in entries.slice(0, 20)" :key="entry.id">
          <th scope="row">{{ versioned ? entry.materialCode + ' · 第 ' + entry.revision + ' 版' : entry.code + ' · ' + entry.name }}</th>
          <td v-if="versioned">{{ states[entry.state ?? ''] }}</td><td v-else-if="kind === 'devices'">{{ entry.enabled ? '启用' : '停用' }}</td>
          <td class="actions">
            <button v-if="entry.state === 'DRAFT' || kind === 'devices'" :disabled="pending" @click="edit(entry)">编辑</button>
            <button v-if="entry.state === 'DRAFT'" :disabled="pending" @click="transition(entry, 'publish')">发布</button>
            <button v-if="entry.state === 'PUBLISHED'" :disabled="pending" @click="transition(entry, 'disable')">停用</button>
          </td>
        </tr></tbody>
      </table>
      <p v-else>暂无{{ labels[kind] }}。</p>
    </div>
    <div v-if="page || entries.length > 20" class="actions"><button :disabled="!page || loading" @click="load(page - 1)">上一页</button>
      <button :disabled="entries.length <= 20 || loading" @click="load(page + 1)">下一页</button></div>
  </section>
</template>
