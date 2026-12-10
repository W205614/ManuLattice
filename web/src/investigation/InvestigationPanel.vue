<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ApiFailure, errorMessage, factoryPath, write } from '../api'
import type { Action } from '../types'

const props = defineProps<{ factoryId: string; actions: Action[] }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const route = useRoute()
const scenarios = { QUALITY: '质量异常调查', DELIVERY: '交期风险解释' }
type Scenario = keyof typeof scenarios
const can = computed(() => (Object.keys(scenarios) as Scenario[]).filter(kind =>
  props.actions.includes(kind === 'QUALITY' ? 'QUALITY_INVESTIGATION' : 'DELIVERY_INVESTIGATION')))
const scenario = ref<Scenario>(can.value.find(kind => kind === route.query.scenario) ?? can.value[0] ?? 'QUALITY')
const id = ref(typeof route.query.target === 'string' ? route.query.target : '')
type Status = 'COMPLETED' | 'STALE' | 'UNAVAILABLE' | 'BUSY' | 'TIMEOUT' | 'INVALID_MODEL' | 'INSUFFICIENT_EVIDENCE'
interface Source { sourceId: string; version: string; excerpt: string; path: string }
interface Note { text: string; references: { sourceId: string; excerpt: string }[] }
interface Result { investigationId: string; scenario: Scenario; status: Status; capturedAt: string; truncated: boolean;
  facts: { id: string; text: string; sourceIds: string[] }[]; questions: Note[]; suggestions: Note[]; sources: Source[];
  usage: { inputTokens: number; cachedInputTokens: number | null; outputTokens: number } | null
  model: string | null; elapsedMs: number; usageState: 'MEASURED' | 'NOT_CALLED' | 'UNKNOWN' }
const messages: Partial<Record<Status, string>> = {
  STALE: '调查期间证据发生变化，请刷新业务记录后重新调查。',
  UNAVAILABLE: '调查服务当前不可用。仍可在工作台查阅记录和办理业务。',
  BUSY: '当前有两项调查正在运行，请稍后发起。',
  TIMEOUT: '调查超时。仍可在工作台查看该对象。',
  INVALID_MODEL: '调查结果的事实或引用校验未通过。',
  INSUFFICIENT_EVIDENCE: '当前授权范围内的证据不足。',
}
const result = ref<Result>()
const problem = ref('')
const loading = ref(false)
const selected = computed(() => new Map(result.value?.sources.map((source, index) => [source.sourceId, index + 1])))

async function investigate() {
  loading.value = true
  problem.value = ''
  result.value = undefined
  try {
    result.value = await write<Result>(factoryPath(props.factoryId) + '/investigations', 'POST',
      { scenario: scenario.value, targetId: id.value })
  } catch (error) {
    if (error instanceof ApiFailure && error.status === 401) emit('sessionExpired')
    problem.value = errorMessage(error)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <section class="panel stack">
    <h2>调查助手</h2>
    <form class="form-fields" @submit.prevent="investigate">
      <label>场景<select v-model="scenario"><option v-for="kind in can" :key="kind" :value="kind">{{ scenarios[kind] }}</option></select></label>
      <label>{{ scenario === 'QUALITY' ? '批次 ID' : '订单行 ID' }}<input v-model.trim="id" required maxlength="36"></label>
      <button type="submit" :disabled="loading">发起调查</button>
    </form>
    <p v-if="loading" role="status">正在整理证据和核对引用…</p>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <template v-if="result">
      <p>调查时间 <time :datetime="result.capturedAt">{{ new Date(result.capturedAt).toLocaleString('zh-CN') }}</time></p>
      <p v-if="result.truncated" class="notice">部分证据超过本次调查上限。请打开业务记录复核完整范围。</p>
      <p v-if="messages[result.status]" class="notice" role="status">{{ messages[result.status] }}</p>
      <template v-if="result.status === 'COMPLETED'">
        <h3>已确认事实</h3>
        <ul><li v-for="fact in result.facts" :key="fact.id">{{ fact.text }}
          <a v-for="sourceId in fact.sourceIds" :key="sourceId" :href="'#investigation-source-' + selected.get(sourceId)">[{{ selected.get(sourceId) }}]</a>
        </li></ul>
        <template v-for="[title, entries] in [['待核实', result.questions], ['人工下一步', result.suggestions]] as [string, Note[]][]" :key="title">
          <template v-if="entries.length">
            <h3>{{ title }}</h3>
            <ul><li v-for="item in entries" :key="item.text">{{ item.text }}
              <a v-for="ref in item.references" :key="ref.sourceId + ref.excerpt"
                :href="'#investigation-source-' + selected.get(ref.sourceId)">[{{ selected.get(ref.sourceId) }}]</a>
            </li></ul>
          </template>
        </template>
        <h3>引用与版本</h3>
        <ol><li v-for="(source, index) in result.sources" :id="'investigation-source-' + (index + 1)" :key="source.sourceId">
          {{ source.excerpt }}
          <p>版本 {{ source.version }} · <a :href="'/api/v1' + factoryPath(factoryId) + source.path" target="_blank" rel="noopener">查看授权业务记录</a></p>
        </li></ol>
      </template>
    </template>
  </section>
</template>
