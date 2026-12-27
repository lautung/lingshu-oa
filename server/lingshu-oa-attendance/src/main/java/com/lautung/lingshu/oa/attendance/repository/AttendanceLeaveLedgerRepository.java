package com.lautung.lingshu.oa.attendance.repository;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.attendance.mapper.AttendanceLeaveLedgerMapper;
import com.lautung.lingshu.oa.model.attendance.AttendanceLeaveLedger;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLeaveBalanceVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLedgerQueryVo;
import com.lautung.lingshu.oa.vo.attendance.AttendanceLedgerVo;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 假期余额流水持久化入口（#450，ADR 0086）：后台流水分页与本人余额聚合原样透传
 * {@link AttendanceLeaveLedgerMapper} 的 XML 语句，数据范围与排序语义不变。
 */
@Repository
public class AttendanceLeaveLedgerRepository
        extends CrudRepository<AttendanceLeaveLedgerMapper, AttendanceLeaveLedger> {

    /** 后台发放流水分页（五档数据范围，发放时间倒序、id 决胜）。 */
    public IPage<AttendanceLedgerVo> pageLedger(Page<AttendanceLedgerVo> page,
                                                AttendanceLedgerQueryVo query,
                                                LocalDateTime beginTime,
                                                LocalDateTime endExclusive,
                                                DataScope scope) {
        return baseMapper.selectLedgerPage(page, query, beginTime, endExclusive, scope);
    }

    /** 本人各需要余额类型的发放/入账/扣减/在途汇总行（按 sort_no、id 升序）。 */
    public List<AttendanceLeaveBalanceVo> balances(Long userId) {
        return baseMapper.selectBalances(userId);
    }

    /** 批量写入流水（#492）：一次 BATCH 准备，公共字段仍由 handler 填充。 */
    public void saveAll(Collection<AttendanceLeaveLedger> ledgers) {
        if (ledgers == null || ledgers.isEmpty()) {
            return;
        }
        saveBatch(ledgers, ledgers.size());
    }
}
