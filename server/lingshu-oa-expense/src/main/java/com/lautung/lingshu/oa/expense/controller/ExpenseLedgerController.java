package com.lautung.lingshu.oa.expense.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.expense.service.ExpenseLedgerService;
import com.lautung.lingshu.oa.framework.operlog.BusinessType;
import com.lautung.lingshu.oa.framework.operlog.OperLog;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.security.authz.BackofficeCheck;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseLedgerVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 报销台账（#386，ADR 0072）：页面 {@code /business/expense/ledger}，付款登记/撤销挂
 * {@code expense:claim:pay} 并记操作日志。全部读写按五档 {@link DataScope}。
 */
@Tag(name = "报销台账接口")
@RestController
@RequestMapping("/admin/expense/ledger")
public class ExpenseLedgerController {

    private final ExpenseLedgerService ledgerService;

    private final DataScopeProvider dataScopeProvider;

    public ExpenseLedgerController(ExpenseLedgerService ledgerService,
                                   DataScopeProvider dataScopeProvider) {
        this.ledgerService = ledgerService;
        this.dataScopeProvider = dataScopeProvider;
    }

    /**
     * 报销台账分页。
     *
     * <p>{@code {page:\\d+}/{limit:\\d+}} 的约束不是装饰：不加约束时 {@code GET .../1/pay}
     * （POST-only）会被这条匹配成 {@code page=1, limit=pay}，Long 转换失败后兜成 200 失败信封，
     * 而不是容器级 405（#398，与 {@code ExpenseMyClaimController} 同一类缺陷）。
     */
    @BackofficeCheck("/business/expense/ledger")
    @Operation(summary = "报销台账分页（不回草稿）")
    @GetMapping("{page:\\d+}/{limit:\\d+}")
    public Result page(@PathVariable Long page, @PathVariable Long limit,
                       ExpenseLedgerQueryVo queryVo) {
        Page<ExpenseLedgerVo> pageParam = PageWindow.of(page, limit);
        return Result.ok(ledgerService.page(pageParam, queryVo, scope()));
    }

    @BackofficeCheck("/business/expense/ledger")
    @Operation(summary = "报销单后台详情")
    @GetMapping("get/{id:\\d+}")
    public Result get(@PathVariable Long id) {
        return Result.ok(ledgerService.detail(id, scope()));
    }

    @BackofficeCheck(value = "/business/expense/ledger", permission = "expense:claim:pay")
    @Operation(summary = "付款登记")
    @OperLog(title = "报销·付款登记", businessType = BusinessType.UPDATE)
    @PostMapping("{id:\\d+}/pay")
    public Result pay(@PathVariable Long id) {
        return Result.ok(ledgerService.pay(id, LoginUserInfoHelper.getUserId(), scope()));
    }

    @BackofficeCheck(value = "/business/expense/ledger", permission = "expense:claim:pay")
    @Operation(summary = "撤销付款")
    @OperLog(title = "报销·撤销付款", businessType = BusinessType.UPDATE)
    @PostMapping("{id:\\d+}/unpay")
    public Result unpay(@PathVariable Long id) {
        return Result.ok(ledgerService.unpay(id, scope()));
    }

    /**
     * 部门筛选下拉（#386）：只判本页授予。
     *
     * <p>不能复用系统/人事的部门树端点——那些挂各自页面的授予，只授台账的财务会拿 205
     * （ADR 0033 的跨页面借道）。
     */
    @BackofficeCheck("/business/expense/ledger")
    @Operation(summary = "台账部门下拉（只读，只含启用部门）")
    @GetMapping("depts")
    public Result depts() {
        return Result.ok(ledgerService.enabledDepts());
    }

    private DataScope scope() {
        return dataScopeProvider.resolve(LoginUserInfoHelper.getUserId());
    }
}
