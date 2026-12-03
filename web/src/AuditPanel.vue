<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiFailure, errorMessage, factoryPath, request } from './api'
import type { AuditEvent } from './types'

const props = defineProps<{ factoryId: string; timeZone: string }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const items = ref<AuditEvent[]>([])
const loading = ref(true)
const problem = ref('')
const page = ref(0)
const more = ref(false)
const pageSize = 20
const dateTime = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'medium', timeZone: props.timeZone })
const actions: Record<string, string> = {
  FACTORY_INITIALIZED: '初始化工厂',
  MEMBER_CREATED: '创建成员',
  MEMBER_LINKED: '添加已有账号',
  MEMBER_ROLES_CHANGED: '更新授权',
  MEMBER_REVOKED: '撤销授权',
}
let read: AbortController | undefined

async function load(index = page.value) {
  read?.abort()
  const controller = new AbortController()
  read = controller
  loading.value = true
  problem.value = ''
  try {
    const data = await request<AuditEvent[]>(
      `${factoryPath(props.factoryId)}/audit?offset=${index * pageSize}&size=${pageSize + 1}`,
      { signal: controller.signal },
    )
    if (controller.signal.aborted) return
    items.value = data.slice(0, pageSize)
    more.value = data.length > pageSize
    page.value = index
  } catch (failure) {
    if (controller.signal.aborted) return
    if (failure instanceof ApiFailure && failure.status === 401) emit('sessionExpired')
    problem.value = errorMessage(failure)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

onMounted(() => load())
onBeforeUnmount(() => read?.abort())
</script>

<template>
  <section class="panel">
    <h2>授权审计</h2>
    <p v-if="loading" role="status">正在加载审计记录…</p>
    <div v-else-if="problem" class="stack">
      <p role="alert" class="error">{{ problem }}</p>
      <div><button @click="load()">重试</button></div>
    </div>
    <p v-else-if="!items.length">暂无审计记录。</p>
    <template v-else>
      <div class="table-scroll" tabindex="0" aria-label="授权审计列表">
        <table>
          <thead><tr><th>时间</th><th>账号</th><th>动作</th><th>对象与请求</th></tr></thead>
          <tbody>
            <tr v-for="event in items" :key="event.id">
              <td>{{ dateTime.format(new Date(event.occurredAt)) }}</td>
              <td>{{ event.actorUsername }}</td>
              <td>{{ actions[event.action] ?? event.action }}</td>
              <td><details>
                <summary>查看详情</summary>
                <dl class="audit-details">
                  <dt>对象</dt><dd>{{ event.objectId }}</dd>
                  <dt>版本</dt><dd>{{ event.objectVersion }}</dd>
                  <dt>请求 ID</dt><dd>{{ event.requestId }}</dd>
                  <dt>变更记录</dt><dd>{{ event.summary }}</dd>
                </dl>
              </details></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="page > 0 || more" class="actions pagination">
        <button :disabled="page === 0" @click="load(page - 1)">上一页</button>
        <button :disabled="!more" @click="load(page + 1)">下一页</button>
      </div>
    </template>
  </section>
</template>
