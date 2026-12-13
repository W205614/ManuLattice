<script setup lang="ts">
import { computed,ref,watch } from 'vue'
import { useRoute } from 'vue-router'
import { states,useOperations } from '../operations/useOperations'

const props=defineProps<{factoryId:string;canDisposition:boolean;canInvestigate:boolean}>()
const emit=defineEmits<{sessionExpired:[]}>()
const route=useRoute()
const {read,loading,problem}=useOperations(props.factoryId,()=>emit('sessionExpired'))
const labels:Record<string,string>={lot:'批次',receipt:'收货',shipment:'发货',execution:'执行批',purchase:'采购订单',shipmentLine:'发货明细'}
interface Trace {
  kind:string;id:string;number:string;targets:string[];state?:string;quantity?:string;relatedId?:string;unit?:string;sourceQuantity?:string;
  steps?:{position:number;operationCode:string;deviceCode?:string;state:string;good:string;bad:string}[];
  inputs?:{lotId:string;number:string;quantity:string;materialCode:string;unit:string}[]
}
const kinds=['lot','receipt','shipment','execution']
const uuid=/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i
const type=ref('lot')
const reference=ref('')
const forward=ref(true)
const page=ref(0)
const submitted=ref<{type:string;reference:string;forward:boolean}>()
const result=ref<{targetId:string;targetNumber:string;nodes:Trace[];hasMore:boolean}>()
const current=computed(()=>submitted.value?.type===type.value && submitted.value.reference===reference.value && submitted.value.forward===forward.value)

// 分叉和汇合处另起一段，保留每条真实关系，不展开所有路径组合。
const chains = computed(() => {
  const nodes = result.value?.nodes ?? []
  const byKey = new Map(nodes.map(node => [node.kind + ':' + node.id, node]))
  const incoming = new Map<string, number>()
  for (const node of nodes) {
    for (const key of node.targets) incoming.set(key, (incoming.get(key) ?? 0) + 1)
  }
  const segments: Trace[][] = []
  for (const [key, node] of byKey) {
    if (incoming.get(key) === 1 && node.targets.length === 1) continue
    for (const next of node.targets) {
      let currentKey = next
      const segment = [node]
      while (true) {
        const currentNode = byKey.get(currentKey)!
        segment.push(currentNode)
        if (incoming.get(currentKey) !== 1 || currentNode.targets.length !== 1) break
        currentKey = currentNode.targets[0]!
      }
      segments.push(segment)
    }
  }
  return segments.sort((a, b) => Number(b[0]?.id === result.value?.targetId) - Number(a[0]?.id === result.value?.targetId))
})

function reveal(node: Trace) {
  const details = document.getElementById('trace-' + node.kind + node.id) as HTMLDetailsElement
  details.open = true
  details.querySelector('summary')?.focus()
  details.scrollIntoView({ block: 'center', inline: 'nearest' })
}

async function load(next=0) {
  const target=reference.value
  submitted.value={type:type.value,reference:target,forward:forward.value}
  result.value=undefined
  const query=new URLSearchParams({size:'20',forward:String(forward.value),offset:String(next*20)})
  const base='/trace/'+type.value
  const idPath=uuid.test(target) ? '/'+target : ''
  if(!idPath)query.set('number',target)
  const response=await read(get=>get<NonNullable<typeof result.value>>(base+idPath+'?'+query))
  if(response){ result.value=response; page.value=next }
}

function follow(kind:string,target:string) {
  type.value=kind;reference.value=target;void load()
}
watch(()=>[route.query.type,route.query.id,route.query.number,route.query.forward],()=>{
  type.value=kinds.includes(String(route.query.type))?String(route.query.type):'lot'
  reference.value=String(route.query.number ?? route.query.id ?? '')
  forward.value=route.query.forward!=='false'
  submitted.value=undefined
  result.value=undefined
  if(reference.value)void load()
},{immediate:true})
</script>

<template>
  <section class="panel stack">
    <header class="trace-heading">
      <h2>批次追溯</h2>
      <p>正查领料、生产和发货去向，或从交付记录反查设备、实耗与来料。</p>
    </header>
    <form class="form-fields trace-form" @submit.prevent="load()">
      <label>追溯对象<select v-model="type"><option v-for="kind in kinds" :key="kind" :value="kind">{{ labels[kind] }}</option></select></label>
      <label>单号、批号或对象 ID<input v-model.trim="reference" required maxlength="100" autocomplete="off" placeholder="输入或扫描编号"></label>
      <label>追溯方向<select v-model="forward"><option :value="true">正查下游</option><option :value="false">反查来源</option></select></label>
      <button class="primary" :disabled="loading">查询追溯</button>
    </form>
    <p v-if="current && problem" role="alert" class="notice error">{{ problem }}</p>
    <p v-if="loading" role="status">正在查询追溯…</p>
    <template v-if="current && result">
    <h3>{{ labels[type] }} {{ result.targetNumber }} · {{ forward ? '正查下游' : '反查来源' }}</h3>
    <p v-if="page || result.hasMore" class="notice">第 {{ page + 1 }} 页，仅连接本页可见的对象。跨页关系可从明细重新追溯。</p>
    <div v-if="chains.length" class="trace-flow" role="group" aria-label="本页追溯关系">
      <p>本页追溯关系 <span>选择节点可查看明细</span></p>
      <ol v-for="(segment, i) in chains" :key="i">
        <li v-for="node in segment" :key="node.kind + node.id">
          <button :class="{ origin: node.kind === type && node.id === result.targetId }"
            :aria-controls="'trace-' + node.kind + node.id" @click="reveal(node)">
            <span>{{ labels[node.kind] }}</span>
            <strong>{{ node.number }}</strong>
            <small v-if="node.kind === 'shipmentLine'">{{ node.quantity }} {{ node.unit }}</small>
            <small v-else-if="node.state">{{ states[node.state] }}</small>
          </button>
        </li>
      </ol>
    </div>
    <p v-if="result.nodes.length && forward">混用原料时，任何一项投入可能影响整个相关成品批。发货数量按发货明细列示。</p>
    <div v-if="result.nodes.length" class="table-scroll trace-table" tabindex="0" aria-label="追溯结果">
      <table><thead><tr><th>对象</th><th>单号</th><th>状态</th><th>数量</th><th>关系与来源</th></tr></thead>
        <tbody><tr v-for="node in result.nodes" :key="node.kind+node.id">
          <th scope="row">{{ labels[node.kind] }}</th><td>{{ node.number }}</td><td>{{ node.state?states[node.state]:'—' }}</td>
          <td><template v-if="node.kind==='lot'">在库 </template>{{ node.quantity??'—' }} {{ node.unit??'' }}</td>
          <td><details :id="'trace-' + node.kind + node.id"><summary>查看追溯记录</summary>
            <p>对象 ID {{ node.id }}</p>
            <p v-if="node.sourceQuantity">来源收货行数量 {{ node.sourceQuantity }} {{ node.unit }}</p>
            <div class="actions">
            <button v-if="kinds.includes(node.kind)" @click="follow(node.kind,node.number)">以此对象追溯</button>
            <RouterLink v-if="canDisposition && node.kind==='lot' && ['RELEASED','ISOLATED','REWORK_HELD'].includes(node.state??'')"
              :to="{name:'factory',params:{factoryId,section:'lot-quality'},query:{lot:node.id}}">查看{{ node.number }}处置</RouterLink>
            <RouterLink v-if="canDisposition && node.kind==='lot'"
              :to="{name:'factory',params:{factoryId,section:'recalls'},query:{source:node.id}}">召回{{ node.number }}</RouterLink>
            <RouterLink v-if="canInvestigate && node.kind === 'lot'"
              :to="{name:'factory',params:{factoryId,section:'investigations'},query:{scenario:'QUALITY',target:node.id}}">调查{{ node.number }}影响</RouterLink>
            </div>
            <ul v-if="node.inputs?.length"><li v-for="input in node.inputs" :key="input.lotId">{{ input.number }} · {{ input.materialCode }} · 实耗 {{ input.quantity }} {{ input.unit }}</li></ul>
            <ul v-if="node.steps?.length"><li v-for="step in node.steps" :key="step.position">
              {{ step.operationCode }} · {{ step.deviceCode??'待开工' }} · {{ states[step.state] }} · 好品 {{ step.good }} · 废品 {{ step.bad }}
            </li></ul>
          </details></td>
        </tr></tbody></table>
    </div>
    <p v-else>当前页暂无追溯结果。</p>
    <div v-if="page || result.hasMore" class="actions"><button :disabled="!page || loading" @click="load(page-1)">上一页</button>
      <button :disabled="!result.hasMore || loading" @click="load(page+1)">继续查询</button></div>
    </template>
  </section>
</template>

<style scoped>
.trace-form { align-items: end; }
.trace-form :is(button, select) { min-height: 2.75rem; }
.trace-heading { display: flex; flex-wrap: wrap; align-items: baseline; gap: .4rem 1rem; }
.trace-heading p, .trace-flow p span { color: var(--muted); font-size: .88rem; font-weight: normal; }
.trace-flow { background: #f2f7f4; border: 1px solid var(--line); border-radius: .55rem; padding: .9rem 1rem; }
.trace-flow p { display: flex; align-items: baseline; flex-wrap: wrap; gap: .25rem 1rem; font-weight: 600; }
.trace-flow ol {
  display: flex; align-items: stretch; list-style: none; overflow-x: auto;
  padding: .35rem; margin: .4rem -.35rem -.15rem;
}
.trace-flow li { display: flex; align-items: stretch; }
.trace-flow li + li::before { content: "→"; align-self: center; padding: 0 .45rem; color: var(--muted); }
.trace-flow button {
  min-width: 6.3rem; padding: .55rem .8rem; text-align: left; display: grid; gap: .14rem;
  align-content: start; font-size: .88rem; white-space: nowrap; color: var(--green); border-color: #c7dad1;
}
.trace-flow strong { font-size: 1rem; }
.trace-flow small { font-size: .8rem; }
.trace-flow button.origin { background: var(--green); color: white; border-color: var(--green); }
.trace-flow button.origin:hover { background: #173b35; }
.trace-flow button.origin small { color: #e0f6ed; }
.trace-table summary { color: var(--green); }
.trace-table tr:has(details[open]) { background: #f7fbf9; }
.trace-table details p { margin: .5rem 0; font-size: .82rem; color: var(--muted); }
.trace-table ul { padding-left: 1rem; line-height: 1.85; }
.trace-table th, .trace-table td { white-space: nowrap; }
.trace-table td:last-child { min-width: 10rem; white-space: normal; }
@media (max-width: 680px) {
  .trace-flow { padding: .7rem; }
  .trace-form { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .trace-form label:nth-child(2) { order: 1; grid-column: 1 / -1; }
  .trace-form button { order: 2; grid-column: 1 / -1; }
  .trace-table td:last-child { min-width: 15rem; }
}
</style>
