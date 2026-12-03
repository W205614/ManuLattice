<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import type { Action } from '../types'
import { states, useOperations } from '../operations/useOperations'
import type { CatalogEntry,Document } from '../operations/useOperations'

const props=defineProps<{factoryId:string;accountId:string;actions:Action[]}>()
const emit=defineEmits<{sessionExpired:[]}>()
const {read,submit,loading,pending,problem,result}=useOperations(props.factoryId,()=>emit('sessionExpired'),props.accountId)
const planner=props.actions.includes('PRODUCTION_PLAN')
const operator=props.actions.includes('PRODUCTION_EXECUTE')
const warehouse=props.actions.includes('PRODUCTION_MATERIAL')
const route=useRoute()
interface Work extends Document {target:string;allocated:string;materialCode:string;bomRevision:number;routeRevision:number}
interface Step extends Document {
  position:number;operationName:string;input:string;good:string;bad:string;actualDevice?:string;bookingId?:string;
  bookingDeviceId?:string;bookingDevice?:string;bookingStart?:string;bookingEnd?:string
}
interface Reservation {id:string;lotNumber:string;locationCode:string;quantity:string;issued:string;remaining:string}
interface Issue {id:string;lotNumber:string;issued:string;consumed:string;returned:string;remaining:string;version:number}
interface Run extends Document {target:string;produced:string;workId:string;finishedLotId?:string;finishedLotNumber?:string;reworkLotId?:string;reworkLotNumber?:string;
  demand:{code:string;required:string;lineSide:string;reserved:string;shortage:string}[];steps:Step[];
  reservations:Reservation[];issues:Issue[]}
interface LotChoice {lotId:string;lotNumber:string;locationId:string;locationCode:string;materialCode:string;available:string}
interface Candidate {deviceId:string;deviceCode:string;start:string;end:string}
const works=ref<Work[]>([])
const work=ref<Work>()
const batches=ref<Run[]>([])
const run=ref<Run>()
const locations=ref<CatalogEntry[]>([])
const devices=ref<CatalogEntry[]>([])
const balances=ref<LotChoice[]>([])
const candidates=ref<Candidate[]>([])
const page=ref(0)
type Mode='new'|'reserve'|'issue'|'return'|'consume'|'book'|'report'|'complete'|'finish'
const command=ref<{mode:Mode;id:string;version:number}>()
const form=reactive({quantity:'',good:'',bad:'0',reason:'',locationId:'',deviceId:'',start:'',end:'',
  items:[] as {balance:string;quantity:string}[]})

async function load(next=page.value,workId=work.value?.id,runId=run.value?.id) {
  const data=await read(get=>Promise.all([
    get<Work[]>('/work-orders?size=21&offset='+20*next),
    workId?get<Run[]>('/work-orders/'+workId+'/executions?size=100'):[],
    runId?get<Run>('/executions/'+runId):undefined,
    operator?get<CatalogEntry[]>('/master/locations?size=100'):[],
    planner?get<CatalogEntry[]>('/production/catalog/devices?size=100'):[],
    warehouse?get<LotChoice[]>('/inventory/balances?state=RELEASED&size=100'):[],
  ]))
  if(!data) return
  [works.value,batches.value,run.value,locations.value,devices.value,balances.value]=data
  work.value=works.value.find(row=>row.id===workId)
  page.value=next
}

function open(mode:Mode,id:string,version=0) {
  command.value={mode,id,version}
  Object.assign(form,{quantity:'',good:'',bad:'0',reason:'',locationId:'',deviceId:'',start:'',end:'',
    items:[{balance:'',quantity:''}]})
  candidates.value=[]
}

async function openBooking(step:Step) {
  open('book',step.id,step.version)
  Object.assign(form,{deviceId:step.bookingDeviceId??'',start:step.bookingStart??'',end:step.bookingEnd??''})
  const rows=await read(get=>get<Candidate[]>('/production-steps/'+step.id+'/candidates'))
  if(rows) candidates.value=rows
}

async function apply() {
  const current=command.value
  if(!current) return
  const {mode,id,version}=current
  const execution='/executions/'+run.value?.id
  const step='/production-steps/'+id
  let path:string
  let body:object
  switch(mode) {
    case 'new':path='/work-orders/'+id+'/executions';body={version,quantity:form.quantity};break
    case 'reserve':
      path=execution+'/reservations'
      body={lines:form.items.map(item=>{ const [lotId,locationId]=item.balance.split('|'); return {lotId,locationId,quantity:item.quantity} })}
      break
    case 'issue':path=execution+'/reservations/'+id+'/issue';body={quantity:form.quantity};break
    case 'return':case 'consume':path=execution+'/issues/'+id+'/'+mode;body={version,quantity:form.quantity};break
    case 'book':path=step+'/book';body={version,deviceId:form.deviceId,start:form.start,end:form.end};break
    case 'report':path=step+'/report';body={version,good:form.good,bad:form.bad};break
    case 'complete':path=step+'/complete';body={version,reason:form.reason};break
    case 'finish':path=execution+'/finish';body={version,locationId:form.locationId,reason:form.reason};break
  }
  const receipt=await submit(path,body)
  if(receipt){command.value=undefined;await load(page.value,work.value?.id,mode==='new'?receipt.id:run.value?.id)}
}

async function direct(path:string,version?:number) {
  if(await submit(path,version?{version}:{})){command.value=undefined;await load()}
}

const labels:Record<Mode,string>={new:'新建执行批',reserve:'整组预留',issue:'领料',return:'退料',consume:'实耗',book:'确认预约',
  report:'分次报工',complete:'完结工序',finish:'完工入待检'}

onMounted(()=>load(0,typeof route.query.work==='string'?route.query.work:undefined))
</script>

<template>
  <section class="panel stack">
    <div class="panel-heading"><h2>工单与执行</h2><button :disabled="pending || loading" @click="load()">刷新</button></div>
    <p v-if="problem" class="notice error" role="alert">{{ problem }}</p><p v-if="result" class="notice success" role="status">{{ result }}</p>
    <p v-if="loading" role="status">正在读取生产记录…</p>
    <div v-else-if="works.length" class="table-scroll" tabindex="0" aria-label="工单列表">
      <table><thead><tr><th>工单</th><th>产品</th><th>目标 / 占用</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="entry in works.slice(0,20)" :key="entry.id"><th scope="row">{{ entry.number }}</th><td>{{ entry.materialCode }}</td>
          <td>{{ entry.target }} / {{ entry.allocated }}</td><td>{{ entry.state==='RELEASED'?'已下达':states[entry.state] }}</td>
          <td><button :disabled="pending" @click="command=undefined;run=undefined;load(page,entry.id)">查看{{ entry.number }}</button></td>
        </tr></tbody></table>
    </div><p v-else>暂无工单。</p>
    <div v-if="page || works.length>20" class="actions"><button :disabled="!page || loading" @click="load(page-1)">上一页</button>
      <button :disabled="works.length<=20 || loading" @click="load(page+1)">下一页</button></div>
    <section v-if="work" class="member-form stack">
      <h3>{{ work.number }} · BOM 第 {{ work.bomRevision }} 版 · 路线第 {{ work.routeRevision }} 版</h3>
      <div class="actions">
        <button v-for="batch in batches" :key="batch.id" :disabled="pending" @click="command=undefined;load(page,work.id,batch.id)">
          查看{{ batch.number }} · {{ batch.target }} 件</button>
        <button v-if="planner && work.state!=='CLOSED' && work.target!==work.allocated" class="primary" :disabled="pending"
          @click="open('new',work.id,work.version)">新建执行批</button>
      </div>
    </section>
    <section v-if="run" class="member-form stack" aria-label="执行批详情">
      <h3>{{ run.number }} · {{ states[run.state] }} · {{ run.target }} 件</h3>
      <RouterLink v-if="run.finishedLotId && props.actions.includes('TRACE')" :to="{name:'factory',params:{factoryId,section:'trace'},query:{type:'lot',id:run.finishedLotId}}">{{ run.finishedLotNumber }}</RouterLink>
      <p v-if="run.reworkLotId">返工投入原成品批
        <RouterLink v-if="actions.includes('TRACE')" :to="{ name:'factory', params:{factoryId,section:'trace'}, query:{type:'lot',id:run.reworkLotId} }">{{ run.reworkLotNumber }}</RouterLink>
        <span v-else>{{ run.reworkLotNumber }}</span> · {{ run.target }} 件
      </p>
      <div v-else class="table-scroll" tabindex="0" aria-label="齐套情况"><table><thead><tr><th>物料</th><th>冻结需求</th><th>线边</th><th>预留</th><th>缺料</th></tr></thead>
        <tbody><tr v-for="part in run.demand" :key="part.code"><th scope="row">{{ part.code }}</th>
          <td>{{ part.required }}</td><td>{{ part.lineSide }}</td><td>{{ part.reserved }}</td><td>{{ part.shortage }}</td></tr></tbody>
      </table></div>
      <div class="actions">
        <button v-if="warehouse && !run.reworkLotId && ['PLANNED','RUNNING'].includes(run.state)" :disabled="pending" @click="open('reserve',run.id)">整组预留</button>
        <button v-if="warehouse && run.reservations.some(row=>row.remaining!=='0')" :disabled="pending"
          @click="direct('/executions/'+run.id+'/release-reservations')">释放未领预留</button>
        <button v-if="planner && run.state==='PLANNED'" :disabled="pending" @click="direct('/executions/'+run.id+'/cancel',run.version)">撤销执行批</button>
        <button v-if="operator && run.state==='RUNNING' && run.steps.every(step=>step.state==='DONE')" class="primary" :disabled="pending"
          @click="open('finish',run.id,run.version)">完工入待检</button>
        <RouterLink v-if="operator && run.state==='RUNNING'" :to="{name:'factory',params:{factoryId,section:'quality'},query:{run:run.id}}">申请异常结算</RouterLink>
      </div>
      <div v-if="run.reservations.length" class="table-scroll" tabindex="0" aria-label="执行批预留">
        <table><thead><tr><th>预留批次</th><th>库位</th><th>余量</th><th>操作</th></tr></thead><tbody>
          <tr v-for="row in run.reservations" :key="row.id"><th scope="row">{{ row.lotNumber }}</th><td>{{ row.locationCode }}</td>
            <td>{{ row.remaining }}</td><td><button v-if="warehouse && row.remaining!=='0'" :disabled="pending"
              @click="open('issue',row.id);form.quantity=row.remaining">领料</button></td></tr></tbody></table>
      </div>
      <div v-if="run.issues.length" class="table-scroll" tabindex="0" aria-label="线边领料">
        <table><thead><tr><th>线边批次</th><th>领用 / 实耗 / 已退</th><th>未耗</th><th>操作</th></tr></thead><tbody>
          <tr v-for="row in run.issues" :key="row.id"><th scope="row">{{ row.lotNumber }}</th><td>{{ row.issued }} / {{ row.consumed }} / {{ row.returned }}</td>
            <td>{{ row.remaining }}</td><td class="actions">
              <button v-if="operator && run.state==='RUNNING' && row.remaining!=='0'" :disabled="pending" @click="open('consume',row.id,row.version)">记录实耗</button>
              <button v-if="warehouse && row.remaining!=='0'" :disabled="pending" @click="open('return',row.id,row.version)">退料</button>
            </td></tr></tbody></table>
      </div>
      <div class="table-scroll" tabindex="0" aria-label="执行工序"><table><thead><tr><th>工序</th><th>状态</th><th>预约与实际设备</th><th>好品 / 废品</th><th>操作</th></tr></thead><tbody>
        <tr v-for="step in run.steps" :key="step.id"><th scope="row">{{ step.position }} · {{ step.operationName }}</th><td>{{ states[step.state] }}</td>
          <td><div v-if="step.bookingDevice">{{ step.bookingDevice }} · {{ step.bookingStart }} 至 {{ step.bookingEnd }}</div>
            <div v-if="step.actualDevice">实际设备 {{ step.actualDevice }}</div></td><td>{{ step.good }} / {{ step.bad }}</td>
          <td class="actions">
            <template v-if="step.state==='PLANNED' && run.state!=='CANCELLED'">
              <button v-if="planner" :disabled="pending" @click="openBooking(step)">{{ step.bookingId?'重排工序':'预约设备' }}</button>
              <button v-if="planner && step.bookingId" :disabled="pending" @click="direct('/production-steps/'+step.id+'/cancel-booking',step.version)">撤销预约</button>
              <button v-if="operator && step.bookingId" :disabled="pending" @click="direct('/production-steps/'+step.id+'/start',step.version)">工序开工</button>
            </template>
            <template v-if="operator && step.state==='RUNNING'">
              <button :disabled="pending" @click="open('report',step.id,step.version)">分次报工</button>
              <button :disabled="pending" @click="open('complete',step.id,step.version)">完结工序</button>
            </template>
          </td>
        </tr>
      </tbody></table></div>
    </section>
    <form v-if="command" class="member-form stack" @submit.prevent="apply">
      <h3>{{ labels[command.mode] }}</h3>
      <fieldset v-if="command.mode==='reserve'" :disabled="pending" class="stack form-fields">
        <div v-for="(item,index) in form.items" :key="index" class="stack">
          <label>可用原料批<select v-model="item.balance" required><option value="" disabled>选择批次</option>
            <option v-for="lot in balances.filter(row=>row.available!=='0')" :key="lot.lotId+lot.locationId" :value="lot.lotId+'|'+lot.locationId">
              {{ lot.lotNumber }} · {{ lot.materialCode }} · {{ lot.locationCode }} · {{ lot.available }}</option></select></label>
          <label>预留数量<input v-model.trim="item.quantity" pattern="[1-9][0-9]{0,18}" required></label>
          <button v-if="form.items.length>1" type="button" @click="form.items.splice(index,1)">移除预留行</button>
        </div>
        <button type="button" @click="form.items.push({balance:'',quantity:''})">添加预留行</button>
      </fieldset>
      <fieldset v-else-if="command.mode==='book'" class="form-fields" :disabled="pending">
        <label>建议预约<select @change="Object.assign(form, candidates[Number(($event.target as HTMLSelectElement).value)])">
          <option value="" disabled selected>选择建议或填写预约</option><option v-for="(entry,index) in candidates" :key="entry.deviceId+entry.start" :value="index">
            {{ entry.deviceCode }} · {{ entry.start }} 至 {{ entry.end }}</option></select></label>
        <label>设备<select v-model="form.deviceId" required><option value="" disabled>选择设备</option>
          <option v-for="device in devices" :key="device.id" :value="device.id">{{ device.name }}</option></select></label>
        <label>开始时间（含时区）<input v-model.trim="form.start" placeholder="2026-12-03T08:00:00+08:00" required></label>
        <label>结束时间（含时区）<input v-model.trim="form.end" placeholder="2026-12-03T09:00:00+08:00" required></label>
      </fieldset>
      <fieldset v-else class="form-fields" :disabled="pending">
        <template v-if="command.mode==='report'"><label>本次好品<input v-model.trim="form.good" pattern="0|[1-9][0-9]{0,18}" required></label>
          <label>本次废品<input v-model.trim="form.bad" pattern="0|[1-9][0-9]{0,18}" required></label></template>
        <template v-else-if="command.mode==='complete' || command.mode==='finish'">
          <label v-if="command.mode==='finish'">成品库位<select v-model="form.locationId" required><option value="" disabled>选择库位</option>
            <option v-for="location in locations" :key="location.id" :value="location.id">{{ location.code }} · {{ location.name }}</option></select></label>
          <label>差异原因<textarea v-model.trim="form.reason" maxlength="500"></textarea></label>
        </template>
        <label v-else>数量<input v-model.trim="form.quantity" pattern="[1-9][0-9]{0,18}" required></label>
      </fieldset>
      <div class="actions"><button class="primary" :disabled="pending">提交{{ labels[command.mode] }}</button>
        <button type="button" :disabled="pending" @click="command=undefined">取消</button></div>
    </form>
  </section>
</template>
