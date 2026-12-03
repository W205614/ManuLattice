<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiFailure, errorMessage, factoryPath, request, write } from './api'
import { roleLabels } from './types'
import type { Membership, Role } from './types'

const props = defineProps<{ factoryId: string; accountId: string }>()
const emit = defineEmits<{ sessionExpired: [] }>()
const members = ref<Membership[]>([])
const loading = ref(true)
const problem = ref('')
const notice = ref('')
const pageSize = 20
const page = ref(0)
const more = ref(false)
const mode = ref<'create' | 'link' | 'edit' | ''>('')
const target = ref<Membership | null>(null)
const username = ref('')
const password = ref('')
const roles = ref<Role[]>([])
const pending = ref(false)
const formError = ref('')
const endpoint = factoryPath(props.factoryId) + '/members'
const choices = computed(() => (Object.keys(roleLabels) as Role[])
  .filter(role => target.value?.subjectType === 'SUPPLIER' ? role === 'SUPPLIER' : role !== 'SUPPLIER'))
let currentRead: AbortController | undefined
let mounted = true

async function loadMembers(nextPage = page.value) {
  currentRead?.abort()
  const controller = new AbortController()
  currentRead = controller
  loading.value = true
  problem.value = ''
  try {
    const result = await request<Membership[]>(`${endpoint}?offset=${nextPage * pageSize}&size=${pageSize + 1}`,
      { signal: controller.signal })
    if (controller.signal.aborted) return
    members.value = result.slice(0, pageSize)
    more.value = result.length > pageSize
    page.value = nextPage
  } catch (failure) {
    if (controller.signal.aborted) return
    if (failure instanceof ApiFailure && failure.status === 401) emit('sessionExpired')
    problem.value = errorMessage(failure)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

function open(kind: 'create' | 'link' | 'edit', member: Membership | null = null) {
  mode.value = kind
  target.value = member
  username.value = member?.username ?? ''
  roles.value = [...(member?.roles ?? [])]
  password.value = ''
  formError.value = ''
  notice.value = ''
}

function close() {
  password.value = ''
  formError.value = ''
  mode.value = ''
}

async function submit(active = true) {
  if (pending.value) return
  pending.value = true
  formError.value = ''
  try {
    if (mode.value === 'edit' && target.value) {
      await write(endpoint + '/' + target.value.id, 'PUT', {
        version: target.value.version, active, roles: active ? roles.value : [],
      })
    } else if (mode.value === 'link') {
      await write(endpoint + '/link', 'POST', { username: username.value, roles: roles.value })
    } else {
      await write(endpoint, 'POST', {
        username: username.value, password: password.value, subjectType: 'INTERNAL', roles: roles.value,
      })
    }
    if (!mounted) return
    close()
    notice.value = active ? '授权已保存。' : '授权已撤销。'
    await loadMembers()
  } catch (failure) {
    if (!mounted) return
    if (failure instanceof ApiFailure && failure.status === 401) emit('sessionExpired')
    formError.value = errorMessage(failure, '提交结果未知。请刷新本厂成员列表查看授权状态。')
    if (failure instanceof ApiFailure && failure.code === 'MEMBERSHIP_VERSION_CONFLICT') {
      await loadMembers()
    }
  } finally {
    if (mounted) pending.value = false
  }
}

onMounted(() => loadMembers())
onBeforeUnmount(() => {
  mounted = false
  currentRead?.abort()
})
</script>

<template>
  <section class="panel">
    <div class="panel-heading">
      <h2>成员管理</h2>
      <div class="actions">
        <button :disabled="pending" @click="open('link')">添加已有账号</button>
        <button class="primary" :disabled="pending" @click="open('create')">创建本地账号</button>
      </div>
    </div>
    <p v-if="notice" class="notice success" role="status">{{ notice }}</p>
    <form v-if="mode" class="member-form stack" @submit.prevent="submit()">
      <h3>{{ mode === 'edit' ? `编辑授权 · ${username}` : mode === 'link' ? '添加已有账号' : '创建本地账号' }}</h3>
      <label v-if="mode !== 'edit'">成员用户名
        <input v-model.trim="username" required pattern="[a-z][a-z0-9_.\-]{2,63}" maxlength="64" :disabled="pending">
      </label>
      <label v-if="mode === 'create'">初始口令
        <input v-model="password" required type="password" autocomplete="new-password" minlength="12" maxlength="72"
          :disabled="pending" aria-describedby="password-hint">
      </label>
      <small v-if="mode === 'create'" id="password-hint">至少 12 个字符，UTF-8 编码后最多 72 字节。</small>
      <fieldset :disabled="pending">
        <legend>本厂角色</legend>
        <div class="role-choices">
          <label v-for="role in choices" :key="role"><input v-model="roles" type="checkbox" :value="role">{{ roleLabels[role] }}</label>
        </div>
      </fieldset>
      <p v-if="formError" class="notice error" role="alert">{{ formError }}</p>
      <div class="actions">
        <button class="primary" :disabled="pending || !roles.length">{{ pending ? '提交中…' : '保存授权' }}</button>
        <button v-if="target?.active" type="button" class="danger" :disabled="pending" @click="submit(false)">撤销授权</button>
        <button type="button" :disabled="pending" @click="close">取消编辑</button>
      </div>
    </form>
    <p v-if="loading" role="status">正在加载成员…</p>
    <div v-else-if="problem" class="stack">
      <p class="error" role="alert">{{ problem }}</p>
      <div><button @click="loadMembers()">重试</button></div>
    </div>
    <p v-else-if="!members.length">暂无成员。</p>
    <template v-else>
      <div class="table-scroll" tabindex="0" aria-label="工厂成员列表">
        <table>
          <thead><tr><th>账号</th><th>角色</th><th>授权状态</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="member in members" :key="member.id">
              <th scope="row">{{ member.username }}</th>
              <td>{{ member.roles.map(role => roleLabels[role]).join('、') || '—' }}</td>
              <td><span :class="member.active ? 'status active' : 'status'">{{ member.active ? '有效' : '已撤销' }}</span></td>
              <td><button v-if="member.id !== accountId" :disabled="pending" @click="open('edit', member)">编辑授权</button>
                <span v-else>当前账号</span></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="page > 0 || more" class="actions pagination">
        <button :disabled="page === 0" @click="loadMembers(page - 1)">上一页</button>
        <button :disabled="!more" @click="loadMembers(page + 1)">下一页</button>
      </div>
    </template>
  </section>
</template>
