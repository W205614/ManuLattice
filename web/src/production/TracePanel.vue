<script setup lang="ts">
import { computed,ref,watch } from 'vue'
import { useRoute } from 'vue-router'
import { states,useOperations } from '../operations/useOperations'

const props=defineProps<{factoryId:string;canDisposition:boolean}>()
const emit=defineEmits<{sessionExpired:[]}>()
const route=useRoute()
const {read,loading,problem}=useOperations(props.factoryId,()=>emit('sessionExpired'))
const labels:Record<string,string>={lot:'批次',receipt:'收货',shipment:'发货',execution:'执行批',purchase:'采购订单',shipmentLine:'发货明细'}
interface Trace {
  kind:string;id:string;number:string;state?:string;quantity?:string;relatedId?:string;unit?:string;sourceQuantity?:string;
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
const result=ref<{targetNumber:string;nodes:Trace[];hasMore:boolean}>()
const current=computed(()=>submitted.value?.type===type.value && submitted.value.reference===reference.value && submitted.value.forward===forward.value)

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
    <h2>批次追溯</h2>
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
    <p v-if="result.nodes.length && forward">混用原料时，任何一项投入可能影响整个相关成品批。发货数量按发货明细列示。</p>
    <div v-if="result.nodes.length" class="table-scroll" tabindex="0" aria-label="追溯结果">
      <table><thead><tr><th>对象</th><th>单号</th><th>状态</th><th>数量</th><th>关系与来源</th></tr></thead>
        <tbody><tr v-for="node in result.nodes" :key="node.kind+node.id">
          <th scope="row">{{ labels[node.kind] }}</th><td>{{ node.number }}</td><td>{{ node.state?states[node.state]:'—' }}</td>
          <td><template v-if="node.kind==='lot'">在库 </template>{{ node.quantity??'—' }} {{ node.unit??'' }}</td>
          <td><details><summary>查看追溯记录</summary>
            <p>对象 ID {{ node.id }}</p>
            <p v-if="node.sourceQuantity">来源收货行数量 {{ node.sourceQuantity }} {{ node.unit }}</p>
            <button v-if="kinds.includes(node.kind)" @click="follow(node.kind,node.number)">以此对象追溯</button>
            <RouterLink v-if="canDisposition && node.kind==='lot' && ['RELEASED','ISOLATED','REWORK_HELD'].includes(node.state??'')"
              :to="{name:'factory',params:{factoryId,section:'lot-quality'},query:{lot:node.id}}">查看{{ node.number }}处置</RouterLink>
            <RouterLink v-if="canDisposition && node.kind==='lot'"
              :to="{name:'factory',params:{factoryId,section:'recalls'},query:{source:node.id}}">召回{{ node.number }}</RouterLink>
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
</style>
