package com.lautung.lingshu.oa.audit.service;

import com.lautung.lingshu.oa.audit.entity.SysOperLog;
import com.lautung.lingshu.oa.audit.repository.AuditOperatorRepository;
import com.lautung.lingshu.oa.audit.repository.AuditOperatorRepository.OperatorSnapshot;
import com.lautung.lingshu.oa.audit.repository.SysOperLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * 操作日志的同步落库（ADR 0054）：控制器返回时就写，响应成功即日志在库。
 *
 * <p>写失败只 WARN，绝不改变响应——审计是旁路，不能把一次已成功的业务写变成 500。
 */
@Component
public class OperLogWriter {

    private static final Logger log = LoggerFactory.getLogger(OperLogWriter.class);

    private final SysOperLogRepository operLogRepository;

    private final AuditOperatorRepository operatorRepository;

    public OperLogWriter(SysOperLogRepository operLogRepository, AuditOperatorRepository operatorRepository) {
        this.operLogRepository = operLogRepository;
        this.operatorRepository = operatorRepository;
    }

    public void write(SysOperLog entry) {
        try {
            snapshotOperator(entry);
            // ADR 0031 边界：实体不继承 BaseEntity，但 create_time 声明了 FieldFill.INSERT，
            // 公共字段处理器按字段名仍会填。兜底只防 handler 未装配/未生效，时间取应用时钟。
            if (entry.getCreateTime() == null) {
                entry.setCreateTime(new Date());
            }
            operLogRepository.save(entry);
        } catch (RuntimeException e) {
            log.warn("Operation log write failed for {}", entry.getMethod(), e);
        }
    }

    private void snapshotOperator(SysOperLog entry) {
        Long operId = entry.getOperId();
        if (operId == null) {
            return;
        }
        OperatorSnapshot snapshot = operatorRepository.findOperatorSnapshot(operId).orElse(null);
        if (snapshot == null) {
            return;
        }
        if (snapshot.userName() != null && !snapshot.userName().isBlank()) {
            entry.setOperName(snapshot.userName());
        }
        entry.setDeptId(snapshot.deptId());
        entry.setDeptName(snapshot.deptName());
    }
}
