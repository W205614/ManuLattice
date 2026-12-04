<script setup lang="ts">
import { computed, ref } from 'vue'
import { errorMessage, factoryPath, request } from '../api'
import { forgetRecovery, recoveryIntents, recoveryLabel, recoveryVersion } from './commandRecovery'
import type { ConfirmedRecovery, RecoveryIntent, RecoveryTarget } from './commandRecovery'

const props = defineProps<{ factoryId: string; accountId: string }>()
const emit = defineEmits<{ confirmed: [recovery: ConfirmedRecovery] }>()
const entries = computed(() => {
  void recoveryVersion.value
  try {
    return recoveryIntents(props.factoryId, props.accountId)
  } catch {
    return []
  }
})
type Receipt = { id: string; version: number }
type Recovery = { receipt: Receipt; target: RecoveryTarget } | { receipt: null; target: null }
const confirmed = ref<Receipt & ConfirmedRecovery>()
const pending = ref('')
const message = ref('')
const problem = ref('')

async function check(entry: RecoveryIntent) {
  pending.value = entry.key
  confirmed.value = undefined
  message.value = ''
  problem.value = ''
  try {
    const { receipt, target } = await request<Recovery>(
      factoryPath(props.factoryId) + '/command-receipts/' + entry.kind + '/' + entry.key,
    )
    if (receipt !== null) {
      const recovery = { ...target, kind: entry.kind }
      confirmed.value = { ...receipt, ...recovery }
      forgetRecovery(props.factoryId, props.accountId, entry)
      emit('confirmed', recovery)
    } else {
      message.value = '尚未查到回执。原操作可能仍在处理。重新填写同一表单内容提交时会沿用原回执编号。'
    }
  } catch (error) {
    problem.value = errorMessage(error, '无法查询回执，请联网后重试。')
  } finally {
    pending.value = ''
  }
}
</script>

<template>
  <section v-if="entries.length || confirmed" class="panel stack" aria-label="操作回执">
    <h2>操作回执</h2>
    <p v-if="confirmed" class="notice success" role="status">
      {{ recoveryLabel(confirmed.kind) }}已入账 · {{ confirmed.documentNumber }} · 回执 ID {{ confirmed.id }} · 版本 {{ confirmed.version }}
      <button type="button" @click="confirmed=undefined">关闭回执</button>
    </p>
    <p v-if="message" role="status">{{ message }}</p>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p>
    <ul v-if="entries.length" class="module-list">
      <li v-for="entry in entries" :key="entry.key" class="actions">
        <span>{{ recoveryLabel(entry.kind) }}<template v-if="entry.documentNumber"> · {{ entry.documentNumber }}</template>
          · {{ new Date(entry.createdAt).toLocaleString('zh-CN') }}</span>
        <button type="button" :disabled="!!pending" :aria-label="`查询${recoveryLabel(entry.kind)}回执`" @click="check(entry)">
          {{ pending === entry.key ? '正在查询' : '查询回执' }}
        </button>
      </li>
    </ul>
  </section>
</template>
