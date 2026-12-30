package com.lautung.lingshu.oa.schedule;

import com.lautung.lingshu.oa.auth.LoginAuthContractTest;
import com.lautung.lingshu.oa.model.process.ProcessTemplate;
import com.lautung.lingshu.oa.process.service.ApprovalTemplate;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #390 的个人/受邀日程、同事忙闲、会议纪要与会议室联动合同（ADR 0080 §2/§5/§6）。
 *
 * <p>覆盖：全天/跨天时间规范化（含「给止日」与「给次日 00:00」两种入参）、改时间重置受邀态、
 * 三档可见性与忙闲脱敏（私有隐身、仅参与者只给时段、已接受才锁忙）、纪要写权（组织者/已接受）、
 * 日程+预约同事务创建、预约被拒日程保留、审批中拦截改期与取消、未开始的已生效同事务释放旧室。
 *
 * <p>夹具统一 T390 前缀；拒绝用例先钉 {@code $.message}（ADR 0034）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:lingshu_oa_schedule_event;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;LOCK_TIMEOUT=10000;INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(LoginAuthContractTest.InMemoryRedisConfig.class)
class ScheduleEventContractTest {

    private static final long DEPT = 3900L;
    private static final long ORGANIZER = 39010L;
    private static final long INVITEE = 39011L;
    private static final long OUTSIDER = 39012L;
    private static final long APPROVER = 39013L;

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

    private final LocalDate tomorrow = LocalDate.now().plusDays(1);

    @BeforeEach
    void seedFixtures() throws Exception {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, "
                + "is_deleted) VALUES (?, 0, ?, ?, 0, 1, 0)", DEPT, ",0," + DEPT + ",", "T390部门");
        insertUser(ORGANIZER, "t390-organizer", "组织者");
        insertUser(INVITEE, "t390-invitee", "受邀人");
        insertUser(OUTSIDER, "t390-outsider", "旁人");
        insertUser(APPROVER, "t390-approver", "审批人");
        publishTemplate();
        seedMapping();
    }

    @AfterEach
    void cleanFixtures() {
                FlowableContractSupport.clearEngineState(runtimeService, historyService, repositoryService);
resetFixtures();
    }

    // ------------------------------------------------------------ 时间规范化与受邀态

    @Test
    void allDayEventIsNormalizedToWholeDaysAndCrossDayIsAllowed() throws Exception {
        // 全天「给止日」：起日 00:00 到 止日次日 00:00。
        createEvent(organizerToken(), "T390全天", day(10) + "T09:30", day(10) + "T18:00", 1, 1, List.of())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.startTime").value(day(10) + "T00:00:00"))
                .andExpect(jsonPath("$.data.endTime").value(day(11) + "T00:00:00"));

        // 跨天全天：止日给次日 00:00 时不再 +1 天，覆盖 10/11/12 三天。
        createEvent(organizerToken(), "T390跨天全天", day(10) + "T00:00", day(13) + "T00:00", 1, 1, List.of())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.endTime").value(day(13) + "T00:00:00"));

        // 非全天跨天日程允许。
        createEvent(organizerToken(), "T390跨天会议", day(10) + "T22:00", day(11) + "T02:00", 0, 1,
                List.of())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.endTime").value(day(11) + "T02:00:00"));

        // 零时长与非正时长拒绝。
        createEvent(organizerToken(), "T390零时长", day(10) + "T10:00", day(10) + "T10:00", 0, 1, List.of())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("结束时间必须晚于开始时间"));
    }

    @Test
    void changingTimesResetsEveryAttendeeResponse() throws Exception {
        long eventId = createEventAndGetId(organizerToken(), "T390改期", day(30) + "T10:00",
                day(30) + "T11:00", 0, 1, List.of(INVITEE, OUTSIDER));

        respond(inviteeToken(), eventId, 1).andExpect(jsonPath("$.code").value(200));
        respond(outsiderToken(), eventId, 2).andExpect(jsonPath("$.code").value(200));
        assertEquals(1, responseStatusOf(eventId, INVITEE));
        assertEquals(2, responseStatusOf(eventId, OUTSIDER));

        updateEvent(organizerToken(), eventId, "T390改期", day(30) + "T14:00", day(30) + "T15:00", 1)
                .andExpect(jsonPath("$.code").value(200));

        // 改时间：所有人回到待确认，响应时间清空。
        assertEquals(0, responseStatusOf(eventId, INVITEE));
        assertEquals(0, responseStatusOf(eventId, OUTSIDER));
        assertEquals(null, jdbcTemplate.queryForObject(
                "SELECT responded_at FROM schedule_event_attendee WHERE event_id = ? AND user_id = ?",
                LocalDateTime.class, eventId, INVITEE));

        // 只改标题不改时间：响应态保留。
        respond(inviteeToken(), eventId, 1).andExpect(jsonPath("$.code").value(200));
        updateEvent(organizerToken(), eventId, "T390改期二", day(30) + "T14:00", day(30) + "T15:00", 1)
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(1, responseStatusOf(eventId, INVITEE));
    }

    @Test
    void onlyTheOrganizerCanEditOrCancelAndOnlyInviteesCanRespond() throws Exception {
        long eventId = createEventAndGetId(organizerToken(), "T390权限", day(31) + "T10:00",
                day(31) + "T11:00", 0, 1, List.of(INVITEE));

        updateEvent(inviteeToken(), eventId, "T390越权", day(31) + "T10:00", day(31) + "T11:00", 0)
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有组织者可以修改或取消日程"));
        mockMvc.perform(delete("/admin/schedule/my/events/" + eventId).header("token", inviteeToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有组织者可以修改或取消日程"));
        // 不在受邀表的旁人不能响应。
        respond(outsiderToken(), eventId, 1)
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("你不是该日程的受邀人"));
    }

    // ------------------------------------------------------------ 可见性与忙闲

    @Test
    void freeBusyHidesPrivateEventsMasksParticipantTitlesAndIgnoresPendingOrDeclined() throws Exception {
        // 私有：完全隐身。
        long privateEvent = createEventAndGetId(organizerToken(), "T390私有", day(45) + "T10:00",
                day(45) + "T11:00", 0, 0, List.of());
        // 仅参与者：他人只见时段不见标题。
        long participantEvent = createEventAndGetId(organizerToken(), "T390仅参与者",
                day(45) + "T13:00", day(45) + "T14:00", 0, 1, List.of(INVITEE));
        // 全员公开：他人见标题。
        long publicEvent = createEventAndGetId(organizerToken(), "T390公开", day(45) + "T15:00",
                day(45) + "T16:00", 0, 2, List.of());

        // 组织者自己对旁人可见的忙：私有隐身、仅参与者与公开都在，但仅参与者不给标题。
        mockMvc.perform(get("/admin/schedule/my/free-busy")
                        .param("userId", String.valueOf(ORGANIZER))
                        .param("date", day(45))
                        .header("token", outsiderToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.busy.length()").value(2))
                .andExpect(jsonPath("$.data.busy[0].eventId").value((int) participantEvent))
                .andExpect(jsonPath("$.data.busy[0].title").doesNotExist())
                .andExpect(jsonPath("$.data.busy[1].eventId").value((int) publicEvent))
                .andExpect(jsonPath("$.data.busy[1].title").value("T390公开"))
                .andExpect(jsonPath("$.data.busy[?(@.eventId == " + privateEvent + ")]").isEmpty());

        // 受邀人：待确认不锁忙；接受后才出现（标题仍脱敏，因为仅参与者）。
        mockMvc.perform(get("/admin/schedule/my/free-busy")
                        .param("userId", String.valueOf(INVITEE))
                        .param("date", day(45))
                        .header("token", outsiderToken()))
                .andExpect(jsonPath("$.data.busy.length()").value(0));

        respond(inviteeToken(), participantEvent, 1).andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/schedule/my/free-busy")
                        .param("userId", String.valueOf(INVITEE))
                        .param("date", day(45))
                        .header("token", outsiderToken()))
                .andExpect(jsonPath("$.data.busy.length()").value(1))
                .andExpect(jsonPath("$.data.busy[0].eventId").value((int) participantEvent))
                .andExpect(jsonPath("$.data.busy[0].title").doesNotExist());

        // 拒绝后不再锁忙。
        respond(inviteeToken(), participantEvent, 2).andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/schedule/my/free-busy")
                        .param("userId", String.valueOf(INVITEE))
                        .param("date", day(45))
                        .header("token", outsiderToken()))
                .andExpect(jsonPath("$.data.busy.length()").value(0));

        // 本人查自己的忙闲时能看到标题。
        mockMvc.perform(get("/admin/schedule/my/free-busy")
                        .param("userId", String.valueOf(ORGANIZER))
                        .param("date", day(45))
                        .header("token", organizerToken()))
                .andExpect(jsonPath("$.data.busy[0].title").value("T390仅参与者"));
    }

    @Test
    void privateEventsAreInvisibleToOthersAndReadableByTheirOrganizer() throws Exception {
        long eventId = createEventAndGetId(organizerToken(), "T390私有详情", day(49) + "T10:00",
                day(49) + "T11:00", 0, 0, List.of());

        mockMvc.perform(get("/admin/schedule/my/events/" + eventId).header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("T390私有详情"));
        mockMvc.perform(get("/admin/schedule/my/events/" + eventId).header("token", outsiderToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日程不存在"));

        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", day(49))
                        .param("endDate", day(49))
                        .header("token", outsiderToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));
        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", day(49))
                        .param("endDate", day(49))
                        .header("token", organizerToken()))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].canEdit").value(true));
    }

    /**
     * 私有日程对受邀人只保留约定基础字段（#508）：我的日程与待确认邀请都不得下发
     * 地点/说明/纪要/文档关联/受邀人名单，组织者本人仍看完整字段。
     */
    @Test
    void privateEventInviteeGetsTrimmedFieldsInMineAndPendingInvites() throws Exception {
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"T390私有受邀\",\"startTime\":\"" + day(50)
                                + "T10:00\",\"endTime\":\"" + day(50) + "T11:00\",\"allDay\":0,"
                                + "\"visibility\":0,\"location\":\"T390秘密地点\","
                                + "\"description\":\"T390秘密说明\",\"attendeeUserIds\":[" + INVITEE
                                + "]}"))
                .andExpect(jsonPath("$.code").value(200));
        long eventId = eventIdOf("T390私有受邀");
        mockMvc.perform(put("/admin/schedule/my/events/" + eventId + "/minutes")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"summary\":\"T390秘密纪要\",\"minutesDocId\":12345}"))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", day(50))
                        .param("endDate", day(50))
                        .header("token", inviteeToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value((int) eventId))
                .andExpect(jsonPath("$.data[0].title").value("T390私有受邀"))
                .andExpect(jsonPath("$.data[0].organizerName").value("组织者"))
                .andExpect(jsonPath("$.data[0].startTime").value(day(50) + "T10:00:00"))
                .andExpect(jsonPath("$.data[0].endTime").value(day(50) + "T11:00:00"))
                .andExpect(jsonPath("$.data[0].visibility").value(0))
                .andExpect(jsonPath("$.data[0].myResponse").value(0))
                .andExpect(jsonPath("$.data[0].canEdit").value(false))
                .andExpect(jsonPath("$.data[0].canEditMinutes").value(false))
                .andExpect(jsonPath("$.data[0].location").doesNotExist())
                .andExpect(jsonPath("$.data[0].description").doesNotExist())
                .andExpect(jsonPath("$.data[0].summary").doesNotExist())
                .andExpect(jsonPath("$.data[0].minutesDocId").doesNotExist())
                .andExpect(jsonPath("$.data[0].attendees").doesNotExist());

        mockMvc.perform(get("/admin/schedule/my/today").header("token", inviteeToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.pendingInvites.length()").value(1))
                .andExpect(jsonPath("$.data.pendingInvites[0].title").value("T390私有受邀"))
                .andExpect(jsonPath("$.data.pendingInvites[0].location").doesNotExist())
                .andExpect(jsonPath("$.data.pendingInvites[0].description").doesNotExist())
                .andExpect(jsonPath("$.data.pendingInvites[0].summary").doesNotExist())
                .andExpect(jsonPath("$.data.pendingInvites[0].minutesDocId").doesNotExist())
                .andExpect(jsonPath("$.data.pendingInvites[0].attendees").doesNotExist());

        // 组织者本人仍看到完整字段。
        mockMvc.perform(get("/admin/schedule/my/events/" + eventId).header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.location").value("T390秘密地点"))
                .andExpect(jsonPath("$.data.description").value("T390秘密说明"))
                .andExpect(jsonPath("$.data.summary").value("T390秘密纪要"))
                .andExpect(jsonPath("$.data.minutesDocId").value(12345))
                .andExpect(jsonPath("$.data.attendees.length()").value(1))
                .andExpect(jsonPath("$.data.attendees[0].userId").value((int) INVITEE))
                .andExpect(jsonPath("$.data.canEdit").value(true))
                .andExpect(jsonPath("$.data.canEditMinutes").value(true));
    }

    /**
     * 受邀响应先判可读（#508）：私有日程只有组织者可见，受邀人响应邀请必须被拒绝且不得改库。
     */
    @Test
    void privateEventInviteeCannotRespond() throws Exception {
        long eventId = createEventAndGetId(organizerToken(), "T390私有不可响应", day(51) + "T10:00",
                day(51) + "T11:00", 0, 0, List.of(INVITEE));

        respond(inviteeToken(), eventId, 1)
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日程不存在"));
        assertEquals(0, responseStatusOf(eventId, INVITEE));
        assertEquals(null, jdbcTemplate.queryForObject(
                "SELECT responded_at FROM schedule_event_attendee WHERE event_id = ? AND user_id = ?",
                LocalDateTime.class, eventId, INVITEE));
    }

    /**
     * 全员公开日程详情对非组织者且非受邀人只返回约定公开字段（#508，ADR 0080 §2）：
     * 省略地点/说明/纪要/文档关联与全部受邀人；组织者与受邀人仍看完整字段。
     */
    @Test
    void publicEventDetailTrimsOutsiderViewButKeepsFullForOrganizerAndInvitee() throws Exception {
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"T390公开裁剪\",\"startTime\":\"" + day(52)
                                + "T10:00\",\"endTime\":\"" + day(52) + "T11:00\",\"allDay\":0,"
                                + "\"visibility\":2,\"location\":\"T390公开地点\","
                                + "\"description\":\"T390公开说明\",\"attendeeUserIds\":[" + INVITEE
                                + "]}"))
                .andExpect(jsonPath("$.code").value(200));
        long eventId = eventIdOf("T390公开裁剪");
        mockMvc.perform(put("/admin/schedule/my/events/" + eventId + "/minutes")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"summary\":\"T390公开纪要\",\"minutesDocId\":23456}"))
                .andExpect(jsonPath("$.code").value(200));

        // 旁人（非组织者、非受邀人）：只返回标题/时间/组织者等公开字段。
        mockMvc.perform(get("/admin/schedule/my/events/" + eventId).header("token", outsiderToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value((int) eventId))
                .andExpect(jsonPath("$.data.title").value("T390公开裁剪"))
                .andExpect(jsonPath("$.data.organizerName").value("组织者"))
                .andExpect(jsonPath("$.data.startTime").value(day(52) + "T10:00:00"))
                .andExpect(jsonPath("$.data.endTime").value(day(52) + "T11:00:00"))
                .andExpect(jsonPath("$.data.allDay").value(0))
                .andExpect(jsonPath("$.data.visibility").value(2))
                .andExpect(jsonPath("$.data.canEdit").value(false))
                .andExpect(jsonPath("$.data.canEditMinutes").value(false))
                .andExpect(jsonPath("$.data.location").doesNotExist())
                .andExpect(jsonPath("$.data.description").doesNotExist())
                .andExpect(jsonPath("$.data.summary").doesNotExist())
                .andExpect(jsonPath("$.data.minutesDocId").doesNotExist())
                .andExpect(jsonPath("$.data.attendees").doesNotExist());

        // 受邀人：完整字段。
        mockMvc.perform(get("/admin/schedule/my/events/" + eventId).header("token", inviteeToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("T390公开裁剪"))
                .andExpect(jsonPath("$.data.location").value("T390公开地点"))
                .andExpect(jsonPath("$.data.description").value("T390公开说明"))
                .andExpect(jsonPath("$.data.summary").value("T390公开纪要"))
                .andExpect(jsonPath("$.data.minutesDocId").value(23456))
                .andExpect(jsonPath("$.data.attendees.length()").value(1))
                .andExpect(jsonPath("$.data.attendees[0].userId").value((int) INVITEE));

        // 组织者：完整字段且可编辑/补纪要。
        mockMvc.perform(get("/admin/schedule/my/events/" + eventId).header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.location").value("T390公开地点"))
                .andExpect(jsonPath("$.data.description").value("T390公开说明"))
                .andExpect(jsonPath("$.data.summary").value("T390公开纪要"))
                .andExpect(jsonPath("$.data.minutesDocId").value(23456))
                .andExpect(jsonPath("$.data.attendees.length()").value(1))
                .andExpect(jsonPath("$.data.canEdit").value(true))
                .andExpect(jsonPath("$.data.canEditMinutes").value(true));
    }

    // ------------------------------------------------------------ 会议纪要

    @Test
    void minutesAreWritableByTheOrganizerAndAcceptedInviteesOnly() throws Exception {
        long eventId = createEventAndGetId(organizerToken(), "T390纪要", day(60) + "T10:00",
                day(60) + "T11:00", 0, 1, List.of(INVITEE, OUTSIDER));

        saveMinutes(outsiderToken(), eventId, "T390旁人纪要")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有组织者或已接受的受邀人可以补纪要"));

        respond(inviteeToken(), eventId, 1).andExpect(jsonPath("$.code").value(200));
        saveMinutes(inviteeToken(), eventId, "T390受邀人纪要")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.summary").value("T390受邀人纪要"));

        respond(outsiderToken(), eventId, 2).andExpect(jsonPath("$.code").value(200));
        saveMinutes(outsiderToken(), eventId, "T390拒绝后纪要")
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有组织者或已接受的受邀人可以补纪要"));

        saveMinutes(organizerToken(), eventId, "T390组织者纪要")
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.summary").value("T390组织者纪要"))
                .andExpect(jsonPath("$.data.canEditMinutes").value(true));
    }

    // ------------------------------------------------------------ 与会议室预约联动

    @Test
    void creatingAnEventWithARoomBooksItInTheSameTransaction() throws Exception {
        long roomId = saveRoom("T390免审室", 0);

        ResultActions created = mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBodyWithRoom("T390联动", day(70) + "T10:00", day(70) + "T11:00",
                                0, 1, List.of(INVITEE), roomId, "t390-link-1")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.linkedBooking.roomId").value((int) roomId))
                .andExpect(jsonPath("$.data.linkedBooking.status").value(2));
        long eventId = eventIdOf("T390联动");
        assertEquals(1, bookingCountOfEvent(eventId));
        assertEquals(roomId, roomIdOf("T390免审室"));
        created.andExpect(jsonPath("$.data.linkedBooking.id")
                .value(jdbcTemplate.queryForObject(
                        "SELECT id FROM meeting_room_booking WHERE event_id = ?", Integer.class, eventId)));

        // 同一时段再建一个日程带同一会议室：判重拒绝，日程不会留下。
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBodyWithRoom("T390撞车", day(70) + "T10:30", day(70) + "T11:30",
                                0, 1, List.of(), roomId, "t390-link-2")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该时段已被占用"));
        assertEquals(0, eventCountOf("T390撞车"));
    }

    @Test
    void rejectedRoomBookingKeepsTheEventAndMarksTheLinkedBooking() throws Exception {
        long roomId = saveRoom("T390审批室", 1);

        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBodyWithRoom("T390待审会议", day(74) + "T10:00",
                                day(74) + "T11:00", 0, 1, List.of(INVITEE), roomId, "t390-reject-1")))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.linkedBooking.status").value(1));

        long eventId = eventIdOf("T390待审会议");
        long bookingId = jdbcTemplate.queryForObject(
                "SELECT id FROM meeting_room_booking WHERE event_id = ?", Long.class, eventId);
        rejectAs(bookingId);

        // 预约被拒：日程保留，详情里可见关联预约已拒绝。
        mockMvc.perform(get("/admin/schedule/my/events/" + eventId).header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("T390待审会议"))
                .andExpect(jsonPath("$.data.linkedBooking.status").value(-1));
    }

    @Test
    void rescheduleIsBlockedWhileTheLinkedBookingIsInFlight() throws Exception {
        long roomId = saveRoom("T390审批中室", 1);
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBodyWithRoom("T390审批中日程", day(79) + "T10:00",
                                day(79) + "T11:00", 0, 1, List.of(), roomId, "t390-inflight-1")))
                .andExpect(jsonPath("$.code").value(200));
        long eventId = eventIdOf("T390审批中日程");

        updateEvent(organizerToken(), eventId, "T390审批中日程", day(79) + "T14:00",
                day(79) + "T15:00", 0)
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("关联预约审批中，请先撤回审批单"));
        mockMvc.perform(delete("/admin/schedule/my/events/" + eventId).header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("关联预约审批中，请先撤回审批单"));

        // 日程与预约都没被改动。
        assertEquals(day(79) + "T10:00:00", localText(
                "SELECT start_time FROM schedule_event WHERE id = ?", eventId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM meeting_room_booking WHERE event_id = ?", Integer.class, eventId));
    }

    @Test
    void reschedulingReleasesTheOldRoomAndBooksTheNewWindow() throws Exception {
        long roomId = saveRoom("T390改期室", 0);
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBodyWithRoom("T390改期释放", day(84) + "T10:00",
                                day(84) + "T11:00", 0, 1, List.of(), roomId, "t390-release-1")))
                .andExpect(jsonPath("$.code").value(200));
        long eventId = eventIdOf("T390改期释放");
        long oldBookingId = jdbcTemplate.queryForObject(
                "SELECT id FROM meeting_room_booking WHERE event_id = ?", Long.class, eventId);
        assertEquals(2, bookingStatus(oldBookingId));

        // 改期：旧占坑同事务取消，新时段重新占室。
        mockMvc.perform(put("/admin/schedule/my/events/update")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + eventId + ','
                                + eventBodyWithRoom("T390改期释放", day(84) + "T14:00",
                                day(84) + "T15:00", 0, 1, List.of(), roomId,
                                "t390-release-2").substring(1)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.linkedBooking.status").value(2));

        assertEquals(-3, bookingStatus(oldBookingId));
        assertEquals(2, bookingCountOfEvent(eventId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE event_id = ? AND status = 2",
                Integer.class, eventId));
        assertEquals(day(84) + "T14:00:00", localText(
                "SELECT start_time FROM meeting_room_booking WHERE event_id = ? AND status = 2",
                eventId));
    }

    @Test
    void cancellingAnEventReleasesItsActiveBooking() throws Exception {
        long roomId = saveRoom("T390取消室", 0);
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBodyWithRoom("T390取消日程", day(89) + "T10:00",
                                day(89) + "T11:00", 0, 1, List.of(), roomId, "t390-cancel-1")))
                .andExpect(jsonPath("$.code").value(200));
        long eventId = eventIdOf("T390取消日程");
        long bookingId = jdbcTemplate.queryForObject(
                "SELECT id FROM meeting_room_booking WHERE event_id = ?", Long.class, eventId);

        mockMvc.perform(delete("/admin/schedule/my/events/" + eventId).header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(200));

        assertEquals(-3, eventStatusOf(eventId));
        assertEquals(-3, bookingStatus(bookingId));
    }

    @Test
    void todayReturnsTheDaysEventsAndPendingInvites() throws Exception {
        LocalDate today = LocalDate.now();
        String start = today + "T00:00";
        createEvent(organizerToken(), "T390今日", start, today + "T23:59", 0, 1, List.of(INVITEE))
                .andExpect(jsonPath("$.code").value(200));
        createEvent(organizerToken(), "T390明日受邀", tomorrow + "T10:00", tomorrow + "T11:00", 0, 1,
                List.of(INVITEE))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/schedule/my/today").header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.date").value(today.toString()))
                .andExpect(jsonPath("$.data.events[0].title").value("T390今日"))
                .andExpect(jsonPath("$.data.pendingInvites.length()").value(0));

        // 受邀人：今日已在其日程里，明日的还在待确认受邀。
        mockMvc.perform(get("/admin/schedule/my/today").header("token", inviteeToken()))
                .andExpect(jsonPath("$.data.events.length()").value(1))
                .andExpect(jsonPath("$.data.events[0].myResponse").value(0))
                .andExpect(jsonPath("$.data.events[0].canEdit").value(false))
                .andExpect(jsonPath("$.data.pendingInvites.length()").value(2));

        long todayEventId = eventIdOf("T390今日");
        respond(inviteeToken(), todayEventId, 1).andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(get("/admin/schedule/my/today").header("token", inviteeToken()))
                .andExpect(jsonPath("$.data.pendingInvites.length()").value(1))
                .andExpect(jsonPath("$.data.events[0].myResponse").value(1))
                .andExpect(jsonPath("$.data.events[0].canEditMinutes").value(true));
    }

    /**
     * 全天零点边界（#398 第 11 项）：契约明确「endTime 传止日次日 00:00:00」，
     * 因此 {@code [D 00:00, D 00:00)} 是零时长，必须给全天专用文案而不是复用「结束晚于开始」。
     */
    @Test
    void allDayMidnightBoundaryIsRejectedWithItsOwnMessageAndNextDayIsAccepted() throws Exception {
        createEvent(organizerToken(), "T390全天零时", day(10) + "T00:00", day(10) + "T00:00", 1, 1,
                List.of())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("全天日程至少覆盖一天，结束时间需为次日 00:00:00"));

        // 单天全天：起日 00:00 → 次日 00:00。
        createEvent(organizerToken(), "T390单天", day(10) + "T00:00", day(11) + "T00:00", 1, 1,
                List.of())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.startTime").value(day(10) + "T00:00:00"))
                .andExpect(jsonPath("$.data.endTime").value(day(11) + "T00:00:00"));
    }

    /**
     * 只改元数据不该因原会议室停用而失败（#398 第 10 项）：停用只拦新预约与重提。
     */
    @Test
    void editingMetadataOfAnEventWhoseRoomWasDisabledStillSucceeds() throws Exception {
        long roomId = saveRoom("T390停用厅", 0);
        createEventWithRoom(organizerToken(), "T390占厅日程", day(20) + "T10:00", day(20) + "T11:00",
                roomId, "t390-disable-room")
                .andExpect(jsonPath("$.code").value(200));
        long eventId = eventIdOf("T390占厅日程");

        mockMvc.perform(post("/admin/schedule/rooms/" + roomId + "/status/0")
                        .header("token", adminToken()))
                .andExpect(jsonPath("$.code").value(200));

        // 只改标题（时间、会议室都不变）：不应报「会议室已停用」。
        mockMvc.perform(put("/admin/schedule/my/events/update")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + eventId + ",\"title\":\"T390改标题\","
                                + "\"startTime\":\"" + day(20) + "T10:00\",\"endTime\":\""
                                + day(20) + "T11:00\",\"allDay\":0,\"visibility\":1,"
                                + "\"roomId\":" + roomId + "}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("T390改标题"));

        // 真要重新占这间停用厅时仍然拒绝。
        mockMvc.perform(put("/admin/schedule/my/events/update")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + eventId + ",\"title\":\"T390改标题\","
                                + "\"startTime\":\"" + day(20) + "T12:00\",\"endTime\":\""
                                + day(20) + "T13:00\",\"allDay\":0,\"visibility\":1,"
                                + "\"roomId\":" + roomId + "}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("会议室已停用，不能预约"));
    }

    /**
     * 可空字段能清空（#398 第 9 项）：{@code updateById} 的 NOT_NULL 策略会跳过 null，
     * 地点/说明/纪要设空后仍保留旧值。
     */
    @Test
    void clearingOptionalFieldsActuallyClearsThem() throws Exception {
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"T390可清空\",\"startTime\":\"" + day(21)
                                + "T10:00\",\"endTime\":\"" + day(21) + "T11:00\",\"allDay\":0,"
                                + "\"visibility\":1,\"location\":\"3 层\",\"description\":\"旧说明\"}"))
                .andExpect(jsonPath("$.code").value(200));
        long eventId = eventIdOf("T390可清空");

        saveMinutes(organizerToken(), eventId, "旧纪要").andExpect(jsonPath("$.code").value(200));

        // 清空地点/说明/纪要：三者都传 null。
        mockMvc.perform(put("/admin/schedule/my/events/update")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + eventId + ",\"title\":\"T390可清空\","
                                + "\"startTime\":\"" + day(21) + "T10:00\",\"endTime\":\""
                                + day(21) + "T11:00\",\"allDay\":0,\"visibility\":1,"
                                + "\"location\":null,\"description\":null}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.location").doesNotExist())
                .andExpect(jsonPath("$.data.description").doesNotExist());

        mockMvc.perform(put("/admin/schedule/my/events/" + eventId + "/minutes")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"summary\":null,\"minutesDocId\":null}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.summary").doesNotExist());

        assertEquals(null, jdbcTemplate.queryForObject(
                "SELECT summary FROM schedule_event WHERE id = ?", String.class, eventId));
    }

    /**
     * 已取消日程不能被并发改期写回正常（#398 HIGH-2）：更新带 {@code status = 1} 条件。
     */
    @Test
    void canceledEventCannotBeRevivedByAConcurrentUpdate() throws Exception {
        long eventId = createEventAndGetId(organizerToken(), "T390取消后", day(30) + "T10:00",
                day(30) + "T11:00", 0, 1, List.of());

        mockMvc.perform(delete("/admin/schedule/my/events/" + eventId)
                        .header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(200));

        updateEvent(organizerToken(), eventId, "T390取消后", day(30) + "T12:00",
                day(30) + "T13:00", 1)
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日程不存在"));

        assertEquals(-3, jdbcTemplate.queryForObject(
                "SELECT status FROM schedule_event WHERE id = ?", Integer.class, eventId));
    }

    /**
     * 跨路径同键（#505）：同一申请人先用同一提交键建了独立预约（event_id = null），再带会议室
     * 用该键建日程必须命名 201 拒绝，绝不新建一条没有自己预约的日程。
     */
    @Test
    void crossPathSameClientRequestIdRejectsEventCreationWithoutOrphaningIt() throws Exception {
        long roomId = saveRoom("T390跨路径室", 0);
        mockMvc.perform(post("/admin/schedule/my/bookings")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roomId\":" + roomId + ",\"subject\":\"T390跨路径预约\","
                                + "\"startTime\":\"" + day(93) + "T10:00\",\"endTime\":\"" + day(93)
                                + "T11:00\",\"idempotencyKey\":\"t390-cross-key\"}"))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBodyWithRoom("T390跨路径日程", day(93) + "T10:00",
                                day(93) + "T11:00", 0, 1, List.of(), roomId, "t390-cross-key")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("提交标识已被使用"));

        assertEquals(0, eventCountOf("T390跨路径日程"));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE applicant_user_id = ? "
                        + "AND idempotency_key = 't390-cross-key' AND event_id IS NULL",
                Integer.class, ORGANIZER));
    }

    /**
     * #510（中 53）：带会议室的日程创建按 clientRequestId 同键重放，重试不产生第二条日程/预约，
     * 也不因唯一键冲突落成 500。
     */
    @Test
    void creatingEventWithRoomReplaysSameClientRequestId() throws Exception {
        long roomId = saveRoom("T390重放室", 0);
        String body = eventBodyWithRoom("T390重放日程", day(92) + "T10:00", day(92) + "T11:00",
                0, 1, List.of(INVITEE), roomId, "t390-idem-1");

        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(jsonPath("$.code").value(200));
        long eventId = eventIdOf("T390重放日程");
        long bookingId = jdbcTemplate.queryForObject(
                "SELECT id FROM meeting_room_booking WHERE event_id = ?", Long.class, eventId);

        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(eventId))
                .andExpect(jsonPath("$.data.linkedBooking.id").value(bookingId));

        assertEquals(1, eventCountOf("T390重放日程"));
        assertEquals(1, bookingCountOfEvent(eventId));

        // 换一个新键在同一时段再建：仍按正常业务判重 201。
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBodyWithRoom("T390重放撞车", day(92) + "T10:00",
                                day(92) + "T11:00", 0, 1, List.of(), roomId, "t390-idem-2")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("该时段已被占用"));
    }

    /** #510（中 53）：并发同键创建带会议室的日程只落一条日程与一条预约。 */
    @Test
    void concurrentEventCreateWithSameClientRequestIdCreatesOneEvent() throws Exception {
        long roomId = saveRoom("T390并发重放室", 0);
        String body = eventBodyWithRoom("T390并发重放日程", day(94) + "T10:00",
                day(94) + "T11:00", 0, 1, List.of(), roomId, "t390-race-key");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int attempt = 0; attempt < 2; attempt++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return mockMvc.perform(post("/admin/schedule/my/events")
                                    .header("token", organizerToken())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn().getResponse().getContentAsString();
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();

            long eventId = -1L;
            for (Future<String> future : futures) {
                String response = future.get(20, TimeUnit.SECONDS);
                assertTrue(response.contains("\"code\":200"), response);
                if (eventId < 0) {
                    eventId = eventIdOf("T390并发重放日程");
                }
                assertTrue(response.contains("\"id\":" + eventId), response);
            }
            assertEquals(1, eventCountOf("T390并发重放日程"));
            assertEquals(1, bookingCountOfEvent(eventId));
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * #510（中 57）：日程/受邀/纪要请求的必填、时间先后与值域在 DTO 层拦截，
     * 201 文案与服务层既有契约逐字一致。
     */
    @Test
    void malformedRequestsAreRejectedWithServiceAlignedMessages() throws Exception {
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"  \",\"startTime\":\"" + day(55) + "T10:00\","
                                + "\"endTime\":\"" + day(55) + "T11:00\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日程主题不能为空"));

        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"T390缺开始\",\"endTime\":\"" + day(55) + "T11:00\"}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日程起止时间不能为空"));

        createEvent(organizerToken(), "T390坏全天", day(55) + "T10:00", day(55) + "T11:00", 2, 1,
                List.of())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("是否全天不合法"));
        createEvent(organizerToken(), "T390坏可见", day(55) + "T10:00", day(55) + "T11:00", 0, 3,
                List.of())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日程可见性不合法"));
        createEvent(organizerToken(), "T390倒置", day(55) + "T11:00", day(55) + "T10:00", 0, 1,
                List.of())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("结束时间必须晚于开始时间"));

        long roomId = saveRoom("T390边界室", 0);
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(eventBodyWithRoom("T390无提交标识", day(55) + "T10:00",
                                day(55) + "T11:00", 0, 1, List.of(), roomId, "")))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("提交标识不能为空"));

        long eventId = createEventAndGetId(organizerToken(), "T390响应值域", day(58) + "T10:00",
                day(58) + "T11:00", 0, 1, List.of(INVITEE));
        respond(inviteeToken(), eventId, 3)
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("响应状态不合法"));
        mockMvc.perform(put("/admin/schedule/my/events/" + eventId + "/minutes")
                        .header("token", organizerToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"summary\":\"T390纪要\",\"minutesDocId\":0}"))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("纪要文档 id 不合法"));
    }

    /**
     * #510（中 60、低 229e）：我的日程区间跨度上限 366 天；极端日期（LocalDate.MAX）
     * 的 +1 天计算不得漏成 500，统一命名 201。
     */
    @Test
    void mineRejectsOversizedSpanAndExtremeDatesWithNamed201() throws Exception {
        LocalDate begin = LocalDate.parse(day(10));
        String within = begin.plusDays(366).toString();
        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", begin.toString())
                        .param("endDate", within)
                        .header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", begin.toString())
                        .param("endDate", begin.plusDays(367).toString())
                        .header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("查询日期跨度不能超过 366 天"));

        // beginDate=MAX 时缺省截止日期 begin+30 天溢出；也覆盖 endDate=MAX 的次日零点拼接。
        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", LocalDate.MAX.toString())
                        .header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日期超出支持范围"));

        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", LocalDate.MAX.minusDays(1).toString())
                        .param("endDate", LocalDate.MAX.toString())
                        .header("token", organizerToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日期超出支持范围"));

        mockMvc.perform(get("/admin/schedule/my/free-busy")
                        .param("userId", String.valueOf(ORGANIZER))
                        .param("date", LocalDate.MAX.toString())
                        .header("token", outsiderToken()))
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日期超出支持范围"));
    }

    // ------------------------------------------------------------ helpers

    private ResultActions createEvent(String token, String title, String start, String end,
                                      int allDay, int visibility, List<Long> attendeeIds)
            throws Exception {
        return mockMvc.perform(post("/admin/schedule/my/events")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(eventBody(title, start, end, allDay, visibility, attendeeIds)));
    }

    private long createEventAndGetId(String token, String title, String start, String end,
                                     int allDay, int visibility, List<Long> attendeeIds)
            throws Exception {
        createEvent(token, title, start, end, allDay, visibility, attendeeIds)
                .andExpect(jsonPath("$.code").value(200));
        return eventIdOf(title);
    }

    /** 带会议室的创建（#398 停用会议室用例）。 */
    private ResultActions createEventWithRoom(String token, String title, String start, String end,
                                              long roomId, String clientRequestId) throws Exception {
        return mockMvc.perform(post("/admin/schedule/my/events")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(eventBodyWithRoom(title, start, end, 0, 1, List.of(), roomId,
                        clientRequestId)));
    }

    /** 只改主题/时间/可见性的更新：受邀人传 null，表示本次不动名单。 */
    private ResultActions updateEvent(String token, long id, String title, String start, String end,
                                      int visibility) throws Exception {
        return mockMvc.perform(put("/admin/schedule/my/events/update")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":" + id + ",\"title\":\"" + title + "\",\"startTime\":\"" + start
                        + "\",\"endTime\":\"" + end + "\",\"allDay\":0,\"visibility\":"
                        + visibility + "}"));
    }

    private ResultActions respond(String token, long id, int responseStatus) throws Exception {
        return mockMvc.perform(post("/admin/schedule/my/events/" + id + "/response")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"responseStatus\":" + responseStatus + "}"));
    }

    private ResultActions saveMinutes(String token, long id, String summary) throws Exception {
        return mockMvc.perform(put("/admin/schedule/my/events/" + id + "/minutes")
                .header("token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"summary\":\"" + summary + "\"}"));
    }

    private long saveRoom(String name, int needApproval) throws Exception {
        mockMvc.perform(post("/admin/schedule/rooms/save")
                        .header("token", adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"capacity\":6,\"needApproval\":"
                                + needApproval + "}"))
                .andExpect(jsonPath("$.code").value(200));
        return roomIdOf(name);
    }

    private static String eventBody(String title, String start, String end, int allDay,
                                   int visibility, List<Long> attendeeIds) {
        return "{\"title\":\"" + title + "\",\"startTime\":\"" + start + "\",\"endTime\":\"" + end
                + "\",\"allDay\":" + allDay + ",\"visibility\":" + visibility
                + ",\"attendeeUserIds\":" + attendeeIds + "}";
    }

    private static String eventBodyWithRoom(String title, String start, String end, int allDay,
                                            int visibility, List<Long> attendeeIds, long roomId,
                                            String clientRequestId) {
        return "{\"title\":\"" + title + "\",\"startTime\":\"" + start + "\",\"endTime\":\"" + end
                + "\",\"allDay\":" + allDay + ",\"visibility\":" + visibility
                + ",\"attendeeUserIds\":" + attendeeIds + ",\"roomId\":" + roomId
                + ",\"clientRequestId\":\"" + clientRequestId + "\"}";
    }

    private long eventIdOf(String title) {
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM schedule_event WHERE title = ? AND is_deleted = 0", Long.class, title);
        return id == null ? -1L : id;
    }

    private long roomIdOf(String name) {
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM meeting_room WHERE name = ? AND is_deleted = 0", Long.class, name);
        return id == null ? -1L : id;
    }

    private long eventCountOf(String title) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schedule_event WHERE title = ?", Integer.class, title);
        return count == null ? -1L : count;
    }

    private int bookingCountOfEvent(long eventId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE event_id = ?", Integer.class, eventId);
        return count == null ? -1 : count;
    }

    private int bookingStatus(long id) {
        Integer value = jdbcTemplate.queryForObject(
                "SELECT status FROM meeting_room_booking WHERE id = ?", Integer.class, id);
        return value == null ? -999 : value;
    }

    private int eventStatusOf(long id) {
        Integer value = jdbcTemplate.queryForObject(
                "SELECT status FROM schedule_event WHERE id = ?", Integer.class, id);
        return value == null ? -999 : value;
    }

    private int responseStatusOf(long eventId, long userId) {
        Integer value = jdbcTemplate.queryForObject(
                "SELECT response_status FROM schedule_event_attendee WHERE event_id = ? AND user_id = ?",
                Integer.class, eventId, userId);
        return value == null ? -999 : value;
    }

    private void rejectAs(long bookingId) throws Exception {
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
        vo.setStatus(-1);
        vo.setDescription("T390拒绝");
        mockMvc.perform(post("/admin/process/approve")
                        .header("token", token(APPROVER, "t390-approver"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"processId\":" + processId + ",\"taskId\":\"" + task.getId()
                                + "\",\"status\":-1,\"description\":\"T390拒绝\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void insertUser(long id, String username, String name) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, dept_id, status, "
                + "is_deleted) VALUES (?, ?, '', ?, ?, 1, 0)", id, username, name, DEPT);
    }

    private String adminToken() {
        return authTokens.token(1L, "admin");
    }

    private String organizerToken() {
        return token(ORGANIZER, "t390-organizer");
    }

    private String inviteeToken() {
        return token(INVITEE, "t390-invitee");
    }

    private String outsiderToken() {
        return token(OUTSIDER, "t390-outsider");
    }

    private String token(long userId, String username) {
        return authTokens.token(userId, username);
    }

    /** 库里 DATETIME 读成 `T` 分隔的本地时间文本，与接口 JSON 同形便于比对。 */
    private String localText(String sql, Object... args) {
        LocalDateTime value = jdbcTemplate.queryForObject(sql, LocalDateTime.class, args);
        // LocalDateTime.toString() 在秒为 0 时会省略秒，接口 JSON 不省——按同一格式比对。
        return value == null ? null
                : value.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"));
    }

    /** 相对今天的日期（`yyyy-MM-dd`）：预约与日程都要求未来时间，硬编码日期过一段时间就会过期。 */
    private static String day(int offsetFromTomorrow) {
        return LocalDate.now().plusDays(offsetFromTomorrow).toString();
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM meeting_room_booking WHERE event_id IN "
                + "(SELECT id FROM schedule_event WHERE title LIKE 'T390%')");
        jdbcTemplate.update("DELETE FROM meeting_room_booking WHERE room_id IN "
                + "(SELECT id FROM meeting_room WHERE name LIKE 'T390%')");
        jdbcTemplate.update("DELETE FROM meeting_room WHERE name LIKE 'T390%'");
        jdbcTemplate.update("DELETE FROM schedule_event_attendee WHERE event_id IN "
                + "(SELECT id FROM schedule_event WHERE title LIKE 'T390%')");
        jdbcTemplate.update("DELETE FROM schedule_event WHERE title LIKE 'T390%'");
        jdbcTemplate.update("DELETE FROM oa_process_record WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'schedule.room_booking')");
        jdbcTemplate.update("DELETE FROM oa_process_cc WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'schedule.room_booking')");
        jdbcTemplate.update("DELETE FROM oa_process_add_sign_task WHERE process_id IN "
                + "(SELECT id FROM oa_process WHERE business_type = 'schedule.room_booking')");
        jdbcTemplate.update("DELETE FROM oa_process WHERE business_type = 'schedule.room_booking'");
        jdbcTemplate.update("DELETE FROM oa_business_template WHERE business_type = 'schedule.room_booking'");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 't390%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id = ?", DEPT);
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
        jdbcTemplate.update("INSERT INTO oa_business_template (business_type, process_template_id, "
                + "is_deleted) VALUES ('schedule.room_booking', 1, 0)");
    }

    private static byte[] bpmnZip() throws IOException {
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:activiti="http://activiti.org/bpmn"
                             targetNamespace="http://www.activiti.org/processdef">
                  <process id="scheduleBooking" isExecutable="true">
                    <startEvent id="start"/>
                    <userTask id="approve" name="审批" activiti:assignee="t390-approver"/>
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
