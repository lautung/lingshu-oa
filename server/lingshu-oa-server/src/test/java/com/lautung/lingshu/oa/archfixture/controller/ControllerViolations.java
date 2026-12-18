package com.lautung.lingshu.oa.archfixture.controller;

import com.lautung.lingshu.oa.archfixture.mapper.MapperModelPojo;
import com.lautung.lingshu.oa.config.mapper.ConfigMapper;
import com.lautung.lingshu.oa.config.repository.ConfigRepository;

/**
 * ADR 0086 反向自测夹具：合成违规 Controller（测试源码，主规则 DoNotIncludeTests 不导入）。
 */
public final class ControllerViolations {

    private ControllerViolations() {
    }

    public static class ControllerDependingOnMapper {
        private ConfigMapper configMapper;
    }

    /** mapper 包内 POJO 不是 Mapper 接口：依赖它不应触发 Controller 的 mapper 规则。 */
    public static class ControllerDependingOnMapperPojo {
        private MapperModelPojo mapperModelPojo;
    }

    public static class ControllerDependingOnRepository {
        private ConfigRepository configRepository;
    }

    /** 供 Repository 越层依赖测试指向的 Controller 包目标类。 */
    public static class TargetController {
    }
}
