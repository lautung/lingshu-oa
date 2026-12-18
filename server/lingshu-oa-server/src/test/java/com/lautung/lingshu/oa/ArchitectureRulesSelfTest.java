package com.lautung.lingshu.oa;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ADR 0086 四层 ArchUnit 规则的反向自测：每条规则拿合成违规夹具跑必须变红，
 * 且失败消息点名违规类。夹具在 test 源码，生产主规则用 DoNotIncludeTests 不受影响。
 */
class ArchitectureRulesSelfTest {

    private static final JavaClasses FIXTURES =
            new ClassFileImporter().importPackages("com.lautung.lingshu.oa.archfixture");

    @Test
    void controllerRuleFailsOnControllerDependingOnMapperOrRepository() {
        String message = violationMessage(
                ArchitectureTest.CONTROLLERS_MUST_NOT_DEPEND_ON_MAPPERS_OR_REPOSITORIES);
        assertTrue(message.contains("ControllerDependingOnMapper"), message);
        assertTrue(message.contains("ControllerDependingOnRepository"), message);
        assertFalse(message.contains("ControllerDependingOnMapperPojo"), message);
    }

    @Test
    void mapperDependencyRuleFailsOutsideAllowedPackages() {
        String message = violationMessage(
                ArchitectureTest.MAPPERS_ONLY_REACHED_FROM_REPOSITORY_OR_CONFIG);
        assertTrue(message.contains("ServiceDependingOnMapper"), message);
        assertFalse(message.contains("ServiceDependingOnMapperPojo"), message);
    }

    @Test
    void wrapperRuleFailsOutsideRepositoryPackage() {
        String message = violationMessage(ArchitectureTest.WRAPPERS_ONLY_IN_REPOSITORY);
        assertTrue(message.contains("ServiceUsingWrapper"), message);
    }

    @Test
    void serviceImplementationRuleFailsOnServiceImplAndIService() {
        String message = violationMessage(ArchitectureTest.NO_SERVICE_IMPL_OR_ISERVICE);
        assertTrue(message.contains("ServiceExtendingServiceImpl"), message);
        assertTrue(message.contains("ServiceImplementingIService"), message);
    }

    @Test
    void jdbcTemplateRuleFailsOnJdbcTemplateAndJdbcClient() {
        String message = violationMessage(ArchitectureTest.NO_JDBC_TEMPLATE_OR_CLIENT);
        assertTrue(message.contains("ServiceUsingJdbcTemplate"), message);
        assertTrue(message.contains("ServiceUsingJdbcClient"), message);
    }

    @Test
    void repositoryLayerRuleFailsWhenRepositoryDependsOnUpperLayers() {
        String message = violationMessage(
                ArchitectureTest.REPOSITORIES_MUST_NOT_DEPEND_ON_UPPER_LAYERS);
        assertTrue(message.contains("RepositoryDependingOnController"), message);
        assertTrue(message.contains("RepositoryDependingOnService"), message);
        assertTrue(message.contains("RepositoryDependingOnApplication"), message);
    }

    @Test
    void repositoryNamingRuleFailsWhenRepositoryIsOutsideRepositoryPackage() {
        String message = violationMessage(
                ArchitectureTest.REPOSITORY_CLASSES_MUST_RESIDE_IN_REPOSITORY_PACKAGE);
        assertTrue(message.contains("MisplacedRepository"), message);
    }

    private static String violationMessage(ArchRule rule) {
        AssertionError error = assertThrows(AssertionError.class, () -> rule.check(FIXTURES));
        return error.getMessage();
    }
}
