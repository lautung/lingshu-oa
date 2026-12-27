package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceOvertimeMapper;
import com.lautung.lingshu.oa.model.attendance.AttendanceApplyStatus;
import com.lautung.lingshu.oa.model.attendance.AttendanceOvertime;
import com.lautung.lingshu.oa.vo.attendance.AttendanceApplyQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceOvertimeVo;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * 加班单持久化入口（#450，ADR 0086）：本人分页/详情、草稿改删与提交/终态 CAS、
 * 月统计已通过加班查询收在这里；显式 {@code set(null)} 与影响行数返回值原样保留。
 */
@Repository
public class AttendanceOvertimeRepository
        extends CrudRepository<AttendanceOvertimeMapper, AttendanceOvertime> {

    /** 锁住加班单行（#491）：不存在或已软删返回 empty。 */
    public Optional<AttendanceOvertime> lockByIdForUpdate(Long id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(baseMapper.selectByIdForUpdate(id));
    }

    /** 我的加班单分页：只读本人、可选状态筛选，{@code id DESC}。 */
    public IPage<AttendanceOvertimeVo> pageMyOvertimes(Page<AttendanceOvertimeVo> page,
                                                       Long applicantId,
                                                       AttendanceApplyQueryVo query) {
        return baseMapper.selectMyOvertimePage(page, applicantId, query);
    }

    /** 我的加班单详情（只读本人）；不存在返回 {@code null}。 */
    public AttendanceOvertimeVo findMyOvertimeDetail(Long id, Long applicantId) {
        return baseMapper.selectMyOvertimeDetail(id, applicantId);
    }

    /** 改草稿 CAS：本人且处于可编辑状态才刷新日期/起止时刻/事由，返回影响行数。 */
    public int updateDraft(Long applicantId, Long id, AttendanceOvertime draft) {
        return baseMapper.update(null, new LambdaUpdateWrapper<AttendanceOvertime>()
                .eq(AttendanceOvertime::getId, id)
                .eq(AttendanceOvertime::getApplicantId, applicantId)
                .in(AttendanceOvertime::getStatus, AttendanceApplyStatus.submittableCodes())
                .set(AttendanceOvertime::getOvertimeDate, draft.getOvertimeDate())
                .set(AttendanceOvertime::getStartTime, draft.getStartTime())
                .set(AttendanceOvertime::getEndTime, draft.getEndTime())
                .set(AttendanceOvertime::getReason, draft.getReason())
                .set(AttendanceOvertime::getUpdateTime, new Date())
                .setSql("content_version = content_version + 1"));
    }

    /** 删草稿 CAS（逻辑删）：本人且处于可编辑状态，返回影响行数。 */
    public int deleteDraft(Long applicantId, Long id) {
        return baseMapper.delete(new LambdaQueryWrapper<AttendanceOvertime>()
                .eq(AttendanceOvertime::getId, id)
                .eq(AttendanceOvertime::getApplicantId, applicantId)
                .in(AttendanceOvertime::getStatus, AttendanceApplyStatus.submittableCodes()));
    }

    /** 提交 CAS：可提交状态且内容版本匹配 → 审批中并写入定稿小时数与提交时刻，返回影响行数。 */
    public int casMarkSubmitted(Long applicantId, Long id, Integer expectedContentVersion,
                                BigDecimal hours, Date submitTime) {
        int version = expectedContentVersion == null ? 0 : expectedContentVersion;
        return baseMapper.update(null, new LambdaUpdateWrapper<AttendanceOvertime>()
                .eq(AttendanceOvertime::getId, id)
                .eq(AttendanceOvertime::getApplicantId, applicantId)
                .eq(AttendanceOvertime::getContentVersion, version)
                .in(AttendanceOvertime::getStatus, AttendanceApplyStatus.submittableCodes())
                .set(AttendanceOvertime::getStatus, AttendanceApplyStatus.SUBMITTED.code())
                .set(AttendanceOvertime::getHours, hours)
                .set(AttendanceOvertime::getSubmitTime, submitTime)
                .set(AttendanceOvertime::getFinishTime, null)
                .set(AttendanceOvertime::getUpdateTime, submitTime));
    }

    /** 终态 CAS：审批中 → {@code target}，写终态时刻，返回影响行数。 */
    public int casMarkTerminal(Long id, AttendanceApplyStatus target, Date finishTime) {
        return baseMapper.update(null, new LambdaUpdateWrapper<AttendanceOvertime>()
                .eq(AttendanceOvertime::getId, id)
                .eq(AttendanceOvertime::getStatus, AttendanceApplyStatus.SUBMITTED.code())
                .set(AttendanceOvertime::getStatus, target.code())
                .set(AttendanceOvertime::getFinishTime, finishTime)
                .set(AttendanceOvertime::getUpdateTime, finishTime));
    }

    /** 指定申请人集合在日期区间内已通过（status=2）的加班单。 */
    public List<AttendanceOvertime> listApprovedByApplicantIdsAndDateRange(
            List<Long> applicantIds, LocalDate beginDate, LocalDate endDate) {
        return baseMapper.selectList(new LambdaQueryWrapper<AttendanceOvertime>()
                .in(AttendanceOvertime::getApplicantId, applicantIds)
                .eq(AttendanceOvertime::getStatus, AttendanceApplyStatus.APPROVED.code())
                .ge(AttendanceOvertime::getOvertimeDate, beginDate)
                .le(AttendanceOvertime::getOvertimeDate, endDate));
    }
}
