package com.lautung.lingshu.oa.kb.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * kb 域 Mapper 注册：扫描范围随模块走，只扫本域。
 *
 * <p>子域（{@code kb.version}，#640 T08）的 Mapper 落在 {@code kb.version.mapper}，与 {@code kb.mapper}
 * 分开登记（同 {@code ProcessMapperConfiguration} 多段扫描的形状）；后续 {@code kb.search}/{@code kb.ai}/
 * {@code kb.qa} 子域各自追加一段。XML 位置模式只匹配一层模块目录，子域 Mapper 只走 BaseMapper +
 * Repository Wrapper，不放 XML。
 */
@Configuration
@MapperScan(basePackages = "com.lautung.lingshu.oa.kb.mapper", markerInterface = BaseMapper.class)
@MapperScan(basePackages = "com.lautung.lingshu.oa.kb.version.mapper", markerInterface = BaseMapper.class)
@MapperScan(basePackages = "com.lautung.lingshu.oa.kb.search.mapper")
public class KbMapperConfiguration {
}
