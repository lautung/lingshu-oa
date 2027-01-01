# T12 诊断：审批详情 70 秒异常等待（#613）

## 结论

**已定位为产品缺陷（非测试设施）**：`SensitiveDataMasker.maskKeyValueFields` 的正则 `KEY_VALUE_FIELD` 在约 65KB 的纯 `[a-z0-9]` 长文本上发生 O(n²) 回溯，纯 CPU 消耗 69–84 秒。触发路径为 `ConditionRecordReader.maskScalar → SensitiveDataMasker.maskText`，由契约用例 `ConditionRecordContractTest.largeTextFieldAndLongLabelRecordSucceedsBeyondLegacyTextCapacity` 的 65,480 字符 `reason` 字段触发。已另开产品缺陷 issue：<https://github.com/lautung/lingshu-oa/issues/632>；本票（#613 T12）不改业务行为、不删断言、不加超时或重试。

## 证据（已脱敏：仅字段名、耗时与堆栈帧）

### 样本与频率

| 运行 | 场景 | ConditionRecordContractTest 耗时 | 慢请求 | 同窗口其它 ≥1s 请求 |
|---|---|---|---|---|
| CI run [52966174550](https://github.com/lautung/lingshu-oa/actions/runs/52966174550)（完整套件） | 全量后端 verify | 72.63 s | `GET /admin/process/show/114` 70225 ms | 全 job 仅 1 个其它 ≥1s（export 1165 ms） |
| CI run [52964640007](https://github.com/lautung/lingshu-oa/actions/runs/52964640007)（完整套件） | 全量后端 verify | 76.80 s | `GET /admin/process/show/114` 74499 ms | 全 job 仅 1 个慢请求 |
| 本地 solo #1（`-Dtest=ConditionRecordContractTest`） | 单类 | 96.44 s | `GET /admin/process/show/12` 83588 ms | 1 个慢请求 |
| 本地 solo #2 | 单类 | 84.07 s | 同测试 GET 69124 ms | 1 个慢请求 |
| 本地 group（`ConditionRecordContractTest,ConditionBranchContractTest`） | 同组两条件类 | 82.58 s（另一类 3.68 s） | 68055 ms | 1 个慢请求 |

- 出现频率：重复 5 次（CI 完整套件 2/2、本地 solo 2/2、本地同组 1/1）均出现，每次恰好 1 个慢请求，固定落在 `largeTextFieldAndLongLabelRecordSucceedsBeyondLegacyTextCapacity` 的详情读取（该用例 `reason = "needle" + "x".repeat(65474)`，`formValues` 共 65,480 字符）。
- 全类耗时 ≈ 单个慢请求 + 其余 9 个用例（CI 完整套件 72.63 s − 70.225 s ≈ 2.4 s）；慢请求占比 ≈ 96%。

### 根因定位（线程栈）

本地复现时对 surefire fork 执行 `jstack`（22:39，慢请求进行中 34 s）：

```
"main" #1 prio=5 ... runnable  [cpu=32092.60ms elapsed=34.36s]
  java.lang.Thread.State: RUNNABLE
    at java.util.regex.Pattern$BmpCharProperty.match(Pattern.java:4133)
    ...
    at java.util.regex.Matcher.find(Matcher.java:787)
    at SensitiveDataMasker.maskKeyValueFields(SensitiveDataMasker.java:203)
    at SensitiveDataMasker.maskText(SensitiveDataMasker.java:75)
    at ConditionRecordReader.maskScalar(ConditionRecordReader.java:204)
    at ConditionRecordReader.maskValue(ConditionRecordReader.java:188)
    at ConditionRecordReader.presentFields(ConditionRecordReader.java:135)
    at ConditionRecordReader.toVo(ConditionRecordReader.java:95)
    at ConditionRecordReader.readForViewer(ConditionRecordReader.java:68)
    at OaProcessServiceImpl.show(OaProcessServiceImpl.java:102)
    at ConditionRecordContractTest.largeTextFieldAndLongLabelRecordSucceedsBeyondLegacyTextCapacity(ConditionRecordContractTest.java:513)
```

同时 `scheduling-1` 线程处于 `waiting on condition`（空闲），无锁等待；main 线程持续 RUNNABLE 累积 CPU。

机制：`SensitiveDataMasker.KEY_VALUE_FIELD` 为
`(?i)("?)([a-z][a-z0-9_-]*)(\1)(\s*[=:]\s*)(?:"([^"]*)"|([^,)\]\}\r\n]*))`。对不含 `=`/`:` 的长 `[a-z0-9]` 串，每个起始位置先让 `[a-z0-9_-]*` 贪婪吃掉剩余字符，再逐字符回溯尝试 `(\s*[=:]\s*)`，整体 O(n²)；65,480 字符即数十秒 CPU。条件记录字段值在读取时统一走 `SensitiveDataMasker.maskText`（脱敏既有语义），因此业务上任何包含大文本字段的条件记录详情读取都会触发。

### 已排除因素

- 上下文启动：该测试类 context 复用/启动 1.393 s（CI 完整套件）/ 8.989 s（本地 solo），与 70 s 无关；慢请求发生在 `Started ConditionRecordContractTest in ...` 之后。
- 事务锁 / 数据库：main 线程无 BLOCKED/WAITING 栈，H2 无锁等待；慢请求时长与请求内并发写无关。
- 外部资源：测试使用 H2 进程内库 + `InMemoryRedisTemplate`；Flowable `async-executor-activate: false`；无网络调用。
- 调度任务：`scheduling-1` 空闲等待；无调度任务运行记录与慢请求重合。
- 鉴权/路由/日志：`TraceIdFilter` 的 `durationMs` 与 jstack 一致；同测试类其它 `show` 请求毫秒级。

### 复现步骤

```sh
# 单类（约 90–100 s；正常应在 3 s 内）
cd server && TZ=Asia/Shanghai mvn -B -ntp -pl lingshu-oa-server -am test \
  -Dtest=ConditionRecordContractTest -Dsurefire.failIfNoSpecifiedTests=false

# 同组
cd server && TZ=Asia/Shanghai mvn -B -ntp -pl lingshu-oa-server -am test \
  -Dtest=ConditionRecordContractTest,ConditionBranchContractTest -Dsurefire.failIfNoSpecifiedTests=false
```

诊断时抓栈：

```sh
jstack $(pgrep -f surefirebooter | tail -1) > /tmp/jstack.txt
```

## 独立处理范围

- issue #632：修复 `SensitiveDataMasker` 的正则回溯（分隔符预检 / 有界或占有量词 / 线性扫描），保持脱敏语义与调用点不变，并补 ≥64KB 大文本脱敏性能回归用例。
- 本票不修改业务代码；不通过缩短超时、重试或删除断言制造收益。修复 #632 后该测试类预计回落到约 2–4 秒（CI 完整套件 72.63 s / 76.80 s 中约 70 s 消失），可再复测。
