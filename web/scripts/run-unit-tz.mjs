#!/usr/bin/env node
// `npm run test:unit:tz`：业务日期相关的单测在 UTC / Asia/Shanghai / Etc/GMT+12 三档进程时区下都必须绿。
//
// 为什么是脚本而不是 package.json 里的一行 shell `for`：
//   1. 路径写死在 script 里，spec 改名后 vitest 会**静默跳过**不存在的筛选路径并 exit 0
//      （实测 `vitest run <存在> <已改名>` 只跑前者、整体绿），「三档一键复跑」会悄悄
//      退化成单档甚至空转而不报错（#414 评审）。
//   2. CI runner 是 UTC，本地开发机多在 +08：分叉窗口只在某些进程时区下暴露，所以
//      三档必须都能复跑，不能只跑 `verify.sh` 那单档。
//
// 这里先断言每个 spec 文件真实存在，再逐档 spawn，任何一档非零即整体非零。
import { spawnSync } from 'node:child_process'
import { existsSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')

/**
 * 覆盖业务日期口径的 spec（两份 business-date 模块用例 + 四个消费方的跨口径用例）。
 *
 * 新增「按业务日推导」的模块时，把它对应的 spec 加进来——否则该模块只在 `verify.sh`
 * 的单档进程时区下跑，最容易暴露缺陷的那一档反而空转。
 */
const SPECS = [
  'tests/unit/config/business-date.spec.ts',
  'tests/unit/support/business-date.spec.ts',
  'tests/unit/config/hr.spec.js',
  'tests/unit/config/schedule.spec.js',
  'tests/unit/config/expense.spec.js',
  'tests/unit/config/attendance.spec.js',
  'tests/unit/views/my-attendance.spec.js',
]

const TIME_ZONES = ['UTC', 'Asia/Shanghai', 'Etc/GMT+12']

const missing = SPECS.filter((spec) => !existsSync(join(root, spec)))
if (missing.length > 0) {
  console.error(
    `test:unit:tz 的 spec 清单里有不存在的文件（改名后请同步更新 scripts/run-unit-tz.mjs）：\n  ${missing.join('\n  ')}`,
  )
  process.exit(1)
}

// 直接用本地安装的 vitest 可执行文件，不走 `npx`：npx 在没装时可能去联网解析，
// 离线 CI 上会变成一个与该测试无关的失败面。
const vitestBin = join(root, 'node_modules', '.bin', 'vitest')
if (!existsSync(vitestBin)) {
  console.error(`找不到 ${vitestBin}：先在 web/ 下安装依赖（npm ci）。`)
  process.exit(1)
}

for (const timeZone of TIME_ZONES) {
  console.log(`[TZ=${timeZone}]`)
  const result = spawnSync(vitestBin, ['run', ...SPECS], {
    cwd: root,
    stdio: 'inherit',
    env: { ...process.env, TZ: timeZone },
    shell: false,
  })
  if (result.status !== 0) {
    console.error(`\nTZ=${timeZone} 档失败（退出码 ${result.status ?? 'null'}）。`)
    process.exit(result.status ?? 1)
  }
}
