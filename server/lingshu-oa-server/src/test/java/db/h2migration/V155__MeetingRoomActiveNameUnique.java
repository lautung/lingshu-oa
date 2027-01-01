package db.h2migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * 会议室存活名称唯一（#510，中 60）：新增生成列 {@code active_name}（存活行取 name，
 * 软删行为 NULL）并建唯一索引 {@code uk_meeting_room_active_name}，让并发创建/改名由
 * 数据库唯一约束兜底，同时允许历史软删行保留原名、同名会议室可重新创建。
 *
 * <p>软删切换 {@code is_deleted = 1} 时生成列自动变 NULL，名称随之释放；不用把已删行改名。
 * H2 与 MySQL 8.4 均支持生成列与唯一索引。
 *
 * <p>建索引前先查存活行重名（#505）：若存量有同名活跃会议室，在落任何 DDL 前抛出带重复
 * 名称与数量的 {@link IllegalStateException} 并提示先人工去重，避免半应用与难懂的索引报错。
 */
public class V155__MeetingRoomActiveNameUnique extends BaseJavaMigration {

    private static final String TABLE = "meeting_room";
    private static final String COLUMN = "active_name";
    private static final String INDEX = "uk_meeting_room_active_name";

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (MigrationSchemaSupport.hasIndex(connection, TABLE, INDEX)) {
            return;
        }
        requireUniqueActiveNames(connection);
        if (!MigrationSchemaSupport.hasColumn(connection, TABLE, COLUMN)) {
            MigrationSchemaSupport.execute(connection, "ALTER TABLE " + TABLE + " ADD COLUMN " + COLUMN
                    + " VARCHAR(60) GENERATED ALWAYS AS "
                    + "(CASE WHEN is_deleted = 0 THEN name ELSE NULL END)");
        }
        MigrationSchemaSupport.execute(connection,
                "CREATE UNIQUE INDEX " + INDEX + " ON " + TABLE + " (" + COLUMN + ")");
    }

    private void requireUniqueActiveNames(Connection connection) throws SQLException {
        List<String> duplicates = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT name, COUNT(*) FROM " + TABLE + " WHERE is_deleted = 0 "
                        + "GROUP BY name HAVING COUNT(*) > 1 ORDER BY name");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                duplicates.add(rs.getString(1) + "×" + rs.getLong(2));
            }
        }
        if (!duplicates.isEmpty()) {
            throw new IllegalStateException("无法创建唯一索引 " + INDEX + "：存活会议室存在重名 "
                    + String.join("、", duplicates) + "，请先人工去重后再执行迁移");
        }
    }
}
