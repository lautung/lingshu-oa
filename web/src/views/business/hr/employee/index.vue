<template>
  <div class="ls-page config-page">
    <PageHeader
      title="员工档案"
      subtitle="组织归属由档案维护：建档/编辑/再入职同事务回写账号；离职与调岗走单据"
    >
      <template #actions>
        <el-button v-hasPermi="permissions.add" type="primary" @click="openCreate">
          新建档案
        </el-button>
      </template>
    </PageHeader>

    <!-- 统计卡：在职 / 待入职 / 合同 30 天内到期 / 合同已到期（#378，与列表同一数据范围）。 -->
    <dl class="ls-kpi-grid-4 employee-stats">
      <div v-for="tile in statsTiles" :key="tile.label" class="ls-kpi-tile">
        <dt>{{ tile.label }}</dt>
        <dd class="ls-tnum">{{ tile.value }}</dd>
      </div>
    </dl>

    <section class="ls-filter-card">
      <el-form :inline="true" class="ls-filter-form filter-form" @submit.prevent="search">
        <el-form-item label="关键字">
          <el-input v-model="keyword" placeholder="工号 / 姓名 / 手机" clearable />
        </el-form-item>
        <el-form-item label="部门">
          <el-tree-select
            v-model="deptId"
            :data="deptTree"
            :props="{ label: 'name', children: 'children' }"
            node-key="id"
            check-strictly
            clearable
            default-expand-all
            placeholder="全部部门"
            style="width: 180px"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="statusFilter" clearable placeholder="全部" style="width: 120px">
            <el-option
              v-for="option in statusOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="合同">
          <el-select v-model="contractFilter" clearable placeholder="全部" style="width: 160px">
            <el-option
              v-for="option in contractOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item class="ls-filter-actions">
          <el-button type="primary" @click="search">搜索</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </section>

    <ListLoadError :status="view.status" :error="view.error" @retry="list.retry" />

    <DataCard no-padding>
      <div class="ls-table-scroll">
        <el-table v-loading="view.status === 'loading'" :data="rows" :empty-text="emptyText" stripe>
          <el-table-column prop="employeeNo" label="工号" width="110" />
          <el-table-column prop="name" label="姓名" width="110" />
          <el-table-column prop="username" label="账号" min-width="130">
            <template #default="scope">{{ scope.row.username || '—' }}</template>
          </el-table-column>
          <el-table-column prop="phone" label="手机" min-width="130">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.phone || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="deptName" label="部门" min-width="130" show-overflow-tooltip />
          <el-table-column prop="postName" label="主岗位" min-width="120" show-overflow-tooltip />
          <el-table-column prop="hireDate" label="入职日期" width="120">
            <template #default="scope">
              <span class="ls-tnum">{{ scope.row.hireDate || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="110" align="center">
            <template #default="scope">
              <el-tag :type="statusTagType(scope.row)" size="small">
                {{ scope.row.statusLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="合同" width="110" align="center">
            <template #default="scope">
              <el-tag v-if="scope.row.contractExpiring" type="warning" size="small">
                30 天内到期
              </el-tag>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="260" align="center">
            <template #default="scope">
              <el-button
                link
                type="primary"
                :loading="detailLoadingId === scope.row.id"
                @click="openDetail(scope.row.id)"
                >详情</el-button
              >
              <el-button
                v-hasPermi="permissions.edit"
                link
                type="primary"
                :loading="editLoadingId === scope.row.id"
                @click="openEdit(scope.row)"
              >
                编辑
              </el-button>
              <el-button
                v-if="scope.row.status === 0"
                v-hasPermi="permissions.rehire"
                link
                type="success"
                :loading="rehireLoadingId === scope.row.id"
                @click="openRehire(scope.row)"
              >
                再入职
              </el-button>
              <el-button
                v-hasPermi="permissions.remove"
                link
                type="danger"
                @click="remove(scope.row.id)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <template #footer>
        <ListPagination
          :page="view.page"
          :size="view.size"
          :total="view.total"
          @page-change="list.handlePageChange"
          @size-change="list.handleSizeChange"
        />
      </template>
    </DataCard>

    <!-- 详情抽屉 -->
    <el-drawer
      v-model="drawerVisible"
      :append-to-body="false"
      size="min(560px, 94vw)"
      destroy-on-close
      @closed="closeDetail"
    >
      <template #header>
        <h3 v-if="selected" class="detail-title">
          {{ selected.name }}（{{ selected.employeeNo }}）
        </h3>
      </template>

      <template v-if="selected">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="工号">{{ selected.employeeNo }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ selected.statusLabel }}</el-descriptions-item>
          <el-descriptions-item label="姓名">{{ selected.name }}</el-descriptions-item>
          <el-descriptions-item label="性别">{{
            genderLabel(selected.gender)
          }}</el-descriptions-item>
          <el-descriptions-item label="手机">{{ selected.phone }}</el-descriptions-item>
          <el-descriptions-item label="生日">{{ selected.birthday || '—' }}</el-descriptions-item>
          <el-descriptions-item label="身份证号">
            {{ selected.idCard || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="入职日期">{{ selected.hireDate }}</el-descriptions-item>
          <el-descriptions-item label="部门">{{ selected.deptName }}</el-descriptions-item>
          <el-descriptions-item label="主岗位">{{ selected.postName }}</el-descriptions-item>
          <el-descriptions-item label="直属上级">
            {{ selected.leaderName || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="关联账号">
            {{ selected.username || '未绑定' }}
          </el-descriptions-item>
          <el-descriptions-item label="紧急联系人">
            {{ selected.emergencyContactName || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="紧急联系电话">
            {{ selected.emergencyContactPhone || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="离职日期">
            {{ selected.leaveDate || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="备注">{{ selected.remark || '—' }}</el-descriptions-item>
        </el-descriptions>

        <!-- 人事单据区（#379）：草稿/拒绝/撤回可改可重提可删；审批中/通过只读并可跳审批详情。 -->
        <section class="detail-section">
          <h4 class="detail-section-title">
            人事单据
            <span class="doc-actions">
              <el-button
                v-if="selected.status === 1"
                v-hasPermi="permissions.transfer"
                link
                type="primary"
                @click="openTransfer(selected)"
              >
                发起调岗
              </el-button>
              <el-button
                v-if="selected.status === 1"
                v-hasPermi="permissions.resign"
                link
                type="danger"
                @click="openResign(selected)"
              >
                发起离职
              </el-button>
            </span>
          </h4>

          <el-table
            :data="employeeTransfers"
            :empty-text="documentsLoading ? '' : '暂无调岗单'"
            size="small"
            stripe
          >
            <el-table-column label="类型" width="80">
              <template #default>调岗</template>
            </el-table-column>
            <el-table-column label="变更" min-width="200" show-overflow-tooltip>
              <template #default="scope">{{ scope.row.detailText }}</template>
            </el-table-column>
            <el-table-column label="状态" width="100" align="center">
              <template #default="scope">
                <el-tag :type="scope.row.statusTagType" size="small">
                  {{ scope.row.statusLabel }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="170" align="center">
              <template #default="scope">
                <el-button
                  v-if="scope.row.editable"
                  v-hasPermi="permissions.transfer"
                  link
                  type="primary"
                  @click="editTransfer(scope.row)"
                >
                  编辑
                </el-button>
                <el-button
                  v-if="scope.row.submittable"
                  v-hasPermi="permissions.transfer"
                  link
                  type="success"
                  @click="submitTransferRow(scope.row)"
                >
                  重提
                </el-button>
                <el-button
                  v-if="scope.row.canDelete"
                  v-hasPermi="permissions.transfer"
                  link
                  type="danger"
                  @click="removeTransferRow(scope.row)"
                >
                  删除
                </el-button>
                <el-button
                  v-if="scope.row.approval && scope.row.approval.processId"
                  link
                  type="primary"
                  @click="openApproval(scope.row)"
                >
                  审批详情
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <el-table
            :data="employeeResigns"
            :empty-text="documentsLoading ? '' : '暂无离职单'"
            size="small"
            stripe
            class="documents-second"
          >
            <el-table-column label="类型" width="80">
              <template #default>离职</template>
            </el-table-column>
            <el-table-column label="变更" min-width="200" show-overflow-tooltip>
              <template #default="scope">{{ scope.row.detailText }}</template>
            </el-table-column>
            <el-table-column label="状态" width="100" align="center">
              <template #default="scope">
                <el-tag :type="scope.row.statusTagType" size="small">
                  {{ scope.row.statusLabel }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="170" align="center">
              <template #default="scope">
                <el-button
                  v-if="scope.row.editable"
                  v-hasPermi="permissions.resign"
                  link
                  type="primary"
                  @click="editResign(scope.row)"
                >
                  编辑
                </el-button>
                <el-button
                  v-if="scope.row.submittable"
                  v-hasPermi="permissions.resign"
                  link
                  type="success"
                  @click="submitResignRow(scope.row)"
                >
                  重提
                </el-button>
                <el-button
                  v-if="scope.row.canDelete"
                  v-hasPermi="permissions.resign"
                  link
                  type="danger"
                  @click="removeResignRow(scope.row)"
                >
                  删除
                </el-button>
                <el-button
                  v-if="scope.row.approval && scope.row.approval.processId"
                  link
                  type="primary"
                  @click="openApproval(scope.row)"
                >
                  审批详情
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </section>

        <!-- 合同区（#378）：按员工读同一档数据范围；只读展示，管理动作在劳动合同页。 -->
        <section class="detail-section">
          <h4 class="detail-section-title">劳动合同</h4>
          <el-table :data="employeeContracts" :empty-text="contractEmptyText" size="small" stripe>
            <el-table-column label="类型" width="100">
              <template #default="scope">{{ scope.row.contractTypeLabel }}</template>
            </el-table-column>
            <el-table-column prop="startDate" label="开始" width="110" />
            <el-table-column label="结束" width="110">
              <template #default="scope">{{ scope.row.endDate || '无固定期限' }}</template>
            </el-table-column>
            <el-table-column label="状态" min-width="150">
              <template #default="scope">
                <el-tag :type="contractTagType(scope.row)" size="small">
                  {{ scope.row.statusLabel }}
                </el-tag>
                <span v-if="contractRemainingText(scope.row)" class="ls-field-hint">
                  {{ contractRemainingText(scope.row) }}
                </span>
              </template>
            </el-table-column>
          </el-table>
        </section>
      </template>
    </el-drawer>

    <!-- 新建/编辑 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="640px" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="formRules" label-width="110px">
        <el-form-item label="姓名" prop="name">
          <el-input v-model="form.name" maxlength="20" />
        </el-form-item>
        <el-form-item label="手机" prop="phone">
          <el-input v-model="form.phone" maxlength="20" />
        </el-form-item>
        <el-form-item label="入职日期" prop="hireDate">
          <el-date-picker
            v-model="form.hireDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="选择日期"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="部门" prop="deptId">
          <el-tree-select
            v-model="form.deptId"
            :data="deptTree"
            :props="{ label: 'name', children: 'children' }"
            node-key="id"
            check-strictly
            default-expand-all
            placeholder="选择启用部门"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="主岗位" prop="postId">
          <el-select v-model="form.postId" clearable placeholder="选择启用岗位" style="width: 100%">
            <el-option
              v-for="post in postOptions"
              :key="post.id"
              :label="post.name"
              :value="post.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="直属上级">
          <el-select
            v-model="form.leaderId"
            clearable
            filterable
            placeholder="选择在职员工"
            style="width: 100%"
          >
            <el-option
              v-for="leader in leaderOptions"
              :key="leader.id"
              :label="leader.label"
              :value="leader.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="绑定账号">
          <el-select
            v-model="form.userId"
            :value-on-clear="null"
            clearable
            filterable
            placeholder="可留空，稍后再绑"
            style="width: 100%"
          >
            <el-option
              v-for="account in accountOptions"
              :key="account.id"
              :label="account.label"
              :value="account.id"
            />
          </el-select>
          <span class="ls-field-hint">绑定后账号的部门与岗位由档案维护</span>
        </el-form-item>
        <el-form-item label="性别" prop="gender">
          <el-radio-group v-model="form.gender">
            <el-radio v-for="option in genderOptions" :key="option.value" :value="option.value">
              {{ option.label }}
            </el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="生日" prop="birthday">
          <el-date-picker
            v-model="form.birthday"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="选择日期"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="身份证号" prop="idCard">
          <el-input v-model="form.idCard" maxlength="18" />
        </el-form-item>
        <el-form-item label="紧急联系人" prop="emergencyContactName">
          <el-input v-model="form.emergencyContactName" placeholder="姓名" maxlength="20" />
        </el-form-item>
        <el-form-item label="紧急联系电话" prop="emergencyContactPhone">
          <el-input v-model="form.emergencyContactPhone" placeholder="电话" maxlength="20" />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div>
          <el-button @click="dialogVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="save">确定</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 发起/编辑调岗 -->
    <el-dialog
      v-model="transferVisible"
      :title="transferDialogTitle"
      width="520px"
      destroy-on-close
    >
      <el-form
        ref="transferFormRef"
        :model="transferForm"
        :rules="transferRules"
        label-width="100px"
      >
        <el-form-item label="新部门" prop="newDeptId">
          <el-tree-select
            v-model="transferForm.newDeptId"
            :data="deptTree"
            :props="{ label: 'name', children: 'children' }"
            node-key="id"
            check-strictly
            default-expand-all
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="新岗位" prop="newPostId">
          <el-select v-model="transferForm.newPostId" style="width: 100%">
            <el-option
              v-for="post in postOptions"
              :key="post.id"
              :label="post.name"
              :value="post.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="生效日期" prop="effectiveDate">
          <el-date-picker
            v-model="transferForm.effectiveDate"
            type="date"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="原因" prop="reason">
          <el-input v-model="transferForm.reason" type="textarea" :rows="2" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div>
          <el-button @click="transferVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="saveTransferDraft"
            >保存草稿</el-button
          >
        </div>
      </template>
    </el-dialog>

    <!-- 发起/编辑离职 -->
    <el-dialog v-model="resignVisible" :title="resignDialogTitle" width="520px" destroy-on-close>
      <el-form ref="resignFormRef" :model="resignForm" :rules="resignRules" label-width="100px">
        <el-form-item label="离职日期" prop="leaveDate">
          <el-date-picker
            v-model="resignForm.leaveDate"
            type="date"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="离职原因" prop="reasonCode">
          <el-select v-model="resignForm.reasonCode" style="width: 100%">
            <el-option
              v-for="option in resignReasonOptions"
              :key="option.dictValue"
              :label="option.dictLabel"
              :value="option.dictValue"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="交接说明" prop="handoverNote">
          <el-input v-model="resignForm.handoverNote" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>
      </el-form>
      <p class="ls-dialog-hint">审批通过后档案置离职，并立即停用关联账号（不按日期延后）。</p>
      <template #footer>
        <div>
          <el-button @click="resignVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="saveResignDraft">保存草稿</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 再入职 -->
    <el-dialog v-model="rehireVisible" title="员工再入职" width="520px" destroy-on-close>
      <el-form ref="rehireFormRef" :model="rehireForm" :rules="rehireRules" label-width="100px">
        <el-form-item label="入职日期" prop="hireDate">
          <el-date-picker
            v-model="rehireForm.hireDate"
            type="date"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="部门" prop="deptId">
          <el-tree-select
            v-model="rehireForm.deptId"
            :data="deptTree"
            :props="{ label: 'name', children: 'children' }"
            node-key="id"
            check-strictly
            default-expand-all
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="主岗位" prop="postId">
          <el-select v-model="rehireForm.postId" style="width: 100%">
            <el-option
              v-for="post in postOptions"
              :key="post.id"
              :label="post.name"
              :value="post.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="直属上级">
          <el-select v-model="rehireForm.leaderId" clearable filterable style="width: 100%">
            <el-option
              v-for="leader in leaderOptions"
              :key="leader.id"
              :label="leader.label"
              :value="leader.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="rehireForm.remark" type="textarea" :rows="2" maxlength="255" />
        </el-form-item>
      </el-form>
      <p class="ls-dialog-hint">
        再入职复用原工号，不自动启用关联账号；账号启用请到用户管理页操作。
      </p>
      <template #footer>
        <div>
          <el-button @click="rehireVisible = false">取消</el-button>
          <el-button type="primary" :disabled="saving" @click="submitRehire">确定</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
import { defineComponent, onBeforeUnmount } from 'vue'
import type { FormInstance } from 'element-plus'

import {
  fetchBindableAccounts,
  fetchContractsByEmployee,
  fetchEmployeeDepts,
  fetchEmployeePosts,
  fetchEmployeeStats,
  fetchLeaderOptions,
  getEmployee,
  rehireEmployee,
  removeEmployee,
  removeResign,
  removeTransfer,
  saveOrUpdateEmployee,
  saveResign,
  saveTransfer,
  submitResign,
  submitTransfer,
  updateResign,
  updateTransfer,
} from '@/api/hr'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import ListPagination from '@/components/ListPagination.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  CONTRACT_FILTER_OPTIONS,
  EMPLOYEE_STATUS_OPTIONS,
  GENDER_OPTIONS,
  HR_PERMISSIONS,
  contractRemainingText,
  contractTagType,
  employeeStatusTagType,
  emptyResignForm,
  emptyTransferForm,
  employeeFormRules,
  employeeListRequest,
  employeeQueryOf,
  emptyEmployeeForm,
  emptyRehireForm,
  genderLabel,
  newIdempotencyKey,
  presentAccountOptions,
  presentEmployeeForm,
  presentEmployeePostOptions,
  presentEmployeeRecord,
  presentEmployeeStats,
  presentEmployeeStatsTiles,
  presentLeaderOptions,
  presentResignForm,
  presentResignList,
  presentRehireForm,
  presentContractListPage,
  presentTransferForm,
  presentTransferList,
  rehireFormRules,
  resignFormRules,
  transferFormRules,
} from '@/config/hr'
import { loadDict } from '@/dict/use-dict'
import { WORK_LIST_KINDS, workDetailPath } from '@/router/paths'
import { createListPage } from '@/list/list-page'
import { listPageEffects } from '@/list/list-page-browser'
import { openRequestScope } from '@/request/request-scope'
import { createRequestGuard, createRequestSequence } from '@/utils/request-guard'
import { useUserStore } from '@/store/modules/user'
import type {
  DeptRecord,
  DictOption,
  EntityId,
  HrAccountOption,
  HrContractListItem,
  HrEmployeeForm,
  HrEmployeeListItem,
  HrEmployeeRecord,
  HrRehireForm,
  HrResignForm,
  HrResignListItem,
  HrResignRecord,
  HrTransferForm,
  HrTransferListItem,
  HrTransferRecord,
  PostOption,
  UserOption,
} from '@/types/domain'

/**
 * 员工档案（#377，ADR 0071）：统计卡 + 关键字/部门/状态筛选 + 列表 + 详情抽屉 +
 * 新建/编辑弹窗 + 再入职弹窗 + 录入错误删除。读端点只判页面 `/business/hr/employee`；
 * 写动作分别挂 hr:employee:add|edit|rehire|remove。数据范围由服务端五档过滤。
 */
export default defineComponent({
  name: 'HrEmployeePage',
  components: { DataCard, ListLoadError, ListPagination, PageHeader },
  setup() {
    const userStore = useUserStore()
    const recognition = userStore.recognition
    if (!recognition) throw new Error('认出 module 尚未接入')
    const list = createListPage<
      HrEmployeeRecord,
      HrEmployeeListItem,
      Record<string, string | number>
    >({
      openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
      toRequest: ({ page, size, query }) => employeeListRequest(page, size, query),
      present: (record) => presentEmployeeRecord(record),
      ...listPageEffects(),
    })
    onBeforeUnmount(() => list.release())
    const detailGuard = createRequestGuard<EntityId>()
    const editGuard = createRequestGuard<EntityId>()
    const rehireGuard = createRequestGuard<EntityId>()
    const contractsGuard = createRequestGuard()
    const accountsGuard = createRequestSequence()
    const leadersGuard = createRequestSequence()
    const reloadGuard = createRequestSequence()
    return {
      list,
      view: list.view,
      rows: list.rows,
      emptyText: list.emptyText,
      permissions: HR_PERMISSIONS,
      statusOptions: EMPLOYEE_STATUS_OPTIONS,
      genderOptions: GENDER_OPTIONS,
      contractOptions: CONTRACT_FILTER_OPTIONS,
      detailGuard,
      editGuard,
      rehireGuard,
      contractsGuard,
      accountsGuard,
      leadersGuard,
      reloadGuard,
    }
  },
  data() {
    return {
      keyword: '',
      deptId: '' as EntityId | '',
      statusFilter: '' as '' | number,
      contractFilter: '' as '' | 'expiring' | 'expired',
      stats: presentEmployeeStats(),
      deptTree: [] as DeptRecord[],
      postOptions: [] as PostOption[],
      accountOptions: [] as HrAccountOption[],
      leaderOptions: [] as UserOption[],
      dialogVisible: false,
      saving: false,
      form: emptyEmployeeForm(),
      drawerVisible: false,
      selected: null as HrEmployeeListItem | null,
      employeeContracts: [] as HrContractListItem[],
      rehireVisible: false,
      rehireTarget: null as EntityId | null,
      rehireForm: emptyRehireForm(),
      employeeTransfers: [] as HrTransferListItem[],
      employeeResigns: [] as HrResignListItem[],
      documentsLoading: false,
      resignReasonOptions: [] as DictOption[],
      transferVisible: false,
      transferForm: emptyTransferForm(),
      resignVisible: false,
      resignForm: emptyResignForm(),
    }
  },
  computed: {
    detailLoadingId(): EntityId | null {
      return this.detailGuard.state.loadingId
    },
    detailTargetId(): EntityId | null {
      return this.detailGuard.state.target
    },
    contractsLoading(): boolean {
      return this.contractsGuard.state.loading
    },
    editLoadingId(): EntityId | null {
      return this.editGuard.state.loadingId
    },
    rehireLoadingId(): EntityId | null {
      return this.rehireGuard.state.loadingId
    },
    statsTiles(): { label: string; value: number }[] {
      return presentEmployeeStatsTiles(this.stats)
    },
    contractEmptyText(): string {
      return this.contractsLoading ? '' : '暂无劳动合同'
    },
    dialogTitle(): string {
      return this.form.id ? '编辑员工档案' : '新建员工档案'
    },
    formRules() {
      return employeeFormRules(() => this.form)
    },
    rehireRules() {
      return rehireFormRules()
    },
    transferRules() {
      return transferFormRules()
    },
    resignRules() {
      return resignFormRules()
    },
    transferDialogTitle(): string {
      return this.transferForm.id ? '编辑调岗单' : '发起调岗'
    },
    resignDialogTitle(): string {
      return this.resignForm.id ? '编辑离职单' : '发起离职'
    },
  },
  mounted() {
    void this.loadOptions()
    void this.loadStats()
    void this.loadResignReasons()
  },
  methods: {
    genderLabel,
    contractTagType,
    contractRemainingText,
    statusTagType: employeeStatusTagType,
    async loadOptions(): Promise<void> {
      const [depts, posts] = await Promise.all([
        this.list.settle(fetchEmployeeDepts()),
        this.list.settle(fetchEmployeePosts()),
      ])
      this.deptTree = depts?.data || []
      this.postOptions = presentEmployeePostOptions(posts?.data || [])
    },
    async loadStats(): Promise<void> {
      const response = await this.list.settle(fetchEmployeeStats())
      this.stats = presentEmployeeStats(response?.data || {})
    },
    async loadAccounts(employeeId: EntityId | '' = ''): Promise<void> {
      const token = this.accountsGuard.next()
      const response = await this.list.settle(fetchBindableAccounts(employeeId))
      if (!this.accountsGuard.isCurrent(token)) return
      this.accountOptions = presentAccountOptions(response?.data || [])
    },
    async loadLeaders(employeeId: EntityId | '' = ''): Promise<void> {
      const token = this.leadersGuard.next()
      const response = await this.list.settle(fetchLeaderOptions(employeeId))
      if (!this.leadersGuard.isCurrent(token)) return
      this.leaderOptions = presentLeaderOptions(response?.data || [])
    },
    search(): void {
      this.list.search(
        employeeQueryOf({
          keyword: this.keyword,
          deptId: this.deptId,
          status: this.statusFilter,
          contractFilter: this.contractFilter,
        }),
      )
    },
    reset(): void {
      this.keyword = ''
      this.deptId = ''
      this.statusFilter = ''
      this.contractFilter = ''
      this.search()
    },
    async openDetail(id: EntityId): Promise<void> {
      const token = this.detailGuard.begin(id)
      if (token === null) return
      try {
        const response = await this.list.settle(getEmployee(id))
        if (!this.detailGuard.isCurrent(token)) return
        const data = response?.data
        if (!data) return
        this.selected = presentEmployeeRecord(data)
        this.drawerVisible = true
        await Promise.all([this.loadContracts(id), this.loadDocuments(data)])
      } finally {
        this.detailGuard.finish(token)
      }
    },

    /** 「人事单据」区：详情已带该员工的两类单据与最近审批摘要，投影即可。 */
    async loadDocuments(record: HrEmployeeRecord): Promise<void> {
      this.documentsLoading = true
      try {
        this.employeeTransfers = presentTransferList(record.transfers || [])
        this.employeeResigns = presentResignList(record.resigns || [])
      } finally {
        this.documentsLoading = false
      }
    },

    async loadResignReasons(): Promise<void> {
      try {
        this.resignReasonOptions = await loadDict('hr_resign_reason')
      } catch {
        this.resignReasonOptions = []
      }
    },

    openTransfer(row: Pick<HrEmployeeRecord, 'id'>): void {
      this.transferForm = emptyTransferForm(row.id as EntityId)
      this.transferVisible = true
    },

    editTransfer(row: HrTransferRecord & { employeeId?: EntityId | '' }): void {
      this.transferForm = presentTransferForm(row)
      this.transferVisible = true
    },

    async saveDocumentDraft(
      refName: string,
      request: () => Promise<{ message?: string }>,
      message: string,
      close: () => void,
    ): Promise<void> {
      if (!(await this.validateForm(refName))) return
      this.saving = true
      try {
        const saved = await this.list.runWrite(request, message)
        if (saved) {
          close()
          await this.reloadDocuments()
        }
      } finally {
        this.saving = false
      }
    },

    saveTransferDraft(): Promise<void> {
      const form = this.transferForm as HrTransferForm
      return this.saveDocumentDraft(
        'transferFormRef',
        () => (form.id ? updateTransfer(form) : saveTransfer(form)),
        '调岗单已保存',
        () => {
          this.transferVisible = false
        },
      )
    },

    submitTransferRow(row: { id?: EntityId | '' }): Promise<boolean | void> {
      return this.list
        .runWrite(() => submitTransfer(row.id as EntityId, newIdempotencyKey()), '调岗单已提交审批')
        .then(async (submitted) => {
          if (submitted) await this.reloadDocuments()
          return submitted
        })
    },

    removeTransferRow(row: { id?: EntityId | '' }) {
      return this.list
        .confirmRemove(
          '删除后不可恢复，是否继续?',
          () => removeTransfer(row.id as EntityId),
          '删除成功',
        )
        .then(async (removed) => {
          if (removed) await this.reloadDocuments()
          return removed
        })
    },

    openResign(row: Pick<HrEmployeeRecord, 'id'>): void {
      this.resignForm = emptyResignForm(row.id as EntityId)
      this.resignVisible = true
      void this.loadResignReasons()
    },

    editResign(row: HrResignRecord): void {
      this.resignForm = presentResignForm(row)
      this.resignVisible = true
      void this.loadResignReasons()
    },

    saveResignDraft(): Promise<void> {
      const form = this.resignForm as HrResignForm
      return this.saveDocumentDraft(
        'resignFormRef',
        () => (form.id ? updateResign(form) : saveResign(form)),
        '离职单已保存',
        () => {
          this.resignVisible = false
        },
      )
    },

    submitResignRow(row: { id?: EntityId | '' }): Promise<boolean | void> {
      return this.list
        .runWrite(() => submitResign(row.id as EntityId, newIdempotencyKey()), '离职单已提交审批')
        .then(async (submitted) => {
          if (submitted) await this.reloadDocuments()
          return submitted
        })
    },

    removeResignRow(row: { id?: EntityId | '' }) {
      return this.list
        .confirmRemove(
          '删除后不可恢复，是否继续?',
          () => removeResign(row.id as EntityId),
          '删除成功',
        )
        .then(async (removed) => {
          if (removed) await this.reloadDocuments()
          return removed
        })
    },

    /** 审批详情入口：走办事侧「已发起」审批详情（成员资格与可见性由 process 收口）。 */
    openApproval(row: { approval?: { processId?: EntityId } | null }): void {
      const processId = row.approval && row.approval.processId
      if (!processId) return
      this.$router.push(workDetailPath(WORK_LIST_KINDS.STARTED, { id: processId }))
    },

    async reloadDocuments(): Promise<void> {
      const id = this.selected ? this.selected.id : ''
      if (!id) return
      const token = this.reloadGuard.next()
      const response = await this.list.settle(getEmployee(id))
      if (!this.reloadGuard.isCurrent(token)) return
      if (this.selected?.id !== id) return
      const data = response?.data
      if (!data) return
      this.selected = presentEmployeeRecord(data)
      await this.loadDocuments(data)
    },
    async loadContracts(id: EntityId): Promise<void> {
      const token = this.contractsGuard.begin()
      if (token === null) return
      this.employeeContracts = []
      try {
        const response = await this.list.settle(fetchContractsByEmployee(id))
        if (!this.contractsGuard.isCurrent(token)) return
        if (this.detailTargetId !== id) return
        const data = response?.data
        if (!data) return
        this.employeeContracts = presentContractListPage({ records: data }).records
      } finally {
        this.contractsGuard.finish(token)
      }
    },
    closeDetail(): void {
      this.detailGuard.invalidate()
      this.contractsGuard.invalidate()
      this.reloadGuard.invalidate()
      this.selected = null
      this.employeeContracts = []
      this.employeeTransfers = []
      this.employeeResigns = []
    },
    async openCreate(): Promise<void> {
      this.editGuard.invalidate()
      this.rehireGuard.invalidate()
      this.accountsGuard.invalidate()
      this.leadersGuard.invalidate()
      this.form = emptyEmployeeForm()
      this.dialogVisible = true
      await Promise.all([this.loadAccounts(''), this.loadLeaders('')])
    },
    async openEdit(row: Pick<HrEmployeeRecord, 'id'>): Promise<void> {
      const id = row.id as EntityId
      const token = this.editGuard.begin(id)
      if (token === null) return
      this.rehireGuard.invalidate()
      this.accountsGuard.invalidate()
      this.leadersGuard.invalidate()
      try {
        const response = await this.list.settle(getEmployee(id))
        if (!this.editGuard.isCurrent(token)) return
        const data = response?.data
        if (!data) return
        this.form = presentEmployeeForm(data)
        this.dialogVisible = true
        await Promise.all([this.loadAccounts(id), this.loadLeaders(id)])
      } finally {
        this.editGuard.finish(token)
      }
    },
    async openRehire(row: Pick<HrEmployeeRecord, 'id'>): Promise<void> {
      const id = row.id as EntityId
      const token = this.rehireGuard.begin(id)
      if (token === null) return
      this.editGuard.invalidate()
      this.accountsGuard.invalidate()
      this.leadersGuard.invalidate()
      try {
        const response = await this.list.settle(getEmployee(id))
        if (!this.rehireGuard.isCurrent(token)) return
        const data = response?.data
        if (!data) return
        this.rehireTarget = id
        this.rehireForm = presentRehireForm(data)
        this.rehireVisible = true
        await this.loadLeaders(id)
      } finally {
        this.rehireGuard.finish(token)
      }
    },
    validateForm(refName: string): Promise<boolean> {
      const form = this.$refs[refName] as FormInstance | undefined
      if (!form) return Promise.resolve(false)
      return form
        .validate()
        .then(() => true)
        .catch(() => false)
    },
    async save(): Promise<void> {
      if (!(await this.validateForm('formRef'))) return
      this.saving = true
      try {
        const saved = await this.list.runWrite(
          () => saveOrUpdateEmployee(this.form as HrEmployeeForm),
          '操作成功',
        )
        if (saved) {
          this.dialogVisible = false
          await this.loadStats()
        }
      } finally {
        this.saving = false
      }
    },
    async submitRehire(): Promise<void> {
      const target = this.rehireTarget
      if (!target) return
      if (!(await this.validateForm('rehireFormRef'))) return
      this.saving = true
      try {
        const saved = await this.list.runWrite(
          () => rehireEmployee(target, this.rehireForm as HrRehireForm),
          '再入职成功',
        )
        if (saved) {
          this.rehireVisible = false
          this.rehireTarget = null
          await this.loadStats()
        }
      } finally {
        this.saving = false
      }
    },
    remove(id: EntityId) {
      return this.list
        .confirmRemove(
          '仅限录入错误删除：有账号/合同/单据或入职外异动的档案不能删除，是否继续?',
          () => removeEmployee(id),
          '删除成功',
        )
        .then(async (removed) => {
          if (removed) await this.loadStats()
          return removed
        })
    },
  },
})
</script>

<style lang="scss" scoped>
.employee-stats {
  grid-template-columns: repeat(4, minmax(0, 1fr));
}

.detail-section {
  margin-top: 16px;
}

.detail-section-title {
  margin: 0 0 8px;
  font-size: 14px;
  font-weight: 600;
}

.detail-title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
}

.doc-actions {
  margin-left: 12px;
}

.documents-second {
  margin-top: 8px;
}

@media (max-width: 720px) {
  .employee-stats {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
