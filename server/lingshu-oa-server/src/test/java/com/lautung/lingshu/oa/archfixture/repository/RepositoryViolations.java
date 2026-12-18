package com.lautung.lingshu.oa.archfixture.repository;

import com.lautung.lingshu.oa.archfixture.application.ApplicationViolations;
import com.lautung.lingshu.oa.archfixture.controller.ControllerViolations;
import com.lautung.lingshu.oa.archfixture.service.ServiceViolations;

/**
 * ADR 0086 反向自测夹具：合成越层依赖 Repository（测试源码，主规则 DoNotIncludeTests 不导入）。
 */
public final class RepositoryViolations {

    private RepositoryViolations() {
    }

    public static class RepositoryDependingOnController {
        private ControllerViolations.TargetController controller;
    }

    public static class RepositoryDependingOnService {
        private ServiceViolations.TargetService service;
    }

    public static class RepositoryDependingOnApplication {
        private ApplicationViolations.TargetApplicationService application;
    }
}
