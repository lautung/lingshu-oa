package com.lautung.lingshu.oa.db;

import com.jayway.jsonpath.JsonPath;
import com.lautung.lingshu.oa.demo.repository.DemoScheduleRepository;
import com.lautung.lingshu.oa.support.ConcurrencyContractSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationSupport;
import com.lautung.lingshu.oa.support.PostgresDbIntegrationTest;
import com.lautung.lingshu.oa.support.PostgresTestFixtures;
import com.lautung.lingshu.oa.support.TestAuthTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 日程邀请与会议室并发预约在真实 PostgreSQL 上的 HTTP 合同（#639 T05 / #645）。
 *
 * <p>覆盖：日程邀请创建/可见范围/接受拒绝/改期重置受邀态/私有日程裁剪与拒绝响应；
 * 会议室并发重叠预约只成交一条、视图写路径首条 SQL 锁会议室行（PG 阻塞证明）；
 * 以及 Demo 演示日程 SQL 的 {@code CURRENT_DATE + INTERVAL} 在 PG 上的行为。
 */
@PostgresDbIntegrationTest
class PostgresScheduleDbIntegration {

    private static final long DEPT = 3950L;
    private static final long ORGANIZER = 39510L;
    private static final long INVITEE = 39511L;
    private static final long OUTSIDER = 39512L;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresDbIntegrationSupport.registerDatabase(registry, "pg_schedule_it");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAuthTokens authTokens;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DemoScheduleRepository demoScheduleRepository;

    private long roomId;

    @BeforeEach
    void seedFixtures() {
        resetFixtures();
        jdbcTemplate.update("INSERT INTO sys_dept (id, parent_id, ancestors, name, sort_value, status, "
                + "is_deleted) VALUES (?, 0, ?, ?, 0, 1, 0)", DEPT, ",0," + DEPT + ",", "PGSC部门");
        insertUser(ORGANIZER, "pgsc_organizer", "组织者");
        insertUser(INVITEE, "pgsc_invitee", "受邀人");
        insertUser(OUTSIDER, "pgsc_outsider", "旁人");
        roomId = jdbcTemplate.queryForObject(
                "INSERT INTO meeting_room (name, capacity, need_approval, status, sort_order, "
                        + "create_time, update_time, is_deleted) "
                        + "VALUES (?, 6, 0, 1, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0) RETURNING id",
                Long.class, "PGSC会议室");
    }

    @AfterEach
    void cleanFixtures() {
        resetFixtures();
    }

    @Test
    void eventInvitationVisibilityResponseAndRescheduleResetOnPostgres() throws Exception {
        String day = day(10);
        String organizerToken = token(ORGANIZER, "pgsc_organizer");
        String inviteeToken = token(INVITEE, "pgsc_invitee");
        String outsiderToken = token(OUTSIDER, "pgsc_outsider");

        MvcResult created = mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"PGSC邀请日程\",\"startTime\":\"" + day
                                + "T10:00\",\"endTime\":\"" + day + "T11:00\",\"allDay\":0,"
                                + "\"visibility\":1,\"location\":\"PGSC地点\","
                                + "\"description\":\"PGSC说明\",\"attendeeUserIds\":[" + INVITEE + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("PGSC邀请日程"))
                .andExpect(jsonPath("$.data.startTime").value(day + "T10:00:00"))
                .andExpect(jsonPath("$.data.endTime").value(day + "T11:00:00"))
                .andExpect(jsonPath("$.data.attendees.length()").value(1))
                .andExpect(jsonPath("$.data.attendees[0].userId").value((int) INVITEE))
                .andExpect(jsonPath("$.data.attendees[0].responseStatus").value(0))
                .andReturn();
        long eventId = longValue(created, "$.data.id");
        assertEquals(0, attendeeResponse(eventId, INVITEE), "新邀请应处于待确认");

        // 受邀人可见（含完整字段），旁人列表不可见且详情按不存在拒绝。
        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", day).param("endDate", day)
                        .header("token", inviteeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value((int) eventId))
                .andExpect(jsonPath("$.data[0].myResponse").value(0))
                .andExpect(jsonPath("$.data[0].canEdit").value(false))
                .andExpect(jsonPath("$.data[0].location").value("PGSC地点"))
                .andExpect(jsonPath("$.data[0].description").value("PGSC说明"));
        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", day).param("endDate", day)
                        .header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));
        mockMvc.perform(get("/admin/schedule/my/events/" + eventId).header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日程不存在"));

        // 受邀人接受邀请并补纪要；非受邀人不能响应。
        mockMvc.perform(post("/admin/schedule/my/events/" + eventId + "/response")
                        .header("token", inviteeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responseStatus\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.myResponse").value(1))
                .andExpect(jsonPath("$.data.canEditMinutes").value(true));
        assertEquals(1, attendeeResponse(eventId, INVITEE));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT responded_at FROM schedule_event_attendee WHERE event_id = ? AND user_id = ?",
                LocalDateTime.class, eventId, INVITEE));
        mockMvc.perform(post("/admin/schedule/my/events/" + eventId + "/response")
                        .header("token", outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responseStatus\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("你不是该日程的受邀人"));
        mockMvc.perform(put("/admin/schedule/my/events/" + eventId + "/minutes")
                        .header("token", inviteeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"summary\":\"PGSC纪要\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.summary").value("PGSC纪要"));

        // 同事忙闲：已接受后计入忙碌；仅参与者可见性对旁人只给时段不给标题。
        mockMvc.perform(get("/admin/schedule/my/free-busy")
                        .param("userId", String.valueOf(INVITEE))
                        .param("date", day)
                        .header("token", outsiderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.busy.length()").value(1))
                .andExpect(jsonPath("$.data.busy[0].eventId").value((int) eventId))
                .andExpect(jsonPath("$.data.busy[0].title").doesNotExist());

        // 私有日程：受邀人只看到基础字段，不能响应；组织者仍看完整字段。
        String privateDay = day(11);
        mockMvc.perform(post("/admin/schedule/my/events")
                        .header("token", organizerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"PGSC私有日程\",\"startTime\":\"" + privateDay
                                + "T10:00\",\"endTime\":\"" + privateDay + "T11:00\",\"allDay\":0,"
                                + "\"visibility\":0,\"location\":\"PGSC秘密地点\","
                                + "\"description\":\"PGSC秘密说明\",\"attendeeUserIds\":[" + INVITEE + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        long privateId = eventIdOf("PGSC私有日程");
        mockMvc.perform(get("/admin/schedule/my/events/" + privateId).header("token", inviteeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日程不存在"));
        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", privateDay).param("endDate", privateDay)
                        .header("token", inviteeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value((int) privateId))
                .andExpect(jsonPath("$.data[0].title").value("PGSC私有日程"))
                .andExpect(jsonPath("$.data[0].visibility").value(0))
                .andExpect(jsonPath("$.data[0].myResponse").value(0))
                .andExpect(jsonPath("$.data[0].canEdit").value(false))
                .andExpect(jsonPath("$.data[0].location").doesNotExist())
                .andExpect(jsonPath("$.data[0].description").doesNotExist())
                .andExpect(jsonPath("$.data[0].attendees").doesNotExist());
        mockMvc.perform(post("/admin/schedule/my/events/" + privateId + "/response")
                        .header("token", inviteeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responseStatus\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("日程不存在"));
        assertEquals(0, attendeeResponse(privateId, INVITEE), "私有日程受邀人响应不得写库");
        mockMvc.perform(get("/admin/schedule/my/events/" + privateId).header("token", organizerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.location").value("PGSC秘密地点"))
                .andExpect(jsonPath("$.data.attendees.length()").value(1));

        // 组织者改时间：受邀响应重置为待确认，响应时间清空；只改标题不重置。
        mockMvc.perform(put("/admin/schedule/my/events/update")
                        .header("token", organizerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + eventId + ",\"title\":\"PGSC邀请日程\","
                                + "\"startTime\":\"" + day + "T14:00\",\"endTime\":\"" + day
                                + "T15:00\",\"allDay\":0,\"visibility\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.startTime").value(day + "T14:00:00"));
        assertEquals(0, attendeeResponse(eventId, INVITEE), "改时间应重置受邀响应");
        assertNull(jdbcTemplate.queryForObject(
                "SELECT responded_at FROM schedule_event_attendee WHERE event_id = ? AND user_id = ?",
                LocalDateTime.class, eventId, INVITEE));

        mockMvc.perform(post("/admin/schedule/my/events/" + eventId + "/response")
                        .header("token", inviteeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responseStatus\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.myResponse").value(2));
        mockMvc.perform(put("/admin/schedule/my/events/update")
                        .header("token", organizerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + eventId + ",\"title\":\"PGSC邀请日程改名\","
                                + "\"startTime\":\"" + day + "T14:00\",\"endTime\":\"" + day
                                + "T15:00\",\"allDay\":0,\"visibility\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("PGSC邀请日程改名"));
        assertEquals(2, attendeeResponse(eventId, INVITEE), "仅改标题不应重置受邀响应");

        // 非组织者不能改/取消；组织者取消后状态 -3，受邀列表不再返回。
        mockMvc.perform(delete("/admin/schedule/my/events/" + eventId).header("token", inviteeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201))
                .andExpect(jsonPath("$.message").value("只有组织者可以修改或取消日程"));
        mockMvc.perform(delete("/admin/schedule/my/events/" + eventId).header("token", organizerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertEquals(-3, eventStatus(eventId));
        mockMvc.perform(get("/admin/schedule/my/events")
                        .param("beginDate", day).param("endDate", day)
                        .header("token", inviteeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void meetingRoomConcurrentOverlapAllowsOneAndRowLockBlocksCompetingBookingOnPostgres()
            throws Exception {
        LocalDateTime start = LocalDate.now().plusDays(1).atTime(10, 0);
        LocalDateTime end = start.plusHours(1);
        String token = token(ORGANIZER, "pgsc_organizer");

        // 并发不同提交键预约同一会议室同一时段：行锁串行后只能成功一条。
        String[] bodies = new String[2];
        List<Runnable> actions = new ArrayList<>();
        for (int attempt = 0; attempt < 2; attempt++) {
            int slot = attempt;
            String subject = "PGSC并发重叠" + attempt;
            String key = "pgsc-overlap-race-" + attempt;
            actions.add(() -> {
                try {
                    bodies[slot] = mockMvc.perform(post("/admin/schedule/my/bookings")
                                    .header("token", token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(bookingBody(roomId, subject, start, end, key)))
                            .andExpect(status().isOk())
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
                assertEquals(2, ((Number) JsonPath.read(body, "$.data.status")).intValue());
            } else {
                assertEquals(201, code, body);
                assertEquals("该时段已被占用", JsonPath.read(body, "$.message"), body);
                rejected++;
            }
        }
        assertEquals(1, accepted, "同一会议室同一时段只能有一个并发预约成功");
        assertEquals(1, rejected, "另一路必须被命名 201 拒绝");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE room_id = ? AND is_deleted = 0",
                Integer.class, roomId));

        // 另一路事务持有会议室行 FOR UPDATE 时，预约请求先阻塞在 SELECT ... FOR UPDATE，释放后成功。
        TransactionTemplate holderTx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = pool.submit(() -> holderTx.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject(
                        "SELECT id FROM meeting_room WHERE id = ? FOR UPDATE", Long.class, roomId);
                locked.countDown();
                ConcurrencyContractSupport.await(proceed);
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS), "会议室行锁未持有");

            LocalDateTime lockStart = LocalDate.now().plusDays(1).atTime(14, 0);
            AtomicReference<String> response = new AtomicReference<>();
            Future<?> actor = pool.submit(() -> {
                try {
                    response.set(mockMvc.perform(post("/admin/schedule/my/bookings")
                                    .header("token", token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(bookingBody(roomId, "PGSC锁证明", lockStart,
                                            lockStart.plusHours(1), "pgsc-lock-proof")))
                            .andExpect(status().isOk())
                            .andReturn().getResponse().getContentAsString());
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });

            awaitBlockedOnMeetingRoomForUpdate();
            proceed.countDown();
            holder.get(10, TimeUnit.SECONDS);
            actor.get(20, TimeUnit.SECONDS);
            int code = JsonPath.read(response.get(), "$.code");
            assertEquals(200, code, response.get());
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM meeting_room_booking WHERE room_id = ? "
                            + "AND idempotency_key = 'pgsc-lock-proof' AND is_deleted = 0",
                    Integer.class, roomId));

            // 时间轴、会议室下拉批量 hasBookings 与后台台账/详情 SQL 在 PG 上同样可用。
            String tomorrow = LocalDate.now().plusDays(1).toString();
            mockMvc.perform(get("/admin/schedule/my/rooms").header("token", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[?(@.id==" + roomId + ")].hasBookings",
                            org.hamcrest.Matchers.hasItem(true)));
            String timeline = mockMvc.perform(get("/admin/schedule/my/timeline")
                            .param("date", tomorrow)
                            .header("token", token(OUTSIDER, "pgsc_outsider")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andReturn().getResponse().getContentAsString();
            List<Map<String, Object>> roomLines = JsonPath.read(timeline, "$.data.rooms");
            Map<String, Object> roomLine = roomLines.stream()
                    .filter(entry -> ((Number) entry.get("roomId")).longValue() == roomId)
                    .findFirst().orElseThrow();
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> slots = (List<Map<String, Object>>) roomLine.get("slots");
            Map<String, Object> slot = slots.stream()
                    .filter(entry -> (tomorrow + "T10:00:00").equals(entry.get("startTime")))
                    .findFirst().orElseThrow();
            assertEquals("已占用", slot.get("subject"));
            assertEquals(Boolean.FALSE, slot.get("mine"));

            long ledgerBookingId = jdbcTemplate.queryForObject(
                    "SELECT id FROM meeting_room_booking WHERE room_id = ? "
                            + "AND idempotency_key = 'pgsc-lock-proof'",
                    Long.class, roomId);
            String admin = token(1L, "admin");
            mockMvc.perform(get("/admin/schedule/bookings/1/50")
                            .param("roomId", String.valueOf(roomId))
                            .header("token", admin))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.records[?(@.id==" + ledgerBookingId + ")]")
                            .isNotEmpty());
            mockMvc.perform(get("/admin/schedule/bookings/get/" + ledgerBookingId)
                            .header("token", admin))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.id").value((int) ledgerBookingId))
                    .andExpect(jsonPath("$.data.roomName").value("PGSC会议室"));
        } finally {
            proceed.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void demoScheduleIntervalMapperRunsOnPostgres() {
        assertEquals(1, demoScheduleRepository.insertEventTodayMorning(
                "PGSC演示今日", ORGANIZER, 0, 1, 1));
        Long eventId = demoScheduleRepository.findLatestEventId(ORGANIZER, "PGSC演示今日");
        assertNotNull(eventId);
        assertEquals(LocalDate.now().atTime(10, 0), eventStart(eventId));
        assertEquals(LocalDate.now().atTime(11, 0), eventEnd(eventId));

        assertEquals(1, demoScheduleRepository.updateEventToTomorrowAfternoon(eventId, 0, 1, 1));
        LocalDate tomorrow = LocalDate.now().plusDays(1);
        assertEquals(tomorrow.atTime(14, 0), eventStart(eventId));
        assertEquals(tomorrow.atTime(15, 0), eventEnd(eventId));
    }

    private void awaitBlockedOnMeetingRoomForUpdate() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM pg_stat_activity "
                            + "WHERE datname = current_database() AND pid <> pg_backend_pid() "
                            + "AND wait_event_type = 'Lock' "
                            + "AND lower(query) LIKE '%meeting_room%' "
                            + "AND lower(query) LIKE '%for update%'",
                    Integer.class);
            if (blocked != null && blocked > 0) {
                return;
            }
            Thread.yield();
        }
        throw new AssertionError("预约请求未阻塞在 meeting_room 的 SELECT ... FOR UPDATE 上");
    }

    private void insertUser(long id, String username, String name) {
        jdbcTemplate.update("INSERT INTO sys_user (id, username, password, name, dept_id, status, "
                + "is_deleted) VALUES (?, ?, '', ?, ?, 1, 0)", id, username, name, DEPT);
    }

    private String token(long userId, String username) {
        return PostgresTestFixtures.token(authTokens, userId, username);
    }

    private long eventIdOf(String title) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM schedule_event WHERE title = ? AND is_deleted = 0",
                Long.class, title);
    }

    private int attendeeResponse(long eventId, long userId) {
        Integer value = jdbcTemplate.queryForObject(
                "SELECT response_status FROM schedule_event_attendee WHERE event_id = ? AND user_id = ?",
                Integer.class, eventId, userId);
        return value == null ? -999 : value;
    }

    private int eventStatus(long eventId) {
        Integer value = jdbcTemplate.queryForObject(
                "SELECT status FROM schedule_event WHERE id = ?", Integer.class, eventId);
        return value == null ? -999 : value;
    }

    private LocalDateTime eventStart(long eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT start_time FROM schedule_event WHERE id = ?", LocalDateTime.class, eventId);
    }

    private LocalDateTime eventEnd(long eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT end_time FROM schedule_event WHERE id = ?", LocalDateTime.class, eventId);
    }

    private static long longValue(MvcResult result, String path) throws Exception {
        return PostgresTestFixtures.longValue(result, path);
    }

    private static String bookingBody(long roomId, String subject, LocalDateTime start,
                                      LocalDateTime end, String key) {
        return "{\"roomId\":" + roomId + ",\"subject\":\"" + subject + "\","
                + "\"startTime\":\"" + start + "\",\"endTime\":\"" + end + "\","
                + "\"idempotencyKey\":\"" + key + "\"}";
    }

    private static String day(int offsetFromToday) {
        return LocalDate.now().plusDays(offsetFromToday).toString();
    }

    private void resetFixtures() {
        jdbcTemplate.update("DELETE FROM meeting_room_booking WHERE subject LIKE 'PGSC%' "
                + "OR room_id IN (SELECT id FROM meeting_room WHERE name LIKE 'PGSC%')");
        jdbcTemplate.update("DELETE FROM schedule_event_attendee WHERE event_id IN "
                + "(SELECT id FROM schedule_event WHERE title LIKE 'PGSC%')");
        jdbcTemplate.update("DELETE FROM schedule_event WHERE title LIKE 'PGSC%'");
        jdbcTemplate.update("DELETE FROM meeting_room WHERE name LIKE 'PGSC%'");
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'pgsc_%'");
        jdbcTemplate.update("DELETE FROM sys_dept WHERE id = ?", DEPT);
    }
}
