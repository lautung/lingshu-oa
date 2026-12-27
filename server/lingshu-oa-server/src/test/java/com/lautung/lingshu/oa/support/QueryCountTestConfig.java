package com.lautung.lingshu.oa.support;

import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.sql.Connection;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SQL 语句准备次数计数插件（#492）：三份考勤合同测试共用，断言查询/写入语句数
 * 不随人数线性增长。以 {@code @Import} 挂到测试上下文。
 */
@TestConfiguration(proxyBeanMethods = false)
public class QueryCountTestConfig {

    @Bean
    QueryCounter queryCounter() {
        return new QueryCounter();
    }

    @Intercepts(@Signature(
            type = StatementHandler.class,
            method = "prepare",
            args = {Connection.class, Integer.class}))
    public static class QueryCounter implements Interceptor {

        private final AtomicInteger count = new AtomicInteger();

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            count.incrementAndGet();
            return invocation.proceed();
        }

        public void reset() {
            count.set(0);
        }

        public int count() {
            return count.get();
        }
    }
}
