<script setup lang="ts">
import { ref } from 'vue'
import { errorMessage, openSession } from './api'

const emit = defineEmits<{ signedIn: [] }>()
const username = ref('')
const password = ref('')
const pending = ref(false)
const error = ref('')

async function submit() {
  pending.value = true
  error.value = ''
  try {
    await openSession(username.value, password.value)
    emit('signedIn')
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    password.value = ''
    pending.value = false
  }
}
</script>

<template>
  <main class="login-layout">
    <div class="login-visual">
      <svg viewBox="0 0 240 240" aria-hidden="true" fill="none">
        <defs>
          <pattern id="lattice" width="24" height="24" patternUnits="userSpaceOnUse">
            <path d="M0 0H24V24" stroke="currentColor" stroke-width="1"/>
          </pattern>
        </defs>
        <path d="M24 48h192v144H24z" fill="url(#lattice)" />
        <path d="M48 168v-48h48V72h48v48h48v48H48Z" fill="#193e33" stroke="#b7d9b4" stroke-width="2"/>
        <path d="M72 144h24m24 0h24m24 0h24M120 96h24" stroke="#b7d9b4" stroke-width="2"/>
      </svg>
      <span>工厂运营平台</span>
    </div>
    <section class="login-card" aria-labelledby="login-heading">
      <p class="eyebrow">ManuLattice</p>
      <h1 id="login-heading">登录工作台</h1>
      <form class="stack" @submit.prevent="submit">
        <label>用户名<input v-model.trim="username" required autocomplete="username" maxlength="64"></label>
        <label>口令<input v-model="password" type="password" required autocomplete="current-password" maxlength="72"></label>
        <p v-if="error" class="notice error" role="alert">{{ error }}</p>
        <button class="primary" :disabled="pending">{{ pending ? '登录中…' : '登录' }}</button>
      </form>
    </section>
  </main>
</template>
