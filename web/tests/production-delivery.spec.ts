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
  const {factory:{timeZone}}=await get<{factory:{timeZone:string}}>(planner,'/workspace')
  const factoryTime=new Intl.DateTimeFormat('sv-SE',{timeZone,year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'})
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
  for(let serial=1;serial<=101;serial++) {
    await post(sales,'/production/catalog/customers',{code:`CATALOG-${String(serial).padStart(3,'0')}`,name:`合成目录客户 ${serial}`})
  }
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
  const customerSelect=sales.getByRole('combobox',{name:'客户',exact:true})
  await expect(customerSelect.locator('option')).toHaveCount(21)
  await expect(customerSelect.getByRole('option',{name:/样板客户/})).toHaveCount(0)
  await sales.getByRole('searchbox',{name:'搜索客户',exact:true}).fill('样板客户')
  await sales.getByRole('button',{name:'查询客户',exact:true}).click()
  await customerSelect.selectOption(customer.id)
  const dueDate=new Date(Date.now()+5*86_400_000).toISOString().slice(0,10)
  await sales.getByLabel('承诺日期').fill(dueDate)
  await sales.getByRole('combobox',{name:'成品',exact:true}).selectOption(product.id)
  await sales.getByLabel('订单数量').fill('100')
  await sales.getByRole('button',{name:'保存客户订单'}).click()
  await sales.getByRole('button',{name:'编辑订单草稿',exact:true}).click()
  await expect(sales.getByLabel('承诺日期')).toHaveValue(dueDate)
  await sales.getByRole('button',{name:'取消',exact:true}).click()
  await sales.getByRole('button',{name:'确认客户订单'}).click()
  await expect(sales.getByRole('heading',{name:/^SO-.*已确认$/})).toBeVisible()
  const [order]=await get<Row[]>(sales,'/sales-orders')
  if(!order)throw new Error('Missing confirmed order')
  const detail=await get<{lines:Result[]}>(sales,'/sales-orders/'+order.id)
  const [line]=detail.lines
  if(!line)throw new Error('Missing confirmed demand')
  await buyer.goto('/factories/'+factoryId+'/purchase?demandLine='+line.id)
  await buyer.getByRole('combobox',{name:'申请供应商',exact:true}).selectOption(supplier.id)
  await buyer.getByLabel('申请原因').fill('钢坯需求 100，加购 10')
  await buyer.getByRole('combobox',{name:'采购物料',exact:true}).selectOption(raw.id)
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
    if(index===0) {
      await inspector.goto('/factories/'+factoryId)
      const task=inspector.getByRole('list',{name:'待办与异常'}).getByRole('link',{name:new RegExp(report.number)})
      await expect(task).toContainText('待录入检验')
      expect((await buyer.request.get(base+'/work-queue')).status()).toBe(403)
      await task.click()
      await expect(inspector.getByLabel('检验详情')).toContainText(report.number)
    }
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
    if(index===0) {
      const ready=await readRun()
      await planner.goto('/factories/'+factoryId)
      const task=planner.getByRole('list',{name:'待办与异常'}).getByRole('link',{name:new RegExp(ready.number)})
      await expect(task).toContainText('待预约')
      await task.click()
      await expect(planner.getByLabel('执行批详情')).toContainText(ready.number)
    }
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
      if(firstStep&&index===0) {
        const {number}=await readRun()
        await planner.getByRole('region',{name:'执行工序'}).getByRole('button',{name:'预约设备',exact:true}).first().click()
        await planner.getByRole('button',{name:'手动选择时段',exact:true}).click()
        await planner.getByRole('combobox',{name:'设备',exact:true}).selectOption(deviceId)
        const minute=new Date(Math.floor(start.getTime()/60_000)*60_000)
        await planner.getByLabel('预约开始',{exact:true}).fill(factoryTime.format(minute).replace(' ','T'))
        await planner.getByLabel('预约结束',{exact:true}).fill(factoryTime.format(new Date(minute.getTime()+Number(quantity)*60_000)).replace(' ','T'))
        await planner.getByRole('button',{name:'提交确认预约',exact:true}).click()
        await expect(planner.getByLabel('执行批详情')).toContainText(number)
        await expect(planner.getByRole('button',{name:'重排工序',exact:true})).toBeVisible()
      } else {
        const end=new Date(start.getTime()+Number(quantity)*60_000)
        await post(planner,endpoint+'/book',{version:step.version,deviceId,start:start.toISOString(),end:end.toISOString()})
      }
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
    await operator.setViewportSize({width:390,height:844})
    await operator.goto('/factories/'+factoryId+'/production?work='+work.id)
    await operator.getByRole('button',{name:new RegExp('^查看'+ready.number)}).click()
    const steps=operator.getByRole('region',{name:'执行工序'})
    await expect(steps).toContainText('WEB3-BENDER')
    expect(await steps.evaluate(element=>element.scrollWidth<=element.clientWidth)).toBe(true)
    await operator.getByRole('button',{name:'完工入待检',exact:true}).click()
    await operator.getByRole('combobox',{name:'成品库位',exact:true}).selectOption(location.id)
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
  const deliveries=await get<{shipments:{id:string;number:string}[]}>(sales,'/sales-orders/'+order.id)
  const firstNumber=deliveries.shipments.find(row=>row.id===shipments[0])!.number
  const query=warehouse.getByLabel('单号、批号或对象 ID')
  await query.fill(firstNumber)
  await expect(trace).toBeHidden()
  await warehouse.getByRole('button',{name:'查询追溯'}).click()
  await expect(trace.getByRole('row').filter({hasText:'发货明细'})).toContainText('60')
  await expect(warehouse.getByRole('heading',{name:`发货 ${firstNumber} · 反查来源`})).toBeVisible()
  await query.fill('SHIP-MISSING')
  await warehouse.getByRole('button',{name:'查询追溯'}).click()
  await expect(warehouse.getByRole('alert')).toBeVisible()
  await expect(trace).toBeHidden()
  const {targetNumber}=await get<{targetNumber:string}>(inspector,'/trace/lot/'+rawLots[0])
  await inspector.goto('/factories/'+factoryId+'/trace?type=lot&id='+rawLots[0])
  const rawTrace=inspector.getByLabel('追溯结果').getByRole('row')
    .filter({has:inspector.getByRole('rowheader',{name:'批次',exact:true})})
    .filter({has:inspector.getByRole('cell',{name:targetNumber,exact:true})})
  await rawTrace.getByText('查看追溯记录').click()
  await rawTrace.getByRole('link',{name:`查看${targetNumber}处置`}).click()
  await expect(inspector.getByRole('heading',{name:`${targetNumber} · 影响和处置记录`})).toBeVisible()
  await expect(inspector.getByRole('button',{name:'再隔离批次',exact:true})).toBeVisible()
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
