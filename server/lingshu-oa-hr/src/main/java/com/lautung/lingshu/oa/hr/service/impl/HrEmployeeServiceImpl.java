package com.lautung.lingshu.oa.hr.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lautung.lingshu.oa.auth.service.SysDeptService;
import com.lautung.lingshu.oa.auth.service.SysPostService;
import com.lautung.lingshu.oa.auth.service.SysUserService;
import com.lautung.lingshu.oa.framework.config.exception.BusinessException;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeChangeRepository;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeContractRepository;
import com.lautung.lingshu.oa.hr.repository.HrEmployeeRepository;
import com.lautung.lingshu.oa.hr.repository.HrResignRepository;
import com.lautung.lingshu.oa.hr.repository.HrTransferRepository;
import com.lautung.lingshu.oa.hr.service.HrContractService;
import com.lautung.lingshu.oa.hr.service.HrEmployeeService;
import com.lautung.lingshu.oa.hr.service.HrEmployeeScopeGuard;
import com.lautung.lingshu.oa.model.hr.HrBusinessTypes;
import com.lautung.lingshu.oa.model.hr.HrEmployee;
import com.lautung.lingshu.oa.model.hr.HrEmployeeChange;
import com.lautung.lingshu.oa.model.hr.HrEmployeeContract;
import com.lautung.lingshu.oa.model.system.DataScope;
import com.lautung.lingshu.oa.model.system.SysDept;
import com.lautung.lingshu.oa.model.system.SysPost;
import com.lautung.lingshu.oa.model.system.SysUser;
import com.lautung.lingshu.oa.process.business.BusinessApprovalReader;
import com.lautung.lingshu.oa.vo.hr.HrContractVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeAccountVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeQueryVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeRehireRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeSaveRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeStatsVo;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeUpdateRequest;
import com.lautung.lingshu.oa.vo.hr.HrEmployeeVo;
import com.lautung.lingshu.oa.vo.hr.HrResignVo;
import com.lautung.lingshu.oa.vo.hr.HrTransferVo;
import com.lautung.lingshu.oa.vo.process.BusinessApprovalSummary;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 员工档案实现（#377，ADR 0071）。
 *
 * <p>组织归属的唯一写入口：建档、编辑与再入职在同一事务把 {@code dept_id}/{@code post_id}
 * 镜像到 {@code sys_user.dept_id} 与 {@code sys_user_post}（auth 的用户写服务）。
 * 建档与再入职各写一条「入职」异动；编辑不写异动（异动仅由建档/调岗单/离职单/再入职写入）。
 * 工号由服务端递增生成，唯一索引只作并发兜底：撞号后重取最大值重试，耗尽给命名 201。
 *
 * <p>读侧与写侧都先过五档数据范围（{@code hr_employee.dept_id} ∪ {@code hr_employee.user_id}），
 * 范围外的 ID 一律按「员工档案不存在」拒绝，不能靠 ID 绕过列表范围。
 */
@Service
public class HrEmployeeServiceImpl implements HrEmployeeService {

    private static final Pattern ID_CARD = Pattern.compile("^\\d{17}[\\dXx]$");

    private static final int EMPLOYEE_NO_BASE = 4;

    private static final int EMPLOYEE_NO_RETRIES = 5;

    private final HrEmployeeRepository employeeRepository;

    private final HrEmployeeChangeRepository changeRepository;

    private final HrEmployeeContractRepository contractRepository;

    private final HrContractService hrContractService;

    private final HrTransferRepository transferRepository;

    private final HrResignRepository resignRepository;

    private final SysUserService sysUserService;

    private final SysDeptService sysDeptService;

    private final SysPostService sysPostService;

    private final BusinessApprovalReader approvalReader;

    private final HrEmployeeScopeGuard scopeGuard;

    private final TransactionTemplate transactions;

    /**
     * 档案更新保存点模板：PostgreSQL 唯一冲突会中止整个事务，冲突后在事务内继续读
     * 身份证/账号占用必须回滚到保存点才可用（#639 T04，同 CarbonCopyService 先例）。
     */
    private final TransactionTemplate nestedTransaction;

    @Autowired
    public HrEmployeeServiceImpl(HrEmployeeRepository employeeRepository,
                                 HrEmployeeChangeRepository changeRepository,
                                 HrEmployeeContractRepository contractRepository,
                                 HrContractService hrContractService,
                                 HrTransferRepository transferRepository,
                                 HrResignRepository resignRepository,
                                 SysUserService sysUserService,
                                 SysDeptService sysDeptService,
                                 SysPostService sysPostService,
                                 BusinessApprovalReader approvalReader,
                                 HrEmployeeScopeGuard scopeGuard,
                                 PlatformTransactionManager transactionManager) {
        this.employeeRepository = employeeRepository;
        this.changeRepository = changeRepository;
        this.contractRepository = contractRepository;
        this.hrContractService = hrContractService;
        this.transferRepository = transferRepository;
        this.resignRepository = resignRepository;
        this.sysUserService = sysUserService;
        this.sysDeptService = sysDeptService;
        this.sysPostService = sysPostService;
        this.approvalReader = approvalReader;
        this.scopeGuard = scopeGuard;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.nestedTransaction = new TransactionTemplate(transactionManager);
        this.nestedTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    @Override
    public IPage<HrEmployeeVo> page(Page<HrEmployeeVo> page, HrEmployeeQueryVo query,
                                    List<Long> deptSubtreeIds, DataScope scope) {
        HrEmployeeQueryVo normalized = query == null ? new HrEmployeeQueryVo() : query;
        normalized.setKeyword(normalized.getKeyword() == null ? null : normalized.getKeyword().trim());
        LocalDate today = LocalDate.now();
        return employeeRepository.page(page, normalized, deptSubtreeIds, scope, today,
                today.plusDays(HrEmployeeContract.EXPIRING_DAYS));
    }

    @Override
    public HrEmployeeVo detail(Long id, DataScope scope) {
        LocalDate today = LocalDate.now();
        HrEmployeeVo detail = id == null ? null : employeeRepository.findScopedDetail(id, scope, today,
                today.plusDays(HrEmployeeContract.EXPIRING_DAYS));
        if (detail == null) {
            throw new BusinessException(201, "员工档案不存在");
        }
        // 「人事单据」区（#379）：该员工的调岗单/离职单 + 各自最近一条审批摘要。
        detail.setTransfers(withLatestApproval(transferRepository.listByEmployee(id, null, scope),
                HrBusinessTypes.TRANSFER, HrTransferVo::getId, HrTransferVo::setApproval));
        detail.setResigns(withLatestApproval(resignRepository.listByEmployee(id, null, scope),
                HrBusinessTypes.RESIGN, HrResignVo::getId, HrResignVo::setApproval));
        return detail;
    }

    /** 列表读的结果补上「最近一条审批摘要」；一次批量回查，没有审批（草稿）时保持 null。 */
    private <T> List<T> withLatestApproval(List<T> rows, String businessType,
                                           Function<T, Long> idOf,
                                           BiConsumer<T, BusinessApprovalSummary> binder) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Long> ids = rows.stream().map(idOf).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return rows;
        }
        Map<Long, BusinessApprovalSummary> summaries =
                approvalReader.latestSummaries(businessType, ids);
        for (T row : rows) {
            Long id = idOf.apply(row);
            binder.accept(row, id == null ? null : summaries.get(id));
        }
        return rows;
    }

    @Override
    public HrEmployeeStatsVo stats(DataScope scope) {
        LocalDate today = LocalDate.now();
        HrEmployeeStatsVo stats = employeeRepository.stats(scope, today,
                today.plusDays(HrEmployeeContract.EXPIRING_DAYS));
        if (stats == null) {
            stats = new HrEmployeeStatsVo();
            stats.setOnboard(0);
            stats.setPendingOnboard(0);
            stats.setContractExpiring(0);
            stats.setContractExpired(0);
        }
        return stats;
    }

    @Override
    public void saveEmployee(HrEmployeeSaveRequest request, Long operatorUserId, DataScope scope) {
        requireDeptInScope(request.getDeptId(), scope);
        HrEmployee employee = request.toEntity();
        validateMainFields(request);
        validateIdCard(employee.getIdCard(), null);
        SysUser account = validateAccount(request.getUserId(), null, scope);
        backfillFromAccount(employee, account);
        if (!hasText(employee.getName())) {
            throw new BusinessException(201, "姓名不能为空");
        }
        if (!hasText(employee.getPhone())) {
            throw new BusinessException(201, "手机号不能为空");
        }
        employee.setName(employee.getName().trim());
        employee.setPhone(employee.getPhone().trim());
        validateLeader(request.getLeaderId(), null, scope);
        requireDept(request.getDeptId());
        requirePost(request.getPostId());

        insertWithGeneratedNo(employee, operatorUserId, scope);
    }

    @Override
    @Transactional
    public void updateEmployee(HrEmployeeUpdateRequest request, DataScope scope) {
        HrEmployee existing = lockScopedEmployee(request.getId(), scope);
        if (!Objects.equals(request.getDeptId(), existing.getDeptId())) {
            requireDeptInScope(request.getDeptId(), scope);
        }
        validateMainFields(request);
        validateIdCard(blankToNull(request.getIdCard()), existing.getId());
        // 省略 userId 保留旧绑定；显式传值（含 null）才更新/清空（#500，同部门负责人语义）。
        boolean userIdSpecified = request.isUserIdSpecified();
        Long targetUserId = userIdSpecified ? request.getUserId() : existing.getUserId();
        boolean newBinding = userIdSpecified && !Objects.equals(targetUserId, existing.getUserId());
        if (newBinding && targetUserId != null) {
            validateAccount(targetUserId, existing.getId(), scope);
        }
        validateLeader(request.getLeaderId(), existing.getId(),
                Objects.equals(request.getLeaderId(), existing.getLeaderId()) ? DataScope.unrestricted() : scope);
        requireDept(request.getDeptId());
        requirePost(request.getPostId());

        try {
            nestedTransaction.executeWithoutResult(status -> employeeRepository.updateProfile(
                    existing.getId(),
                    new HrEmployeeRepository.ProfileUpdate(
                            request.getName().trim(),
                            request.getPhone().trim(),
                            request.getGender() == null ? 0 : request.getGender(),
                            request.getBirthday(),
                            blankToNull(request.getIdCard()),
                            blankToNull(request.getEmergencyContactName()),
                            blankToNull(request.getEmergencyContactPhone()),
                            request.getDeptId(),
                            request.getPostId(),
                            request.getLeaderId(),
                            request.getHireDate(),
                            request.getRemark() == null ? "" : request.getRemark().trim(),
                            targetUserId,
                            userIdSpecified)));
        } catch (DuplicateKeyException duplicate) {
            // 保存点已回滚：PG 上外层事务仍可用，继续按预查区分身份证/账号唯一冲突并给出命名 201。
            validateIdCard(blankToNull(request.getIdCard()), existing.getId());
            if (newBinding && targetUserId != null) {
                validateAccount(targetUserId, existing.getId(), scope);
            }
            throw duplicate;
        }

        boolean organizationChanged = !Objects.equals(request.getDeptId(), existing.getDeptId())
                || !Objects.equals(request.getPostId(), existing.getPostId());
        if (newBinding && targetUserId != null) {
            mirrorAccountNamePhone(employeeRepository.getById(existing.getId()));
        }
        if (targetUserId != null && (organizationChanged || newBinding)) {
            sysUserService.syncUserOrganizationFromArchive(
                    targetUserId, request.getDeptId(), request.getPostId());
        }
    }

    @Override
    @Transactional
    public void rehire(Long id, HrEmployeeRehireRequest request, Long operatorUserId, DataScope scope) {
        HrEmployee existing = lockScopedEmployee(id, scope);
        if (existing.getStatus() == null || existing.getStatus() != HrEmployee.STATUS_RESIGNED) {
            throw new BusinessException(201, "仅在离职档案上办理再入职");
        }
        if (!Objects.equals(request.getDeptId(), existing.getDeptId())) {
            requireDeptInScope(request.getDeptId(), scope);
        }
        requireDept(request.getDeptId());
        requirePost(request.getPostId());
        validateLeader(request.getLeaderId(), existing.getId(),
                Objects.equals(request.getLeaderId(), existing.getLeaderId()) ? DataScope.unrestricted() : scope);
        if (request.getHireDate() == null) {
            throw new BusinessException(201, "入职日期不能为空");
        }

        int rehired = employeeRepository.markRehired(existing.getId(), request.getHireDate(),
                request.getDeptId(), request.getPostId(), request.getLeaderId(),
                request.getRemark() == null ? "" : request.getRemark().trim());
        if (rehired == 0) {
            throw new BusinessException(201, "仅在离职档案上办理再入职");
        }

        HrEmployee updated = employeeRepository.getById(existing.getId());
        writeEntryChange(updated, operatorUserId);
        // 组织归属镜像到账号；账号启用是用户管理页的显式动作（ADR 0071）。
        if (updated.getUserId() != null) {
            sysUserService.syncUserOrganizationFromArchive(
                    updated.getUserId(), updated.getDeptId(), updated.getPostId());
        }
    }

    @Override
    @Transactional
    public void removeEmployee(Long id, DataScope scope) {
        HrEmployee existing = lockScopedEmployee(id, scope);
        if (existing.getUserId() != null) {
            throw new BusinessException(201, "该员工已关联账号，不允许删除");
        }
        if (contractRepository.existsAliveByEmployeeId(id)) {
            throw new BusinessException(201, "该员工存在劳动合同，不允许删除");
        }
        if (transferRepository.existsByEmployeeId(id) || resignRepository.existsByEmployeeId(id)) {
            throw new BusinessException(201, "该员工存在人事单据，不允许删除");
        }
        if (changeRepository.existsNonEntryByEmployeeId(id)) {
            throw new BusinessException(201, "该员工存在入职之外的人事异动，不允许删除");
        }
        // 释放身份证唯一索引（ADR 0071：与用户删名同一做法），工号不回收。
        if (!employeeRepository.removeById(id)) {
            throw new BusinessException(201, "员工档案不存在");
        }
        employeeRepository.releaseIdCard(id);
    }

    @Override
    public List<HrEmployeeAccountVo> bindableAccounts(Long employeeId, DataScope scope) {
        if (employeeId != null) {
            scopeGuard.require(employeeId, scope);
        }
        return employeeRepository.bindableAccounts(employeeId, scope);
    }

    @Override
    public List<HrEmployeeVo> leaderOptions(Long excludeId, DataScope scope) {
        return employeeRepository.leaderOptions(excludeId, scope);
    }

    /** 启用部门树：停用部门连同其下级一并去掉，表单只可选启用部门（语义在服务层）。 */
    @Override
    public List<SysDept> enabledDeptTree() {
        return enabledDepts(sysDeptService.findTree());
    }

    @Override
    public List<HrContractVo> contracts(Long employeeId, DataScope scope) {
        // 员工详情端点先按档案页语义校验范围（范围外 201 员工档案不存在），再复用合同域的按员工读。
        scopeGuard.require(employeeId, scope);
        return hrContractService.byEmployee(employeeId, scope);
    }

    private static List<SysDept> enabledDepts(List<SysDept> nodes) {
        if (nodes == null) {
            return List.of();
        }
        return nodes.stream()
                .filter(node -> node.getStatus() != null && node.getStatus() == 1)
                .peek(node -> node.setChildren(enabledDepts(node.getChildren())))
                .toList();
    }

    /** 主档字段的跨字段校验：性别值域、生日不晚于今天、紧急联系人成对。 */
    private void validateMainFields(HrEmployeeRequest request) {
        Integer gender = request.getGender();
        if (gender != null && gender != 0 && gender != 1 && gender != 2) {
            throw new BusinessException(201, "性别取值不正确");
        }
        if (request.getBirthday() != null && request.getBirthday().isAfter(LocalDate.now())) {
            throw new BusinessException(201, "生日不能晚于今天");
        }
        boolean hasName = hasText(request.getEmergencyContactName());
        boolean hasPhone = hasText(request.getEmergencyContactPhone());
        if (hasName != hasPhone) {
            throw new BusinessException(201, "紧急联系人姓名与电话必须同时填写");
        }
    }

    private void requireDeptInScope(Long deptId, DataScope scope) {
        if (scope == null) {
            throw new BusinessException(201, "目标部门不在数据范围内");
        }
        if (!scope.isUnrestricted() && (deptId == null || !scope.getDeptIds().contains(deptId))) {
            throw new BusinessException(201, "目标部门不在数据范围内");
        }
    }

    /**
     * 行锁读存活档案并核对数据范围。{@code SELECT ... FOR UPDATE} 必须是事务内第一条 DB 查询
     * （CODING_STANDARDS「并发与事务」）：InnoDB REPEATABLE READ 下获锁前的普通 SELECT 会提前
     * 建立读视图，后到者获锁后仍会读到对手提交前的旧快照；先锁再按范围读，范围判定仍由
     * {@link HrEmployeeScopeGuard} 唯一拥有。
     */
    private HrEmployee lockScopedEmployee(Long id, DataScope scope) {
        HrEmployee locked = id == null ? null : employeeRepository.findByIdForUpdate(id);
        if (locked == null) {
            throw new BusinessException(201, "员工档案不存在");
        }
        scopeGuard.require(id, scope);
        return locked;
    }

    private void validateIdCard(String idCard, Long selfId) {
        if (idCard == null) {
            return;
        }
        if (!ID_CARD.matcher(idCard).matches()) {
            throw new BusinessException(201, "身份证号格式不正确");
        }
        if (employeeRepository.existsByIdCardExcluding(idCard, selfId)) {
            throw new BusinessException(201, "身份证号已存在");
        }
    }

    /** 绑定账号校验：存在、启用、落在数据范围内、未被其他未删除档案占用（编辑时排除自身）。 */
    private SysUser validateAccount(Long userId, Long selfId, DataScope scope) {
        if (userId == null) {
            return null;
        }
        SysUser account = sysUserService.getById(userId);
        if (account == null) {
            throw new BusinessException(201, "账号不存在");
        }
        if (scope == null) {
            throw new BusinessException(201, "账号不存在");
        }
        if (!scope.isUnrestricted()) {
            boolean inDept = account.getDeptId() != null && scope.getDeptIds().contains(account.getDeptId());
            boolean isSelf = Objects.equals(account.getId(), scope.getSelfUserId());
            if (!inDept && !isSelf) {
                throw new BusinessException(201, "账号不存在");
            }
        }
        if (account.getStatus() == null || account.getStatus() != 1) {
            throw new BusinessException(201, "账号已停用");
        }
        if (employeeRepository.existsByUserIdExcluding(userId, selfId)) {
            throw new BusinessException(201, "该账号已绑定其他员工档案");
        }
        return account;
    }

    /** 绑定账号时档案留空则从账号回填（一次性镜像，不覆盖档案已填值，ADR 0071）。 */
    private static void backfillFromAccount(HrEmployee employee, SysUser account) {
        if (account == null) {
            return;
        }
        if (!hasText(employee.getName()) && hasText(account.getName())) {
            employee.setName(account.getName().trim());
        }
        if (!hasText(employee.getPhone()) && hasText(account.getPhone())) {
            employee.setPhone(account.getPhone().trim());
        }
    }

    private void validateLeader(Long leaderId, Long selfId, DataScope scope) {
        if (leaderId == null) {
            return;
        }
        if (selfId != null && leaderId.equals(selfId)) {
            throw new BusinessException(201, "直属上级不能是自己");
        }
        HrEmployee leader = employeeRepository.getById(leaderId);
        if (leader == null || leader.getStatus() == null
                || leader.getStatus() != HrEmployee.STATUS_ACTIVE) {
            throw new BusinessException(201, "直属上级必须是在职员工");
        }
        if (scope == null || (!scope.isUnrestricted() && employeeRepository.findScopedDetail(
                leaderId, scope, LocalDate.now(), LocalDate.now().plusDays(HrEmployeeContract.EXPIRING_DAYS)) == null)) {
            throw new BusinessException(201, "直属上级不在数据范围内");
        }
    }

    private void requireDept(Long deptId) {
        SysDept dept = deptId == null ? null : sysDeptService.getById(deptId);
        if (dept == null) {
            throw new BusinessException(201, "部门不存在");
        }
        if (dept.getStatus() == null || dept.getStatus() != 1) {
            throw new BusinessException(201, "部门已停用");
        }
    }

    private void requirePost(Long postId) {
        SysPost post = postId == null ? null : sysPostService.getById(postId);
        if (post == null) {
            throw new BusinessException(201, "岗位不存在");
        }
        if (post.getStatus() == null || post.getStatus() != 1) {
            throw new BusinessException(201, "主岗位已停用");
        }
    }

    /**
     * 工号递增生成（EMP0001 起）：每次重试独立 {@code REQUIRES_NEW} 事务，让
     * {@code selectMaxEmployeeNo} 成为新事务内第一条查询并看到最新已提交工号
     * （避免 InnoDB REPEATABLE READ 同事务重读旧快照）。
     */
    private HrEmployee insertWithGeneratedNo(HrEmployee employee, Long operatorUserId, DataScope scope) {
        for (int attempt = 0; attempt < EMPLOYEE_NO_RETRIES; attempt++) {
            try {
                return transactions.execute(status -> {
                    employee.setId(null);
                    employee.setEmployeeNo(nextEmployeeNo());
                    employeeRepository.save(employee);
                    HrEmployee saved = employeeRepository.getById(employee.getId());
                    if (saved.getUserId() != null) {
                        mirrorAccountNamePhone(saved);
                        sysUserService.syncUserOrganizationFromArchive(
                                saved.getUserId(), saved.getDeptId(), saved.getPostId());
                    }
                    writeEntryChange(saved, operatorUserId);
                    return saved;
                });
            } catch (DuplicateKeyException duplicate) {
                employee.setId(null);
                // 若实际撞的是身份证或账号唯一约束（非工号），立即抛命名 201 而不再无效重试。
                validateIdCard(employee.getIdCard(), null);
                validateAccount(employee.getUserId(), null, scope);
            }
        }
        throw new BusinessException(201, "工号生成冲突，请重试");
    }

    private String nextEmployeeNo() {
        String max = employeeRepository.maxEmployeeNo();
        int next = 1;
        if (max != null && max.length() > 3) {
            try {
                next = Integer.parseInt(max.substring(3)) + 1;
            } catch (NumberFormatException ignored) {
                next = 1;
            }
        }
        return String.format("EMP%0" + EMPLOYEE_NO_BASE + "d", next);
    }

    /** 绑定账号时的姓名/手机一次性镜像：只填空值，不覆盖账号已有资料（ADR 0071）。 */
    private void mirrorAccountNamePhone(HrEmployee employee) {
        if (employee == null || employee.getUserId() == null) {
            return;
        }
        SysUser account = sysUserService.getById(employee.getUserId());
        if (account == null) {
            return;
        }
        boolean nameBlank = !hasText(account.getName());
        boolean phoneBlank = !hasText(account.getPhone());
        if (!nameBlank && !phoneBlank) {
            return;
        }
        SysUser patch = new SysUser();
        patch.setId(account.getId());
        if (nameBlank && hasText(employee.getName())) {
            patch.setName(employee.getName().trim());
        }
        if (phoneBlank && hasText(employee.getPhone())) {
            patch.setPhone(employee.getPhone().trim());
        }
        // postIds 传 null 表示保留既有岗位；这里只补资料字段。
        sysUserService.updateUser(patch, null, null);
    }

    private void writeEntryChange(HrEmployee employee, Long operatorUserId) {
        HrEmployeeChange change = new HrEmployeeChange();
        change.setEmployeeId(employee.getId());
        change.setUserId(employee.getUserId());
        change.setChangeType(HrEmployeeChange.TYPE_ENTRY);
        change.setDeptId(employee.getDeptId());
        change.setPostId(employee.getPostId());
        change.setEffectiveDate(employee.getHireDate());
        change.setOperatorUserId(operatorUserId == null ? 0L : operatorUserId);
        changeRepository.save(change);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
