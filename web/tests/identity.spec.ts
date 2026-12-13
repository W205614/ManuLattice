import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

const administratorPassword = process.env.MANULATTICE_E2E_ADMIN_PASSWORD
const workerPassword = 'stage1-worker-fixture-73a'

async function login(page: Page, username: string, password: string) {
  await page.goto('/')
  await page.getByLabel('用户名', { exact: true }).fill(username)
  await page.getByLabel('口令', { exact: true }).fill(password)
  await page.getByRole('button', { name: '登录', exact: true }).click()
}

async function createMember(page: Page, username: string, role: string) {
  await page.getByRole('link', { name: '成员管理', exact: true }).click()
  await page.getByRole('button', { name: '创建本地账号' }).click()
  await page.getByLabel('成员用户名').fill(username)
  await page.getByLabel('初始口令').fill(workerPassword)
  await page.getByRole('checkbox', { name: role, exact: true }).check()
  await page.getByRole('button', { name: '保存授权' }).click()
  await expect(page.getByRole('status').filter({ hasText: '授权已保存。' })).toBeVisible()
}

test('工厂从空库引导，浏览器创建岗位账号并核对厂级会话和审计', async ({ browser }) => {
  if (!administratorPassword) throw new Error('Use the isolated stage-1 installation fixture.')
  const eastContext = await browser.newContext()
  const westContext = await browser.newContext()
  const workerContext = await browser.newContext({ viewport: { width: 375, height: 740 } })
  const east = await eastContext.newPage()
  const west = await westContext.newPage()
  const worker = await workerContext.newPage()

  await login(east, 'east-admin', administratorPassword)
  await expect(east.getByRole('heading', { name: '东厂', exact: true })).toBeVisible()
  await createMember(east, 'line-worker', '车间操作员')
  await createMember(east, 'quality-approver', '质量审批员')
  await expect(east.getByRole('row').filter({ hasText: 'quality-approver' })).toContainText('质量审批员')
  const eastId = await east.getByRole('combobox', { name: '切换工厂' }).inputValue()

  await login(west, 'west-admin', administratorPassword)
  await west.getByRole('link', { name: '成员管理', exact: true }).click()
  await west.getByRole('button', { name: '添加已有账号' }).click()
  await west.getByLabel('成员用户名').fill('line-worker')
  await west.getByRole('checkbox', { name: '身份管理员', exact: true }).check()
  await west.getByRole('button', { name: '保存授权' }).click()
  await expect(west.getByRole('row').filter({ hasText: 'line-worker' })).toContainText('身份管理员')
  const westId = await west.getByRole('combobox', { name: '切换工厂' }).inputValue()

  await login(worker, 'line-worker', workerPassword)
  await expect(worker.getByRole('heading', { name: '东厂', exact: true })).toBeVisible()
  await expect(worker.getByText('车间操作员', { exact: true })).toBeVisible()
  await expect(worker.getByRole('link', { name: '成员管理', exact: true })).toHaveCount(0)

  const westRead = `**/factories/${westId}/workspace`
  let release!: () => void
  const paused = new Promise<void>(resolve => { release = resolve })
  let readStarted!: () => void
  const started = new Promise<void>(resolve => { readStarted = resolve })
  await worker.route(westRead, async route => {
    const actual = await route.fetch()
    readStarted()
    await paused
    await route.fulfill({ response: actual }).catch(() => {
      // Navigation is allowed to cancel this delayed response.
    })
  }, { times: 1 })
  const picker = worker.getByRole('combobox', { name: '切换工厂' })
  await picker.selectOption(westId)
  try {
    await started
    await expect(worker.getByRole('status')).toHaveText('正在加载工厂工作台…')
    await picker.selectOption(eastId)
    await expect(worker.getByRole('heading', { name: '东厂', exact: true })).toBeVisible()
  } finally {
    release()
  }
  await expect(worker.getByRole('link', { name: '成员管理', exact: true })).toHaveCount(0)

  await worker.route(westRead, route => route.fulfill({ status: 503 }), { times: 1 })
  await picker.selectOption(westId)
  await expect(worker.getByRole('alert')).toContainText('请求处理失败')
  await worker.getByRole('button', { name: '重试', exact: true }).click()
  await expect(worker.getByRole('heading', { name: '西厂', exact: true })).toBeVisible()
  await worker.getByRole('button', { name: '打开导航' }).click()
  await expect(worker.getByRole('link', { name: '成员管理', exact: true })).toBeVisible()
  expect(await worker.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(375)

  await worker.getByRole('link', { name: '成员管理', exact: true }).click()
  await worker.getByRole('button', { name: '创建本地账号' }).click()
  await worker.getByLabel('成员用户名').fill('west-planner')
  await worker.getByLabel('初始口令').fill(workerPassword)
  await worker.getByRole('checkbox', { name: '计划员', exact: true }).check()
  let releaseWrite!: () => void
  const writePaused = new Promise<void>(resolve => { releaseWrite = resolve })
  let committed!: () => void
  const writeCommitted = new Promise<void>(resolve => { committed = resolve })
  await worker.route(`**/factories/${westId}/members`, async route => {
    const actual = await route.fetch()
    expect(actual.status()).toBe(201)
    committed()
    await writePaused
    await route.fulfill({ response: actual }).catch(() => {
      // The command has already committed on the server.
    })
  }, { times: 1 })
  await worker.getByRole('button', { name: '保存授权' }).click()
  try {
    await writeCommitted
    await picker.selectOption(eastId)
    await expect(worker).toHaveURL(new RegExp(`/factories/${eastId}$`))
    await expect(worker.getByRole('heading', { name: '东厂', exact: true })).toBeVisible()
  } finally {
    releaseWrite()
  }
  await expect(worker.getByText('授权已保存。', { exact: true })).toHaveCount(0)
  await west.reload()
  await expect(west.getByRole('row').filter({ hasText: 'west-planner' })).toContainText('计划员')

  const westMember = west.getByRole('row').filter({ hasText: 'line-worker' })
  await westMember.getByRole('button', { name: '编辑授权' }).click()
  await west.getByRole('button', { name: '撤销授权' }).click()
  await expect(westMember).toContainText('已撤销')
  await worker.goto(`/factories/${westId}/members`)
  await expect(worker.getByRole('alert')).toContainText('找不到此资源')
  await west.getByRole('link', { name: '授权审计', exact: true }).click()
  await expect(west.getByRole('cell', { name: '撤销授权', exact: true })).toBeVisible()

  const eastMember = east.getByRole('row').filter({ hasText: 'line-worker' })
  await eastMember.getByRole('button', { name: '编辑授权' }).click()
  await east.getByRole('button', { name: '撤销授权' }).click()
  await expect(eastMember).toContainText('已撤销')
  await worker.goto('/')
  await expect(worker.getByText('当前账号暂无工厂授权。', { exact: true })).toBeVisible()
  await worker.getByRole('button', { name: '退出登录' }).click()
  await expect(worker.getByRole('heading', { name: '登录工作台' })).toBeVisible()
  expect((await worker.request.get('/api/v1/session/me')).status()).toBe(401)
  expect((await worker.request.get('/internal/ready')).status()).toBe(404)
  await Promise.all([eastContext.close(), westContext.close(), workerContext.close()])
})
