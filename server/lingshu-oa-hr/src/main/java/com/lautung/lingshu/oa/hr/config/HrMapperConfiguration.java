package com.lautung.lingshu.oa.hr.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * hr 域的 Mapper 注册：扫描范围随模块走（与 auth/attendance 同一约定），只扫本域。
 */
@Configuration
@MapperScan(basePackages = "com.lautung.lingshu.oa.hr.mapper", markerInterface = BaseMapper.class)
public class HrMapperConfiguration {
}
