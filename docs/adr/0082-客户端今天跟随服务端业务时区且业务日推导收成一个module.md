# 客户端「今天」跟随服务端业务时区，业务日推导收成一个前端 module

服务端时间早已钉在 +08:00：容器 `TZ=Asia/Shanghai`、数据库会话时区 `+08:00`、Jackson 输出同一套（[ADR 0031](0031-公共字段由应用填且时间与引擎历史同源.md)），业务日一律从 `LocalDate.now()` 读。测试侧到 [#406](https://github.com/lautung/lingshu-oa/issues/406) 才把「今天」收成 `web/tests/helpers/business-date.ts`，但**产品侧**（`web/src/`）的同一笔假设一直跟着浏览器本地时区走：`hr.ts` 的 `todayText()`、`schedule.ts` 的 `nowLocal()`、`attendance.ts` 的 `currentMonthText()` 都用 `new Date()` 配 `getFullYear/getMonth/getDate`。

分叉不需要等某个特定日期：浏览器在 UTC 时，业务日 00:00–08:00（UTC 16:00–24:00）两侧客户端「今天」比服务日早一天。可复现的三种错法——人事状态完全相反（服务端说在职，客户端标「待入职」，与统计卡数字打架）、报销预填的发生日期就是「明天」直接撞服务端 201「费用发生日期不合法」、预约取消按钮与「开始时间不能早于当前时间」判定与 +08 反向。门禁 `check:test-tooling` 只扫 `web/tests`，所以 `web/src` 里就地写 `new Date().getFullYear()` 从未被拦。

## 决定

1. **选定「客户端跟随业务时区」，不做服务端时钟端点**。服务端已经只认 +08:00，客户端跟同一口径即同源：零新增请求、零鉴权面、零失败兜底。备选的服务端 `GET /admin/clock` 会把问题以「请求失败按什么兜底」的形式带回来——兜底本身又只能退回本地时区。异地出差用户看到的「今天」是公司日，这正是业务语义。
2. **新增 `web/src/config/business-date.ts` 作为产品侧唯一 owner**，导出 `BUSINESS_TIME_ZONE`、`businessToday(now?)`、`businessMonth(now?)`、`businessNowLocal(now?)`、`businessClock(now?)`。实现照 #406 的测试侧 helper：`Intl.DateTimeFormat` 取业务时区的日历/墙钟部分，输出与进程时区无关；所有函数接受可注入的固定瞬间。不额外提供「相对今天偏移 N 天」的导出——产品侧目前没有调用者，日期加减仍走 `schedule.ts` 的 `shiftDays`（纯字符串运算）。
3. **业务时刻用字符串而不是 `Date`**：`businessNowLocal()` 返回 `YYYY-MM-DDTHH:mm`，与 `<input type="datetime-local">` 同形；「与预约开始时间比大小」只剩字典序比较，不经过任何时区换算。页头秒级钟面用 `businessClock()`（`HH:mm:ss`）：打卡时刻一律以服务端为准（ADR 0073），钟面必须与之同源，否则异地用户会看到「现在 10:00」而打卡记成 18:00。
4. **人事状态优先采用服务端已算好的值**：`HrEmployeeVo#getPendingOnboard` 已按 JVM 业务日下发，`presentEmployeeRecord` / `employeeStatusLabel` 改为优先读 `record.pendingOnboard`，缺省才按 `hireDate > today` 本地派生。客户端不再用自己的时钟覆盖服务端结论。
5. **门禁从 `web/tests` 扩到 `web/src`**：日期分量（`getFullYear/getMonth/getDate/setDate`）、时刻分量（`getHours/getMinutes/getSeconds`）与 ISO 串截前 10 位都拦，两份白名单。`src` 侧白名单只留三处**显示契约**：`work/workbench.ts` 的页头日期、`config/monitor-data.ts` 的慢 SQL 时间戳、`config/user-export.ts` 的导出文件名时间戳——它们展示的是用户本机墙钟，不是业务日推导；`docs/agents/testing.md` 写明不是先例。

## 考虑过的替代方案

- **服务端 `/admin/clock` 权威单点**（否决）：彻底无分叉，但新增端点的鉴权与契约面、首屏多一次请求，且请求失败时的兜底只能退回本地时区——把分叉以另一种形式带回来。
- **只改人事/报销两处，日程与考勤月份不动**（否决）：同一笔假设分四个模块各留一份，「今天」的语义会随调用点漂；门禁扩到 `src` 后它们照样要改。
- **把 `business-date.ts` 放 `src/work/` 或 `src/config/` 之外的新目录**（否决）：它是纯领域投影，与 `config/form-rules.ts` 同类；`config` 已是「跨域模块」的落点，不引入新目录。
- **让 `nowLocal()` 继续返回 `Date`**（否决）：比较要让两个 `Date` 都在业务墙钟上构造，跨时区构造本身就是整套缺陷的源头；字符串比较没有这一层。
- **白名单按模式而不是按文件**（否决）：`workbench.ts` 的日期格式化与业务日推导文本上无法区分，按文件白名单才能表达「这一处是显示契约」。

## 后果

- `web/src/config/hr.ts`、`schedule.ts`、`attendance.ts`、`expense.ts`（`emptyClaimForm` 缺省值）与 `views/work/my-expense/index.vue` 不再读浏览器时区；`nowLocal()` / `todayText()` 变为对业务日 module 的薄包装，都带可注入的 `now`。
- `bookingFormError(form, now?)`、`isBookingCancelable(booking, now?)` 与 `isBookingForceCancelable(booking, now?)` 增加可注入「现在」，窗口判定的单测不必再伪造系统时钟。
- 门禁白名单是**逐文件、完整路径匹配**的：`src` 里新增文件写本地时区推日期或浏览器墙钟时刻会红，即使它在 `work/` 或 `config/` 下，也不受前缀相同的白名单文件连带放行。`scripts/self-test-checks.mjs` 补了七条 `src` 注入样本（本地时区推日期、ISO 切片、非白名单文件 `setDate` 链、时刻分量、本地墙钟取星期、白名单词干前缀匹配、打卡页写回浏览器墙钟），证明扫描范围真的扩了、白名单没有变成黑域。词干前缀那条用运行期创建、`finally` 删除的探针文件 `src/config/monitor-data-probe.ts`：仓库里现成的相邻文件都不同词干，落在它们上面的样本对「去扩展名后 `startsWith`」这类错误实现照样会红，测不到它声称的缺陷。
- 三档进程时区（`TZ=UTC` / `Asia/Shanghai` / `Etc/GMT+12`）由 `npm --prefix web run test:unit:tz` 一键复跑；`verify.sh` 只跑单档，三档是这条入口加例行。入口是 `web/scripts/run-unit-tz.mjs` 而不是一行 shell `for`：路径写死在 script 里，先断言每个 spec 存在再逐档 spawn——否则 spec 改名后 vitest 会静默跳过不存在的筛选路径并 exit 0，「三档一键复跑」悄悄退化成单档而不报错。
- 人事列表与统计卡从此同源：两者都以服务端口径为准，业务日 00:00–08:00 不再出现「标签说待入职、统计卡说在职」。
- 显示契约（工作台页头、监控时间戳、导出文件名）刻意保持本机墙钟；它们不受本 ADR 约束，也不构成先例。

Related: #409、#406（测试侧收口）、ADR 0031（服务端时区与公共字段）；`GLOSSARY.md` 的业务日；`docs/agents/testing.md` 的业务日期门禁与白名单说明；`docs/agents/client-modules.md` 的 `src/config/business-date.ts`。
