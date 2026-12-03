<script setup lang="ts">
import { onMounted,ref } from 'vue'
import { useRoute } from 'vue-router'
import { states,useOperations } from '../operations/useOperations'

const props=defineProps<{factoryId:string}>()
const route=useRoute()
const {read,loading,problem}=useOperations(props.factoryId,()=>{})
const labels:Record<string,string>={lot:'批次',receipt:'收货',shipment:'发货',execution:'执行批',purchase:'采购订单',shipmentLine:'发货明细'}
interface Trace {
  kind:string;id:string;number:string;state?:string;quantity?:string;relatedId?:string;unit?:string;sourceQuantity?:string;
  steps?:{position:number;operationCode:string;deviceCode?:string;state:string;good:string;bad:string}[];
  inputs?:{lotId:string;number:string;quantity:string;materialCode:string;unit:string}[]
}
const kinds=['lot','receipt','shipment','execution']
const type=ref(kinds.includes(String(route.query.type))?String(route.query.type):'lot')
const id=ref(typeof route.query.id==='string'?route.query.id:'')
const forward=ref(route.query.forward!=='false')
const page=ref(0)
const more=ref(false)
const nodes=ref<Trace[]>([])
const searched=ref(false)

async function load(next=0) {
  const response=await read(get=>get<{nodes:Trace[];hasMore:boolean}>('/trace/'+type.value+'/'+encodeURIComponent(id.value)
    +'?size=20&forward='+forward.value+'&offset='+next*20))
  if(response){nodes.value=response.nodes;more.value=response.hasMore;page.value=next;searched.value=true}
}

function follow(kind:string,target:string) {
  type.value=kind;id.value=target;void load()
}
onMounted(()=>{if(id.value)void load()})
</script>

<template>
  <section class="panel stack">
    <h2>批次追溯</h2>
    <form class="form-fields" @submit.prevent="load()">
      <label>追溯对象<select v-model="type"><option v-for="kind in kinds" :key="kind" :value="kind">{{ labels[kind] }}</option></select></label>
      <label>对象 ID<input v-model.trim="id" required maxlength="36"></label>
      <label>追溯方向<select v-model="forward"><option :value="true">正查下游</option><option :value="false">反查来源</option></select></label>
      <button class="primary" :disabled="loading">查询追溯</button>
    </form>
    <p v-if="problem" role="alert" class="notice error">{{ problem }}</p>
    <p v-if="loading" role="status">正在查询追溯…</p>
    <p v-if="searched && nodes.length && forward">混用原料时，任何一项投入可能影响整个相关成品批。发货数量按发货明细列示。</p>
    <div v-if="nodes.length" class="table-scroll" tabindex="0" aria-label="追溯结果">
      <table><thead><tr><th>对象</th><th>单号</th><th>状态</th><th>数量</th><th>关系与来源</th></tr></thead>
        <tbody><tr v-for="node in nodes" :key="node.kind+node.id">
          <th scope="row">{{ labels[node.kind] }}</th><td>{{ node.number }}</td><td>{{ node.state?states[node.state]:'—' }}</td>
          <td>{{ node.quantity??'—' }} {{ node.unit??'' }}</td>
          <td><details><summary>查看追溯记录</summary>
            <p>对象 ID {{ node.id }}</p>
            <p v-if="node.sourceQuantity">来源收货行数量 {{ node.sourceQuantity }} {{ node.unit }}</p>
            <button v-if="kinds.includes(node.kind)" @click="follow(node.kind,node.id)">以此对象追溯</button>
            <ul v-if="node.inputs?.length"><li v-for="input in node.inputs" :key="input.lotId">{{ input.number }} · {{ input.materialCode }} · 实耗 {{ input.quantity }} {{ input.unit }}</li></ul>
            <ul v-if="node.steps?.length"><li v-for="step in node.steps" :key="step.position">
              {{ step.operationCode }} · {{ step.deviceCode??'待开工' }} · {{ states[step.state] }} · 好品 {{ step.good }} · 废品 {{ step.bad }}
            </li></ul>
          </details></td>
        </tr></tbody></table>
    </div>
    <p v-else-if="searched && !loading">当前页暂无追溯结果。</p>
    <div v-if="page || more" class="actions"><button :disabled="!page || loading" @click="load(page-1)">上一页</button>
      <button :disabled="!more || loading" @click="load(page+1)">继续查询</button></div>
  </section>
</template>
