<script setup lang="ts">
import { ref } from 'vue'
import brand from './brand.svg?no-inline'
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
      <h2>多工厂离散制造运营平台</h2>
      <p>从采购到交付，跨岗位协同处理订单。<br>按批次追溯生产记录，用 AI 调查质量异常与交期风险。</p>
      <svg viewBox="0 0 500 260" aria-hidden="true" stroke="#a4decb" stroke-width="1.6" stroke-linejoin="round" fill="none">
        <defs>
          <g id="crate">
            <path d="M0 0 24-12 48 0 24 12Z" fill="#508777"/>
            <path d="M0 0v26l24 12 24-12V0L24 12Z" fill="#205448"/>
            <path d="M24 12v26M12-6l24 12v10"/>
          </g>
          <g id="plant">
            <path d="M104-14-8-70l52-40 112 56ZM52 12-60-44l52-40 112 56ZM0 38-112-18l52-40L52-2Z" fill="#508777"/>
            <path d="M0 38l52-40v14l52-40v14l52-40v101L0 125Z" fill="#12483f"/>
            <path d="M0 38l-112-56v87L0 125Z" fill="#1c574c"/>
            <path d="M12 43l28-14v17L12 60ZM64 17 92 3v17L64 34ZM116-9l28-14v17L116 8Z" fill="#87cdb7"/>
            <path d="M12 82l28-14v37M64 56l28-14v37m24-49 28-14v37M-96 4l80 40v14l-80-40Z"/>
            <path d="M-88 81V36l62 31v45M-88 48l62 31M-88 60l62 31M-88 72l62 31"/>
          </g>
        </defs>
        <path d="m12 146 244-122 232 116-244 122Z" stroke-dasharray="5 6" opacity=".5"/>
        <use href="#plant" x="228" y="118"/>
        <use href="#crate" x="65" y="139"/><use href="#crate" x="119" y="166"/>
        <path d="m253 233 148-74 34 17M53 123l47-24 15 7" stroke="#cde693"/>
        <circle cx="253" cy="233" r="4" fill="#cde693"/><circle cx="53" cy="123" r="4" fill="#cde693"/>
        <use href="#crate" x="413" y="132"/>
      </svg>
    </div>
    <section class="login-card" aria-labelledby="login-heading">
      <div class="wordmark"><img :src="brand" width="38" height="38" alt="">ManuLattice</div>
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
