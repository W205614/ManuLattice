<script setup lang="ts">
defineProps<{ section: string }>()
const paths: Record<string, string> = {
  home: 'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
  members: 'M13 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0M2 20a7 6 0 0 1 14 0M16 5a3 3 0 0 1 0 6M18 14q4 1 4 6',
  audit: 'M5 21V3h14v7M9 8h5M9 12h2M5 21h6M14 16l3 3 5-6',
  master: 'M3 4h8l2 3h8v13H3zM8 12h8m-8 4h5',
  purchase: 'M5 3h10l4 4v14H5zM14 3v5h5M9 14h6m-3-3v6',
  orders: 'M2 4h3l3 12h11l3-9H6M11 20a1 1 0 1 0-2 0 1 1 0 1 0 2 0m8 0a1 1 0 1 0-2 0 1 1 0 1 0 2 0',
  inventory: 'M3 7l9-5 9 5v10l-9 5-9-5zM3 7l9 5 9-5m-9 5v10M8 5l9 5',
  'production-setup': 'M3 6h6m4 0h8M3 12h11m4 0h3M3 18h4m4 0h10M9 4h4v4H9zM14 10h4v4h-4zM7 16h4v4H7z',
  sales: 'M5 5h14v16H5zM9 3h6v4H9zM9 12h6m-6 4h4',
  production: 'M3 21V4h4v8l7-4v4l7-4v13zM7 17h1m3 0h1m3 0h1',
  iqc: 'M3 14v6h18v-6M12 3v12m-5-5 5 5 5-5',
  fqc: 'M12 2l9 4v6q-1 7-9 10-8-3-9-10V6zM8 12l3 3 5-6',
  trace: 'M3 3h6v6H3zM15 15h6v6h-6zM9 6h9v5m-3-3 3 3 3-3M15 18H6v-5m-3 3 3-3 3 3',
  quality: 'M17 10a7 7 0 1 0-14 0 7 7 0 1 0 14 0m-2 5 6 6M7 10l2 2 4-4',
  'lot-quality': 'M3 4h18v16H3zM8 9v6m8-6v6',
  recalls: 'M4 4v6h6M4 10a9 9 0 1 1 2 9M13 9v4m0 3v.1',
  corrections: 'M4 4h11v5M4 4v16h6m-2-11h3m-3 4h2m3 4 7-7 2 2-7 7-3 1z',
  maintenance: 'M20 4l-5 5 2 2 5-5a7 7 0 0 1-9 9l-7 7-4-4 7-7A7 7 0 0 1 20 4z',
  reports: 'M3 3v18h18M8 16v-5m5 5V5m5 11V8',
  investigations: 'M10 4q1 8 8 9-7 1-8 9-1-8-8-9 7-1 8-9zM19 2v6m-3-3h6',
}
</script>

<template>
  <svg class="module-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"
    stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
    <path :d="paths[section]" />
  </svg>
</template>
