package com.lautung.lingshu.oa.kb.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * kb 域 Mapper 注册：扫描范围随模块走，只扫本域。
 */
@Configuration
@MapperScan(basePackages = "com.lautung.lingshu.oa.kb.mapper", markerInterface = BaseMapper.class)
public class KbMapperConfiguration {
}
