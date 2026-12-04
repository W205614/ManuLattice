import { ref } from 'vue'

const routes = [
  { kind: 'receiving', label: '收货', path: /^\/purchase-orders\/[^/]+\/receipts$/ },
  { kind: 'issue', label: '领料', path: /^\/executions\/[^/]+\/reservations\/[^/]+\/issue$/ },
  { kind: 'report', label: '报工', path: /^\/production-steps\/[^/]+\/report$/ },
  { kind: 'shipment', label: '发货', path: /^\/sales-lines\/[^/]+\/shipments$/ },
] as const

type Kind = typeof routes[number]['kind']
export interface RecoveryIntent { key: string; fingerprint: string; kind: Kind; createdAt: string; documentNumber?: string }
export interface RecoveryTarget { documentId: string; documentNumber: string; subjectId: string }
export interface ConfirmedRecovery extends RecoveryTarget { kind: Kind }

export const recoveryVersion = ref(0)
const prefix = 'manulattice.receipt.'
window.addEventListener('storage', event => {
  if (!event.key || event.key.startsWith(prefix)) recoveryVersion.value++
})

function storageScope(factory: string, actor: string) {
  return prefix + factory + '.' + actor + '.'
}

export function recoveryLabel(kind: Kind) {
  return routes.find(route => route.kind === kind)?.label
}

export function recoveryIntents(factory: string, actor: string): RecoveryIntent[] {
  const entries: RecoveryIntent[] = []
  const scope = storageScope(factory, actor)
  for (let index = 0; index < localStorage.length; index++) {
    const key = localStorage.key(index)
    if (!key?.startsWith(scope)) continue
    const entry = localStorage.getItem(key)
    if (entry) entries.push(JSON.parse(entry))
  }
  return entries.sort((a,b) => a.createdAt.localeCompare(b.createdAt))
}

export async function prepareRecovery(factory: string, actor: string, path: string, intent: string, documentNumber?: string) {
  const route = routes.find(entry => entry.path.test(path))
  if (!route) return undefined
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(intent))
  const fingerprint = [...new Uint8Array(digest)].map(byte => byte.toString(16).padStart(2, '0')).join('')
  const slot = storageScope(factory,actor) + fingerprint
  const existing = localStorage.getItem(slot)
  if (existing) return { entry: JSON.parse(existing) as RecoveryIntent, reused: true }
  const entry = { key: crypto.randomUUID(), fingerprint, kind: route.kind, createdAt: new Date().toISOString(), documentNumber }
  localStorage.setItem(slot, JSON.stringify(entry))
  recoveryVersion.value++
  return { entry, reused: false }
}

export function forgetRecovery(factory: string, actor: string, entry: RecoveryIntent) {
  const slot = storageScope(factory,actor) + entry.fingerprint
  const stored = localStorage.getItem(slot)
  if (stored && (JSON.parse(stored) as RecoveryIntent).key === entry.key) {
    localStorage.removeItem(slot)
    recoveryVersion.value++
  }
}
