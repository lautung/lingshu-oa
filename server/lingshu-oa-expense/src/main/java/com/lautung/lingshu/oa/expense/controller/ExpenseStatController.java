package com.lautung.lingshu.oa.expense.controller;

import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.expense.service.ExpenseLedgerService;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.expense.ExpenseStatQueryVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 报销统计（#386，ADR 0072）：页面 {@code /business/expense/stat}，只判页面授予（无按钮点），
 * 全部派生查询、只计已通过单据、按五档 {@link DataScope}。
 */
@Tag(name = "报销统计接口")
@RestController
@RequestMapping("/admin/expense/stat")
public class ExpenseStatController {

    private final ExpenseLedgerService ledgerService;

    private final DataScopeProvider dataScopeProvider;

    public ExpenseStatController(ExpenseLedgerService ledgerService,
                                 DataScopeProvider dataScopeProvider) {
        this.ledgerService = ledgerService;
        this.dataScopeProvider = dataScopeProvider;
    }

    @BackofficeCheck("/business/expense/stat")
    @Operation(summary = "报销统计汇总卡")
    @GetMapping("summary")
    public Result summary(ExpenseStatQueryVo queryVo) {
        return Result.ok(ledgerService.summary(queryVo, scope()));
    }

    @BackofficeCheck("/business/expense/stat")
    @Operation(summary = "报销月度×费用类型统计")
    @GetMapping("monthly")
    public Result monthly(ExpenseStatQueryVo queryVo) {
        return Result.ok(ledgerService.monthlyByType(queryVo, scope()));
    }

    /**
     * 统计页的部门筛选下拉（#398）：只判统计页授予。
     *
     * <p>统计页原先复用台账的 {@code /admin/expense/ledger/depts}，而那个端点挂台账页面授予——
     * 只授统计页的角色打开页面就报 205（ADR 0033 的跨页面借道）。这里给同一份只读数据，
     * 授予口径与本页一致。
     */
    @BackofficeCheck("/business/expense/stat")
    @Operation(summary = "统计部门下拉（只读，只含启用部门）")
    @GetMapping("depts")
    public Result depts() {
        return Result.ok(ledgerService.enabledDepts());
    }

    private DataScope scope() {
        return dataScopeProvider.resolve(LoginUserInfoHelper.getUserId());
    }
}
