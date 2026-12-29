package com.lautung.lingshu.oa.auth.archive;

import org.springframework.beans.factory.ObjectProvider;

import java.util.Collection;
import java.util.Set;

/**
 * {@link EmployeeArchivePort} 的缺席语义（#376）：hr 未装配时按无档案/无引用处理。
 */
public final class EmployeeArchivePorts {

    private static final EmployeeArchivePort NO_ARCHIVE = new NoEmployeeArchivePort();

    private EmployeeArchivePorts() {
    }

    /**
     * 取已装配的实现；provider 为 null（纯单元测试直接 new 服务）、没有实现 bean
     * 或 provider 返回 null 时一律返回无档案实现，调用方不需要判空。
     */
    public static EmployeeArchivePort resolve(ObjectProvider<EmployeeArchivePort> provider) {
        if (provider == null) {
            return NO_ARCHIVE;
        }
        EmployeeArchivePort port = provider.getIfAvailable();
        return port == null ? NO_ARCHIVE : port;
    }

    /** 无档案世界：所有查询都答 false。 */
    public static EmployeeArchivePort noArchive() {
        return NO_ARCHIVE;
    }

    private static final class NoEmployeeArchivePort implements EmployeeArchivePort {

        @Override
        public boolean hasArchive(Long userId) {
            return false;
        }

        @Override
        public Set<Long> findArchivedUserIds(Collection<Long> userIds) {
            return Set.of();
        }

        @Override
        public boolean isDeptReferenced(Long deptId) {
            return false;
        }

        @Override
        public boolean isPostReferenced(Long postId) {
            return false;
        }
    }
}
