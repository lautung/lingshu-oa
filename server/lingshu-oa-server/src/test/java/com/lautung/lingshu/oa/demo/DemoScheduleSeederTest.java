package com.lautung.lingshu.oa.demo;

import com.lautung.lingshu.oa.demo.mapper.DemoScheduleMapper;
import com.lautung.lingshu.oa.demo.repository.DemoScheduleRepository;
import com.lautung.lingshu.oa.model.schedule.MeetingBookingStatus;
import com.lautung.lingshu.oa.model.schedule.MeetingRoom;
import com.lautung.lingshu.oa.schedule.mapper.MeetingRoomMapper;
import com.lautung.lingshu.oa.schedule.repository.MeetingRoomRepository;
import com.lautung.lingshu.oa.schedule.service.MeetingBookingService;
import com.lautung.lingshu.oa.vo.schedule.MeetingBookingSaveRequest;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DemoScheduleSeeder} 与 {@link DemoScheduleMapper} 合同（#485）：
 * 预约种子仅更新匹配状态的存活行，绝不覆盖已生效/终态预约，并在事务内先锁会议室行。
 */
class DemoScheduleSeederTest {

    private static final String FREE_ROOM = "301 小会议室";
    private static final String PENDING_ROOM = "302 大会议室";
    private static final String ACTIVE_SUBJECT = "演示：明日设备联调";
    private static final String PENDING_SUBJECT = "演示：明日方案沟通（待审批）";

    @Test
    void seedPendingBookingUpdatesSubmittedRowWithActiveProcess() throws SQLException {
        String url = migrate("pending_updatable");
        LocalDateTime staleStart = LocalDate.now().minusDays(2).atTime(10, 0);
        LocalDateTime staleEnd = staleStart.plusHours(1);
        LocalDateTime expectedStart = LocalDate.now().plusDays(1).atTime(17, 0);
        LocalDateTime expectedEnd = expectedStart.plusHours(1);

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            long room302 = roomId(statement, PENDING_ROOM);
            long alice = userId(statement, "alice");
            long deptId = deptId(statement, alice);
            long bookingId = insertBooking(connection, room302, alice, deptId, PENDING_SUBJECT,
                    MeetingBookingStatus.SUBMITTED.code(), staleStart, staleEnd, 0);
            insertActiveBookingProcess(connection, alice, bookingId);

            MeetingBookingService bookingService = mock(MeetingBookingService.class);
            seed(url, bookingService);

            verify(bookingService, never()).create(anyLong(), any(MeetingBookingSaveRequest.class));
            assertEquals(expectedStart, startTimeOf(statement, bookingId));
            assertEquals(expectedEnd, endTimeOf(statement, bookingId));
            assertEquals(MeetingBookingStatus.SUBMITTED.code(), statusOf(statement, bookingId));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {2, -1, -2, -3})
    void seedPendingBookingNeverOverwritesApprovedOrTerminalBookings(int nonPendingStatus)
            throws SQLException {
        String url = migrate("pending_protected_" + Math.abs(nonPendingStatus) + "_"
                + (nonPendingStatus >= 0 ? "pos" : "neg"));
        LocalDateTime originalStart = LocalDate.now().minusDays(3).atTime(9, 0);
        LocalDateTime originalEnd = originalStart.plusHours(1);

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            long room302 = roomId(statement, PENDING_ROOM);
            long alice = userId(statement, "alice");
            long deptId = deptId(statement, alice);
            long bookingId = insertBooking(connection, room302, alice, deptId, PENDING_SUBJECT,
                    nonPendingStatus, originalStart, originalEnd, 0);

            MeetingBookingService bookingService = mock(MeetingBookingService.class);
            seed(url, bookingService);

            verify(bookingService, never()).create(anyLong(), any(MeetingBookingSaveRequest.class));
            assertEquals(originalStart, startTimeOf(statement, bookingId));
            assertEquals(originalEnd, endTimeOf(statement, bookingId));
            assertEquals(nonPendingStatus, statusOf(statement, bookingId));
            assertEquals(1, countBookings(statement, room302, PENDING_SUBJECT));
        }
    }

    @Test
    void upsertBookingReanchorsActiveBookingAndLeavesTerminalStatesUntouched() throws SQLException {
        String url = migrate("active_reanchor_and_terminal");
        LocalDateTime staleStart = LocalDate.now().minusDays(2).atTime(11, 0);
        LocalDateTime staleEnd = staleStart.plusHours(1);
        LocalDateTime expectedActiveStart = LocalDate.now().plusDays(1).atTime(16, 0);

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            long room301 = roomId(statement, FREE_ROOM);
            long alice = userId(statement, "alice");
            long deptId = deptId(statement, alice);
            long activeId = insertBooking(connection, room301, alice, deptId, ACTIVE_SUBJECT,
                    MeetingBookingStatus.ACTIVE.code(), staleStart, staleEnd, 0);

            MeetingBookingService bookingService = mock(MeetingBookingService.class);
            seed(url, bookingService);

            assertEquals(expectedActiveStart, startTimeOf(statement, activeId));
            assertEquals(MeetingBookingStatus.ACTIVE.code(), statusOf(statement, activeId));

            // 模拟演示里取消或改为终态：再次启动种子不得覆盖原时段，也不得新建重复行。
            LocalDateTime canceledStart = LocalDate.now().minusDays(4).atTime(14, 0);
            LocalDateTime canceledEnd = canceledStart.plusHours(1);
            updateBookingState(connection, activeId, MeetingBookingStatus.CANCELED.code(),
                    canceledStart, canceledEnd);

            seed(url, bookingService);

            assertEquals(canceledStart, startTimeOf(statement, activeId));
            assertEquals(canceledEnd, endTimeOf(statement, activeId));
            assertEquals(MeetingBookingStatus.CANCELED.code(), statusOf(statement, activeId));
            assertEquals(1, countBookings(statement, room301, ACTIVE_SUBJECT));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, -1, -2, -3})
    void upsertBookingNeverOverwritesNonActiveStatuses(int nonActiveStatus) throws SQLException {
        String url = migrate("active_skip_" + Math.abs(nonActiveStatus) + "_"
                + (nonActiveStatus >= 0 ? "pos" : "neg"));
        LocalDateTime originalStart = LocalDate.now().minusDays(3).atTime(15, 0);
        LocalDateTime originalEnd = originalStart.plusHours(1);

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            long room301 = roomId(statement, FREE_ROOM);
            long alice = userId(statement, "alice");
            long deptId = deptId(statement, alice);
            long bookingId = insertBooking(connection, room301, alice, deptId, ACTIVE_SUBJECT,
                    nonActiveStatus, originalStart, originalEnd, 0);

            MeetingBookingService bookingService = mock(MeetingBookingService.class);
            seed(url, bookingService);

            assertEquals(originalStart, startTimeOf(statement, bookingId));
            assertEquals(originalEnd, endTimeOf(statement, bookingId));
            assertEquals(nonActiveStatus, statusOf(statement, bookingId));
            assertEquals(1, countBookings(statement, room301, ACTIVE_SUBJECT));
        }
    }

    @Test
    void mapperUpdatesRequireExpectedStatusAndLiveness() throws SQLException {
        String url = migrate("mapper_status_guard");
        LocalDateTime originalStart = LocalDate.now().minusDays(2).atTime(10, 0);
        LocalDateTime newStart = LocalDate.now().plusDays(1).atTime(17, 0);

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            long room301 = roomId(statement, FREE_ROOM);
            long room302 = roomId(statement, PENDING_ROOM);
            long alice = userId(statement, "alice");
            long deptId = deptId(statement, alice);

            long approvedId = insertBooking(connection, room302, alice, deptId, PENDING_SUBJECT,
                    MeetingBookingStatus.ACTIVE.code(), originalStart, originalStart.plusHours(1), 0);
            long deletedPendingId = insertBooking(connection, room302, alice, deptId, PENDING_SUBJECT,
                    MeetingBookingStatus.SUBMITTED.code(), originalStart, originalStart.plusHours(1), 1);
            long canceledActiveId = insertBooking(connection, room301, alice, deptId, ACTIVE_SUBJECT,
                    MeetingBookingStatus.CANCELED.code(), originalStart, originalStart.plusHours(1), 0);

            DemoContext context = openContext(url);
            DemoScheduleMapper mapper = context.scheduleMapper();

            assertEquals(0, mapper.updatePendingBookingTimes(
                    approvedId, newStart, newStart.plusHours(1), newStart,
                    MeetingBookingStatus.SUBMITTED.code()));
            assertEquals(0, mapper.updatePendingBookingTimes(
                    deletedPendingId, newStart, newStart.plusHours(1), newStart,
                    MeetingBookingStatus.SUBMITTED.code()));
            assertEquals(0, mapper.updateTomorrowActiveBooking(
                    room301, ACTIVE_SUBJECT, newStart, newStart.plusHours(1),
                    MeetingBookingStatus.ACTIVE.code()));
            assertEquals(MeetingBookingStatus.CANCELED.code(), statusOf(statement, canceledActiveId));
        }
    }

    @Test
    void acquiresMeetingRoomRowLockInsideTransactionBeforeMutatingBookings() {
        DemoScheduleRepository scheduleRepository = mock(DemoScheduleRepository.class);
        MeetingBookingService bookingService = mock(MeetingBookingService.class);
        MeetingRoomRepository meetingRoomRepository = mock(MeetingRoomRepository.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);

        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(scheduleRepository.findUserIdByUsername("alice")).thenReturn(Optional.of(10L));
        when(scheduleRepository.findUserIdByUsername("bob")).thenReturn(Optional.of(11L));
        when(scheduleRepository.findUserIdByUsername("carol")).thenReturn(Optional.of(12L));
        when(scheduleRepository.findEventIds(anyLong(), anyString())).thenReturn(List.of(1L));
        when(scheduleRepository.countAttendee(anyLong(), anyLong())).thenReturn(1);
        when(scheduleRepository.findRoomIdByName(FREE_ROOM)).thenReturn(Optional.of(301L));
        when(scheduleRepository.findEnabledRoomIdByName(PENDING_ROOM)).thenReturn(Optional.of(302L));
        when(scheduleRepository.findDeptIdByUserId(10L)).thenReturn(Optional.of(100L));
        when(meetingRoomRepository.findForUpdate(301L)).thenReturn(Optional.of(room(301L)));
        when(meetingRoomRepository.findForUpdate(302L)).thenReturn(Optional.of(room(302L)));
        when(scheduleRepository.countBookingsByRoomAndSubject(301L, ACTIVE_SUBJECT)).thenReturn(0);
        when(scheduleRepository.findLatestPendingBookingId(
                302L, PENDING_SUBJECT, MeetingBookingStatus.SUBMITTED.code()))
                .thenReturn(Optional.empty());
        when(scheduleRepository.countBookingsByRoomAndSubject(302L, PENDING_SUBJECT)).thenReturn(0);

        DemoScheduleSeeder seeder = new DemoScheduleSeeder(
                scheduleRepository, bookingService, meetingRoomRepository, txManager);
        seeder.seed();

        InOrder order = inOrder(txManager, meetingRoomRepository, scheduleRepository, bookingService);
        LocalDateTime activeStart = LocalDate.now().plusDays(1).atTime(16, 0);
        // 免审房 301：事务内先锁会议室行，再判重与插入。
        order.verify(txManager).getTransaction(any());
        order.verify(meetingRoomRepository).findForUpdate(301L);
        order.verify(scheduleRepository).countBookingsByRoomAndSubject(301L, ACTIVE_SUBJECT);
        order.verify(scheduleRepository).insertTomorrowActiveBooking(
                301L, 10L, 100L, ACTIVE_SUBJECT, activeStart, activeStart.plusHours(1),
                MeetingBookingStatus.ACTIVE.code());
        order.verify(txManager).commit(any(TransactionStatus.class));

        // 待审批房 302：事务内先锁会议室行再查待审与判重，释放锁后再走 bookingService.create（REQUIRES_NEW）。
        order.verify(txManager).getTransaction(any());
        order.verify(meetingRoomRepository).findForUpdate(302L);
        order.verify(scheduleRepository).findLatestPendingBookingId(
                302L, PENDING_SUBJECT, MeetingBookingStatus.SUBMITTED.code());
        order.verify(scheduleRepository).countBookingsByRoomAndSubject(302L, PENDING_SUBJECT);
        order.verify(txManager).commit(any(TransactionStatus.class));
        order.verify(bookingService).create(eq(10L), any(MeetingBookingSaveRequest.class));
    }

    @Test
    void skipsBookingUpdatesAndCreationWhenRoomLockReturnsEmpty() {
        DemoScheduleRepository scheduleRepository = mock(DemoScheduleRepository.class);
        MeetingBookingService bookingService = mock(MeetingBookingService.class);
        MeetingRoomRepository meetingRoomRepository = mock(MeetingRoomRepository.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);

        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(scheduleRepository.findUserIdByUsername("alice")).thenReturn(Optional.of(10L));
        when(scheduleRepository.findUserIdByUsername("bob")).thenReturn(Optional.of(11L));
        when(scheduleRepository.findUserIdByUsername("carol")).thenReturn(Optional.of(12L));
        when(scheduleRepository.findEventIds(anyLong(), anyString())).thenReturn(List.of(1L));
        when(scheduleRepository.countAttendee(anyLong(), anyLong())).thenReturn(1);
        when(scheduleRepository.findRoomIdByName(FREE_ROOM)).thenReturn(Optional.of(301L));
        when(scheduleRepository.findEnabledRoomIdByName(PENDING_ROOM)).thenReturn(Optional.of(302L));
        when(scheduleRepository.findDeptIdByUserId(10L)).thenReturn(Optional.of(100L));
        when(meetingRoomRepository.findForUpdate(anyLong())).thenReturn(Optional.empty());

        DemoScheduleSeeder seeder = new DemoScheduleSeeder(
                scheduleRepository, bookingService, meetingRoomRepository, txManager);
        seeder.seed();

        verify(scheduleRepository, never()).updateTomorrowActiveBooking(
                anyLong(), anyString(), any(), any(), anyInt());
        verify(scheduleRepository, never()).insertTomorrowActiveBooking(
                anyLong(), anyLong(), anyLong(), anyString(), any(), any(), anyInt());
        verify(scheduleRepository, never()).updatePendingBookingTimes(
                anyLong(), any(), any(), any(), anyInt());
        verify(bookingService, never()).create(anyLong(), any(MeetingBookingSaveRequest.class));
    }

    private static MeetingRoom room(Long id) {
        MeetingRoom room = new MeetingRoom();
        room.setId(id);
        room.setStatus(1);
        return room;
    }

    private static void seed(String url, MeetingBookingService bookingService) {
        DemoContext context = openContext(url);
        DemoScheduleSeeder seeder = new DemoScheduleSeeder(
                new DemoScheduleRepository(context.scheduleMapper()),
                bookingService,
                context.roomRepository(),
                context.transactionManager());
        seeder.seed();
    }

    private static DemoContext openContext(String url) {
        DataSource dataSource = new DriverManagerDataSource(url, "sa", "");
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);

        Configuration configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        parseMapper(configuration, "com/lautung/lingshu/oa/demo/mapper/xml/DemoScheduleMapper.xml");
        parseMapper(configuration, "com/lautung/lingshu/oa/schedule/mapper/xml/MeetingRoomMapper.xml");
        configuration.setEnvironment(new Environment(
                "demo-schedule-seeder-test",
                new SpringManagedTransactionFactory(),
                dataSource));

        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        SqlSessionTemplate sessionTemplate = new SqlSessionTemplate(factory);
        DemoScheduleMapper scheduleMapper = sessionTemplate.getMapper(DemoScheduleMapper.class);
        MeetingRoomMapper roomMapper = sessionTemplate.getMapper(MeetingRoomMapper.class);
        MeetingRoomRepository roomRepository = new MeetingRoomRepository();
        ReflectionTestUtils.setField(roomRepository, "baseMapper", roomMapper);

        return new DemoContext(scheduleMapper, roomRepository, transactionManager);
    }

    private static void parseMapper(Configuration configuration, String resource) {
        try (InputStream input = DemoScheduleSeederTest.class.getClassLoader()
                .getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("Missing mapper XML: " + resource);
            }
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments())
                    .parse();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String migrate(String suffix) {
        String url = "jdbc:h2:mem:lingshu_oa_demo_schedule_seeder_" + suffix + ";DB_CLOSE_DELAY=-1;"
                + "DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;"
                + "INIT=CREATE DOMAIN IF NOT EXISTS DATETIME AS TIMESTAMP";
        Flyway.configure()
                .dataSource(url, "sa", "")
                .locations("classpath:db/h2migration", "classpath:db/h2demomigration")
                .load()
                .migrate();
        return url;
    }

    private static long roomId(Statement statement, String name) throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "SELECT id FROM meeting_room WHERE name = '" + name + "' AND is_deleted = 0")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static long userId(Statement statement, String username) throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "SELECT id FROM sys_user WHERE username = '" + username + "' AND is_deleted = 0")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static long deptId(Statement statement, long userId) throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "SELECT dept_id FROM sys_user WHERE id = " + userId)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static long insertBooking(Connection connection, long roomId, long applicantUserId,
                                      long deptId, String subject, int status,
                                      LocalDateTime startTime, LocalDateTime endTime,
                                      int isDeleted) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO meeting_room_booking (room_id, event_id, applicant_user_id, dept_id, "
                        + "subject, start_time, end_time, status, submit_time, finish_time, "
                        + "create_time, update_time, is_deleted) "
                        + "VALUES (?, NULL, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, NULL, "
                        + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, roomId);
            ps.setLong(2, applicantUserId);
            ps.setLong(3, deptId);
            ps.setString(4, subject);
            ps.setTimestamp(5, Timestamp.valueOf(startTime));
            ps.setTimestamp(6, Timestamp.valueOf(endTime));
            ps.setInt(7, status);
            ps.setInt(8, isDeleted);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private static void insertActiveBookingProcess(Connection connection, long userId, long bookingId)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO oa_process (process_code, user_id, process_template_id, process_type_id, "
                        + "title, business_type, business_id, status, create_time, update_time, is_deleted) "
                        + "SELECT 'PROC-DEMO-' || ?, ?, t.id, t.process_type_id, '演示预约', "
                        + "'schedule.room_booking', ?, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0 "
                        + "FROM oa_process_template t WHERE t.process_definition_key = 'scheduleBooking' "
                        + "AND t.is_deleted = 0")) {
            ps.setLong(1, bookingId);
            ps.setLong(2, userId);
            ps.setLong(3, bookingId);
            ps.executeUpdate();
        }
    }

    private static void updateBookingState(Connection connection, long bookingId, int status,
                                           LocalDateTime startTime, LocalDateTime endTime)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE meeting_room_booking SET status = ?, start_time = ?, end_time = ? "
                        + "WHERE id = ?")) {
            ps.setInt(1, status);
            ps.setTimestamp(2, Timestamp.valueOf(startTime));
            ps.setTimestamp(3, Timestamp.valueOf(endTime));
            ps.setLong(4, bookingId);
            ps.executeUpdate();
        }
    }

    private static LocalDateTime startTimeOf(Statement statement, long bookingId) throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "SELECT start_time FROM meeting_room_booking WHERE id = " + bookingId)) {
            rs.next();
            return rs.getTimestamp(1).toLocalDateTime();
        }
    }

    private static LocalDateTime endTimeOf(Statement statement, long bookingId) throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "SELECT end_time FROM meeting_room_booking WHERE id = " + bookingId)) {
            rs.next();
            return rs.getTimestamp(1).toLocalDateTime();
        }
    }

    private static int statusOf(Statement statement, long bookingId) throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "SELECT status FROM meeting_room_booking WHERE id = " + bookingId)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static int countBookings(Statement statement, long roomId, String subject) throws SQLException {
        try (ResultSet rs = statement.executeQuery(
                "SELECT COUNT(*) FROM meeting_room_booking WHERE room_id = " + roomId
                        + " AND subject = '" + subject + "' AND is_deleted = 0")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private record DemoContext(
            DemoScheduleMapper scheduleMapper,
            MeetingRoomRepository roomRepository,
            DataSourceTransactionManager transactionManager) {
    }
}
