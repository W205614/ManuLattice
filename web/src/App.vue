<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiFailure, closeSession, errorMessage, request } from './api'
import LoginForm from './LoginForm.vue'
import Workspace from './Workspace.vue'
import brand from './brand.svg?no-inline'
import type { Session } from './types'

const route = useRoute()
const router = useRouter()
const session = ref<Session | null>(null)
const loading = ref(true)
const signingOut = ref(false)
const problem = ref('')
const factoryId = computed(() => typeof route.params.factoryId === 'string' ? route.params.factoryId : '')
const section = computed(() => typeof route.params.section === 'string' ? route.params.section : '')

function selectFactory(id: string) {
  return router.push({ name: 'factory', params: { factoryId: id } })
}

async function loadSession() {
  loading.value = true
  problem.value = ''
  try {
    session.value = await request<Session>('/session/me')
    const first = session.value.factories[0]
    if (!factoryId.value && first) {
      await router.replace({ name: 'factory', params: { factoryId: first.factory.id } })
    }
  } catch (failure) {
    if (failure instanceof ApiFailure && failure.status === 401) {
      session.value = null
    } else {
      problem.value = errorMessage(failure)
    }
  } finally {
    loading.value = false
  }
}

async function signOut() {
  signingOut.value = true
  problem.value = ''
  try {
    await closeSession()
    session.value = null
    await router.replace('/')
  } catch (failure) {
    await loadSession()
    if (session.value) problem.value = errorMessage(failure)
  } finally {
    signingOut.value = false
  }
}

onMounted(async () => {
  await router.isReady()
  await loadSession()
})
</script>

<template>
  <main v-if="loading" class="center-state" aria-live="polite">正在加载账号…</main>
  <main v-else-if="!session && problem" class="center-state">
    <p class="error" role="alert">{{ problem }}</p>
    <button @click="loadSession">重试</button>
  </main>
  <LoginForm v-else-if="!session" @signed-in="loadSession" />
  <template v-else>
    <a v-if="factoryId" class="skip-nav" href="#business">跳至业务内容</a>
    <header class="app-header">
      <span id="menu-toggle"></span>
      <RouterLink class="wordmark" :to="factoryId ? { name: 'factory', params: { factoryId, section: '' } } : '/'">
        <img :src="brand" width="34" height="34" alt="">ManuLattice
      </RouterLink>
      <span class="header-divider"></span>
      <label v-if="session.factories.length" class="factory-picker">
        <span>当前工厂</span>
        <select aria-label="切换工厂" :value="factoryId" @change="selectFactory(($event.target as HTMLSelectElement).value)">
          <option v-if="!session.factories.some(item => item.factory.id === factoryId)" value="" disabled>选择工厂</option>
          <option v-for="item in session.factories" :key="item.factory.id" :value="item.factory.id">{{ item.factory.name }}</option>
        </select>
      </label>
      <div class="account">
        <span :title="session.username">{{ session.username }}</span>
        <button aria-label="退出登录" title="退出登录" :disabled="signingOut" @click="signOut">
          <svg width="18" height="18" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.8" fill="none" aria-hidden="true">
            <path d="M11 4H4v16h7m-2-8h12m-5-5 5 5-5 5"/>
          </svg><span>退出登录</span>
        </button>
      </div>
    </header>
    <p v-if="problem" class="notice error app-message" role="alert">{{ problem }}</p>
    <Workspace v-if="factoryId" :key="factoryId" :factory-id="factoryId" :section="section"
      :account-id="session.id" @refresh-session="loadSession" />
    <main v-else class="center-state">
      <h1>工厂工作台</h1>
      <p>{{ session.factories.length ? '请选择工厂。' : '当前账号暂无工厂授权。' }}</p>
      <button @click="loadSession">刷新工厂列表</button>
    </main>
  </template>
</template>
