<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import type { Action } from '../types'
import { processInspectionBlocks, states, useOperations } from '../operations/useOperations'
import type { Document } from '../operations/useOperations'
import type { ConfirmedRecovery } from '../operations/commandRecovery'
import CatalogSelect from '../operations/CatalogSelect.vue'

const props=defineProps<{factoryId:string;accountId:string;actions:Action[];timeZone:string;confirmedRecovery?:ConfirmedRecovery}>()
const emit=defineEmits<{sessionExpired:[]}>()
const {read,submit,loading,pending,problem,result}=useOperations(props.factoryId,()=>emit('sessionExpired'),props.accountId)
const planner=props.actions.includes('PRODUCTION_PLAN')
const operator=props.actions.includes('PRODUCTION_EXECUTE')
const warehouse=props.actions.includes('PRODUCTION_MATERIAL')
const route=useRoute()
interface Work extends Document {target:string;allocated:string;materialCode:string;bomRevision:number;routeRevision:number}
interface Step extends Document {
  position:number;operationName:string;input:string;good:string;bad:string;actualDevice?:string;bookingId?:string;
  bookingDeviceId?:string;bookingDevice?:string;bookingStart?:string;bookingEnd?:string;
  qualityBlock:keyof typeof processInspectionBlocks|null
}
interface Reservation {id:string;lotNumber:string;locationCode:string;quantity:string;issued:string;remaining:string}
interface Issue {id:string;lotNumber:string;issued:string;consumed:string;returned:string;remaining:string;version:number}
interface Run extends Document {target:string;produced:string;workId:string;finishedLotId?:string;finishedLotNumber?:string;reworkLotId?:string;reworkLotNumber?:string;
  demand:{code:string;required:string;lineSide:string;reserved:string;shortage:string}[];steps:Step[];
  reservations:Reservation[];issues:Issue[]}
interface Candidate {deviceId:string;deviceCode:string;start:string;end:string}
const works=ref<Work[]>([])
const work=ref<Work>()
const batches=ref<Run[]>([])
const run=ref<Run>()
const candidates=ref<Candidate[]>([])
const manualBooking=ref(false)
const bookingChoice=ref('')
const existingBooking=ref<Candidate>()
const page=ref(0)
const batchPage=ref(0)
const commandForm=ref<HTMLFormElement>()
const nextStep=computed(()=>run.value?.steps.find(step=>step.state!=='DONE'))
const qualityBlock=computed(()=>{
  if(run.value?.state!=='RUNNING') return
  const next=nextStep.value
  return run.value.steps.find(step=>step.qualityBlock && (!next || step.position===next.position-1))
})
const localTime=new Intl.DateTimeFormat('zh-CN',{timeZone:props.timeZone,dateStyle:'short',timeStyle:'short',hourCycle:'h23'})
type Mode='new'|'reserve'|'issue'|'return'|'consume'|'book'|'report'|'complete'|'finish'
const command=ref<{mode:Mode;id:string;version:number}>()
const form=reactive({quantity:'',good:'',bad:'0',reason:'',locationId:'',deviceId:'',start:'',end:'',
  items:[] as {balance:string;quantity:string}[]})

async function load(next=page.value,workId=work.value?.id,runId=run.value?.id,nextBatchPage=batchPage.value) {
  const data=await read(get=>Promise.all([
    get<Work[]>('/work-orders?size=21&offset='+20*next),
    workId?get<Work>('/work-orders/'+workId):undefined,
    workId?get<Run[]>('/work-orders/'+workId+'/executions?size=21&offset='+20*nextBatchPage):[],
    runId?get<Run>('/executions/'+runId):undefined,
  ]))
  if(!data) return
  const [listed, selected, executions, detail]=data
  works.value=listed
  work.value=selected
  batches.value=executions
  run.value=detail?.workId===selected?.id?detail:undefined
  batchPage.value=nextBatchPage
  page.value=next
}

function openWork(id:string) {
  command.value=undefined
  work.value=undefined
  run.value=undefined
  void load(page.value,id,undefined,0)
}

function openRun(id:string) {
  command.value=undefined
  run.value=undefined
  void load(page.value,work.value?.id,id)
}

function open(mode:Mode,id:string,version=0) {
  command.value={mode,id,version}
  Object.assign(form,{quantity:'',good:'',bad:'0',reason:'',locationId:'',deviceId:'',start:'',end:'',
    items:[{balance:'',quantity:''}]})
  candidates.value=[]
}

async function openBooking(step:Step) {
  open('book',step.id,step.version)
  manualBooking.value=false
  existingBooking.value=step.bookingDeviceId && step.bookingDevice && step.bookingStart && step.bookingEnd
    ? {deviceId:step.bookingDeviceId,deviceCode:step.bookingDevice,start:step.bookingStart,end:step.bookingEnd} : undefined
  selectBooking(existingBooking.value?'current':'')
  const rows=await read(get=>get<Candidate[]>('/production-steps/'+step.id+'/candidates'))
  if(rows && command.value?.id===step.id && command.value.mode==='book') candidates.value=rows
}

function selectBooking(choice:string) {
  bookingChoice.value=choice
  const selected=choice==='current'?existingBooking.value:choice?candidates.value[Number(choice)]:undefined
  Object.assign(form,{deviceId:selected?.deviceId??'',start:selected?.start??'',end:selected?.end??''})
}

function switchBookingMode() {
  manualBooking.value=!manualBooking.value
  selectBooking(!manualBooking.value && existingBooking.value?'current':'')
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
  const receipt=await submit(path,body,'POST',true,run.value?.number)
  if(receipt){command.value=undefined;await load(page.value,work.value?.id,mode==='new'?receipt.id:run.value?.id)}
}

async function direct(path:string,version?:number) {
  if(await submit(path,version?{version}:{})){command.value=undefined;await load()}
}

const labels:Record<Mode,string>={new:'新建执行批',reserve:'整组预留',issue:'领料',return:'退料',consume:'实耗',book:'确认预约',
  report:'分次报工',complete:'完结工序',finish:'完工入待检'}

watch(()=>[route.query.work,route.query.run],([workId,runId])=>{
  command.value=undefined
  work.value=undefined
  run.value=undefined
  void load(0,typeof workId==='string'?workId:undefined,typeof runId==='string'?runId:undefined,0)
},{immediate:true})
watch(()=>props.confirmedRecovery,recovery=>{
  if(!recovery||(recovery.kind!=='issue'&&recovery.kind!=='report')||recovery.documentId!==run.value?.id) return
  if(command.value?.mode===recovery.kind&&command.value.id===recovery.subjectId) command.value=undefined
  void load()
})
watch(command, value => { if(value) commandForm.value?.focus() }, {flush:'post'})
</script>

<template>
  <section class="panel stack">
    <div class="panel-heading"><h2>工单与执行</h2><button :disabled="pending || loading" @click="load()">刷新</button></div>
    <p v-if="problem && !command" class="notice error" role="alert">{{ problem }}</p><p v-if="result" class="notice success" role="status">{{ result }}</p>
    <p v-if="loading" role="status">正在读取生产记录…</p>
    <div v-else-if="works.length" class="table-scroll work-list" tabindex="0" aria-label="工单列表">
      <table><thead><tr><th>工单</th><th>产品</th><th>目标 / 占用</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="entry in works.slice(0,20)" :key="entry.id"><th scope="row">{{ entry.number }}</th><td>{{ entry.materialCode }}</td>
          <td>{{ entry.target }} / {{ entry.allocated }}</td><td>{{ entry.state==='RELEASED'?'已下达':states[entry.state] }}</td>
          <td><button :disabled="pending" @click="openWork(entry.id)">查看{{ entry.number }}</button></td>
        </tr></tbody></table>
    </div><p v-else>暂无工单。</p>
    <div v-if="page || works.length>20" class="actions"><button :disabled="!page || loading" @click="load(page-1)">上一页</button>
      <button :disabled="works.length<=20 || loading" @click="load(page+1)">下一页</button></div>
    <section v-if="work" class="member-form stack">
      <h3>{{ work.number }} · BOM 第 {{ work.bomRevision }} 版 · 路线第 {{ work.routeRevision }} 版</h3>
      <div class="actions">
        <button v-for="batch in batches.slice(0,20)" :key="batch.id" :disabled="pending" :aria-pressed="run?.id===batch.id"
          @click="openRun(batch.id)">
          查看{{ batch.number }} · {{ batch.target }} 件</button>
        <button v-if="planner && work.state!=='CLOSED' && work.target!==work.allocated" class="primary" :disabled="pending"
          @click="open('new',work.id,work.version)">新建执行批</button>
      </div>
      <div v-if="batchPage || batches.length>20" class="actions" aria-label="执行批翻页">
        <button :disabled="!batchPage || loading" @click="load(page,work.id,run?.id,batchPage-1)">上一页执行批</button>
        <button :disabled="batches.length<=20 || loading" @click="load(page,work.id,run?.id,batchPage+1)">下一页执行批</button>
      </div>
    </section>
    <section v-if="run" class="member-form stack" aria-label="执行批详情">
      <h3>{{ run.number }} · {{ states[run.state] }} · {{ run.target }} 件</h3>
      <p v-if="qualityBlock?.qualityBlock" class="notice" role="status">
        {{ processInspectionBlocks[qualityBlock.qualityBlock] }} · {{ qualityBlock.operationName }}
      </p>
      <section class="operations" aria-label="执行工序">
        <h4>执行工序</h4>
        <ol class="step-list">
          <li v-for="step in run.steps" :key="step.id" :class="{'current-step': step.id===nextStep?.id && run.state!=='CANCELLED'}">
            <div class="step-heading">
              <strong>{{ step.position }} · {{ step.operationName }}</strong>
              <span class="status" :class="{active: step.state==='RUNNING'}">{{ states[step.state] }}</span>
            </div>
            <dl class="step-facts">
              <div v-if="step.bookingDevice && step.bookingStart && step.bookingEnd">
                <dt>预约</dt><dd>{{ step.bookingDevice }} · {{ localTime.format(new Date(step.bookingStart)) }} 至 {{ localTime.format(new Date(step.bookingEnd)) }}</dd>
              </div>
              <div v-if="step.actualDevice"><dt>实际设备</dt><dd>{{ step.actualDevice }}</dd></div>
              <div><dt>好品 / 废品</dt><dd>{{ step.good }} / {{ step.bad }}</dd></div>
            </dl>
            <div v-if="(step.state==='PLANNED' && run.state!=='CANCELLED' && (planner || (operator && !qualityBlock && step.id===nextStep?.id && step.bookingId))) || (operator && step.state==='RUNNING')" class="actions">
              <template v-if="step.state==='PLANNED'">
                <button v-if="planner" :disabled="pending" @click="openBooking(step)">{{ step.bookingId?'重排工序':'预约设备' }}</button>
                <button v-if="planner && step.bookingId" :disabled="pending" @click="direct('/production-steps/'+step.id+'/cancel-booking',step.version)">撤销预约</button>
                <button v-if="operator && !qualityBlock && step.id===nextStep?.id && step.bookingId" class="primary" :disabled="pending"
                  @click="direct('/production-steps/'+step.id+'/start',step.version)">工序开工</button>
              </template>
              <template v-else>
                <button class="primary" :disabled="pending" @click="open('report',step.id,step.version)">分次报工</button>
                <button :disabled="pending" @click="open('complete',step.id,step.version)">完结工序</button>
              </template>
            </div>
          </li>
        </ol>
      </section>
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
        <button v-if="operator && !qualityBlock && run.state==='RUNNING' && run.steps.every(step=>step.state==='DONE')" class="primary" :disabled="pending"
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
    </section>
    <form v-if="command" ref="commandForm" class="member-form stack" tabindex="-1" @submit.prevent="apply">
      <h3>{{ labels[command.mode] }}</h3>
      <p v-if="problem" role="alert" class="notice error">{{ problem }}</p>
      <fieldset v-if="command.mode==='reserve'" :disabled="pending" class="stack form-fields">
        <div v-for="(item,index) in form.items" :key="index" class="stack">
          <CatalogSelect v-model="item.balance" :factory-id="factoryId" path="/inventory/balances" label="可用原料批" required @session-expired="emit('sessionExpired')" />
          <label>预留数量<input v-model.trim="item.quantity" pattern="[1-9][0-9]{0,18}" required></label>
          <button v-if="form.items.length>1" type="button" @click="form.items.splice(index,1)">移除预留行</button>
        </div>
        <button type="button" @click="form.items.push({balance:'',quantity:''})">添加预留行</button>
      </fieldset>
      <fieldset v-else-if="command.mode==='book'" class="form-fields" :disabled="pending">
        <legend>预约以工厂时区 {{ timeZone }} 为准</legend>
        <template v-if="manualBooking">
          <CatalogSelect v-model="form.deviceId" :factory-id="factoryId" path="/production/catalog/devices" label="设备" required @session-expired="emit('sessionExpired')" />
          <label>预约开始<input v-model="form.start" type="datetime-local" required></label>
          <label>预约结束<input v-model="form.end" type="datetime-local" required></label>
        </template>
        <template v-else>
          <label>建议时段<select :value="bookingChoice" required @change="selectBooking(($event.target as HTMLSelectElement).value)">
            <option value="" disabled>选择时段</option>
            <option v-if="existingBooking" value="current">现有预约 · {{ existingBooking.deviceCode }} · {{ localTime.format(new Date(existingBooking.start)) }} 至 {{ localTime.format(new Date(existingBooking.end)) }}</option>
            <option v-for="(entry,index) in candidates" :key="entry.deviceId+entry.start" :value="String(index)">
              {{ entry.deviceCode }} · {{ localTime.format(new Date(entry.start)) }} 至 {{ localTime.format(new Date(entry.end)) }}
            </option>
          </select></label>
          <p v-if="loading" role="status">正在计算建议时段…</p>
          <p v-else-if="!candidates.length && !existingBooking">暂无匹配时段。</p>
        </template>
        <div><button type="button" @click="switchBookingMode">{{ manualBooking ? '使用建议时段' : '手动选择时段' }}</button></div>
      </fieldset>
      <fieldset v-else class="form-fields" :disabled="pending">
        <template v-if="command.mode==='report'"><label>本次好品<input v-model.trim="form.good" pattern="0|[1-9][0-9]{0,18}" required></label>
          <label>本次废品<input v-model.trim="form.bad" pattern="0|[1-9][0-9]{0,18}" required></label></template>
        <template v-else-if="command.mode==='complete' || command.mode==='finish'">
          <CatalogSelect v-if="command.mode==='finish'" v-model="form.locationId" :factory-id="factoryId" path="/master/locations"
            label="成品库位" required @session-expired="emit('sessionExpired')" />
          <label>差异原因<textarea v-model.trim="form.reason" maxlength="500"></textarea></label>
        </template>
        <label v-else>数量<input v-model.trim="form.quantity" pattern="[1-9][0-9]{0,18}" required></label>
      </fieldset>
      <div class="actions"><button class="primary" :disabled="pending">提交{{ labels[command.mode] }}</button>
        <button type="button" :disabled="pending" @click="command=undefined">取消</button></div>
    </form>
  </section>
</template>

<style scoped>
.operations h4 { margin: 0 0 .6rem; }
.step-list { list-style: none; margin: 0; padding: 0; display: grid; gap: .6rem; }
.step-list > li { display: grid; gap: .55rem; padding: .75rem; border: 1px solid var(--line); border-radius: .35rem; }
.step-list > .current-step { border-inline-start: .25rem solid var(--green); }
.step-heading, .step-facts { display: flex; flex-wrap: wrap; gap: .45rem 1rem; align-items: center; }
.step-heading { justify-content: space-between; }
.step-facts { margin: 0; font-size: .92rem; }
.step-facts dt { color: var(--muted); }
.step-facts dd { margin: 0; overflow-wrap: anywhere; }
@media (max-width: 620px) {
  .work-list table { min-width: 0; }
  .work-list th, .work-list td { padding: .45rem .22rem; overflow-wrap: anywhere; }
  .step-list button { min-height: 2.75rem; }
}
</style>
