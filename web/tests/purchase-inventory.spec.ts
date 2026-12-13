import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

const fixturePassword = 'stage2-synthetic-cold-53a'
test.use({ actionTimeout: 12000 })

async function login(page: Page, username: string, password: string) {
  await page.goto('/')
  await page.getByLabel('用户名', { exact: true }).fill(username)
  await page.getByLabel('口令', { exact: true }).fill(password)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('heading', { name: '东厂', exact: true })).toBeVisible()
}

function moduleLink(page: Page, name: string) {
  return page.getByRole('navigation', { name: '工厂应用' }).getByRole('link', { name, exact: true })
}

async function inspect(entry: Page, approval: Page, supplierLot: string, good: string, bad: string) {
  const row = (page: Page) => page.getByRole('row').filter({ hasText: supplierLot })
  await entry.getByRole('button', { name: '刷新', exact: true }).click()
  await row(entry).getByRole('button', { name: /^查看IQC-/ }).click()
  await entry.getByLabel('合格数量').fill(good)
  await entry.getByLabel('隔离数量').fill(bad)
  await entry.getByLabel('检验结果与证据').fill('合成样板检验记录')
  await entry.getByRole('button', { name: '提交检验审批' }).click()
  await expect(row(entry)).toContainText('待审批')
  await approval.getByRole('button', { name: '刷新', exact: true }).click()
  await row(approval).getByRole('button', { name: /^查看IQC-/ }).click()
  await approval.getByRole('button', { name: '批准检验', exact: true }).click()
  await expect(approval.getByRole('heading', { name: /^IQC-.*已批准$/ })).toBeVisible()
}

async function fillReceipt(page: Page, lot: string, amount: string) {
  await page.getByRole('button', { name: '登记到货', exact: true }).click()
  await page.getByLabel('到货采购行').selectOption({ index: 1 })
  await page.getByRole('combobox',{ name: '收货库位', exact: true }).selectOption({ label: 'STAGE2-A · 入厂库位' })
  await page.getByLabel('供应商批号').fill(lot)
  await page.getByLabel('到货数量').fill(amount)
}

async function submitWithLostResponse(page: Page) {
  await page.route('**/purchase-orders/*/receipts', async route => {
    const response = await route.fetch()
    expect(response.status()).toBe(200)
    await route.abort('internetdisconnected')
  }, { times: 1 })
  await page.getByRole('button', { name: '确认收货', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('提交结果未知')
}

test('采购 110 件、来料复检、供应商附件权限和 100/110 报表', async ({ browser }) => {
  const password = process.env.MANULATTICE_E2E_ADMIN_PASSWORD
  if (!password) throw new Error('Use the isolated source fixture.')
  const admin = await (await browser.newContext()).newPage()
  await login(admin, 'east-admin', password)
  const factory = await admin.getByRole('combobox', { name: '切换工厂' }).inputValue()
  async function create(page: Page, path: string, data: object, status = 200) {
    const csrf = await (await page.request.get('/api/v1/session/csrf')).json()
    const response = await page.request.post('/api/v1/factories/' + factory + path, {
      headers: { [csrf.headerName]: csrf.token, 'Idempotency-Key': crypto.randomUUID() }, data,
    })
    expect(response.status()).toBe(status)
    return await response.json() as { id: string; version: number }
  }
  async function worker(name: string, role: string) {
    await create(admin, '/members', { username: name, password: fixturePassword, subjectType: 'INTERNAL', roles: [role] }, 201)
    const page = await (await browser.newContext()).newPage()
    await login(page, name, fixturePassword)
    return page
  }
  const buyer = await worker('stage2-buyer', 'PURCHASER')
  const purchaserApproval = await worker('stage2-purchase-review', 'PURCHASE_APPROVER')
  const warehouse = await worker('stage2-warehouse', 'WAREHOUSE')
  const entry = await worker('stage2-inspection', 'QUALITY_INSPECTOR')
  const qualityApproval = await worker('stage2-quality-review', 'QUALITY_APPROVER')
  const material = await create(buyer, '/master/materials', { code: 'STAGE2-BILLET', name: '来料钢坯', unit: '件' })
  const depot = await create(buyer, '/master/warehouses', { code: 'STAGE2-DEPOT', name: '样板仓' })
  await create(buyer, '/master/locations', { code: 'STAGE2-A', name: '入厂库位', warehouseId: depot.id })
  const supplier = await create(buyer, '/master/suppliers', { code: 'STAGE2-SUP', name: '甲方供应商' })
  await create(buyer, '/master/specs', { materialId: material.id, criteria: '表面无开裂并记录隔离数量' })
  await moduleLink(buyer, '主数据').click()
  await buyer.getByRole('button', { name: '来料检验规格', exact: true }).click()
  await buyer.getByRole('button', { name: '发布规格', exact: true }).click()
  await expect(buyer.getByRole('cell', { name: '已发布', exact: true })).toBeVisible()

  await moduleLink(buyer, '采购申请').click()
  await buyer.getByRole('button', { name: '新建采购申请' }).click()
  await buyer.getByRole('combobox',{ name: '申请供应商', exact: true }).selectOption({ label: 'STAGE2-SUP · 甲方供应商' })
  await buyer.getByLabel('申请原因').fill('计划消耗 100 件，加购 10 件备用')
  await buyer.getByRole('combobox',{ name: '采购物料', exact: true }).selectOption({ label: 'STAGE2-BILLET · 来料钢坯' })
  await buyer.getByLabel('申请数量').fill('110')
  await buyer.getByLabel('单价').fill('9.50')
  await buyer.getByRole('button', { name: '保存采购申请' }).click()
  await buyer.getByRole('button', { name: '提交采购审批' }).click()
  await expect(buyer.getByRole('heading', { name: /^PR-.*待审批$/ })).toBeVisible()
  await purchaserApproval.goto('/factories/' + factory)
  await purchaserApproval.getByRole('list', { name: '待办与异常' }).getByRole('link', { name: /待审批采购/ }).click()
  await expect(purchaserApproval.getByRole('cell', { name: '110', exact: true })).toBeVisible()
  await purchaserApproval.getByRole('button', { name: '批准采购申请' }).click()
  await expect(purchaserApproval.getByRole('heading', { name: /^PR-.*已批准$/ })).toBeVisible()
  await buyer.getByRole('button', { name: '刷新', exact: true }).click()
  await buyer.getByRole('button', { name: '生成采购订单' }).click()
  await expect(buyer.getByText('操作成功。')).toBeVisible()
  await moduleLink(buyer, '采购订单').click()
  await buyer.getByRole('button', { name: /^查看PO-/ }).click()
  await buyer.getByRole('button', { name: '发送采购订单' }).click()
  const sentOrder = buyer.getByRole('heading', { name: /^PO-.*已发出$/ })
  await expect(sentOrder).toBeVisible()
  const firstOrderNumber = (await sentOrder.innerText()).split(' · ')[0]!

  await moduleLink(warehouse, '采购订单').click()
  await warehouse.getByRole('button', { name: '查看' + firstOrderNumber, exact: true }).click()
  await fillReceipt(warehouse, 'STAGE2-LOT-A', '60')
  await submitWithLostResponse(warehouse)
  const receiptPanel = warehouse.getByRole('region', { name: '操作回执' })
  await expect(receiptPanel.getByRole('listitem')).toContainText(firstOrderNumber)

  const otherUnit = await create(buyer, '/master/materials', { code: 'STAGE2-BOX', name: '配件箱', unit: '箱' })
  const application = await create(buyer, '/purchase-applications', {
    supplierId: supplier.id, currency: 'CNY', reason: '并行到货样板', lines: [
      { materialId: material.id, quantity: '25', unitPrice: '9.50' },
      { materialId: otherUnit.id, quantity: '3', unitPrice: '1.00' },
    ],
  })
  const path = '/purchase-applications/' + application.id
  const submitted = await create(buyer, path + '/submit', { version: application.version })
  const approved = await create(purchaserApproval, path + '/approve', { version: submitted.version })
  const secondOrder = await create(buyer, path + '/order', { version: approved.version })
  await create(buyer, '/purchase-orders/' + secondOrder.id + '/send', { version: secondOrder.version })
  const secondPath = '/api/v1/factories/' + factory + '/purchase-orders/' + secondOrder.id
  const { number: secondOrderNumber } = await (await warehouse.request.get(secondPath)).json() as { number: string }
  const orderDetail = warehouse.getByRole('region', { name: '采购详情' })
  await warehouse.getByRole('button', { name: '刷新', exact: true }).click()
  await expect(orderDetail.getByRole('cell', { name: '60 / 50', exact: true })).toBeVisible()
  const openSecond = warehouse.getByRole('button', { name: '查看' + secondOrderNumber, exact: true })
  await warehouse.route('**' + secondPath, route => route.fulfill({ status: 503, json: { message: '合成读取失败' } }), {
    times: 1,
  })
  await openSecond.click()
  await expect(warehouse.getByRole('alert')).toBeVisible()
  await expect(orderDetail).toHaveCount(0)
  await expect(warehouse.getByRole('button', { name: '登记到货', exact: true })).toHaveCount(0)

  await openSecond.click()
  await expect(orderDetail.getByRole('heading')).toContainText(secondOrderNumber)
  await fillReceipt(warehouse, 'STAGE2-UNSAVED', '7')
  await warehouse.getByRole('button', { name: '查询收货回执', exact: true }).click()
  await expect(receiptPanel).toContainText('收货已入账 · ' + firstOrderNumber)
  await expect(orderDetail.getByRole('heading')).toContainText(secondOrderNumber)
  await expect(warehouse.getByLabel('到货数量')).toHaveValue('7')
  await expect(warehouse.getByLabel('供应商批号')).toHaveValue('STAGE2-UNSAVED')
  await expect(orderDetail.getByLabel('历史收货')).toHaveCount(0)

  await warehouse.goto('/factories/' + factory)
  const pendingLink = (number: string) => warehouse.getByRole('list', { name: '待办与异常' })
    .getByRole('link', { name: new RegExp(number + ' ·') })
  await expect(pendingLink(firstOrderNumber)).toContainText('待收 50 件')
  await warehouse.getByRole('link', { name: '查看全部待办', exact: true }).click()
  await warehouse.getByLabel('待办类别').selectOption('receiving')
  const secondTask = pendingLink(secondOrderNumber)
  await expect(secondTask).toContainText('甲方供应商')
  await expect(secondTask).toContainText('25 件')
  await expect(secondTask).toContainText('3 箱')
  const queuePath = '/api/v1/factories/' + factory + '/work-queue/receiving'
  expect((await buyer.request.get(queuePath)).status()).toBe(403)
  const smallPage = await (await warehouse.request.get(queuePath + '?size=1&offset=1')).json()
  expect(smallPage).toMatchObject({ total: 2, hasMore: false, items: [{ number: secondOrderNumber }] })
  await secondTask.click()
  await expect(orderDetail.getByRole('heading')).toContainText(secondOrderNumber)
  await warehouse.getByRole('button', { name: '查看' + firstOrderNumber, exact: true }).click()
  await expect(orderDetail.getByRole('cell', { name: '60 / 50', exact: true })).toBeVisible()
  await expect(orderDetail.getByRole('button', { name: '确认收货', exact: true })).toHaveCount(0)
  await moduleLink(entry, '来料检验').click()
  await moduleLink(qualityApproval, '来料检验').click()
  await inspect(entry, qualityApproval, 'STAGE2-LOT-A', '60', '0')
  await fillReceipt(warehouse, 'STAGE2-LOT-B', '50')
  await submitWithLostResponse(warehouse)
  await warehouse.evaluate(() => {
    const key = Object.keys(localStorage).find(name => name.startsWith('manulattice.receipt.'))!
    const { documentNumber, ...legacy } = JSON.parse(localStorage.getItem(key)!)
    localStorage.setItem(key, JSON.stringify(legacy))
  })
  await warehouse.reload()
  await expect(orderDetail.getByRole('heading')).toContainText(firstOrderNumber)
  await warehouse.getByRole('button', { name: '查询收货回执', exact: true }).click()
  await expect(receiptPanel).toContainText('收货已入账 · ' + firstOrderNumber)
  await expect(orderDetail.getByRole('cell', { name: '110 / 0', exact: true })).toBeVisible()
  await expect(orderDetail.getByLabel('历史收货').getByRole('listitem')).toHaveCount(2)
  const remaining = await (await warehouse.request.get(queuePath)).json()
  expect(remaining.items.map((item: { number: string }) => item.number)).toEqual([secondOrderNumber])
  await inspect(entry, qualityApproval, 'STAGE2-LOT-B', '40', '10')
  await qualityApproval.screenshot({ path: test.info().outputPath('incoming-inspection.png'), fullPage: true })

  await moduleLink(warehouse, '库存').click()
  const stock = warehouse.locator('[aria-label="库存余额"] table')
  await expect(stock.getByRole('row').filter({ hasText: '已隔离' }).locator('td:nth-child(5)')).toHaveText('10')
  await expect(stock.getByRole('row').filter({ hasText: '已拆分' }).locator('td:nth-child(5)')).toHaveText('0')
  const released = stock.getByRole('row').filter({ hasText: '已放行' })
  await expect(released).toHaveCount(2)
  const quantities = await released.locator('td:nth-child(7)').allTextContents()
  expect(quantities.reduce((sum, count) => sum + Number(count), 0)).toBe(100)
  const inventoryPath = '/api/v1/factories/' + factory + '/inventory'
  const bins = await (await warehouse.request.get(inventoryPath + '/balances?state=RELEASED')).json() as
    { lotId: string; lotNumber: string; version: number; onHand: string; locationId: string }[]
  const bin = bins[0]!
  const count = await create(warehouse, '/inventory/counts', {
    lotId: bin.lotId, locationId: bin.locationId, version: bin.version, observed: bin.onHand,
  })
  const countReviewer = await worker('stage2-count-review', 'INVENTORY_APPROVER')
  await countReviewer.getByRole('list', { name: '待办与异常' }).getByRole('link', { name: /待审批盘点/ }).click()
  await expect(countReviewer).toHaveURL(new RegExp('count=' + count.id))
  await countReviewer.getByRole('button', { name: '批准盘点' }).click()
  await expect(countReviewer.getByLabel('盘点单', { exact: true })).toContainText('已批准')
  await released.filter({ hasText: bins[0]!.lotNumber }).getByRole('button', { name: '查看流水' }).click()
  await expect(warehouse.getByLabel('库存流水')).toBeVisible()
  await warehouse.route(url => url.pathname === inventoryPath + '/lots/' + bins[1]!.lotId,
    route => route.fulfill({ status: 503 }), { times: 1 })
  await released.filter({ hasText: bins[1]!.lotNumber }).getByRole('button', { name: '查看流水' }).click()
  await expect(warehouse.getByRole('alert')).toBeVisible()
  await expect(warehouse.getByLabel('库存流水')).toHaveCount(0)
  const analyst = await worker('stage4-analyst', 'ANALYST')
  const otherSupplier = await create(buyer, '/master/suppliers', { code: 'STAGE4-OTHER', name: '乙方供应商' })
  async function supplierAccount(name: string, supplierId: string) {
    await create(admin, '/members', { username: name, password: fixturePassword, subjectType: 'SUPPLIER', supplierId, roles: ['SUPPLIER'] }, 201)
    const page = await (await browser.newContext()).newPage()
    await login(page, name, fixturePassword)
    return page
  }
  const vendor = await supplierAccount('stage4-vendor-a', supplier.id)
  const other = await supplierAccount('stage4-vendor-b', otherSupplier.id)
  const qualityPath = '/api/v1/factories/' + factory + '/lot-quality'
  const [held] = await (await entry.request.get(qualityPath)).json()
  await moduleLink(entry, '批次隔离与处置').click()
  await entry.getByRole('button', { name: held.number, exact: true }).click()
  await entry.getByLabel('处置类型').selectOption('REINSPECT')
  await entry.getByLabel('复检判定').selectOption({ label: '不合格' })
  await entry.getByLabel('处置依据').fill('隔离的十件复检仍有缺陷')
  await entry.getByRole('button', { name: '提交处置', exact: true }).click()
  await expect(entry.getByText(/复检 · 待审批 · 10/)).toBeVisible()
  await moduleLink(qualityApproval, '批次隔离与处置').click()
  await qualityApproval.getByRole('button', { name: held.number, exact: true }).click()
  await qualityApproval.getByRole('button', { name: '批准处置' }).click()
  await expect(qualityApproval.getByText(/复检 · 已批准 · 10/)).toBeVisible()
  const disposition = (await (await entry.request.get(qualityPath + '/' + held.id)).json()).dispositions[0].id

  await moduleLink(entry, '供应商整改').click()
  await entry.getByLabel('搜索来料批次').fill(held.number)
  await entry.getByRole('button', { name: '查询来料批次' }).click()
  await entry.getByRole('combobox', { name: '来料批次', exact: true }).selectOption(held.id)
  await entry.getByLabel('标题', { exact: true }).fill('钢坯质量整改')
  await entry.getByLabel('发给供应商的问题').fill('请说明表面缺陷的原因和纠正措施')
  await entry.getByRole('button', { name: '保存整改草稿' }).click()
  await expect(entry.getByRole('heading', { name: '钢坯质量整改' })).toBeVisible()
  const secondCorrection = await create(entry, '/supplier-corrections', { lotId: held.id, title: '独立补证事项', problem: '另行核查' })
  await moduleLink(entry, '库存').click()
  await moduleLink(entry, '供应商整改').click()
  await entry.getByRole('button', { name: /钢坯质量整改/ }).click()
  await expect(entry.getByRole('heading', { name: '钢坯质量整改' })).toBeVisible()
  await entry.route('**/supplier-corrections/' + secondCorrection.id, route => route.fulfill({ status: 503 }), { times: 1 })
  await entry.getByRole('button', { name: /独立补证事项/ }).click()
  await expect(entry.getByRole('alert')).toBeVisible()
  await expect(entry.getByRole('button', { name: '上传附件' })).toHaveCount(0)
  await entry.getByRole('button', { name: /钢坯质量整改/ }).click()
  const upload = entry.getByLabel('整改附件', { exact: false })
  await entry.getByLabel('给供应商查看').uncheck()
  await upload.setInputFiles({ name: '内部记录.txt', mimeType: 'text/plain', buffer: Buffer.from('内部复核证据') })
  await entry.getByRole('button', { name: '上传附件' }).click()
  const privateLink = entry.getByRole('link', { name: '内部记录.txt' })
  await expect(privateLink).toBeVisible()
  const privateUrl = await privateLink.getAttribute('href')
  await entry.getByLabel('给供应商查看').check()
  await upload.setInputFiles({ name: '检查记录.txt', mimeType: 'text/plain', buffer: Buffer.from('合成缺陷样本') })
  await entry.getByRole('button', { name: '上传附件' }).click()
  await expect(entry.getByRole('link', { name: '检查记录.txt' })).toBeVisible()
  await entry.getByRole('button', { name: '发布给供应商' }).click()
  await expect(entry.getByRole('button', { name: /钢坯质量整改 · 待供应商提交/ })).toBeVisible()
  await moduleLink(vendor, '供应商整改').click()
  await vendor.getByRole('button', { name: /钢坯质量整改/ }).click()
  const publicUrl = await vendor.getByRole('link', { name: '检查记录.txt' }).getAttribute('href')
  expect(privateUrl && publicUrl).toBeTruthy()
  const download = await vendor.request.get(publicUrl!)
  expect(download.status()).toBe(200)
  expect(download.headers()['content-disposition']).toContain('attachment')
  expect(download.headers()['x-content-type-options']).toContain('nosniff')
  expect(await download.text()).toBe('合成缺陷样本')
  expect((await vendor.request.get(privateUrl!)).status()).toBe(404)
  expect((await other.request.get(publicUrl!)).status()).toBe(404)
  await vendor.getByLabel('整改说明').fill('加做外观检查并按批留档')
  await vendor.getByRole('button', { name: '提交供应商答复' }).click()
  await expect(vendor.getByRole('button', { name: /钢坯质量整改 · 待质量复核/ })).toBeVisible()
  await moduleLink(qualityApproval, '供应商整改').click()
  await qualityApproval.getByRole('button', { name: /钢坯质量整改/ }).click()
  await qualityApproval.getByLabel('复核说明').fill('以原批复检结果结案')
  await qualityApproval.getByLabel('已批准处置单').selectOption(disposition)
  await qualityApproval.getByRole('button', { name: '结案', exact: true }).click()
  await expect(qualityApproval.getByRole('button', { name: /钢坯质量整改 · 已关闭/ })).toBeVisible()
  await moduleLink(analyst, '运营报表').click()
  await expect(analyst.getByRole('row').filter({ hasText: '来料一次合格' })).toContainText('100 / 110')
  await analyst.getByRole('button', { name: '查看来料检验明细' }).click()
  await expect(analyst.getByRole('heading', { name: '来料一次合格明细' })).toBeVisible()
  await expect(analyst.getByRole('cell', { name: /^IQC-/ })).toHaveCount(2)
  await analyst.getByLabel('开始日期').fill('2000-01-01')
  await analyst.getByRole('button', { name: '查询报表' }).click()
  await expect(analyst.getByRole('alert')).toContainText('366')
  await expect(analyst.getByText(/100 \/ 110/)).toHaveCount(0)
  await expect(analyst.getByRole('heading', { name: '来料一次合格明细' })).toHaveCount(0)
})
