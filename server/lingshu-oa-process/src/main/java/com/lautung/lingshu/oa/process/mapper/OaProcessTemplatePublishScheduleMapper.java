package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lautung.lingshu.oa.model.process.ProcessTemplatePublishSchedule;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

public interface OaProcessTemplatePublishScheduleMapper extends BaseMapper<ProcessTemplatePublishSchedule> {

    @Select("SELECT * FROM oa_process_template_publish_schedule "
            + "WHERE id = #{id} AND is_deleted = 0 FOR UPDATE")
    ProcessTemplatePublishSchedule selectByIdForUpdate(Long id);

    @Select("SELECT * FROM oa_process_template_publish_schedule "
            + "WHERE process_template_id = #{versionId} AND status = 'PENDING' "
            + "AND is_deleted = 0 FOR UPDATE")
    ProcessTemplatePublishSchedule selectPendingByVersionIdForUpdate(Long versionId);

    @Select("SELECT * FROM oa_process_template_publish_schedule "
            + "WHERE process_template_id = #{versionId} AND is_deleted = 0 "
            + "ORDER BY id DESC LIMIT 1")
    ProcessTemplatePublishSchedule selectLatestByVersionId(Long versionId);

    @Select("SELECT * FROM oa_process_template_publish_schedule "
            + "WHERE status = 'PENDING' AND scheduled_at <= #{now} AND is_deleted = 0 "
            + "ORDER BY id")
    List<ProcessTemplatePublishSchedule> selectDuePending(LocalDateTime now);

    @Select("SELECT COUNT(*) FROM oa_process_template_publish_schedule "
            + "WHERE template_id = #{templateId} AND status = 'PENDING' AND is_deleted = 0")
    int countPendingByTemplateId(Long templateId);
}
