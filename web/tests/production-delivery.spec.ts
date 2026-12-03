import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

test.use({ actionTimeout: 10_000 })

const memberPassword='stage3-synthetic-fixture-71a'
interface Result {id:string;version:number}
interface Row extends Result {number:string;state:string}
interface Run extends Row { steps:(Row & {finishedAt?:string})[]; reservations:Row[]; issues:Row[]; finishedLotId?:string }

test('从接单和备料到 60 加 40 发货，按第二批发货反查实际来料',async({browser})=>{
  test.setTimeout(180_000)
  const password=process.env.MANULATTICE_E2E_ADMIN_PASSWORD
  if(!password)throw new Error('Use the isolated source fixture.')
  async function login(name:string,secret:string) {
    const page=await (await browser.newContext()).newPage()
    await page.goto('/')
    await page.getByLabel('用户名',{exact:true}).fill(name)
    await page.getByLabel('口令',{exact:true}).fill(secret)
    await page.getByRole('button',{name:'登录',exact:true}).click()
    await expect(page.getByRole('heading',{name:'生产样板厂',exact:true})).toBeVisible()
    return page
  }
  const admin=await login('manufacture-admin',password)
  const factoryId=await admin.getByRole('combobox',{name:'切换工厂'}).inputValue()
  const base='/api/v1/factories/'+factoryId
  async function post(page:Page,path:string,data:object,status=200) {
    const csrf=await (await page.request.get('/api/v1/session/csrf')).json()
    const response=await page.request.post(base+path,{headers:{[csrf.headerName]:csrf.token,'Idempotency-Key':crypto.randomUUID()},data})
    expect(response.status(),path+' '+await response.text()).toBe(status)
    return await response.json() as Result
  }
  async function get<T>(page:Page,path:string):Promise<T> {
    const response=await page.request.get(base+path)
    expect(response.status(),path+' '+await response.text()).toBe(200)
    return await response.json() as T
  }
  async function worker(name:string,role:string) {
    await post(admin,'/members',{username:name,password:memberPassword,subjectType:'INTERNAL',roles:[role]},201)
    return login(name,memberPassword)
  }
  const buyer=await worker('web3-buyer','PURCHASER')
  const purchasingApproval=await worker('web3-purchase-review','PURCHASE_APPROVER')
  const warehouse=await worker('web3-warehouse','WAREHOUSE')
  const inspector=await worker('web3-inspector','QUALITY_INSPECTOR')
  const quality=await worker('web3-quality-review','QUALITY_APPROVER')
  const sales=await worker('web3-sales','SALES')
  const planner=await worker('web3-planner','PLANNER')
  const operator=await worker('web3-operator','OPERATOR')
  async function runInvestigation(page:Page, scenario:'DELIVERY'|'QUALITY', target:string) {
    await page.goto('/factories/'+factoryId+'/investigations?scenario='+scenario+'&target='+target)
    const started=Date.now()
    const pending=page.waitForResponse(response=>response.url().endsWith('/investigations')&&response.request().method()==='POST')
    await page.getByRole('button',{name:'发起调查',exact:true}).click()
    const response=await pending
    const result=await response.json()
    expect(response.status()).toBe(200)
    expect(result.status).toBe('COMPLETED')
    await expect(page.getByRole('heading',{name:'已确认事实',exact:true})).toBeVisible({timeout:25000})
    console.log(scenario+' '+process.env.MANULATTICE_E2E_AGENT+' '+JSON.stringify({
      investigationId:result.investigationId,inputTokens:result.usage.inputTokens,
      outputTokens:result.usage.outputTokens,milliseconds:Date.now()-started,
    }))
    for (const reference of await page.getByRole('link',{name:'查看授权业务记录'}).all()) {
      const address=await reference.getAttribute('href')
      expect((await page.request.get(address!)).status()).toBe(200)
    }
  }
  function link(page:Page,name:string){return page.getByRole('navigation',{name:'工厂应用'}).getByRole('link',{name,exact:true})}
  const raw=await post(buyer,'/master/materials',{code:'WEB3-STEEL',name:'钢坯',unit:'件'})
  const product=await post(buyer,'/master/materials',{code:'WEB3-BRACKET',name:'支架',unit:'件'})
  const depot=await post(buyer,'/master/warehouses',{code:'WEB3-W',name:'样板仓'})
  const location=await post(buyer,'/master/locations',{code:'WEB3-LOC',name:'合成库位',warehouseId:depot.id})
  const supplier=await post(buyer,'/master/suppliers',{code:'WEB3-SUP',name:'样板供应商'})
  const iqc=await post(buyer,'/master/specs',{materialId:raw.id,criteria:'钢坯来料标准'})
  await post(buyer,'/master/specs/'+iqc.id+'/publish',{version:1})
  const customer=await post(sales,'/production/catalog/customers',{code:'WEB3-CUST',name:'样板客户'})
  const cut=await post(planner,'/production/catalog/operations',{code:'WEB3-CUT',name:'切割'})
  const bend=await post(planner,'/production/catalog/operations',{code:'WEB3-BEND',name:'折弯'})
  const shifts=Array.from({length:7},(_,index)=>({weekday:index+1,start:'00:00',end:'23:59'}))
  const cutter=await post(planner,'/production/catalog/devices',{code:'WEB3-CUTTER',name:'切割机',enabled:true,capabilities:[cut.id],shifts})
  const bender=await post(planner,'/production/catalog/devices',{code:'WEB3-BENDER',name:'折弯机',enabled:true,capabilities:[bend.id],shifts})
  async function versioned(kind:string,data:object) {
    const path='/production/catalog/'+kind
    const row=await post(planner,path,data)
    await post(planner,path+'/'+row.id+'/publish',{version:1})
    return row
  }
  await versioned('boms',{materialId:product.id,components:[{materialId:raw.id,units:'1'}]})
  const route=await versioned('routes',{materialId:product.id,steps:[cut,bend].map(item=>({operationId:item.id,setupMinutes:0,unitMinutes:1}))})
  await versioned('finalSpecs',{materialId:product.id,criteria:'终检尺寸合格'})

  await link(sales,'客户订单').click()
  await sales.getByRole('button',{name:'新建客户订单'}).click()
  await sales.getByLabel('客户').selectOption(customer.id)
  await sales.getByLabel('承诺日期').fill(new Date(Date.now()+5*86_400_000).toISOString().slice(0,10))
  await sales.getByLabel('成品').selectOption(product.id)
  await sales.getByLabel('订单数量').fill('100')
  await sales.getByRole('button',{name:'保存客户订单'}).click()
  await sales.getByRole('button',{name:'确认客户订单'}).click()
  await expect(sales.getByRole('heading',{name:/^SO-.*已确认$/})).toBeVisible()
  const [order]=await get<Row[]>(sales,'/sales-orders')
  if(!order)throw new Error('Missing confirmed order')
  const detail=await get<{lines:Result[]}>(sales,'/sales-orders/'+order.id)
  const [line]=detail.lines
  if(!line)throw new Error('Missing confirmed demand')
  await buyer.goto('/factories/'+factoryId+'/purchase?demandLine='+line.id)
  await buyer.getByLabel('申请供应商').selectOption(supplier.id)
  await buyer.getByLabel('申请原因').fill('钢坯需求 100，加购 10')
  await buyer.getByLabel('采购物料').selectOption(raw.id)
  await buyer.getByLabel('申请数量').fill('110')
  await buyer.getByLabel('单价').fill('5.00')
  await buyer.getByRole('button',{name:'保存采购申请'}).click()
  await buyer.getByRole('button',{name:'提交采购审批'}).click()
  await expect(buyer.getByRole('heading',{name:/^PR-.*待审批$/})).toBeVisible()
  const [request]=await get<Row[]>(purchasingApproval,'/purchase-applications?pendingOnly=true')
  if(!request)throw new Error('Missing pending purchase')
  await post(purchasingApproval,'/purchase-applications/'+request.id+'/approve',{version:request.version})
  const {id:po}=await post(buyer,'/purchase-applications/'+request.id+'/order',{version:request.version+1})
  await post(buyer,'/purchase-orders/'+po+'/send',{version:1})
  const [purchaseLine]=(await get<{lines:Row[]}>(warehouse,'/purchase-orders/'+po)).lines
  if(!purchaseLine)throw new Error('Missing purchase line')
  const purchaseLineId=purchaseLine.id
  const rawLots:string[]=[]
  const receipts:string[]=[]
  const parents:string[]=[]
  async function receivePart(index:number,amount:string,good:string,bad:string) {
    const {id:receipt}=await post(warehouse,'/purchase-orders/'+po+'/receipts',{version:index+2,
      lines:[{orderLineId:purchaseLineId,locationId:location.id,supplierLot:'WEB3-RAW-'+index,quantity:amount}]})
    receipts.push(receipt)
    const rows=await get<(Row&{supplierLot:string;lotId:string})[]>(inspector,'/inspections')
    const report=rows.find(row=>row.supplierLot==='WEB3-RAW-'+index)
    if(!report)throw new Error('Missing inspection')
    parents.push(report.lotId)
    await post(inspector,'/inspections/'+report.id+'/submit',{version:1,released:good,isolated:bad,evidence:'合成来料证据'})
    await post(quality,'/inspections/'+report.id+'/approve',{version:2})
    const balances=await get<{lotId:string;onHand:string}[]>(warehouse,'/inventory/balances?state=RELEASED')
    const lot=balances.find(row=>row.onHand===good)
    if(!lot)throw new Error('Missing released raw lot')
    rawLots.push(lot.lotId)
  }
  await receivePart(0,'60','60','0')

  const work=await post(planner,'/sales-lines/'+line.id+'/work-order',{version:line.version,routeId:route.id})
  const shipments:string[]=[]
  for(const [index,quantity] of [[0,'60'],[1,'40']] as const) {
    const run=await post(planner,'/work-orders/'+work.id+'/executions',{version:index===0?1:4,quantity})
    const baseRun='/executions/'+run.id
    const readRun=()=>get<Run>(operator,baseRun)
    await post(warehouse,baseRun+'/reservations',{lines:[{lotId:rawLots[index],locationId:location.id,quantity}]})
    const [reservation]=(await readRun()).reservations
    if(!reservation)throw new Error('Missing material reservation')
    await post(warehouse,baseRun+'/reservations/'+reservation.id+'/issue',{quantity})
    const selected=await readRun()
    const [first,last]=selected.steps
    const [issue]=selected.issues
    if(!first||!last||!issue)throw new Error('Missing process or material')
    async function operate(step:Row,deviceId:string,start:Date,firstStep=false) {
      const endpoint='/production-steps/'+step.id
      const end=new Date(start.getTime()+Number(quantity)*60_000)
      await post(planner,endpoint+'/book',{version:step.version,deviceId,start:start.toISOString(),end:end.toISOString()})
      await post(operator,endpoint+'/start',{version:step.version+1})
      if(firstStep)await post(operator,baseRun+'/issues/'+issue!.id+'/consume',{version:issue!.version,quantity})
      await post(operator,endpoint+'/report',{version:step.version+2,good:quantity,bad:'0'})
      await post(operator,endpoint+'/complete',{version:step.version+3})
    }
    await operate(first,cutter.id,new Date(Date.now()-1500),true)
    const complete=(await readRun()).steps[0]?.finishedAt
    if(!complete)throw new Error('Missing actual finish')
    await operate(last,bender.id,new Date(Date.parse(complete)+1))
    const ready=await readRun()
    await operator.goto('/factories/'+factoryId+'/production?work='+work.id)
    await operator.getByRole('button',{name:new RegExp('^查看'+ready.number)}).click()
    await operator.getByRole('button',{name:'完工入待检',exact:true}).click()
    await operator.getByLabel('成品库位').selectOption(location.id)
    await operator.getByRole('button',{name:'提交完工入待检',exact:true}).click()
    await expect(operator.getByRole('heading',{name:new RegExp('^'+ready.number+' .*已完工')})).toBeVisible()
    const finished=(await readRun()).finishedLotId
    if(!finished)throw new Error('Missing finished lot')
    const final=(await get<(Row&{executionId:string})[]>(inspector,'/final-inspections')).find(item=>item.executionId===run.id)
    if(!final)throw new Error('Missing final inspection')
    await post(inspector,'/final-inspections/'+final.id+'/submit',{version:1,passed:true,evidence:'终检合格'})
    await post(quality,'/final-inspections/'+final.id+'/approve',{version:2})
    const shipment=await post(warehouse,'/sales-lines/'+line.id+'/shipments',
      {version:line.version+index,lines:[{lotId:finished,locationId:location.id,quantity}]})
    shipments.push(shipment.id)
    if(index===0) {
      if(process.env.MANULATTICE_E2E_AGENT) {
        await runInvestigation(planner,'DELIVERY',line.id)
        await expect(planner.getByText(/已发 60；待发 40.*尚未超过承诺日/).first()).toBeVisible()
        await expect(planner.getByText(/缺料 40/).first()).toBeVisible()
      }
      await receivePart(1,'50','40','10')
    }
  }
  await sales.reload()
  await sales.getByRole('button',{name:new RegExp('^查看'+order.number)}).click()
  await expect(sales.getByRole('heading',{name:/^SO-.*已发完$/})).toBeVisible()
  await warehouse.goto('/factories/'+factoryId+'/trace?type=shipment&forward=false&id='+shipments[1])
  const trace=warehouse.locator('[aria-label="追溯结果"] table')
  await expect(trace.getByRole('row').filter({hasText:'发货明细'})).toContainText('40')
  await expect(trace.getByRole('row').filter({has:warehouse.getByRole('rowheader',{name:'收货',exact:true})})).toHaveCount(1)
  const proof=trace.getByRole('row').filter({has:warehouse.getByRole('rowheader',{name:'执行批',exact:true})})
  await proof.getByText('查看追溯记录').click()
  await expect(proof.getByText(/WEB3-CUTTER/)).toBeVisible()
  await expect(proof.getByText(/WEB3-BENDER/)).toBeVisible()
  const reverse=await get<{nodes:{id:string}[]}>(warehouse,'/trace/shipment/'+shipments[1]+'?forward=false')
  expect(reverse.nodes.map(node=>node.id)).toContain(receipts[1])
  expect(reverse.nodes.map(node=>node.id)).not.toContain(receipts[0])
  if(process.env.MANULATTICE_E2E_AGENT) {
    const correction=await post(inspector,'/supplier-corrections',{
      lotId:parents[1],title:'合成整改调查',problem:'复核隔离批次的样板材料',
    })
    const csrf=await (await inspector.request.get('/api/v1/session/csrf')).json()
    const uploaded=await inspector.request.post(base+'/supplier-corrections/'+correction.id+'/attachments',{
      headers:{[csrf.headerName]:csrf.token,'Idempotency-Key':crypto.randomUUID()},
      multipart:{version:'1',share:'false',allowModel:'true',file:{
        name:'合成抽检记录.txt',mimeType:'text/plain',buffer:Buffer.from('合成材料。第二笔收货包含 10 件隔离样品，建议复核留样。'),
      }},
    })
    expect(uploaded.status(),await uploaded.text()).toBe(200)
    await post(inspector,'/supplier-corrections/'+correction.id+'/publish',{version:2})
    await runInvestigation(inspector,'QUALITY',parents[1]!)
    await expect(inspector.getByText(/相关成品 40 件，已发货 40 件，追溯范围内隔离在库 10 件/)).toBeVisible()
    await expect(inspector.getByText(/获准用于本次调查的整改 TXT 摘录/)).toBeVisible()
  }
})
