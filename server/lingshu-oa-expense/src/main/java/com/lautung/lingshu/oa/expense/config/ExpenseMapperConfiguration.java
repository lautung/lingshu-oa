package com.lautung.lingshu.oa.expense.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * expense 域的 Mapper 注册：扫描范围随模块走（与 auth/attendance/hr 同一约定），只扫本域。
 */
@Configuration
@MapperScan(basePackages = "com.lautung.lingshu.oa.expense.mapper", markerInterface = BaseMapper.class)
public class ExpenseMapperConfiguration {
}
