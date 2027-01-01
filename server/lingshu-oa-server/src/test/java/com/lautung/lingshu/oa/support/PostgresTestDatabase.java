package com.lautung.lingshu.oa.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import org.flywaydb.core.Flyway;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 真实 PostgreSQL 测试容器（#639）：pgvector + pg_trgm + pg_stat_statements。
 *
 * <p>进程级单例：同 JVM 内多个测试类（db:verify 与后续 T02–T07 的 db:integration）复用同一个
 * 已启动容器，每个测试通过 {@link #createEmptyDatabase(String)} 建独立空库隔离状态。
 * 容器镜像锁定为带 pgvector 的 tag@sha256；命令参数预加载 pg_stat_statements 并钉死
 * Asia/Shanghai 会话时区（与 ADR 0031 同源）。
 */
public final class PostgresTestDatabase {

    public static final String IMAGE =
            "pgvector/pgvector:0.8.1-pg16@sha256:33198da2828a14c30348d2ccb4750833d5ed9a44c88d840a0e523d7417120337";
    public static final String USER = "lingshu";
    public static final String PASSWORD = "lingshu";
    public static final String DEFAULT_DATABASE = "lingshu_oa";
    private static final int POSTGRESQL_PORT = 5432;

    private static PostgreSQLContainer container;

    private PostgresTestDatabase() {
    }

    /** 懒启动并返回共享容器；首次调用会等待数据库就绪。 */
    public static synchronized PostgreSQLContainer container() {
        if (container == null) {
            PostgreSQLContainer started = new PostgreSQLContainer(
                            DockerImageName.parse(IMAGE).asCompatibleSubstituteFor("postgres"))
                    .withDatabaseName(DEFAULT_DATABASE)
                    .withUsername(USER)
                    .withPassword(PASSWORD)
                    .withEnv("TZ", "Asia/Shanghai")
                    .withEnv("PGTZ", "Asia/Shanghai")
                    .withCommand("postgres",
                            "-c", "shared_preload_libraries=pg_stat_statements",
                            "-c", "max_connections=500",
                            "-c", "timezone=Asia/Shanghai",
                            "-c", "log_timezone=Asia/Shanghai");
            started.start();
            container = started;
        }
        return container;
    }

    public static String jdbcUrl(String database) {
        PostgreSQLContainer running = container();
        return "jdbc:postgresql://" + running.getHost() + ":"
                + running.getMappedPort(POSTGRESQL_PORT) + "/" + database;
    }

    public static Connection connect(String database) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(database), USER, PASSWORD);
    }

    /** 在共享容器上创建并返回一个全新空库名（不含连字符/大写，便于直接拼 SQL）。 */
    public static String createEmptyDatabase(String prefix) throws SQLException {
        String database = prefix + "_" + Long.toString(System.nanoTime(), 36);
        try (Connection admin = connect("postgres"); Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE \"" + database + "\"");
        }
        return database;
    }

    /** 构建指向指定空库的 Flyway（locations 显式传入，避免误扫 H2 测试历史迁移目录）。 */
    public static Flyway flyway(String database, String... locations) {
        return Flyway.configure()
                .dataSource(jdbcUrl(database), USER, PASSWORD)
                .locations(locations)
                .load();
    }
}
