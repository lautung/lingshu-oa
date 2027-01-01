package com.lautung.lingshu.oa.support;

import org.springframework.test.context.DynamicPropertyRegistry;

import java.sql.SQLException;

/**
 * db:integration 的 Spring 测试基座（#639 T02 / #646 canonical PG）：把当前测试类接到共享
 * Testcontainers PostgreSQL 单例上的独立空库，并由 Spring Boot 在上下文启动时应用 PostgreSQL
 * Flyway 基线（{@code classpath:db/migration}，演示路径追加 {@code classpath:db/demo-migration}）。
 *
 * <p>每个测试类声明自己的 {@code @DynamicPropertySource} 并调用 {@link #registerDatabase}，
 * 拿到独立空库 —— 不同类注册的动态属性方法不同，Spring 上下文缓存自然不会把两个类的库串在一起。
 */
public final class PostgresDbIntegrationSupport {

    public static final String MIGRATION_LOCATION = "classpath:db/migration";
    public static final String DEMO_MIGRATION_LOCATION = "classpath:db/demo-migration";

    /** 与 ADR 0031 同源：会话时区钉成 +08:00（dev/prod 的 connection-init-sql 也相同）。 */
    public static final String SESSION_TIME_ZONE_SQL = "SET TIME ZONE 'Asia/Shanghai'";

    private PostgresDbIntegrationSupport() {
    }

    /** 新建独立空库并注册 PG 数据源 + PG Flyway 基线位置（默认仅 V1 基线）。 */
    public static void registerDatabase(DynamicPropertyRegistry registry, String databasePrefix) {
        registerDatabase(registry, databasePrefix, MIGRATION_LOCATION);
    }

    /** 新建独立空库并注册 PG 数据源 + 指定 Flyway locations（如含演示迁移）。 */
    public static void registerDatabase(DynamicPropertyRegistry registry, String databasePrefix,
                                        String... flywayLocations) {
        String database;
        try {
            database = PostgresTestDatabase.createEmptyDatabase(databasePrefix);
        } catch (SQLException e) {
            throw new IllegalStateException("创建 PostgreSQL 测试空库失败: " + databasePrefix, e);
        }
        register(registry, database, flywayLocations);
    }

    private static void register(DynamicPropertyRegistry registry, String database,
                                 String... flywayLocations) {
        String jdbcUrl = PostgresTestDatabase.jdbcUrl(database);
        registry.add("spring.datasource.url", () -> jdbcUrl);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", () -> PostgresTestDatabase.USER);
        registry.add("spring.datasource.password", () -> PostgresTestDatabase.PASSWORD);
        registry.add("spring.datasource.hikari.connection-init-sql", () -> SESSION_TIME_ZONE_SQL);
        // 共享容器 max_connections=500，而每类独立 Spring 上下文各自持一个连接池；
        // 多个 Postgres*DbIntegration 类缓存在同一 JVM 时，application-dev.yml 的默认 25
        // 会让多上下文迅速堆高连接数。测试池压到 8：并发用例最多 6 路仍有富余。
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "8");
        registry.add("spring.flyway.locations",
                () -> flywayLocations.length == 0 ? MIGRATION_LOCATION : String.join(",", flywayLocations));
    }
}
