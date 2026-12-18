package com.lautung.lingshu.oa.demo.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * demo 域的 Mapper 注册（#457，ADR 0086）：只扫 {@code com.lautung.lingshu.oa.demo.mapper}，
 * 不与其他域重叠。
 *
 * <p>不限定 {@code markerInterface}：demo 的四个 Mapper 是普通只读/写接口，不继承
 * {@code BaseMapper}（没有对应实体）。
 */
@Configuration
@MapperScan(basePackages = "com.lautung.lingshu.oa.demo.mapper")
public class DemoMapperConfiguration {
}
