// #613 T01 性能基准场景定义（B01–B13）。
//
// 每个场景声明复现步骤、范围与缓存状态。`variants.baseline` 是优化前（35bc6b4f 原生入口）
// 的负载；`variants.after` 留给 T18 复测，命令走统一入口（make check / make verify 等）。
// 基线不改变工作负载：命令与 35bc6b4f 的日常/CI 原生入口一致。
//
// 约定：
// - `steps[].metrics` 用正则从该步骤日志里抽取测试数量等指标（pattern 的第 group 组为数值）。
// - `changes` 在样本运行前把 `append` 追加到目标文件，样本结束（含失败）后恢复原内容；
//   用来让 `make check` 的影响范围判定看到真实的未暂存改动，测试单选中的范围。
// - `sharesBaselineWith`：基线没有范围选择，B04–B07 与 B10 共用同一套全仓 verify 样本，
//   报告里会注明「范围差异单列」。

export const scenarios = [
  {
    id: 'B01',
    title: '无依赖缓存全量冷构建',
    cacheState: 'cold（隔离 npm cache 与 maven local repo）',
    scope: '全仓构建：服务端 mvn install（跳过测试）+ 前端 npm ci 与 build:prod；不含测试',
    preconditions: '网络可访问 npm registry 与 Maven Central；机器空闲',
    reproduce: 'node scripts/bench.mjs run B01 --runs 3 --variant baseline --label baseline',
    isolated: true,
    defaultRuns: 3,
    variants: {
      baseline: {
        steps: [
          { name: 'clean-outputs', command: 'make clean' },
          {
            name: 'web-ci-cold',
            command:
              'npm --prefix web ci --cache "$BENCH_ISOLATED/npm-cache" --prefer-online --no-audit --no-fund',
          },
          {
            name: 'server-install-cold',
            command:
              'mvn -B -ntp -DskipTests -f server/pom.xml -Dmaven.repo.local="$BENCH_ISOLATED/m2" install',
          },
          { name: 'web-build', command: 'npm --prefix web run build:prod' },
        ],
      },
      after: {
        steps: [
          { name: 'clean-outputs', command: 'make clean' },
          {
            name: 'root-ci-cold',
            command:
              'npm ci --cache "$BENCH_ISOLATED/npm-cache" --prefer-online --no-audit --no-fund',
          },
          {
            name: 'web-ci-cold',
            command:
              'npm --prefix web ci --cache "$BENCH_ISOLATED/npm-cache" --prefer-online --no-audit --no-fund',
          },
          {
            name: 'server-install-cold',
            command:
              'mvn -B -ntp -DskipTests -f server/pom.xml -Dmaven.repo.local="$BENCH_ISOLATED/m2" install',
          },
          { name: 'web-build', command: 'npm --prefix web run build:prod' },
        ],
      },
    },
  },
  {
    id: 'B02',
    title: '依赖命中全量构建',
    cacheState: 'warm（默认 npm cache 与 ~/.m2 命中），清空构建产物',
    scope: '全仓构建：npm ci（命中缓存）+ 服务端 mvn install（跳过测试）+ 前端 build:prod',
    preconditions: '依赖缓存已预热（至少一次 npm ci 与 mvn install）',
    reproduce: 'node scripts/bench.mjs run B02 --runs 3 --variant baseline --label baseline',
    defaultRuns: 3,
    variants: {
      baseline: {
        steps: [
          { name: 'clean-outputs', command: 'make clean' },
          {
            name: 'web-ci-warm',
            command: 'npm --prefix web ci --prefer-offline --no-audit --no-fund',
          },
          {
            name: 'server-install-warm',
            command: 'mvn -B -ntp -DskipTests -f server/pom.xml install',
          },
          { name: 'web-build', command: 'npm --prefix web run build:prod' },
        ],
      },
      after: {
        steps: [
          { name: 'clean-outputs', command: 'make clean' },
          { name: 'root-ci-warm', command: 'npm ci --no-audit --no-fund' },
          {
            name: 'web-ci-warm',
            command: 'npm --prefix web ci --prefer-offline --no-audit --no-fund',
          },
          {
            name: 'server-install-warm',
            command: 'mvn -B -ntp -DskipTests -f server/pom.xml install',
          },
          { name: 'web-build', command: 'npm --prefix web run build:prod' },
        ],
      },
    },
  },
  {
    id: 'B03',
    title: '无变更重复验证与构建（可缓存范围）',
    cacheState: 'warm（无源码变更；对应 Nx 白名单缓存范围）',
    scope: '前端 verify（verify:static + test:unit）与 build:prod；基线无任务缓存，每轮全跑',
    preconditions: '依赖与构建产物已就绪；工作区无改动',
    reproduce: 'node scripts/bench.mjs run B03 --runs 3 --variant baseline --label baseline',
    defaultRuns: 3,
    variants: {
      baseline: {
        steps: [
          {
            name: 'web-verify',
            command: 'npm --prefix web run verify',
            metrics: [
              { name: 'tests', pattern: 'Tests\\s+(\\d+) passed', aggregate: 'last' },
              { name: 'testFiles', pattern: 'Test Files\\s+(\\d+) passed', aggregate: 'last' },
              { name: 'vitestSeconds', pattern: 'Duration\\s+([\\d.]+)s', aggregate: 'last' },
            ],
          },
          { name: 'web-build', command: 'npm --prefix web run build:prod' },
        ],
      },
      after: {
        env: { NX_DAEMON: 'false' },
        steps: [
          {
            name: 'nx-web-verify',
            command: './node_modules/.bin/nx run web:verify --output-style=static',
          },
          {
            name: 'nx-web-build',
            command: './node_modules/.bin/nx run web:build --output-style=static',
          },
        ],
      },
    },
  },
  {
    id: 'B04',
    title: '单前端组件快速验证（范围差异单列）',
    cacheState: 'warm（改动单个前端组件）',
    scope: '基线无范围选择：全仓 verify；目标实现：受影响项目 check（web）',
    preconditions: '依赖与构建产物已就绪',
    reproduce: 'node scripts/bench.mjs run B04 --runs 3 --variant after --label after',
    sharesBaselineWith: 'B10',
    defaultRuns: 3,
    variants: {
      baseline: {
        steps: null,
      },
      after: {
        env: { NX_SKIP_NX_CACHE: 'true', TZ: 'Asia/Shanghai' },
        changes: [{ file: 'web/src/components/DataCard.vue', append: '\n<!-- bench: B04 -->\n' }],
        steps: [{ name: 'make-check', command: 'make check' }],
      },
    },
  },
  {
    id: 'B05',
    title: '单后端模块快速验证（范围差异单列）',
    cacheState: 'warm（改动单个后端域模块）',
    scope: '基线无范围选择：全仓 verify；目标实现：受影响项目 check（server 单模块）',
    preconditions: '依赖与构建产物已就绪',
    reproduce: 'node scripts/bench.mjs run B05 --runs 3 --variant after --label after',
    sharesBaselineWith: 'B10',
    defaultRuns: 3,
    variants: {
      baseline: { steps: null },
      after: {
        env: { NX_SKIP_NX_CACHE: 'true', TZ: 'Asia/Shanghai' },
        changes: [
          {
            file: 'server/lingshu-oa-expense/src/main/java/com/lautung/lingshu/oa/expense/repository/ExpenseClaimRepository.java',
            append: '// bench: B05\n',
          },
        ],
        steps: [{ name: 'make-check', command: 'make check' }],
      },
    },
  },
  {
    id: 'B06',
    title: '后端公共模块快速验证（范围差异单列）',
    cacheState: 'warm（改动 lingshu-oa-common）',
    scope: '基线无范围选择：全仓 verify；目标实现：公共模块覆盖下游（受影响模块 + 服务端测试）',
    preconditions: '依赖与构建产物已就绪',
    reproduce: 'node scripts/bench.mjs run B06 --runs 3 --variant after --label after',
    sharesBaselineWith: 'B10',
    defaultRuns: 3,
    variants: {
      baseline: { steps: null },
      after: {
        env: { NX_SKIP_NX_CACHE: 'true', TZ: 'Asia/Shanghai' },
        changes: [
          {
            file: 'server/lingshu-oa-common/src/main/java/com/lautung/lingshu/oa/common/result/Result.java',
            append: '// bench: B06\n',
          },
        ],
        steps: [{ name: 'make-check', command: 'make check' }],
      },
    },
  },
  {
    id: 'B07',
    title: '跨端契约改动验证（范围差异单列）',
    cacheState: 'warm（改动 DTO/接口与前端调用）',
    scope: '基线无范围选择：全仓 verify；目标实现：跨端不确定时扩大到前后端完整验证',
    preconditions: '依赖与构建产物已就绪',
    reproduce: 'node scripts/bench.mjs run B07 --runs 3 --variant after --label after',
    sharesBaselineWith: 'B10',
    defaultRuns: 3,
    variants: {
      baseline: { steps: null },
      after: {
        env: { NX_SKIP_NX_CACHE: 'true', TZ: 'Asia/Shanghai' },
        changes: [
          {
            file: 'server/lingshu-oa-model/src/main/java/com/lautung/lingshu/oa/vo/attendance/AttendanceRepairRequest.java',
            append: '// bench: B07\n',
          },
          { file: 'web/src/api/attendance.ts', append: '// bench: B07\n' },
        ],
        steps: [{ name: 'make-check', command: 'make check' }],
      },
    },
  },
  {
    id: 'B08',
    title: '开发冷启动到后端服务就绪',
    cacheState: 'cold（清空构建产物后启动）',
    scope: '后端 dev profile 到 8800 端口可连接；不含数据库/数据卷清理',
    preconditions:
      '本机 5432 PostgreSQL（lingshu/lingshu，库 lingshu_oa）与 6379 Redis 可用（不清数据卷）；端口 8800 空闲',
    reproduce: 'node scripts/bench.mjs run B08 --runs 3 --variant baseline --label baseline',
    defaultRuns: 3,
    variants: {
      baseline: {
        steps: [
          { name: 'clean-outputs', command: 'make clean' },
          {
            name: 'dev-server-ready',
            command: 'make dev-server',
            ready: { port: 8800, host: '127.0.0.1', timeoutMs: 240000 },
          },
        ],
      },
      after: {
        steps: [
          { name: 'bootstrap', command: 'node scripts/bootstrap.mjs --skip-browsers' },
          { name: 'clean-outputs', command: 'node scripts/clean.mjs' },
          {
            name: 'dev-server-ready',
            command: 'make dev-server',
            ready: { port: 8800, host: '127.0.0.1', timeoutMs: 240000 },
          },
        ],
      },
    },
  },
  {
    id: 'B09',
    title: '开发热启动到后端服务就绪',
    cacheState: 'warm（构建产物已就绪，无源码变更）',
    scope: '后端 dev profile 到 8800 端口可连接；复用已有构建与依赖',
    preconditions:
      '已至少完成一次构建；本机 5432 PostgreSQL（lingshu/lingshu，库 lingshu_oa）与 6379 Redis 可用；端口 8800 空闲',
    reproduce: 'node scripts/bench.mjs run B09 --runs 3 --variant baseline --label baseline',
    defaultRuns: 3,
    variants: {
      baseline: {
        steps: [
          {
            name: 'dev-server-ready',
            command: 'make dev-server',
            ready: { port: 8800, host: '127.0.0.1', timeoutMs: 240000 },
          },
        ],
      },
      after: {
        steps: [
          {
            name: 'dev-server-ready',
            command: 'make dev-server',
            ready: { port: 8800, host: '127.0.0.1', timeoutMs: 240000 },
          },
        ],
      },
    },
  },
  {
    id: 'B10',
    title: '本地完整验证',
    cacheState: 'warm（无变更）',
    scope: 'verify.sh：前端 verify（verify:static + test:unit）串行服务端 mvn test',
    preconditions: '依赖与构建产物已就绪；TZ=Asia/Shanghai；机器空闲',
    reproduce: 'node scripts/bench.mjs run B10 --runs 3 --variant baseline --label baseline',
    defaultRuns: 3,
    variants: {
      baseline: {
        env: { TZ: 'Asia/Shanghai' },
        steps: [
          {
            name: 'verify',
            command: './scripts/verify.sh',
            metrics: [
              { name: 'webTests', pattern: 'Tests\\s+(\\d+) passed', aggregate: 'last' },
              { name: 'webTestFiles', pattern: 'Test Files\\s+(\\d+) passed', aggregate: 'last' },
              { name: 'mvnTests', pattern: 'Tests run: (\\d+),', aggregate: 'sum' },
            ],
          },
        ],
      },
      after: {
        env: { TZ: 'Asia/Shanghai' },
        steps: [
          {
            name: 'verify-parallel',
            command: 'NX_SKIP_NX_CACHE=true ./scripts/verify.sh',
            metrics: [
              { name: 'webTests', pattern: 'Tests\\s+(\\d+) passed', aggregate: 'last' },
              { name: 'mvnTests', pattern: 'Tests run: (\\d+),', aggregate: 'sum' },
            ],
          },
        ],
      },
    },
  },
  {
    id: 'B11',
    title: 'PR / 推送 CI 门禁',
    kind: 'ci',
    workflow: 'CI',
    cacheState: 'GitHub 托管 runner（setup-node / setup-java 缓存）',
    scope:
      'ci.yml：Detect code changes + Backend tests and package + Frontend quality, smoke tests, and build',
    precondition: 'GitHub Actions 运行记录（gh api 导入）',
    reproduce: 'node scripts/bench.mjs import-ci --workflow CI --run <run-id,...> --label baseline',
  },
  {
    id: 'B12',
    title: '真栈完整回归',
    kind: 'ci',
    workflow: 'Regression',
    cacheState: 'GitHub 托管 runner（Buildx GHA 缓存、Playwright 缓存）',
    scope: 'regression.yml：Stack E2E (API + functional) + Compatibility matrix (Chromium/WebKit)',
    preconditions: 'GitHub Actions 运行记录（gh api 导入）',
    reproduce:
      'node scripts/bench.mjs import-ci --workflow Regression --run <run-id,...> --label baseline',
  },
  {
    id: 'B13',
    title: '发布构建（本地演练，不推送镜像/不创建 Release）',
    cacheState: 'warm（依赖已就绪，清空构建产物）',
    scope: 'release.yml validate 等价负载：服务端 mvn package + 前端 build:prod',
    preconditions: '依赖已就绪；不推送镜像、不创建 Release',
    reproduce: 'node scripts/bench.mjs run B13 --runs 3 --variant baseline --label baseline',
    defaultRuns: 3,
    variants: {
      baseline: {
        steps: [
          { name: 'clean-outputs', command: 'make clean' },
          {
            name: 'server-package',
            command: 'mvn -B -ntp -DskipTests -f server/pom.xml package',
          },
          { name: 'web-build', command: 'npm --prefix web run build:prod' },
        ],
      },
      after: {
        steps: [
          { name: 'clean-outputs', command: 'node scripts/clean.mjs' },
          { name: 'release-build', command: 'make release-build' },
        ],
      },
    },
  },
  {
    id: 'B13-CI',
    title: '发布构建（GitHub Release validate + publish）',
    kind: 'ci',
    workflow: 'Release',
    cacheState: 'GitHub 托管 runner（Buildx GHA 缓存）',
    scope: 'release.yml：Validate build and version + Publish images and release',
    preconditions: 'GitHub Actions 运行记录（gh api 导入）',
    reproduce:
      'node scripts/bench.mjs import-ci --workflow Release --run <run-id,...> --label baseline',
  },
]

export const scenariosById = new Map(scenarios.map((scenario) => [scenario.id, scenario]))
