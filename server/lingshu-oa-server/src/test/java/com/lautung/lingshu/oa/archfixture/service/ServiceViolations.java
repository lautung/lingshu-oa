package com.lautung.lingshu.oa.archfixture.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.IService;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.lautung.lingshu.oa.archfixture.mapper.MapperModelPojo;
import com.lautung.lingshu.oa.config.mapper.ConfigMapper;
import com.lautung.lingshu.oa.model.system.SysConfig;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * ADR 0086 反向自测夹具：合成违规 Service（测试源码，主规则 DoNotIncludeTests 不导入）。
 */
public final class ServiceViolations {

    private ServiceViolations() {
    }

    public static class ServiceDependingOnMapper {
        private ConfigMapper configMapper;
    }

    /** mapper 包内 POJO 不是 Mapper 接口：依赖它不应触发 mapper 依赖规则。 */
    public static class ServiceDependingOnMapperPojo {
        private MapperModelPojo mapperModelPojo;
    }

    public static class ServiceUsingWrapper {
        private LambdaQueryWrapper<SysConfig> wrapper;
    }

    public static class ServiceExtendingServiceImpl
            extends ServiceImpl<ConfigMapper, SysConfig> {
    }

    public abstract static class ServiceImplementingIService implements IService<SysConfig> {
    }

    public static class ServiceUsingJdbcTemplate {
        private JdbcTemplate jdbcTemplate;
    }

    public static class ServiceUsingJdbcClient {
        private JdbcClient jdbcClient;
    }

    /** 供 Repository 越层依赖测试指向的 service 包目标类。 */
    public static class TargetService {
    }

    /** 合成错位命名：XxxRepository 未落在 ..repository.. 包。 */
    public static class MisplacedRepository {
    }
}
