<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import type { Action } from '../types'
import { states, useOperations } from '../operations/useOperations'
import type { Document } from '../operations/useOperations'

const props=defineProps<{factoryId:string;accountId:string;actions:Action[]}>()
const emit=defineEmits<{sessionExpired:[]}>()
const { read,submit,loading,pending,problem,result }=useOperations(props.factoryId,()=>emit('sessionExpired'),props.accountId)
const entry=props.actions.includes('FQC_ENTRY'), approval=props.actions.includes('FQC_APPROVAL')
interface Final extends Document {lotId:string;lotNumber:string;executionNumber:string;quantity:string;specRevision:number;
  criteria:string;passed?:boolean;evidence?:string;submittedBy?:string;scrapRequestedBy?:string;scrapReason?:string;decisionReason?:string}
const rows=ref<Final[]>([])
const detail=ref<Final>()
const started=ref(false)
const pendingOnly=ref(approval&&!entry)
const page=ref(0)
const form=reactive({passed:true,evidence:'',reason:''})
const ask=ref<'return'|'request-scrap'|''>('')

async function load(next=page.value) {
  const data=await read(get=>get<Final[]>('/final-inspections?size=21&offset='+20*next+(pendingOnly.value?'&pendingOnly=true':'')))
  if(data){rows.value=data;page.value=next;if(detail.value)detail.value=data.find(row=>row.id===detail.value?.id)??detail.value}
}

function open(record:Final) {
  detail.value=record
  started.value=true
  Object.assign(form,{passed:record.passed??true,evidence:record.evidence??'',reason:''})
  ask.value=''
}

async function act(action:string) {
  const item=detail.value
  if(!item) return
  const body=action==='submit'?{version:item.version,passed:form.passed,evidence:form.evidence}:{version:item.version,reason:form.reason}
  if(await submit('/final-inspections/'+item.id+'/'+action,body)){
    started.value=false
    ask.value=''
    if(pendingOnly.value) pendingOnly.value=false
    await load()
  }
}
onMounted(()=>load())
</script>

<template>
  <section class="panel stack">
    <div class="panel-heading"><h2>成品终检</h2><div class="actions">
      <label v-if="approval" class="actions"><input v-model="pendingOnly" type="checkbox" @change="load(0)">仅待审批</label>
      <button :disabled="loading || pending" @click="load()">刷新</button>
    </div></div>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p><p v-if="result" class="notice success" role="status">{{ result }}</p>
    <p v-if="loading" role="status">正在读取成品终检…</p>
    <div v-else-if="rows.length" class="table-scroll" tabindex="0" aria-label="终检单">
      <table><thead><tr><th>终检单</th><th>执行批</th><th>成品批</th><th>数量</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="row in rows.slice(0,20)" :key="row.id"><th scope="row">{{ row.number }}</th>
          <td>{{ row.executionNumber }}</td><td>{{ row.lotNumber }}</td><td>{{ row.quantity }}</td><td>{{ states[row.state] }}</td>
          <td><button :disabled="pending" @click="open(row)">查看{{ row.number }}</button></td>
        </tr></tbody></table>
    </div><p v-else>暂无符合条件的终检单。</p>
    <div v-if="page || rows.length>20" class="actions"><button :disabled="!page || loading" @click="load(page-1)">上一页</button>
      <button :disabled="rows.length<=20 || loading" @click="load(page+1)">下一页</button></div>
    <section v-if="detail" class="member-form stack" aria-label="终检详情">
      <h3>{{ detail.number }} · {{ states[detail.state] }}</h3>
      <p>成品 {{ detail.lotNumber }} · {{ detail.quantity }} · 终检规格第 {{ detail.specRevision }} 版</p><p>{{ detail.criteria }}</p>
      <form v-if="entry && detail.state==='DRAFT' && started" class="stack" @submit.prevent="act('submit')">
        <fieldset :disabled="pending" class="form-fields">
          <label class="actions"><input v-model="form.passed" type="radio" :value="true" name="fqc-result">全批合格</label>
          <label class="actions"><input v-model="form.passed" type="radio" :value="false" name="fqc-result">全批隔离</label>
          <label>终检结果与证据<textarea v-model.trim="form.evidence" maxlength="2000" required></textarea></label>
        </fieldset><div><button class="primary" :disabled="pending">提交终检审批</button></div>
      </form>
      <p v-else-if="detail.evidence">{{ detail.passed?'全批合格':'全批隔离' }} · {{ detail.evidence }}</p>
      <p v-if="detail.decisionReason">{{ detail.decisionReason }}</p><p v-if="detail.scrapReason">{{ detail.scrapReason }}</p>
      <div class="actions">
        <template v-if="approval && detail.state==='PENDING' && detail.submittedBy!==accountId">
          <button class="primary" :disabled="pending" @click="act('approve')">批准终检</button>
          <button :disabled="pending" @click="ask='return'">退回终检</button>
        </template>
        <button v-if="entry && detail.state==='APPROVED' && detail.passed===false" :disabled="pending" @click="ask='request-scrap'">申请成品报废</button>
        <button v-if="approval && detail.state==='SCRAP_PENDING' && detail.scrapRequestedBy!==accountId"
          :disabled="pending" @click="act('approve-scrap')">批准成品报废</button>
      </div>
      <form v-if="ask" class="stack" @submit.prevent="act(ask)"><label>操作原因<textarea v-model.trim="form.reason" required maxlength="500"></textarea></label>
        <div class="actions"><button class="primary" :disabled="pending">确认{{ ask==='return'?'退回':'申请报废' }}</button>
          <button type="button" :disabled="pending" @click="ask=''">取消</button></div>
      </form>
    </section>
  </section>
</template>
