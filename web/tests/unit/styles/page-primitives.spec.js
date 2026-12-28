import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import { compile } from 'sass'

const sourcePath = resolve(process.cwd(), 'src/styles/page-primitives.scss')

describe('page-primitives.scss', () => {
  it('compiles the global filter-form selector without scoped :deep() syntax', () => {
    const source = readFileSync(sourcePath, 'utf8')
    expect(source).not.toContain(':deep(')

    const { css } = compile(sourcePath)
    expect(css).toContain('.ls-filter-form .el-form-item')
    expect(css).not.toContain(':deep')
  })
})
