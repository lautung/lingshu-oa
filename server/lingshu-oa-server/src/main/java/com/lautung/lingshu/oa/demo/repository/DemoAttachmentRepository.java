package com.lautung.lingshu.oa.demo.repository;

import com.lautung.lingshu.oa.model.process.Attachment;
import com.lautung.lingshu.oa.process.attachment.AttachmentMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Repository;

/**
 * 演示场景附件持久化入口（#457，ADR 0086）：包装 process 域的
 * {@link AttachmentMapper}（保留其原包与 bean），把 {@code LambdaQueryWrapper} 收进
 * repository 包，seeder 不再直接接触 Mapper 与 Wrapper。
 */
@Repository
public class DemoAttachmentRepository {

    private final AttachmentMapper attachmentMapper;

    public DemoAttachmentRepository(AttachmentMapper attachmentMapper) {
        this.attachmentMapper = attachmentMapper;
    }

    /** 该审批实例是否已有已挂接（ATTACHED）的演示附件。 */
    public boolean existsAttached(Long processId) {
        Long existing = attachmentMapper.selectCount(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getProcessId, processId)
                .eq(Attachment::getStatus, Attachment.ATTACHED));
        return existing != null && existing > 0;
    }

    /** 写入演示附件行。 */
    public void insert(Attachment attachment) {
        attachmentMapper.insert(attachment);
    }
}
