package com.lautung.lingshu.oa.expense.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.common.result.Result;
import com.lautung.lingshu.oa.expense.service.ExpenseClaimService;
import com.lautung.lingshu.oa.framework.page.PageWindow;
import com.lautung.lingshu.oa.security.custom.LoginUserInfoHelper;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimQueryVo;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimSubmitRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimSaveRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimUpdateRequest;
import com.lautung.lingshu.oa.vo.expense.ExpenseClaimVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 办事「我的报销单」（#384，ADR 0072）：列表、详情、草稿新建/修改与删除。
 *
 * <p>登录即有，不套后台页面授予与数据范围；用户 id 只从当前登录会话取，构造上只读本人。
 * 办事写动作不记操作日志（ADR 0054），因此在 {@code OperLogCoverageTest} 里由
 * {@code /admin/expense/my} 前缀豁免。提交发起审批属 #385。
 */
@Tag(name = "我的报销单接口")
@RestController
@RequestMapping("/admin/expense/my")
public class ExpenseMyClaimController {

    private final ExpenseClaimService claimService;

    public ExpenseMyClaimController(ExpenseClaimService claimService) {
        this.claimService = claimService;
    }

    @Operation(summary = "我的报销单分页（只读本人，可按状态筛选）")
    @GetMapping("{page:\\d+}/{limit:\\d+}")
    public Result page(@PathVariable Long page, @PathVariable Long limit,
                       ExpenseClaimQueryVo queryVo) {
        Page<ExpenseClaimVo> pageParam = PageWindow.of(page, limit);
        return Result.ok(claimService.page(pageParam, currentUserId(), queryVo));
    }

    /**
     * 我的报销单详情（单据 + 明细 + 发票 + 审批摘要）。
     *
     * <p>{@code {id:\\d+}} 的数字约束不是装饰：不加约束时 {@code GET .../my/save} 会被这条
     * 匹配成 id="save"，Long 转换失败后落到全局异常处理返回一个 200 失败信封，
     * 而不是 POST-only 端点该有的容器级 405（#388 接口套件 K1 抓到的）。
     */
    @Operation(summary = "我的报销单详情（单据 + 明细 + 发票 + 审批摘要）")
    @GetMapping("{id:\\d+}")
    public Result detail(@PathVariable Long id) {
        return Result.ok(claimService.detail(currentUserId(), id));
    }

    @Operation(summary = "新建报销草稿")
    @PostMapping("save")
    public Result save(@Valid @RequestBody ExpenseClaimSaveRequest request) {
        return Result.ok(claimService.saveDraft(currentUserId(), request));
    }

    @Operation(summary = "修改报销单（草稿/拒绝/撤回）")
    @PutMapping("update")
    public Result update(@Valid @RequestBody ExpenseClaimUpdateRequest request) {
        return Result.ok(claimService.updateDraft(currentUserId(), request));
    }

    @Operation(summary = "提交报销单（发起审批）")
    @PostMapping("{id}/submit")
    public Result submit(@PathVariable Long id,
                         @Valid @RequestBody ExpenseClaimSubmitRequest request) {
        return Result.ok(claimService.submit(currentUserId(), id, request.getIdempotencyKey()));
    }

    @Operation(summary = "删除报销单（仅草稿）")
    @DeleteMapping("remove/{id}")
    public Result remove(@PathVariable Long id) {
        claimService.removeDraft(currentUserId(), id);
        return Result.ok(null);
    }

    private Long currentUserId() {
        return LoginUserInfoHelper.getUserId();
    }
}
