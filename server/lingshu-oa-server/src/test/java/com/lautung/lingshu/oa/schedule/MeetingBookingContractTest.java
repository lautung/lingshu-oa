package com.lautung.lingshu.oa.schedule;

import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
import com.lautung.lingshu.oa.support.QueryCountTestConfig;
import com.lautung.lingshu.oa.support.QueryCountTestConfig.QueryCounter;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import com.lautung.lingshu.oa.vo.process.ApprovalVo;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.TaskService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.lautung.lingshu.oa.support.FlowableContractSupport;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.HistoryService;
import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #389 的会议室主数据、预约并发占坑与审批台账合同（ADR 0080 §3/§4/§6）。
 *
 * <p>覆盖：会议室 CRUD 校验（名称唯一、开放时段成对有序）、停用后拒绝新预约但保留既有预约、
 * 有历史预约禁删；预约时段校验与半开区间判重（[10:00,11:00) 与 [11:00,12:00) 不冲突）、
 * 免审直入已生效、需审入审批中即占坑、审批三态回调与拒绝/撤回后同单重提、主动取消、
 * 办事时间轴主题脱敏、后台台账五档数据范围与强制取消（审批中一律拒绝）。
 *
 * <p>夹具统一 T389 前缀；拒绝用例先钉 {@code $.message}（ADR 0034）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_schedule_booking;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({LoginAuthContractTest.InMemoryRedisConfig.class, QueryCountTestConfig.class})
class MeetingBookingContractTest {

    private static final String ROOM_PAGE = "/business/meeting/room";
    private static final String BOOKING_PAGE = "/business/meeting/booking";

    private static final long DEPT_A = 3890L;
    private static final long DEPT_B = 3891L;
    private static final long APPLICANT = 38910L;
    private static final long OTHER_USER = 38911L;
    private static final long APPROVER = 38912L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private ApprovalTemplate approvalTemplate;

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private HistoryService historyService;

    @Autowired
    private RuntimeService runtimeService;

    @Autowired
    private TaskService taskService;

    @Autowired
    private QueryCounter queryCounter;

    private final LocalDate tomorrow = LocalDate.now().plusDays(1);

    @BeforeEach
    void seedFixtures() throws Exception {
        resetFixtures();
        insertDept(DEPT_A, "T389甲部门");
        insertDept(DEPT_B, "T389乙部门");
        insertUser(APPLICANT, "t389-applicant", "预约人", DEPT_A);
        insertUser(OTHER_USER, "t389-other", "他人", DEPT_B);
        insertUser(APPROVER, "t389-approver", "审批人", DEPT_A);

        publishTemplate();
        seedMapping();
    }

    @AfterEach
    void cleanFixtures() {
                FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
resetFixtures();
    }

    // ------------------------------------------------------------ 会议室主数据

    @Test
    void roomCrudValidatesNameOpenWindowAndKeepsRoomsWithHistoryUndeletable() throws Exception {
        String token = adminToken();

        saveRoom(token, "T389一号厅", 1, null, null)
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.name").value("T389一号厅"))
                .andExpect(jsonPath("$.data.status").value(1));

        // 名称存活唯一。
        saveRoom(token, "T389一号厅", 1, null, null)
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("会议室名称已存在"));

        // 开放时段必须成对。
        saveRoom(token, "T389半开放", 1, LocalTime.of(9, 0), null)
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("开放时段必须成对填写或都留空"));

        // 开放结束必须晚于开始。
        saveRoom(token, "T389倒置开放", 1, LocalTime.of(18, 0), LocalTime.of(9, 0))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("开放结束时刻必须晚于开始时刻"));

        long roomId = roomIdOf("T389一号厅");

        // 停用后禁止新预约；既有预约不受影响（下面单独验）。
        mockMvc.perform(post("/admin/schedule/rooms/" + roomId + "/status/0").header("token", token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(0));
        createBooking(applicantToken(), roomId, "T389停用后", tomorrow.atTime(10, 0),
                tomorrow.atTime(11, 0), "t389-disabled-room")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("会议室已停用，不能预约"));
        mockMvc.perform(post("/admin/schedule/rooms/" + roomId + "/status/1").header("token", token))
                .andExpect(jsonPath("$.code").value(200));

        // 从未被预约过：可删。
        long spareRoom = saveRoomAndGetId(token, "T389备用厅", 0);
        mockMvc.perform(delete("/admin/schedule/rooms/remove/" + spareRoom).header("token", token))
                .andExpect(jsonPath("$.code").value(200));

        // 有历史预约：只停用不删除。
        createBooking(applicantToken(), roomId, "T389历史", tomorrow.atTime(14, 0),
                tomorrow.atTime(15, 0), "t389-history")
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(delete("/admin/schedule/rooms/remove/" + roomId).header("token", token))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该会议室已有预约记录，只能停用，不能删除"));
    }

    /**
     * 会议室列表批量装配预约占用（#507，中 60）：{@code hasBookings} 由一次批量查询填出，
     * SQL 准备次数不随会议室数增长，且每个房间的标志仍准确。
     */
    @Test
    void roomListLoadsBookingFlagsInOneBatchQuery() throws Exception {
        String token = adminToken();
        long firstRoom = saveRoomAndGetId(token, "T389批量厅一", 0);
        long secondRoom = saveRoomAndGetId(token, "T389批量厅二", 0);

        // 预热一次请求，避免首次请求初始化噪声混入对比。
        mockMvc.perform(get("/admin/schedule/my/rooms").header("token", token))
                .andExpect(jsonPath("$.code").value(200));
        queryCounter.reset();
        mockMvc.perform(get("/admin/schedule/my/rooms").header("token", token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[?(@.id==" + firstRoom + ")].hasBookings", hasItem(false)))
                .andExpect(jsonPath("$.data[?(@.id==" + secondRoom + ")].hasBookings", hasItem(false)));
        int twoRoomStatements = queryCounter.count();

        createBooking(applicantToken(), firstRoom, "T389批量占用", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-batch-room")
                .andExpect(jsonPath("$.code").value(200));
        long thirdRoom = saveRoomAndGetId(token, "T389批量厅三", 0);

        queryCounter.reset();
        mockMvc.perform(get("/admin/schedule/my/rooms").header("token", token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data", hasSize(3)))
                .andExpect(jsonPath("$.data[?(@.id==" + firstRoom + ")].hasBookings", hasItem(true)))
                .andExpect(jsonPath("$.data[?(@.id==" + secondRoom + ")].hasBookings", hasItem(false)))
                .andExpect(jsonPath("$.data[?(@.id==" + thirdRoom + ")].hasBookings", hasItem(false)));
        int threeRoomStatements = queryCounter.count();

        assertEquals(twoRoomStatements, threeRoomStatements,
                "会议室列表应一次批量查询预约占用，SQL 准备次数不随会议室数增长");
    }

    @Test
    void roomEndpointsEnforcePageAndButtonPermissions() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389权限厅", 0);

        // 无页面授予：205。
        String plain = token(OTHER_USER, "t389-other");
        expectCode(plain, get("/admin/schedule/rooms"), 205);
        // 写端点要带合法 body：@Valid 先于门禁（ADR 0034），缺体时会先得 201 校验失败。
        mockMvc.perform(post("/admin/schedule/rooms/save")
                        .header("token", plain)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(roomBody("T389无授予厅", 0, null, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(205));

        // 有页面无按钮：205。
        long pageOnlyRole = 3893L;
        insertRole(pageOnlyRole, 1);
        grantPage(pageOnlyRole, ROOM_PAGE);
        grantRoleTo(pageOnlyRole, OTHER_USER);
        expectCode(plain, get("/admin/schedule/rooms"), 200);
        mockMvc.perform(post("/admin/schedule/rooms/save")
                        .header("token", plain)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(roomBody("T389越权厅", 0, null, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(205));
        // 有页面无 edit 按钮：update 205。
        mockMvc.perform(put("/admin/schedule/rooms/update")
                        .header("token", plain)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + roomId + ",\"name\":\"改名\",\"capacity\":4,"
                                + "\"needApproval\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(205));
    }

    // ------------------------------------------------------------ 预约时段与并发

    @Test
    void windowValidationRejectsCrossDayPastAndOutsideOpenHours() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389时段厅", 0);
        String token = applicantToken();

        createBooking(token, roomId, "T389跨天", tomorrow.atTime(23, 0), tomorrow.plusDays(1).atTime(1, 0),
                "t389-crossday")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单次预约必须在同一自然日内"));

        createBooking(token, roomId, "T389倒置", tomorrow.atTime(12, 0), tomorrow.atTime(11, 0),
                "t389-reversed")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("结束时间必须晚于开始时间"));

        // 过去时间固定为昨天同一自然日内的时段：进程时区为 PST/UTC/+08:00 时都不跨日；
        // 用 now()-2h 在凌晨会落到前一天，先触发跨日校验导致断言文案失配。
        LocalDateTime yesterdayNoon = LocalDate.now().minusDays(1).atTime(12, 0);
        createBooking(token, roomId, "T389过去", yesterdayNoon, yesterdayNoon.plusHours(1), "t389-past")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("开始时间不能早于当前时间"));

        // 开放时段 09:00-18:00：08:00 起不在窗口内。
        long openRoom = saveRoomAndGetId(adminToken(), "T389开放厅", 0, LocalTime.of(9, 0), LocalTime.of(18, 0));
        createBooking(token, openRoom, "T389超窗", tomorrow.atTime(8, 0), tomorrow.atTime(10, 0),
                "t389-outside")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("预约时段必须落在会议室开放时段内"));
        createBooking(token, openRoom, "T389窗内", tomorrow.atTime(9, 0), tomorrow.atTime(10, 0),
                "t389-inside")
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void halfOpenIntervalsDoNotConflictAndOverlapIsRejected() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389判重厅", 0);
        String token = applicantToken();

        createBooking(token, roomId, "T389十点", tomorrow.atTime(10, 0), tomorrow.atTime(11, 0),
                "t389-slot-1")
                .andExpect(jsonPath("$.code").value(200));

        // 半开区间：紧邻的 [11:00, 12:00) 不冲突。
        createBooking(token, roomId, "T389十一点", tomorrow.atTime(11, 0), tomorrow.atTime(12, 0),
                "t389-slot-2")
                .andExpect(jsonPath("$.code").value(200));

        // 真重叠：201 命名拒绝。
        createBooking(token, roomId, "T389重叠", tomorrow.atTime(10, 30), tomorrow.atTime(11, 30),
                "t389-slot-3")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该时段已被占用"));
    }

    @Test
    void freeRoomBookingTakesEffectImmediatelyAndAppearsInTimeline() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389直效厅", 0);
        createBooking(applicantToken(), roomId, "T389直效", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-free")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(2));

        // 时间轴：他人视角主题脱敏为「已占用」。
        mockMvc.perform(get("/admin/schedule/my/timeline")
                        .param("date", tomorrow.toString())
                        .header("token", token(OTHER_USER, "t389-other")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.rooms[?(@.roomId == " + roomId + ")].slots[0].subject")
                        .value("已占用"))
                .andExpect(jsonPath("$.data.rooms[?(@.roomId == " + roomId + ")].slots[0].mine")
                        .value(false));

        // 本人视角看真实主题。
        mockMvc.perform(get("/admin/schedule/my/timeline")
                        .param("date", tomorrow.toString())
                        .header("token", applicantToken()))
                .andExpect(jsonPath("$.data.rooms[?(@.roomId == " + roomId + ")].slots[0].subject")
                        .value("T389直效"))
                .andExpect(jsonPath("$.data.rooms[?(@.roomId == " + roomId + ")].slots[0].mine")
                        .value(true));
    }

    /**
     * 时间轴只下发对外字段（#509，中 52）：关联日程的可见性、组织者 id、是否已接受
     * 只用于服务层脱敏判定，不得出现在响应 JSON 里。
     */
    @Test
    void timelineOmitsInternalEventMaskingFieldsWhileKeepingPublicSlotFields() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389脱敏厅", 0);
        long ownEventId = insertEvent(APPLICANT, "T389关联日程", tomorrow.atTime(11, 0),
                tomorrow.atTime(12, 0), 1);
        createBookingWithEvent(applicantToken(), roomId, ownEventId, "T389关联预约",
                tomorrow.atTime(9, 0), tomorrow.atTime(10, 0), "t389-timeline-internal")
                .andExpect(jsonPath("$.code").value(200));
        long bookingId = latestBookingId(roomId);
        String slot = "$.data.rooms[?(@.roomId == " + roomId + ")].slots[0]";

        // 非参与者视角：主题脱敏，但仍保留公开字段且不含内部判定字段。
        String otherBody = mockMvc.perform(get("/admin/schedule/my/timeline")
                        .param("date", tomorrow.toString())
                        .header("token", token(OTHER_USER, "t389-other")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath(slot + ".id", hasItem((int) bookingId)))
                .andExpect(jsonPath(slot + ".roomId", hasItem((int) roomId)))
                .andExpect(jsonPath(slot + ".applicantUserId", hasItem((int) APPLICANT)))
                .andExpect(jsonPath(slot + ".applicantName", hasItem("预约人")))
                .andExpect(jsonPath(slot + ".startTime", hasItem(tomorrow + "T09:00:00")))
                .andExpect(jsonPath(slot + ".endTime", hasItem(tomorrow + "T10:00:00")))
                .andExpect(jsonPath(slot + ".status", hasItem(2)))
                .andExpect(jsonPath(slot + ".subject", hasItem("已占用")))
                .andExpect(jsonPath(slot + ".mine", hasItem(false)))
                .andExpect(jsonPath(slot, hasItem(not(hasKey("eventVisibility")))))
                .andExpect(jsonPath(slot, hasItem(not(hasKey("eventOrganizerUserId")))))
                .andExpect(jsonPath(slot, hasItem(not(hasKey("eventAccepted")))))
                .andReturn().getResponse().getContentAsString();

        // 本人视角：真实主题照旧，内部字段同样不下发。
        String ownBody = mockMvc.perform(get("/admin/schedule/my/timeline")
                        .param("date", tomorrow.toString())
                        .header("token", applicantToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath(slot + ".subject", hasItem("T389关联预约")))
                .andExpect(jsonPath(slot + ".mine", hasItem(true)))
                .andExpect(jsonPath(slot, hasItem(not(hasKey("eventVisibility")))))
                .andExpect(jsonPath(slot, hasItem(not(hasKey("eventOrganizerUserId")))))
                .andExpect(jsonPath(slot, hasItem(not(hasKey("eventAccepted")))))
                .andReturn().getResponse().getContentAsString();

        // 内部判定字段名在原始响应文本里也不得出现（防止嵌套序列化漏网）。
        assertFalse(otherBody.contains("eventVisibility"));
        assertFalse(otherBody.contains("eventOrganizerUserId"));
        assertFalse(otherBody.contains("eventAccepted"));
        assertFalse(ownBody.contains("eventVisibility"));
        assertFalse(ownBody.contains("eventOrganizerUserId"));
        assertFalse(ownBody.contains("eventAccepted"));
    }

    // ------------------------------------------------------------ 审批态

    @Test
    void approvalRoomBookingHoldsTheSlotAndThreeStateCallbackReleasesOrConfirms() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389审批厅", 1);
        String token = applicantToken();

        createBooking(token, roomId, "T389待审", tomorrow.atTime(9, 0), tomorrow.atTime(10, 0),
                "t389-approval")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        long bookingId = latestBookingId(roomId);

        // 审批中即占坑：同室重叠再约被拒。
        createBooking(token, roomId, "T389撞坑", tomorrow.atTime(9, 30), tomorrow.atTime(10, 30),
                "t389-collide")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该时段已被占用"));

        // bob 审批通过 → 已生效。
        approveAs(APPROVER, bookingId);
        assertEquals(2, bookingStatus(bookingId));

        // 已生效不可重提（只有拒绝/撤回可重提）。
        resubmit(token, bookingId, roomId, "T389改期", tomorrow.atTime(15, 0), tomorrow.atTime(16, 0),
                "t389-resubmit-approved")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("预约当前状态不能重提"));
    }

    @Test
    void rejectedBookingReleasesTheSlotAndCanBeResubmittedOnTheSameId() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389拒绝厅", 1);
        String token = applicantToken();

        createBooking(token, roomId, "T389首提", tomorrow.atTime(9, 0), tomorrow.atTime(10, 0),
                "t389-reject-1")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        long bookingId = latestBookingId(roomId);

        rejectAs(APPROVER, bookingId);
        assertEquals(-1, bookingStatus(bookingId));

        // 拒绝后时段释放：同室同时段可被别人约。
        createBooking(token(OTHER_USER, "t389-other"), roomId, "T389释放后", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-take-released")
                .andExpect(jsonPath("$.code").value(200));

        // 同单改时段重提：id 不变，回到审批中。
        resubmit(token, bookingId, roomId, "T389二提", tomorrow.atTime(13, 0), tomorrow.atTime(14, 0),
                "t389-reject-2")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(bookingId))
                .andExpect(jsonPath("$.data.status").value(1));

        approveAs(APPROVER, bookingId);
        assertEquals(2, bookingStatus(bookingId));
    }

    @Test
    void withdrawnBookingReleasesTheSlot() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389撤回厅", 1);
        String token = applicantToken();

        createBooking(token, roomId, "T389撤回", tomorrow.atTime(9, 0), tomorrow.atTime(10, 0),
                "t389-withdraw")
                .andExpect(jsonPath("$.code").value(200));
        long bookingId = latestBookingId(roomId);

        String processId = jdbcTemplate.queryForObject(
                "SELECT CAST(id AS VARCHAR) FROM oa_process WHERE business_type = 'schedule.room_booking' "
                        + "AND business_id = ?", String.class, bookingId);
        mockMvc.perform(post("/admin/process/withdraw/" + processId).header("token", token))
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(-2, bookingStatus(bookingId));
        createBooking(token, roomId, "T389撤回后", tomorrow.atTime(9, 0), tomorrow.atTime(10, 0),
                "t389-after-withdraw")
                .andExpect(jsonPath("$.code").value(200));
    }

    // ------------------------------------------------------------ 取消

    @Test
    void applicantCancelsActiveBookingButNotStartedOrSubmittedOne() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389取消厅", 0);
        String token = applicantToken();

        createBooking(token, roomId, "T389可取消", tomorrow.atTime(9, 0), tomorrow.atTime(10, 0),
                "t389-cancel")
                .andExpect(jsonPath("$.code").value(200));
        long bookingId = latestBookingId(roomId);

        mockMvc.perform(delete("/admin/schedule/my/bookings/" + bookingId).header("token", token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(-3));

        // 取消是终态：再取消 201。
        mockMvc.perform(delete("/admin/schedule/my/bookings/" + bookingId).header("token", token))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有已生效的预约可以由预约人取消"));
    }

    // ------------------------------------------------------------ 台账与五档

    @Test
    void ledgerAppliesDataScopeAndForceCancelOnlyForActiveBookings() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389台账厅", 0);
        String token = applicantToken();

        createBooking(token, roomId, "T389甲单", tomorrow.atTime(9, 0), tomorrow.atTime(10, 0),
                "t389-ledger-a")
                .andExpect(jsonPath("$.code").value(200));
        long draftId = latestBookingId(roomId);
        createBooking(token(OTHER_USER, "t389-other"), roomId, "T389乙单", tomorrow.atTime(11, 0),
                tomorrow.atTime(12, 0), "t389-ledger-b")
                .andExpect(jsonPath("$.code").value(200));

        // 五档：本部门（甲）只看得到甲部门的预约。
        long readerRole = 3894L;
        insertRole(readerRole, 3);
        grantPage(readerRole, BOOKING_PAGE);
        grantRoleTo(readerRole, APPLICANT);
        mockMvc.perform(get("/admin/schedule/bookings/1/50")
                        .header("token", token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[?(@.applicantUserId == " + OTHER_USER + ")]")
                        .isEmpty());

        // 空集：仅本人档且本人无单据 → 零行（不是全部）。
        long selfRole = 3895L;
        insertRole(selfRole, 5);
        grantPage(selfRole, BOOKING_PAGE);
        grantRoleTo(selfRole, OTHER_USER);
        mockMvc.perform(get("/admin/schedule/bookings/1/50")
                        .header("token", token(OTHER_USER, "t389-other")))
                .andExpect(jsonPath("$.data.records[?(@.applicantUserId == " + APPLICANT + ")]")
                        .isEmpty());

        // 强制取消：管理员（全部范围 + 按钮）可以取消未开始的已生效预约。
        String admin = adminToken();
        grantButton(adminRoleId(), "meeting:booking:cancel");
        mockMvc.perform(post("/admin/schedule/bookings/" + draftId + "/cancel")
                        .header("token", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"T389管理员取消\"}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(-3))
                .andExpect(jsonPath("$.data.cancelReason").value("T389管理员取消"));
    }

    @Test
    void replayingTheSameIdempotencyKeyReturnsTheOriginalBookingInsteadOfOverlapOr500() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389重放厅", 1);
        String token = applicantToken();

        createBooking(token, roomId, "T389重放", tomorrow.atTime(9, 0), tomorrow.atTime(10, 0),
                "t389-replay-create")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(1));
        long bookingId = latestBookingId(roomId);
        String processId = processIdOf(bookingId);

        // 同键重放：仍占着同一时段，但必须先认同键在途而不是撞「该时段已被占用」。
        createBooking(token, roomId, "T389重放", tomorrow.atTime(9, 0), tomorrow.atTime(10, 0),
                "t389-replay-create")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(bookingId))
                .andExpect(jsonPath("$.data.status").value(1));
        assertEquals(1, countProcesses(bookingId));
        assertEquals(processId, processIdOf(bookingId));

        // 复提重键：拒绝后用同一提交键重提，返回原单而不是 500。
        rejectAs(APPROVER, bookingId);
        resubmit(token, bookingId, roomId, "T389重放二提", tomorrow.atTime(13, 0),
                tomorrow.atTime(14, 0), "t389-replay-resubmit")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(bookingId));
        resubmit(token, bookingId, roomId, "T389重放二提", tomorrow.atTime(13, 0),
                tomorrow.atTime(14, 0), "t389-replay-resubmit")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(bookingId));
    }

    @Test
    void bookingCannotAttachAnEventOwnedBySomeoneElseOrACanceledOne() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389劫持厅", 0);

        // bob 的日程：alice 不能挂到自己的预约上。
        long bobEventId = insertEvent(bobUserId(), "T389他人日程", tomorrow.atTime(11, 0),
                tomorrow.atTime(12, 0), 1);
        String aliceToken = applicantToken();
        // 三种拒绝共用一句文案（#398 安全复审）：分开给会增加他人私有日程的存在性探针。
        createBookingWithEvent(aliceToken, roomId, bobEventId, "T389劫持", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-hijack")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("关联日程不存在或不可关联"));

        // 不存在或已取消的日程同样拒绝。
        createBookingWithEvent(aliceToken, roomId, 3899999L, "T389不存在", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-missing-event")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("关联日程不存在或不可关联"));

        long canceledEventId = insertEvent(APPLICANT, "T389已取消日程", tomorrow.atTime(11, 0),
                tomorrow.atTime(12, 0), -3);
        createBookingWithEvent(aliceToken, roomId, canceledEventId, "T389已取消", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-canceled-event")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("关联日程不存在或不可关联"));

        // 本人组织且正常：允许。
        long ownEventId = insertEvent(APPLICANT, "T389本人日程", tomorrow.atTime(11, 0),
                tomorrow.atTime(12, 0), 1);
        createBookingWithEvent(aliceToken, roomId, ownEventId, "T389本人", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-own-event")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.eventId").value(ownEventId));
    }

    @Test
    void forceCancelRejectsSubmittedBooking() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389禁撤厅", 1);
        createBooking(applicantToken(), roomId, "T389待审禁撤", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-force-submitted")
                .andExpect(jsonPath("$.code").value(200));
        long bookingId = latestBookingId(roomId);
        String admin = adminToken();
        grantButton(adminRoleId(), "meeting:booking:cancel");

        mockMvc.perform(post("/admin/schedule/bookings/" + bookingId + "/cancel")
                        .header("token", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"越权\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("审批中的预约请由申请人撤回或审批人拒绝"));
    }

    /**
     * 会议室可空字段能清空（#398 第 9 项）：{@code updateById} 的 NOT_NULL 策略会吞掉 null，
     * 前端把开放时段清成「全天开放」后旧时刻仍留在库里。
     */
    @Test
    void clearingRoomOpenHoursAndOptionalFieldsActuallyClearsThem() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389清空厅", 0,
                LocalTime.of(9, 0), LocalTime.of(18, 0));
        jdbcTemplate.update("UPDATE meeting_room SET location = '3 层', equipment = '白板', "
                + "remark = '旧备注' WHERE id = ?", roomId);

        mockMvc.perform(put("/admin/schedule/rooms/update")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + roomId + ",\"name\":\"T389清空厅\",\"capacity\":8,"
                                + "\"needApproval\":0,\"location\":null,\"equipment\":null,"
                                + "\"remark\":null,\"openStart\":null,\"openEnd\":null}"))
                .andExpect(jsonPath("$.code").value(200));

        assertNull(jdbcTemplate.queryForObject(
                "SELECT open_start FROM meeting_room WHERE id = ?", LocalTime.class, roomId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT open_end FROM meeting_room WHERE id = ?", LocalTime.class, roomId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT location FROM meeting_room WHERE id = ?", String.class, roomId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT equipment FROM meeting_room WHERE id = ?", String.class, roomId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT remark FROM meeting_room WHERE id = ?", String.class, roomId));
    }

    /**
     * #510（中 57）：静态载荷形状在 DTO 层拦截，201 文案与服务层既有契约逐字一致。
     */
    @Test
    void malformedRequestsAreRejectedWithServiceAlignedMessages() throws Exception {
        String admin = adminToken();
        mockMvc.perform(post("/admin/schedule/rooms/save")
                        .header("token", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"T389坏审批\",\"capacity\":4,\"needApproval\":2}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("是否需要审批不合法"));

        long roomId = saveRoomAndGetId(admin, "T389边界厅", 0);
        String token = applicantToken();
        mockMvc.perform(post("/admin/schedule/my/bookings")
                        .header("token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roomId\":" + roomId + ",\"subject\":\"T389缺结束\","
                                + "\"startTime\":\"" + tomorrow.atTime(10, 0) + "\","
                                + "\"idempotencyKey\":\"t389-dto-1\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("预约起止时间不能为空"));

        // 倒置与跨天沿用服务层文案。
        createBooking(token, roomId, "T389倒置", tomorrow.atTime(12, 0), tomorrow.atTime(11, 0),
                "t389-dto-2")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("结束时间必须晚于开始时间"));
        createBooking(token, roomId, "T389跨天", tomorrow.atTime(23, 0),
                tomorrow.plusDays(1).atTime(1, 0), "t389-dto-3")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("单次预约必须在同一自然日内"));

        // 台账查询状态值域（@Valid 模型参数绑定同样走 201 信封）。
        mockMvc.perform(get("/admin/schedule/bookings/1/50")
                        .param("status", "0")
                        .header("token", admin))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("预约状态不合法"));

        mockMvc.perform(put("/admin/schedule/rooms/update")
                        .header("token", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":0,\"name\":\"T389零号厅\",\"capacity\":4,"
                                + "\"needApproval\":0}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("会议室不存在"));
    }

    /**
     * #510（中 60）：两路并发创建同名会议室只能成功一个，另一路得命名 201「会议室名称已存在」。
     */
    @Test
    void concurrentRoomSavesWithSameNameOnlyOneSucceeds() throws Exception {
        String name = "T389并发厅";
        String admin = adminToken();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int attempt = 0; attempt < 2; attempt++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return mockMvc.perform(post("/admin/schedule/rooms/save")
                                    .header("token", admin)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(roomBody(name, 0, null, null)))
                            .andReturn().getResponse().getContentAsString();
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();

            int accepted = 0;
            int rejected = 0;
            for (Future<String> future : futures) {
                String body = future.get(20, TimeUnit.SECONDS);
                if (body.contains("\"code\":200")) {
                    accepted++;
                } else {
                    assertTrue(body.contains("\"code\":201"), body);
                    assertTrue(body.contains("会议室名称已存在"), body);
                    rejected++;
                }
            }
            assertEquals(1, accepted, "同名会议室并发创建只能成功一个");
            assertEquals(1, rejected, "另一路必须被命名 201 拒绝");
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room WHERE name = ? AND is_deleted = 0",
                Integer.class, name));
    }

    /**
     * #510（中 53）：免审直入路径同键重放返回原预约（不再撞判重 201），
     * 且唯一键按申请人隔离——不同用户可复用同一个键。
     */
    @Test
    void freeRoomCreateReplaysSameIdempotencyKeyForSameUserOnly() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389免审重放厅", 0);
        String token = applicantToken();
        createBooking(token, roomId, "T389免审重放", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-free-replay")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(2));
        long bookingId = latestBookingId(roomId);

        createBooking(token, roomId, "T389免审重放", tomorrow.atTime(9, 0),
                tomorrow.atTime(10, 0), "t389-free-replay")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(bookingId))
                .andExpect(jsonPath("$.data.status").value(2));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE room_id = ?",
                Integer.class, roomId));

        // 键按用户唯一：其他人用同一个键约别的时段不受影响。
        createBooking(token(OTHER_USER, "t389-other"), roomId, "T389他人同键",
                tomorrow.atTime(11, 0), tomorrow.atTime(12, 0), "t389-free-replay")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(2));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE room_id = ?",
                Integer.class, roomId));
    }

    /** #510（中 53）：并发同键创建免审预约只落一行，两路都拿到同一条预约。 */
    @Test
    void concurrentCreateWithSameIdempotencyKeyCreatesOneBooking() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389并发放厅", 0);
        String token = applicantToken();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int attempt = 0; attempt < 2; attempt++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return mockMvc.perform(post("/admin/schedule/my/bookings")
                                    .header("token", token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(bookingBody(roomId, "T389并发同键",
                                            tomorrow.atTime(14, 0), tomorrow.atTime(15, 0),
                                            "t389-race-key")))
                            .andReturn().getResponse().getContentAsString();
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();

            long bookingId = -1L;
            for (Future<String> future : futures) {
                String body = future.get(20, TimeUnit.SECONDS);
                assertTrue(body.contains("\"code\":200"), body);
                if (bookingId < 0) {
                    bookingId = latestBookingId(roomId);
                }
                assertTrue(body.contains("\"id\":" + bookingId), body);
            }
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM meeting_room_booking WHERE room_id = ?",
                    Integer.class, roomId));
        } finally {
            pool.shutdownNow();
        }
    }

    /** 并发不同键预约同一会议室同一时段：行锁串行后只能有一个成功，另一个命名 201。 */
    @Test
    void concurrentOverlappingBookingsForSameRoomAllowOnlyOne() throws Exception {
        long roomId = saveRoomAndGetId(adminToken(), "T389并发重叠厅", 0);
        String token = applicantToken();
        String[] bodies = new String[2];
        List<Runnable> actions = new ArrayList<>();
        for (int attempt = 0; attempt < 2; attempt++) {
            int slot = attempt;
            String subject = "T389并发重叠" + attempt;
            String key = "t389-overlap-race-" + attempt;
            actions.add(() -> {
                try {
                    bodies[slot] = mockMvc.perform(post("/admin/schedule/my/bookings")
                                    .header("token", token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(bookingBody(roomId, subject,
                                            tomorrow.atTime(10, 0), tomorrow.atTime(11, 0), key)))
                            .andReturn().getResponse().getContentAsString();
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
        }

        List<Throwable> errors = ConcurrencyContractSupport.runConcurrent(actions);
        for (Throwable error : errors) {
            assertNull(error, () -> "并发预约不得泄漏底层异常: " + error);
        }
        int accepted = 0;
        int rejected = 0;
        for (String body : bodies) {
            int code = JsonPath.read(body, "$.code");
            if (code == 200) {
                accepted++;
            } else {
                assertEquals(201, code, body);
                assertEquals("该时段已被占用", JsonPath.read(body, "$.message"));
                rejected++;
            }
        }
        assertEquals(1, accepted, "同一会议室同一时段只能有一个并发预约成功");
        assertEquals(1, rejected, "另一路必须被命名 201 拒绝");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE room_id = ? AND is_deleted = 0",
                Integer.class, roomId));
    }

    /** #510（低 229e）：时间轴日期参数为极端日期时命名 201，不漏成 500。 */
    @Test
    void timelineRejectsExtremeDateWithNamed201() throws Exception {
        mockMvc.perform(get("/admin/schedule/my/timeline")
                        .param("date", LocalDate.MAX.toString())
                        .header("token", applicantToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日期超出支持范围"));
    }

    // ------------------------------------------------------------ helpers
    private ResultActions saveRoom(String token, String name, int needApproval,
                                   LocalTime openStart, LocalTime openEnd) throws Exception {
        return mockMvc.perform(post("/admin/schedule/rooms/save")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(roomBody(name, needApproval, openStart, openEnd)));
    }

    private long saveRoomAndGetId(String token, String name, int needApproval) throws Exception {
        return saveRoomAndGetId(token, name, needApproval, null, null);
    }

    private long saveRoomAndGetId(String token, String name, int needApproval,
                                  LocalTime openStart, LocalTime openEnd) throws Exception {
        saveRoom(token, name, needApproval, openStart, openEnd)
                .andExpect(jsonPath("$.code").value(200));
        return roomIdOf(name);
    }

    private static String roomBody(String name, int needApproval, LocalTime openStart, LocalTime openEnd) {
        StringBuilder builder = new StringBuilder();
        builder.append("{\"name\":\"").append(name).append("\",\"capacity\":8,")
                .append("\"needApproval\":").append(needApproval);
        if (openStart != null) {
            builder.append(",\"openStart\":\"").append(openStart).append("\"");
        }
        if (openEnd != null) {
            builder.append(",\"openEnd\":\"").append(openEnd).append("\"");
        }
        return builder.append('}').toString();
    }

    private long roomIdOf(String name) {
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM meeting_room WHERE name = ? AND is_deleted = 0", Long.class, name);
        return id == null ? -1L : id;
    }

    private ResultActions createBooking(String token, long roomId, String subject,
                                        LocalDateTime start, LocalDateTime end, String key)
            throws Exception {
        return mockMvc.perform(post("/admin/schedule/my/bookings")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(bookingBody(roomId, subject, start, end, key)));
    }

    private ResultActions resubmit(String token, long id, long roomId, String subject,
                                   LocalDateTime start, LocalDateTime end, String key)
            throws Exception {
        return mockMvc.perform(post("/admin/schedule/my/bookings/resubmit")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":" + id + ','
                        + bookingBody(roomId, subject, start, end, key).substring(1)));
    }

    /** 带 eventId 的创建（#398 HIGH-1 的跨用户/已取消日程拒绝）。 */
    private ResultActions createBookingWithEvent(String token, long roomId, long eventId,
                                                 String subject, LocalDateTime start,
                                                 LocalDateTime end, String key)
            throws Exception {
        String body = "{\"roomId\":" + roomId + ",\"eventId\":" + eventId + ",\"subject\":\""
                + subject + "\",\"startTime\":\"" + start + "\",\"endTime\":\"" + end + "\","
                + "\"idempotencyKey\":\"" + key + "\"}";
        return mockMvc.perform(post("/admin/schedule/my/bookings")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** 直接插一条日程（只用于预约侧的 eventId 归属校验，域内建日程走 HTTP 已由别的用例覆盖）。 */
    private long insertEvent(long organizerUserId, String title, LocalDateTime start,
                             LocalDateTime end, int status) {
        jdbcTemplate.update(
                "INSERT INTO schedule_event (title, organizer_user_id, start_time, end_time, all_day, "
                        + "visibility, status, create_time, update_time, is_deleted) "
                        + "VALUES (?, ?, ?, ?, 0, 1, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                title, organizerUserId, start, end, status);
        Long id = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM schedule_event WHERE title = ? AND is_deleted = 0",
                Long.class, title);
        return id == null ? -1L : id;
    }

    private long bobUserId() {
        // 夹具里的「他人」就是 OTHER_USER（跨用户 eventId 用例只需一个非本人账号）。
        return OTHER_USER;
    }

    private String processIdOf(long bookingId) {
        return jdbcTemplate.queryForObject(
                "SELECT CAST(id AS VARCHAR) FROM oa_process WHERE business_type = 'schedule.room_booking' "
                        + "AND business_id = ? ORDER BY id DESC LIMIT 1", String.class, bookingId);
    }

    private int countProcesses(long bookingId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oa_process WHERE business_type = 'schedule.room_booking' "
                        + "AND business_id = ? AND is_deleted = 0", Integer.class, bookingId);
        return count == null ? -1 : count;
    }

    private static String bookingBody(long roomId, String subject, LocalDateTime start,
                                      LocalDateTime end, String key) {
        return "{\"roomId\":" + roomId + ",\"subject\":\"" + subject + "\","
                + "\"startTime\":\"" + start + "\",\"endTime\":\"" + end + "\","
                + "\"idempotencyKey\":\"" + key + "\"}";
    }

    private long latestBookingId(long roomId) {
        Long id = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM meeting_room_booking WHERE room_id = ?", Long.class, roomId);
        return id == null ? -1L : id;
    }

    private int bookingStatus(long id) {
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM meeting_room_booking WHERE id = ?", Integer.class, id);
        return status == null ? -999 : status;
    }

    /** 以审批人身份通过/拒绝该预约的待办任务（流程单节点、直接指派给 APPROVER）。 */
    private void approveAs(long approverId, long bookingId) throws Exception {
        decide(approverId, bookingId, 1);
    }

    private void rejectAs(long approverId, long bookingId) throws Exception {
        decide(approverId, bookingId, -1);
    }

    private void decide(long approverId, long bookingId, int statusValue) throws Exception {
        String processId = jdbcTemplate.queryForObject(
                "SELECT CAST(id AS VARCHAR) FROM oa_process WHERE business_type = 'schedule.room_booking' "
                        + "AND business_id = ? ORDER BY id DESC LIMIT 1", String.class, bookingId);
        String instanceId = jdbcTemplate.queryForObject(
                "SELECT process_instance_id FROM oa_process WHERE CAST(id AS VARCHAR) = ?",
                String.class, processId);
        var task = taskService.createTaskQuery().processInstanceId(instanceId).singleResult();
        if (task == null) {
            throw new IllegalStateException("预约没有待办任务: " + bookingId);
        }
        ApprovalVo vo = new ApprovalVo();
        vo.setProcessId(Long.valueOf(processId));
        vo.setTaskId(task.getId());
        vo.setStatus(statusValue);
        vo.setDescription("T389审批");
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", token(approverId, "t389-approver"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processId\":" + processId + ",\"taskId\":\"" + task.getId()
                                + "\",\"status\":" + statusValue + ",\"description\":\"T389审批\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void expectCode(String token, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
                            int code) throws Exception {
        mockMvc.perform(builder.header("token", token))
                .andExpect(jsonPath("$.code").value(code));
    }

    private void insertDept(long id, String name) {
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, is_deleted) "
                + "VALUES (?, 0, ?, ?, 0, 1, 0)", id, ",0," + id + ",", name);
    }

    private void insertUser(long id, String username, String name, long deptId) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, dept_id, status, is_deleted) "
                + "VALUES (?, ?, '', ?, ?, 1, 0)", id, username, name, deptId);
    }

    private void insertRole(long id, int dataScope) {
        jdbcTemplate.update("INSERT INTO sys_role (id, role_name, role_code, data_scope, is_deleted) "
                + "VALUES (?, ?, ?, ?, 0)", id, "t389角色" + id, "t389_role_" + id, dataScope);
    }

    private void grantPage(long roleId, String page) {
        Long menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE path = ? AND type = 1 AND is_deleted = 0",
                Long.class, page);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
    }

    private void grantButton(long roleId, String perms) {
        Long menuId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_menu WHERE perms = ? AND type = 2 AND is_deleted = 0",
                Long.class, perms);
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id, is_deleted) VALUES (?, ?, 0)",
                roleId, menuId);
    }

    private void grantRoleTo(long roleId, long userId) {
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id, is_deleted) VALUES (?, ?, 0)",
                userId, roleId);
    }

    /** admin 是 super_admin（全部范围），这里给同一个角色补按钮点。 */
    private long adminRoleId() {
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_role WHERE role_code = 'super_admin' AND is_deleted = 0", Long.class);
        if (id == null) {
            throw new IllegalStateException("缺少 super_admin 角色");
        }
        return id;
    }

    private String adminToken() {
        return authTokens.token(1L, "admin");
    }

    private String applicantToken() {
        return token(APPLICANT, "t389-applicant");
    }

    private String token(long userId, String username) {
        return authTokens.token(userId, username);
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM meeting_room_booking WHERE subject LIKE 'T389%'");
        jdbcTemplate.update("DELETE FROM meeting_room_booking WHERE room_id IN "
                + "(SELECT id FROM meeting_room WHERE name LIKE 'T389%')");
        jdbcTemplate.update("DELETE FROM meeting_room WHERE name LIKE 'T389%'");
        jdbcTemplate.update("DELETE FROM schedule_event_attendee WHERE event_id IN "
                + "(SELECT id FROM schedule_event WHERE title LIKE 'T389%')");
        jdbcTemplate.update("DELETE FROM schedule_event WHERE title LIKE 'T389%'");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'schedule.room_booking')");
        jdbcTemplate.update("DELETE FROM oa_process_cc WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'schedule.room_booking')");
        jdbcTemplate.update("DELETE FROM oa_process_add_sign_task WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'schedule.room_booking')");
        jdbcTemplate.update("DELETE FROM oa_process WHERE business_type = 'schedule.room_booking'");
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'schedule.room_booking'");
        jdbcTemplate.update("DELETE FROM sys_role_menu WHERE role_id BETWEEN 3893 AND 3899");
        jdbcTemplate.update("DELETE FROM sys_role_dept WHERE role_id BETWEEN 3893 AND 3899");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE role_id BETWEEN 3893 AND 3899");
        jdbcTemplate.update("DELETE FROM sys_role WHERE id BETWEEN 3893 AND 3899");
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id BETWEEN 38910 AND 38919");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 't389%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id BETWEEN 3890 AND 3899");
    }

    private void publishTemplate() throws IOException {
        repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey("scheduleBooking")
                .list()
                .forEach(definition ->
                        repositoryService.deleteDeployment(definition.getDeploymentId(), true));
        jdbcTemplate.update("DELETE FROM oa_process_template_publication WHERE process_template_id = 1");
        jdbcTemplate.update("UPDATE oa_process_template SET status = 0 WHERE id = 1");
        jdbcTemplate.update("UPDATE oa_process_template_def SET purpose = 'BUSINESS', "
                + "business_type = 'schedule.room_booking' "
                + "WHERE id = (SELECT template_id FROM oa_process_template WHERE id = 1)");
        ProcessTemplate template = approvalTemplate.read(1L);
        var uploaded = approvalTemplate.uploadProcessDefinition(new MockMultipartFile(
                "file", "scheduleBooking.zip", "application/zip", bpmnZip()));
        template.setProcessDefinitionKey(uploaded.processDefinitionKey());
        template.setProcessDefinitionPath(uploaded.processDefinitionPath());
        approvalTemplate.saveUnpublished(template);
        approvalTemplate.publish(template.getId(), approvalTemplate.read(template.getId()).getRevision());
    }

    private void seedMapping() {
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'schedule.room_booking'");
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id, is_deleted) "
                + "VALUES ('schedule.room_booking', 1, 0)");
    }

    private static byte[] bpmnZip() throws IOException {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://www.activiti.org/processdef">
                  <process id="scheduleBooking" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="approve" name="审批" activiti:assignee="t389-approver"/>
                    <endEvent id="end"/>
                    <sequenceFlow id="flow1" sourceRef="start" targetRef="approve"/>
                    <sequenceFlow id="flow2" sourceRef="approve" targetRef="end"/>
                  </process>
                </definitions>
                """;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("scheduleBooking.bpmn20.xml"));
            zip.write(bpmn.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }
}
