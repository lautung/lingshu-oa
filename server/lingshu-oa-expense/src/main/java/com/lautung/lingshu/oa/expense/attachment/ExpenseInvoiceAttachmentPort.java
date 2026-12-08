package com.lautung.lingshu.oa.expense.attachment;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lautung.lingshu.oa.expense.mapper.ExpenseClaimMapper;
import com.lautung.lingshu.oa.expense.mapper.ExpenseInvoiceMapper;
import com.lautung.lingshu.oa.model.expense.ExpenseBusinessTypes;
import com.lautung.lingshu.oa.model.expense.ExpenseClaim;
import com.lautung.lingshu.oa.model.expense.ExpenseClaimStatus;
import com.lautung.lingshu.oa.model.expense.ExpenseInvoice;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.attachment.BusinessAttachmentAccessPort;
import com.lautung.lingshu.oa.security.authz.BackofficeAccessChecker;
import com.lautung.lingshu.oa.security.datascope.DataScopeProvider;
import org.springframework.stereotype.Component;

/**
 * 发票附件访问端口（#383，ADR 0072）：回答「当前用户能否在 {@code expense.invoice} 行上
 * 上传/移除或下载附件」。
 *
 * <p>判定：
 * <ul>
 *   <li>上传/移除：发票行存在、未删，所属单据申请人 == 当前用户且单据处于可编辑态（0/-1/-2）。</li>
 *   <li>下载：本人且单据已提交过（非草稿），或具备后台报销台账/统计页面授予且满足五档
 *       {@code DataScope} 可见（按单头 {@code dept_id} + {@code applicant_id} 判，不能靠发票 ID 绕过）。</li>
 * </ul>
 *
 * <p>不依赖 auth 模块类型：申请人不在本人手上时用 security 的 {@link DataScopeProvider} 拿范围，
 * 后台页面授予由 security 的 {@link BackofficeAccessChecker} 在本端口内直接判——业务附件端点没有
 * {@code @BackofficeCheck}（它是办事面与后台共用入口），漏判等于任何持有数据范围的模块角色都能下载
 * 他人发票文件。
 */
@Component
public class ExpenseInvoiceAttachmentPort implements BusinessAttachmentAccessPort {

    /** 后台报销台账与统计（ADR 0072 §权限与页面）：两者任一授予即覆盖后台读。 */
    private static final String[] BACKOFFICE_PAGES = {
            "/business/expense/ledger", "/business/expense/stat"
    };

    private final ExpenseInvoiceMapper invoiceMapper;

    private final ExpenseClaimMapper claimMapper;

    private final DataScopeProvider dataScopeProvider;

    private final BackofficeAccessChecker backofficeAccessChecker;

    public ExpenseInvoiceAttachmentPort(ExpenseInvoiceMapper invoiceMapper,
                                        ExpenseClaimMapper claimMapper,
                                        DataScopeProvider dataScopeProvider,
                                        BackofficeAccessChecker backofficeAccessChecker) {
        this.invoiceMapper = invoiceMapper;
        this.claimMapper = claimMapper;
        this.dataScopeProvider = dataScopeProvider;
        this.backofficeAccessChecker = backofficeAccessChecker;
    }

    @Override
    public String businessType() {
        return ExpenseBusinessTypes.INVOICE_ATTACHMENT;
    }

    @Override
    public boolean canUpload(SysUser user, Long businessId) {
        if (user == null || user.getId() == null || businessId == null) {
            return false;
        }
        ExpenseClaim claim = ownEditableClaim(invoiceMapper.selectById(businessId), user.getId());
        return claim != null;
    }

    @Override
    public boolean canDownload(SysUser user, Long businessId) {
        if (user == null || user.getId() == null || businessId == null) {
            return false;
        }
        ExpenseInvoice invoice = invoiceMapper.selectById(businessId);
        if (invoice == null) {
            return false;
        }
        ExpenseClaim claim = claimMapper.selectById(invoice.getClaimId());
        if (claim == null) {
            return false;
        }
        if (user.getId().equals(claim.getApplicantId())) {
            // 本人：草稿只在办事面，本人可读自己的全部单据（含草稿）。
            return true;
        }
        // 他人单据：后台口径只读「已提交过」的单据（ADR 0072 台账节），草稿永不外露；
        // 且必须同时满足页面授予与五档数据范围（两个条件缺一变成越权）。
        if (ExpenseClaimStatus.fromCode(claim.getStatus()) == ExpenseClaimStatus.DRAFT) {
            return false;
        }
        return inScope(claim, user.getId()) && hasBackofficeGrant();
    }

    /** 后台页面授予：任一报销页面授予即覆盖后台读（按钮点不参与附件下载）。 */
    private boolean hasBackofficeGrant() {
        for (String page : BACKOFFICE_PAGES) {
            if (backofficeAccessChecker.isAllowed(page)) {
                return true;
            }
        }
        return false;
    }

    /** 发票行未删且所属单据属于本人且可编辑，返回该单据；其他情况返回 {@code null}。 */
    private ExpenseClaim ownEditableClaim(ExpenseInvoice invoice, Long userId) {
        if (invoice == null) {
            return null;
        }
        ExpenseClaim claim = claimMapper.selectById(invoice.getClaimId());
        if (claim == null || !userId.equals(claim.getApplicantId())) {
            return null;
        }
        ExpenseClaimStatus status = ExpenseClaimStatus.fromCode(claim.getStatus());
        return status != null && status.isEditable() ? claim : null;
    }

    /** 五档数据范围判定：部门列取单头 {@code dept_id}，本人列取单头 {@code applicant_id}。 */
    private boolean inScope(ExpenseClaim claim, Long userId) {
        DataScope scope = dataScopeProvider.resolve(userId);
        if (scope == null) {
            return false;
        }
        if (scope.isUnrestricted()) {
            return true;
        }
        if (claim.getDeptId() != null && scope.getDeptIds().contains(claim.getDeptId())) {
            return true;
        }
        return claim.getApplicantId() != null && claim.getApplicantId().equals(scope.getSelfUserId());
    }

    /** 便于上层「哪些发票属于本单」的校验：发票行属于给定单据且未删。 */
    public boolean invoiceBelongsToClaim(Long invoiceId, Long claimId) {
        return invoiceId != null && claimId != null && invoiceMapper.selectCount(
                new LambdaQueryWrapper<ExpenseInvoice>()
                        .eq(ExpenseInvoice::getId, invoiceId)
                        .eq(ExpenseInvoice::getClaimId, claimId)) > 0;
    }
}
