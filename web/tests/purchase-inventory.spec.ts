import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

const fixturePassword = 'stage2-synthetic-cold-53a'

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

async function receive(page: Page, lot: string, amount: string, totals: string) {
  await page.getByRole('button', { name: '登记到货', exact: true }).click()
  await page.getByLabel('到货采购行').selectOption({ index: 1 })
  await page.getByLabel('收货库位').selectOption({ label: 'STAGE2-A · 入厂库位' })
  await page.getByLabel('供应商批号').fill(lot)
  await page.getByLabel('到货数量').fill(amount)
  await page.getByRole('button', { name: '确认收货' }).click()
  await expect(page.getByRole('cell', { name: totals, exact: true })).toBeVisible()
}

test('独立岗位完成采购 110 件和 60 加 50 分批验收入库', async ({ browser }) => {
  const password = process.env.MANULATTICE_E2E_ADMIN_PASSWORD
  if (!password) throw new Error('Use the isolated source fixture.')
  const admin = await (await browser.newContext()).newPage()
  await login(admin, 'east-admin', password)
  const factory = await admin.getByRole('combobox', { name: '切换工厂' }).inputValue()
  async function create(page: Page, path: string, data: object, status = 200) {
    const csrf = await (await page.request.get('/api/v1/session/csrf')).json()
    const response = await page.request.post('/api/v1/factories/' + factory + path, {
      headers: { [csrf.headerName]: csrf.token }, data,
    })
    expect(response.status()).toBe(status)
    return await response.json() as { id: string }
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
  await create(buyer, '/master/suppliers', { code: 'STAGE2-SUP', name: '甲方供应商' })
  await create(buyer, '/master/specs', { materialId: material.id, criteria: '表面无开裂并记录隔离数量' })
  await moduleLink(buyer, '主数据').click()
  await buyer.getByRole('button', { name: '来料检验规格', exact: true }).click()
  await buyer.getByRole('button', { name: '发布规格', exact: true }).click()
  await expect(buyer.getByRole('cell', { name: '已发布', exact: true })).toBeVisible()

  await moduleLink(buyer, '采购申请').click()
  await buyer.getByRole('button', { name: '新建采购申请' }).click()
  await buyer.getByLabel('申请供应商').selectOption({ label: 'STAGE2-SUP · 甲方供应商' })
  await buyer.getByLabel('申请原因').fill('计划消耗 100 件，加购 10 件备用')
  await buyer.getByLabel('采购物料').selectOption({ label: 'STAGE2-BILLET · 来料钢坯' })
  await buyer.getByLabel('申请数量').fill('110')
  await buyer.getByLabel('单价').fill('9.50')
  await buyer.getByRole('button', { name: '保存采购申请' }).click()
  await buyer.getByRole('button', { name: '提交采购审批' }).click()
  await expect(buyer.getByRole('heading', { name: /^PR-.*待审批$/ })).toBeVisible()
  await moduleLink(purchaserApproval, '采购申请').click()
  await purchaserApproval.getByRole('button', { name: /^查看PR-/ }).click()
  await expect(purchaserApproval.getByRole('cell', { name: '110', exact: true })).toBeVisible()
  await purchaserApproval.getByRole('button', { name: '批准采购申请' }).click()
  await expect(purchaserApproval.getByRole('heading', { name: /^PR-.*已批准$/ })).toBeVisible()
  await buyer.getByRole('button', { name: '刷新', exact: true }).click()
  await buyer.getByRole('button', { name: '生成采购订单' }).click()
  await expect(buyer.getByText('操作成功。')).toBeVisible()
  await moduleLink(buyer, '采购订单').click()
  await buyer.getByRole('button', { name: /^查看PO-/ }).click()
  await buyer.getByRole('button', { name: '发送采购订单' }).click()
  await expect(buyer.getByRole('heading', { name: /^PO-.*已发出$/ })).toBeVisible()

  await moduleLink(warehouse, '采购订单').click()
  await warehouse.getByRole('button', { name: /^查看PO-/ }).click()
  await receive(warehouse, 'STAGE2-LOT-A', '60', '60 / 50')
  await moduleLink(entry, '来料检验').click()
  await moduleLink(qualityApproval, '来料检验').click()
  await inspect(entry, qualityApproval, 'STAGE2-LOT-A', '60', '0')
  await receive(warehouse, 'STAGE2-LOT-B', '50', '110 / 0')
  await inspect(entry, qualityApproval, 'STAGE2-LOT-B', '40', '10')

  await moduleLink(warehouse, '库存').click()
  const stock = warehouse.locator('[aria-label="库存余额"] table')
  await expect(stock.getByRole('row').filter({ hasText: '已隔离' }).locator('td:nth-child(5)')).toHaveText('10')
  await expect(stock.getByRole('row').filter({ hasText: '已拆分' }).locator('td:nth-child(5)')).toHaveText('0')
  const released = stock.getByRole('row').filter({ hasText: '已放行' })
  await expect(released).toHaveCount(2)
  const quantities = await released.locator('td:nth-child(7)').allTextContents()
  expect(quantities.reduce((sum, count) => sum + Number(count), 0)).toBe(100)
})
