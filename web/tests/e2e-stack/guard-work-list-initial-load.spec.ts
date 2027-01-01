import { expect, test } from './helpers/fixtures'
import { demoTemplate } from './helpers/oracle'
import { marker } from './helpers/stack'
import {
  expectWorkItemVisible,
  openWorkList,
  uiLoginByApiExpectWork,
  workListItems,
} from './helpers/ui'

/**
 * 回归守卫（#169）：办事列表首轮扫描必须等初始加载完成。
 * page-title 先于数据渲染，loading 中无行、无分页器、无空态——首轮裸扫会立即放弃
 * （本地快 runner 复现不了，GH 慢 runner 间歇红，Regression 门 4/6 连红的失败家族）。
 * 这里用路由闸门扣住列表响应，把竞态在本地变成确定性红：修前必红、修后必绿。
 */

test('慢列表加载下首轮扫描仍能找到目标行', async ({ page, oracle }) => {
  let onFindHeld!: () => void
  const findHeld = new Promise<void>((resolve) => {
    onFindHeld = resolve
  })
  let releaseRequest!: () => void
  const requestGate = new Promise<void>((resolve) => {
    releaseRequest = resolve
  })
  let held = false
  // 只扣列表页自身的 /1/10 请求：工作台的 KPI 也会请求 /findProcessed/1/1，
  // 若匹配整个 /findProcessed/ 会误扣 KPI，导致列表请求照常完成、闸门失效。
  await page.route(/\/admin\/process\/findProcessed\/1\/10(?:\?|$)/, async (route) => {
    if (!held) {
      held = true
      onFindHeld()
      await requestGate
    }
    await route.continue()
  })

  const template = await demoTemplate(oracle)
  const reason = marker('慢加载')
  const processId = await oracle.startApproval('alice', template, reason)
  await oracle.approve('bob', processId, 1)

  await uiLoginByApiExpectWork(page, 'bob')
  await openWorkList(page, '已处理')
  await findHeld
  await expect(workListItems(page)).toHaveCount(0)

  let settled = false
  const pending = expectWorkItemVisible(page, reason).then((item) => {
    settled = true
    return item
  })
  // 响应仍被闸门扣住：首轮扫描必须保持等待，不能对着 loading 空态立即放弃。
  expect(settled, '列表响应未返回前扫描不应结束').toBe(false)
  releaseRequest()
  const item = await pending
  await expect(item).toBeVisible()
})
