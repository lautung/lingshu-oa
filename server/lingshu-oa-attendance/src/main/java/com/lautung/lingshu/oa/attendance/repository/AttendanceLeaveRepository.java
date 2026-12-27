package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceLeaveMapper;
import com.lautung.lingshu.oa.model.attendance.AttendanceApplyStatus;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeave;
import com.lautung.lingshu.oa.vo.attendance.AttendanceApplyQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveVo;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Date;
import java.util.Optional;

/**
 * 请假单持久化入口（#450，ADR 0086）：本人分页/详情、草稿改删 CAS、提交/终态 CAS
 * 与重叠校验收在这里；显式 {@code set(null)}（finishTime）与影响行数返回值原样保留。
 */
@Repository
public class AttendanceLeaveRepository extends CrudRepository<AttendanceLeaveMapper, AttendanceLeave> {

    /** 锁住请假单行（#491）：不存在或已软删返回 empty。 */
    public Optional<AttendanceLeave> lockByIdForUpdate(Long id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 我的请假单分页：只读本人、可选状态筛选，{@code id DESC}。 */
    public IPage<AttendanceLeaveVo> pageMyLeaves(Page<AttendanceLeaveVo> page, Long applicantId,
                                                 AttendanceApplyQueryVo query) {
        return baseMapper.selectMyLeavePage(page, applicantId, query);
    }

    /** 我的请假单详情（只读本人）；不存在返回 {@code null}。 */
    public AttendanceLeaveVo findMyLeaveDetail(Long id, Long applicantId) {
        return baseMapper.selectMyLeaveDetail(id, applicantId);
    }

    /** 改草稿 CAS：本人且处于可编辑状态才刷新类型/日期/事由，返回影响行数。 */
    public int updateDraft(Long applicantId, Long id, AttendanceLeave draft) {
        return baseMapper.update(null, new LambdaUpdateWrapper<AttendanceLeave>()
                .eq(AttendanceLeave::getId, id)
                .eq(AttendanceLeave::getApplicantId, applicantId)
                .in(AttendanceLeave::getStatus, AttendanceApplyStatus.submittableCodes())
                .set(AttendanceLeave::getLeaveTypeId, draft.getLeaveTypeId())
                .set(AttendanceLeave::getStartDate, draft.getStartDate())
                .set(AttendanceLeave::getEndDate, draft.getEndDate())
                .set(AttendanceLeave::getReason, draft.getReason())
                .set(AttendanceLeave::getUpdateTime, new Date())
                .setSql("content_version = content_version + 1"));
    }

    /** 删草稿 CAS（逻辑删）：本人且处于可编辑状态，返回影响行数。 */
    public int deleteDraft(Long applicantId, Long id) {
        return baseMapper.delete(new LambdaQueryWrapper<AttendanceLeave>()
                .eq(AttendanceLeave::getId, id)
                .eq(AttendanceLeave::getApplicantId, applicantId)
                .in(AttendanceLeave::getStatus, AttendanceApplyStatus.submittableCodes()));
    }

    /** 提交 CAS：可提交状态且内容版本匹配 → 审批中并定稿天数/小时数，返回影响行数。 */
    public int casMarkSubmitted(Long applicantId, Long id, Integer expectedContentVersion,
                                int days, BigDecimal hours, Date submitTime) {
        int version = expectedContentVersion == null ? 0 : expectedContentVersion;
        return baseMapper.update(null, new LambdaUpdateWrapper<AttendanceLeave>()
                .eq(AttendanceLeave::getId, id)
                .eq(AttendanceLeave::getApplicantId, applicantId)
                .eq(AttendanceLeave::getContentVersion, version)
                .in(AttendanceLeave::getStatus, AttendanceApplyStatus.submittableCodes())
                .set(AttendanceLeave::getStatus, AttendanceApplyStatus.SUBMITTED.code())
                .set(AttendanceLeave::getDays, days)
                .set(AttendanceLeave::getHours, hours)
                .set(AttendanceLeave::getSubmitTime, submitTime)
                .set(AttendanceLeave::getFinishTime, null)
                .set(AttendanceLeave::getUpdateTime, submitTime));
    }

    /** 终态 CAS：审批中 → {@code target}，写终态时刻，返回影响行数。 */
    public int casMarkTerminal(Long id, AttendanceApplyStatus target, Date finishTime) {
        return baseMapper.update(null, new LambdaUpdateWrapper<AttendanceLeave>()
                .eq(AttendanceLeave::getId, id)
                .eq(AttendanceLeave::getStatus, AttendanceApplyStatus.SUBMITTED.code())
                .set(AttendanceLeave::getStatus, target.code())
                .set(AttendanceLeave::getFinishTime, finishTime)
                .set(AttendanceLeave::getUpdateTime, finishTime));
    }

    /** 与本人已通过/在途请假单日期重叠的行数（排除自身）。 */
    public long countOverlapping(Long applicantId, Long id, LocalDate startDate, LocalDate endDate) {
        Long count = baseMapper.selectCount(new LambdaQueryWrapper<AttendanceLeave>()
                .eq(AttendanceLeave::getApplicantId, applicantId)
                .in(AttendanceLeave::getStatus, AttendanceApplyStatus.SUBMITTED.code(),
                        AttendanceApplyStatus.APPROVED.code())
                .ne(AttendanceLeave::getId, id)
                .le(AttendanceLeave::getStartDate, endDate)
                .ge(AttendanceLeave::getEndDate, startDate));
        return count == null ? 0L : count;
    }
}
