package com.lautung.lingshu.oa.process.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.model.process.ProcessRecord;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.process.ApprovalReassignRecordVo;
import org.apache.ibatis.annotations.Param;

/**
 * <p>
 * 审批记录 Mapper 接口
 * </p>
 *
 * @since 2023-02-15
 */
public interface OaProcessRecordMapper extends BaseMapper<ProcessRecord> {

    /**
     * 改派留痕分页（#602，评审 5107757272）：SQL 侧 join 审批行完成数据范围过滤与 LIMIT/OFFSET，
     * 只按当前页记录回查审批/申请人展示列。
     */
    IPage<ApprovalReassignRecordVo> selectReassignRecordsPage(
            Page<ApprovalReassignRecordVo> pageParam,
            @Param("actionType") String actionType,
            @Param("scope") DataScope scope);
}
