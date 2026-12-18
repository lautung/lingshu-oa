package com.lautung.lingshu.oa.archfixture.application;

/**
 * ADR 0086 反向自测夹具：供 Repository 越层依赖测试指向的 application 包目标类。
 */
public final class ApplicationViolations {

    private ApplicationViolations() {
    }

    public static class TargetApplicationService {
    }
}
