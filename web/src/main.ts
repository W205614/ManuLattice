import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import LoginForm from './LoginForm.vue'
import Workspace from './Workspace.vue'
import './style.css'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', name: 'home', component: LoginForm },
    { path: '/factories/:factoryId/:section(members|audit|master|purchase|orders|iqc|inventory|production-setup|sales|production|fqc|trace|quality|lot-quality|corrections|maintenance|reports|investigations|recalls|work-queue)?',
      name: 'factory', component: Workspace },
    { path: '/:rest(.*)', redirect: '/' },
  ],
})

createApp(App).use(router).mount('#app')
