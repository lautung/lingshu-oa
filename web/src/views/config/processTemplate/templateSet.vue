<template>
  <div v-if="edit" v-loading="state.phase === 'loading'" class="ls-page template-set-page">
    <PageHeader
      title="审批模板设置"
      subtitle="按四步向导配置基本设置、表单字段、流程设计与发布检查"
    >
      <template #actions>
        <div class="tools ls-toolbar-actions">
          <el-button
            v-if="state.step > 0"
            :disabled="!state.canNavigateSteps"
            @click="edit.previous()"
            >上一步</el-button
          >
          <el-button
            v-if="state.form.id"
            v-hasPermi="permissions.edit"
            type="primary"
            :disabled="state.step === 3 ? !state.canSave : !state.canNavigateSteps"
            @click="edit.next()"
          >
            {{ state.step === 3 ? '提交保存' : '下一步' }}
          </el-button>
          <el-button
            v-else
            v-hasPermi="permissions.add"
            type="primary"
            :disabled="state.step === 3 ? !state.canSave : !state.canNavigateSteps"
            @click="edit.next()"
          >
            {{ state.step === 3 ? '提交保存' : '下一步' }}
          </el-button>
          <el-button @click="edit.back()">返回</el-button>
        </div>
      </template>
    </PageHeader>

    <DataCard class="editor-meta-card">
      <div class="editor-meta" aria-label="当前模板信息">
        <span class="editor-meta__item">
          <span class="editor-meta__label">模板名称</span>
          <strong class="editor-meta__value">{{ state.form.name || '（未填写）' }}</strong>
        </span>
        <span class="editor-meta__item">
          <span class="editor-meta__label">版本</span>
          <strong class="editor-meta__value ls-tnum">V{{ state.form.versionNo ?? 1 }}</strong>
        </span>
        <span class="editor-meta__item">
          <span class="editor-meta__label">状态</span>
          <strong class="editor-meta__value">{{ templateStatusLabel(state.form.status) }}</strong>
        </span>
        <span class="editor-meta__item">
          <span class="editor-meta__label">启停</span>
          <strong class="editor-meta__value">{{ templateEnabledLabel(state.form) || '—' }}</strong>
        </span>
        <span class="editor-meta__item">
          <span class="editor-meta__label">流程来源</span>
          <strong class="editor-meta__value">{{ sourceLabel }}</strong>
        </span>
        <span v-if="state.currentVersionNo" class="editor-meta__item">
          <span class="editor-meta__label">当前生效</span>
          <strong class="editor-meta__value ls-tnum">V{{ state.currentVersionNo }}</strong>
        </span>
        <span v-if="state.form.restoredFromVersionNo" class="editor-meta__item">
          <span class="editor-meta__label">恢复来源</span>
          <strong class="editor-meta__value ls-tnum"
            >V{{ state.form.restoredFromVersionNo }}</strong
          >
        </span>
      </div>
      <div class="save-status-bar" aria-label="保存状态">
        <span
          v-if="saveStatusLabel"
          class="save-status"
          :class="`is-${state.saveStatus}`"
          role="status"
        >
          保存状态：{{ saveStatusLabel }}
        </span>
        <span v-if="autoSaveHint" class="save-status__hint">{{ autoSaveHint }}</span>
        <el-button
          v-if="state.form.processSource === 'VISUAL' && state.form.id"
          v-hasPermi="permissions.edit"
          size="small"
          :disabled="!state.canSave"
          :loading="state.phase === 'saving'"
          @click="edit.save()"
          >立即保存</el-button
        >
        <el-button
          v-else-if="state.form.processSource === 'VISUAL'"
          v-hasPermi="permissions.add"
          size="small"
          :disabled="!state.canSave"
          :loading="state.phase === 'saving'"
          @click="edit.save()"
          >立即保存</el-button
        >
      </div>
      <p
        v-if="state.currentVersionNo && state.currentVersionNo !== state.form.versionNo"
        class="version-hint"
        role="status"
      >
        当前生效版本 V{{ state.currentVersionNo }} 继续服务；发布成功后切换为 V{{
          state.form.versionNo
        }}。
      </p>
      <p v-if="state.form.templateEnabled === false" class="version-hint" role="status">
        模板当前为停用状态：不会接受新申请；仍可编辑未发布版本，发布后继续保持停用，需重新启用才开放新发起。
      </p>
      <p v-if="state.scheduleLocked" class="version-hint schedule-lock-hint" role="status">
        已预约发布（{{
          state.form.publishSchedule?.scheduledAt || '—'
        }}）：预约期间锁定未发布版本，取消预约后才能编辑；到期复验通过才会切换当前生效版本。
      </p>
      <p
        v-else-if="state.form.publishSchedule?.status === 'FAILED'"
        class="version-hint schedule-failed-hint"
        role="alert"
      >
        预约发布失败：{{
          state.form.publishSchedule?.failureReason || '请重新安排预约发布'
        }}。原生效版本保持不变，修复后可重新发布或预约。
      </p>
    </DataCard>

    <DataCard class="steps-card">
      <el-steps :active="state.step" finish-status="success" align-center>
        <el-step v-for="title in wizardSteps" :key="title" :title="title" />
      </el-steps>
    </DataCard>

    <div v-if="state.phase === 'uncertain'" class="result-panel" role="alert">
      <h2>模板保存结果待确认</h2>
      <p>{{ state.error }}。本次提交内容已保留，暂停修改与再次保存，不会自动重试。</p>
      <p>原保存仍可能生效；列表暂未找到目标内容也不能证明保存失败。</p>
      <div class="result-panel__actions">
        <el-button @click="edit.openList()">另开模板列表核实</el-button>
        <el-button type="warning" @click="edit.endEditing()">结束本次编辑</el-button>
      </div>
    </div>
    <div v-else-if="state.saveConflict" class="result-panel conflict-panel" role="alert">
      <h2>审批模板已被其他管理员更新</h2>
      <p>{{ state.error }}</p>
      <p>本页未保存内容已保留供对照，未覆盖他人修改，也不会自动合并；自动保存与手动保存已暂停。</p>
      <div class="result-panel__actions">
        <el-button type="primary" @click="edit.openLatest()">查看最新版本</el-button>
      </div>
    </div>
    <div v-else-if="state.error" class="result-panel" role="alert">
      <p>{{ state.error }}</p>
      <el-button v-if="state.phase === 'load-error'" @click="edit.reload()">重试读取</el-button>
      <el-button
        v-if="state.phase === 'design-error'"
        :disabled="state.capturing"
        @click="edit.retryDesigner()"
        >重试表单设计</el-button
      >
    </div>
    <p v-if="state.phase === 'saving'" role="status" class="saving-status">
      正在保存审批模板，本次提交内容已固定。离开不撤销已提交的保存。
    </p>

    <DataCard v-show="state.step === 0" class="step-pane" title="基本信息">
      <el-form
        label-width="100px"
        :disabled="!state.canEdit"
        :model="state.form"
        :rules="templateRules"
        class="basic-form"
      >
        <el-form-item label="审批类型" for="template-type" prop="processTypeId">
          <el-select
            id="template-type"
            :model-value="state.form.processTypeId"
            placeholder="请选择审批类型"
            @update:model-value="edit.updateBasic({ processTypeId: $event })"
          >
            <el-option
              v-for="item in state.types"
              :key="item.id"
              :label="item.name"
              :value="item.id ?? ''"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="审批名称" for="template-name" prop="name">
          <el-input
            id="template-name"
            :model-value="state.form.name"
            @update:model-value="edit.updateBasic({ name: $event })"
          />
        </el-form-item>
        <el-form-item label="模板用途" for="template-purpose" prop="purpose">
          <el-select
            id="template-purpose"
            :model-value="state.form.purpose"
            :disabled="!!state.form.purposeLocked"
            placeholder="请选择模板用途"
            @update:model-value="edit.updateBasic({ purpose: $event })"
          >
            <el-option
              v-for="item in TEMPLATE_PURPOSE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <p v-if="state.form.purposeLocked" class="field-hint">
            首次发布后模板用途固定，不能修改。
          </p>
        </el-form-item>
        <el-form-item
          v-if="state.form.purpose === 'BUSINESS'"
          label="业务类型"
          for="template-business-type"
          prop="businessType"
        >
          <el-select
            id="template-business-type"
            :model-value="state.form.businessType"
            :disabled="!!state.form.purposeLocked"
            placeholder="请选择业务类型"
            @update:model-value="edit.updateBasic({ businessType: $event })"
          >
            <el-option
              v-for="item in BUSINESS_TYPE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="审批图标" for="template-icon">
          <el-select
            id="template-icon"
            :model-value="state.form.iconUrl"
            placeholder="请选择审批图标"
            @update:model-value="edit.updateBasic({ iconUrl: $event })"
          >
            <el-option
              v-for="item in iconList"
              :key="item.tag + item.iconUrl"
              :label="item.tag"
              :value="item.iconUrl"
            >
              <img :src="item.iconUrl" class="template-icon" alt="" />
              <span>{{ item.tag }}</span>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="描述" for="template-description">
          <el-input
            id="template-description"
            :model-value="state.form.description"
            @update:model-value="edit.updateBasic({ description: $event })"
          />
        </el-form-item>
        <el-form-item label="流程来源" for="template-source">
          <el-select
            id="template-source"
            :model-value="state.form.processSource"
            :disabled="!state.canEdit || !!state.form.id"
            @update:model-value="edit.updateBasic({ processSource: $event })"
          >
            <el-option
              v-for="option in processSourceOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
          <p class="source-hint">
            首次保存后流程来源固定。可视化设计无需上传流程 zip，流程 zip 保留高级用户入口。
          </p>
        </el-form-item>
      </el-form>
    </DataCard>

    <DataCard v-show="state.step === 1" class="step-pane" title="表单设置">
      <div v-if="state.form.purpose === 'BUSINESS'" class="business-form-info">
        <p class="business-form-info__lead">
          业务单据审批由业务模块提供表单与取值，无需在此重复设计表单。
        </p>
        <p>
          业务类型：<strong>{{ businessTypeLabel }}</strong
          >。提交时服务端按业务单据重算并冻结条件字段快照，后续分流只读这份快照。
        </p>
        <p v-if="state.conditionCatalogError" role="alert" class="zip-error">
          {{ state.conditionCatalogError }}
        </p>
        <template v-if="state.conditionFields.length">
          <h3>可选条件字段</h3>
          <ul class="business-field-list" aria-label="业务条件字段">
            <li v-for="field in state.conditionFields" :key="field.field">
              <strong>{{ field.label }}</strong>
              <span>（{{ conditionFieldTypeLabel(field.type) }}）</span>
              <span class="business-field-list__ops">
                可用判断：{{
                  field.operators.length
                    ? field.operators.map(conditionOperatorLabel).join('、')
                    : '暂无'
                }}
              </span>
            </li>
          </ul>
        </template>
        <p v-else class="field-hint">该业务类型尚未声明可选条件字段。</p>
      </div>
      <div v-show="state.form.purpose !== 'BUSINESS'">
        <div class="designer-mobile-hint">
          提示：可视化表单设计器画布较宽，建议在桌面端宽屏环境下拖拽编排字段。
        </div>
        <div v-show="!inspectionDesign" v-inert="!state.canEdit">
          <fc-designer ref="designer" height="520px" />
        </div>
        <div v-if="inspectionDesign" class="submitted-form-preview" aria-label="本次提交的表单设计">
          <h3>本次提交的表单设计</h3>
          <form-create :rule="inspectionDesign.rule" :option="inspectionDesign.option" />
        </div>
      </div>
    </DataCard>

    <DataCard
      v-show="state.step === 2"
      class="step-pane"
      :title="state.form.processSource === 'VISUAL' ? '流程设计' : '流程设置与节点审批人'"
    >
      <p v-if="state.form.processSource === 'VISUAL'" class="designer-mobile-hint" role="status">
        提示：流程设计画布较宽，建议在桌面端操作；手机端可在抽屉中编辑节点属性。
      </p>
      <section
        v-if="state.form.processSource === 'VISUAL'"
        class="design-examples"
        aria-label="从范例创建"
      >
        <div class="design-examples__head">
          <h3>从范例创建</h3>
          <p class="design-examples__hint">
            仅复制流程结构；组织人员、角色、岗位与条件字段需自行绑定，未绑定时发布检查会阻断发布。
          </p>
        </div>
        <div class="design-examples__list">
          <el-button
            v-for="example in designExamples"
            :key="example.key"
            class="design-example"
            :disabled="!state.canEditDesign"
            :aria-label="`从范例创建：${example.name}`"
            @click="applyDesignExample(example.key)"
          >
            <strong class="design-example__name">{{ example.name }}</strong>
            <span class="design-example__desc">{{ example.description }}</span>
          </el-button>
        </div>
      </section>
      <section
        v-if="state.form.processSource === 'VISUAL'"
        class="design-batch"
        aria-label="节点批量操作"
      >
        <div class="design-batch__head">
          <h3>节点批量操作</h3>
          <p v-if="selectedDesignNodeIds.length" class="design-batch__hint">
            已选 {{ selectedDesignNodeIds.length }} 个同层连续节点
          </p>
          <p v-else class="design-batch__hint">
            在画布中勾选同层连续节点，可批量复制、跨分支移动或删除；不支持任意跨层多选。
          </p>
        </div>
        <template v-if="selectedDesignNodeIds.length">
          <div class="design-batch__actions">
            <el-button :disabled="!state.canEditDesign" @click="edit.copyDesignSelection()"
              >复制所选</el-button
            >
            <el-button
              type="danger"
              :disabled="!state.canEditDesign"
              @click="edit.removeDesignSelection()"
              >删除所选</el-button
            >
            <el-button :disabled="!state.canEditDesign" @click="edit.clearDesignSelection()"
              >取消选择</el-button
            >
          </div>
          <div class="design-move">
            <label for="design-move-target">跨分支移动目标</label>
            <el-select
              id="design-move-target"
              :model-value="designMoveTargetId"
              :disabled="!state.canEditDesign || !hasMovableDesignTargets"
              placeholder="选择目标位置"
              @update:model-value="edit.setDesignMoveTarget($event)"
            >
              <el-option
                v-for="target in designMoveTargets"
                :key="target.id"
                :label="target.valid ? target.label : `${target.label}（${target.reason}）`"
                :value="target.id"
                :disabled="!target.valid"
              />
            </el-select>
            <el-button
              :disabled="!state.canEditDesign || !designMovePreview?.valid"
              @click="edit.moveDesignSelection()"
              >移动所选</el-button
            >
          </div>
          <p
            v-if="designMovePreview"
            class="design-move__preview"
            role="status"
            aria-label="移动位置预览"
          >
            {{ designMovePreview.text }}
          </p>
          <p v-else-if="!hasMovableDesignTargets" class="design-move__preview" role="status">
            当前选择没有可移动的目标位置。
          </p>
          <p v-else class="design-move__preview" role="status">
            选择目标位置后预览插入位置，确认后再移动。
          </p>
        </template>
      </section>
      <section
        v-if="state.form.processSource === 'VISUAL'"
        class="design-fragments"
        aria-label="流程片段"
      >
        <div class="design-fragments__head">
          <h3>流程片段</h3>
          <p class="design-fragments__hint">
            把同层连续的审批节点或条件分支保存为片段，可在其他模板插入全新标识的独立副本；修改片段或任一副本互不影响，插入步骤在本审批实例内执行。
          </p>
        </div>
        <div class="design-fragment-save">
          <label for="design-fragment-name">片段名称</label>
          <el-input
            id="design-fragment-name"
            :model-value="state.designFragmentName"
            :disabled="!state.canEditDesign || state.designFragmentSaving"
            maxlength="100"
            placeholder="留空按所选节点命名"
            @update:model-value="edit.updateDesignFragmentName($event)"
          />
          <el-button
            :disabled="!state.canSaveDesignFragment"
            :loading="state.designFragmentSaving"
            @click="edit.saveDesignFragment()"
            >保存为片段</el-button
          >
        </div>
        <p class="design-fragments__selection" role="status">{{ designFragmentSelectionText }}</p>
        <p class="design-fragments__anchor" role="status">
          插入位置：{{ state.designFragmentAnchor.label }}
        </p>
        <p v-if="state.designFragmentError" class="design-fragments__error" role="alert">
          {{ state.designFragmentError }}
        </p>
        <div class="design-fragments__list" aria-label="已保存流程片段">
          <p v-if="state.designFragmentsStatus === 'loading'" class="design-fragments__empty">
            正在读取流程片段…
          </p>
          <div v-else-if="state.designFragmentsStatus === 'error'" role="alert">
            <span>{{ state.designFragmentsError || '流程片段读取失败，请重试' }}</span>
            <el-button size="small" @click="edit.loadDesignFragments()">重试读取</el-button>
          </div>
          <p v-else-if="state.designFragments.length === 0" class="design-fragments__empty">
            暂无已保存片段：在画布中勾选同层连续审批节点或条件分支后点击“保存为片段”。
          </p>
          <ul v-else class="design-fragment-list">
            <li
              v-for="fragment in state.designFragments"
              :key="fragment.id"
              class="design-fragment"
              :data-fragment-id="String(fragment.id)"
            >
              <span class="design-fragment__body">
                <strong class="design-fragment__name">{{ fragment.name }}</strong>
                <span class="design-fragment__summary">{{ fragment.summary }}</span>
              </span>
              <el-button
                size="small"
                :disabled="!state.canInsertDesignFragment"
                :loading="String(state.designFragmentInsertingId) === String(fragment.id)"
                :aria-label="`插入片段：${fragment.name}`"
                @click="edit.insertDesignFragment(fragment.id)"
                >插入片段</el-button
              >
              <el-button
                size="small"
                type="danger"
                :disabled="!state.canEditDesign || state.designFragmentDeletingId !== ''"
                :aria-label="`删除片段：${fragment.name}`"
                @click="edit.deleteDesignFragment(fragment.id)"
                >删除片段</el-button
              >
            </li>
          </ul>
          <p
            v-if="state.designFragmentsStatus === 'ready' && state.designFragmentsError"
            class="design-fragments__error"
            role="alert"
          >
            {{ state.designFragmentsError }}
          </p>
          <el-button
            v-if="state.canLoadMoreDesignFragments"
            size="small"
            :loading="state.designFragmentsLoadingMore"
            @click="edit.loadMoreDesignFragments()"
            >加载更多</el-button
          >
        </div>
      </section>
      <ProcessDesignCanvas
        v-if="state.form.processSource === 'VISUAL'"
        :design="canvasDesign"
        :selected-node-id="state.selectedNodeId"
        :selected-node-ids="selectedDesignNodeIds"
        :editable="state.canEditDesign"
        :can-undo="state.canUndoDesign"
        :can-redo="state.canRedoDesign"
        :roles="canvasRoles"
        :posts="canvasPosts"
        :users="canvasUsers"
        :condition-fields="state.conditionFields"
        :options-error="state.approverOptionsError"
        @add="edit.addDesignNode($event)"
        @add-condition="edit.addConditionNode($event)"
        @add-parallel="edit.addParallelNode($event)"
        @add-path-approval="edit.addDesignApprovalToPath"
        @add-path-condition="edit.addDesignConditionToPath"
        @rename-path="edit.renameDesignParallelPath"
        @remove-path="edit.removeDesignParallelPath"
        @add-path="edit.addDesignParallelPath"
        @select="edit.selectDesignNode($event)"
        @toggle-select="edit.toggleDesignNodeSelection($event)"
        @rename="edit.renameDesignNode"
        @approver="edit.updateDesignNodeApprover"
        @backup-approver="edit.updateDesignNodeBackupApprover"
        @approval-mode="edit.updateDesignNodeApprovalMode"
        @time-limit="edit.updateDesignNodeTimeLimit"
        @self-approval="edit.updateDesignNodeSelfApproval"
        @move-node="edit.moveDesignNode"
        @copy-node="edit.copyDesignNode"
        @remove-node="edit.removeDesignNode"
        @undo="edit.undoDesign"
        @redo="edit.redoDesign"
        @add-branch-approval="edit.addDesignApprovalToBranch"
        @add-condition-in-branch="edit.addDesignConditionToBranch"
        @add-branch="edit.addDesignBranch"
        @remove-branch="edit.removeDesignBranch"
        @move-branch="edit.moveDesignBranch"
        @reorder-branch="edit.reorderDesignBranch"
        @rename-branch="edit.renameDesignBranch"
        @update-condition="edit.updateBranchCondition"
        @add-branch-condition="edit.addBranchCondition"
        @add-branch-condition-group="edit.addBranchConditionGroup"
        @remove-branch-condition="edit.removeBranchCondition"
      />
      <template v-else>
        <div class="zip-upload-panel">
          <label v-hasPermi="permissions.upload" class="zip-label" for="template-zip"
            >选择流程 zip</label
          >
          <input
            v-hasPermi="permissions.upload"
            id="template-zip"
            type="file"
            accept=".zip,application/zip"
            :disabled="!state.canEdit"
            @change="selectZip"
          />
          <p class="zip-hint">只能上传 zip 压缩文件，且不超过 2048kb。</p>
          <p v-if="state.zipStatus === 'uploading'" role="status" class="zip-status">
            流程 zip 正在上传，完成前暂停保存；可重新选择文件。
          </p>
          <div v-if="state.uploadError" class="zip-error" role="alert">
            <p>流程 zip 上传失败：{{ state.uploadError }}</p>
            <el-button
              v-hasPermi="permissions.upload"
              :disabled="!state.canEdit"
              @click="edit.retryUpload()"
              >重试上传</el-button
            >
          </div>
          <p v-if="state.zip" role="status" class="zip-adopted">
            当前采用的流程 zip：{{ state.zip.name }}（{{ state.zip.path }}）
          </p>
          <p v-else-if="state.zipStatus === 'empty'" class="zip-empty">
            尚未采用流程 zip，请上传或明确恢复旧 zip。
          </p>
          <div class="zip-actions">
            <el-button
              v-if="state.zip || state.zipStatus === 'uploading' || state.zipStatus === 'error'"
              v-hasPermi="permissions.upload"
              :disabled="!state.canEdit"
              @click="edit.removeZip()"
              >移除当前选择</el-button
            >
            <el-button
              v-if="state.canRestoreZip"
              v-hasPermi="permissions.upload"
              @click="edit.restoreZip()"
              >恢复旧 zip</el-button
            >
          </div>
          <p class="zip-hint">
            上传成功仅表示流程 zip 已存储。提交保存后模板仍为未发布，另行发布成功后才可发起审批。
          </p>
        </div>

        <PackageReportPanel
          :report="state.packageReport"
          :status="state.packageReportStatus"
          :error="state.packageReportError"
          @retry="edit.retryPackageReport()"
        />

        <div class="approver-section">
          <h3>节点审批人配置</h3>
          <p class="approver-hint">
            此处规则将覆盖流程 zip 中的 assignee：未配置规则的节点沿用 BPMN 写死的 assignee。
          </p>
          <template v-if="!state.form.id">
            <p class="approver-hint">新建模板先提交保存，再从模板列表打开编辑后配置审批人。</p>
          </template>
          <template v-else>
            <p v-if="state.approverStatus === 'loading'" role="status">正在读取审批人配置…</p>
            <div v-else-if="state.approverStatus === 'error'" role="alert" class="zip-error">
              <p>{{ state.approverError }}</p>
              <el-button :disabled="state.capturing" @click="edit.retryApprovers()"
                >重试读取</el-button
              >
            </div>
            <template v-else>
              <p v-if="state.zipStatus !== 'ready'" class="approver-hint">
                上传流程 zip 后可配置各节点审批人。
              </p>
              <p v-else-if="state.zipUnparsable" role="alert" class="approver-missing">
                流程 zip 解析不出 BPMN 节点，保存后模板不可发布。
              </p>
              <p v-else-if="state.staleApproverKeys.length" role="alert" class="approver-missing">
                已保存的审批人规则包含新流程 zip 里不存在的节点（{{
                  state.staleApproverKeys.join('、')
                }}），保存审批人配置后将清除。
              </p>
              <p v-if="state.approverZipUnsaved" role="alert" class="approver-missing">
                当前流程 zip 尚未随模板提交保存，请先提交保存模板后再保存审批人配置。
              </p>
              <div
                v-for="row in state.approvers"
                v-show="state.zipStatus === 'ready'"
                :key="row.key"
                class="approver-row"
              >
                <span class="approver-node">{{ row.name }}</span>
                <el-select
                  :model-value="row.sourceType"
                  :disabled="!state.canEditApprovers"
                  placeholder="请选择审批人来源"
                  aria-label="审批人来源"
                  @update:model-value="edit.updateApprover(row.key, { sourceType: $event })"
                >
                  <el-option
                    v-for="option in approverSourceOptions"
                    :key="option.value"
                    :label="option.label"
                    :value="option.value"
                    :disabled="option.value === 'BPMN_ASSIGNEE' && !row.assignee"
                  />
                </el-select>
                <span v-if="row.sourceType === 'BPMN_ASSIGNEE'" class="approver-target">
                  写死审批人：{{ row.assignee || '（无）' }}
                </span>
                <el-select
                  v-else-if="row.sourceType === 'ROLE'"
                  :model-value="row.targetId"
                  :disabled="!state.canEditApprovers"
                  placeholder="请选择角色"
                  aria-label="角色目标"
                  @update:model-value="edit.updateApprover(row.key, { targetId: $event })"
                >
                  <el-option
                    v-for="option in state.approverRoles"
                    :key="option.id"
                    :label="option.name || String(option.id)"
                    :value="option.id"
                  />
                </el-select>
                <el-select
                  v-else-if="row.sourceType === 'POST'"
                  :model-value="row.targetId"
                  :disabled="!state.canEditApprovers"
                  placeholder="请选择岗位"
                  aria-label="岗位目标"
                  @update:model-value="edit.updateApprover(row.key, { targetId: $event })"
                >
                  <el-option
                    v-for="option in state.approverPosts"
                    :key="option.id"
                    :label="option.name || String(option.id)"
                    :value="option.id"
                  />
                </el-select>
                <span v-else-if="row.sourceType === 'DEPT_LEADER'" class="approver-target">
                  按发起人所在部门的负责人解析
                </span>
                <span v-else-if="row.sourceType === 'OLD_DEPT_LEADER'" class="approver-target">
                  按员工原部门的负责人解析
                </span>
                <span v-else-if="row.sourceType === 'NEW_DEPT_LEADER'" class="approver-target">
                  按目标部门的负责人解析
                </span>
                <span v-else class="approver-missing">缺少审批人来源，不可发布</span>
              </div>
              <p v-if="state.approverOptionsError" role="alert" class="zip-error">
                {{ state.approverOptionsError }}
              </p>
              <el-button
                v-hasPermi="permissions.edit"
                :disabled="!state.canSaveApprovers"
                @click="edit.saveApprovers()"
                >保存审批人配置</el-button
              >
              <p v-if="state.approverSaving" role="status">正在保存审批人配置…</p>
              <p v-if="state.approverSaveError" role="alert" class="zip-error">
                审批人配置保存失败：{{ state.approverSaveError }}
              </p>
            </template>
          </template>
        </div>
      </template>
    </DataCard>

    <DataCard v-show="state.step === 3" class="step-pane" title="发布检查">
      <div class="publish-check">
        <section class="publish-section">
          <h3>问题清单</h3>
          <ul class="publish-issues" aria-label="发布检查问题清单">
            <li
              v-for="(issue, index) in publishIssues"
              :key="index"
              class="publish-issue"
              :class="`is-${issue.level}`"
            >
              <span class="publish-issue__level">{{
                PUBLISH_ISSUE_LEVEL_LABELS[issue.level]
              }}</span>
              <span class="publish-issue__message">{{ issue.message }}</span>
              <span v-if="issue.nodeId || issue.branchId" class="publish-issue__location">
                定位：<template v-if="issue.nodeId">节点 {{ issue.nodeId }}</template
                ><template v-if="issue.nodeId && issue.branchId"> / </template
                ><template v-if="issue.branchId">分支 {{ issue.branchId }}</template>
              </span>
            </li>
          </ul>
        </section>
        <section v-if="state.form.id" class="publish-section">
          <h3>发布检查与统计</h3>
          <p v-if="state.publishCheckStatus === 'loading'" role="status">正在读取发布检查…</p>
          <p v-else-if="state.publishCheckStatus === 'error'" role="alert" class="zip-error">
            {{ state.publishCheckError }}
            <el-button size="small" @click="edit.loadPublishCheck()">重试读取</el-button>
          </p>
          <template v-else-if="state.publishCheck">
            <p class="publish-stats" aria-label="发布检查统计">
              审批节点 {{ publishStats.nodeCount }} 个 · 最长审批路径
              {{ publishStats.longestPath }} 步 · 分支 {{ publishStats.branchCount }} 个
            </p>
            <p v-if="simulationHint" class="simulation-warning" role="status">
              {{ simulationHint }}
            </p>
            <p v-if="revisionChanged" class="simulation-warning" role="status">
              审批模板已被其他管理员更新，请查看最新版后重试。
            </p>
            <template v-if="state.publishCheck.processSource === 'VISUAL'">
              <template v-if="publishCoverage">
                <p class="publish-coverage-summary" aria-label="分支覆盖统计">
                  {{ publishCoverageText }}
                </p>
                <ul class="coverage-list" aria-label="分支覆盖明细">
                  <li
                    v-for="branch in publishCoverage.branches"
                    :key="`${branch.nodeId}:${branch.branchId}`"
                    :class="{ 'is-covered': branch.covered }"
                  >
                    <span class="coverage-status">{{ branch.covered ? '已覆盖' : '未覆盖' }}</span>
                    <span>
                      {{ branch.nodeName }} / {{ branch.branchName
                      }}<template v-if="branch.defaultBranch">（默认分支）</template>
                    </span>
                  </li>
                </ul>
              </template>
              <p v-else class="publish-placeholder">保存并运行模拟后展示分支覆盖情况。</p>
            </template>
            <p v-else class="publish-placeholder">
              流程 zip 模板免业务路径模拟，沿用独立发布校验。
            </p>
            <p v-if="state.dirty" class="simulation-warning" role="status">
              当前有未保存修改，请先提交保存后再发布。
            </p>
            <div v-if="publishWarnings.length" class="publish-confirm">
              <el-checkbox
                :model-value="state.warningsConfirmed"
                @update:model-value="edit.setWarningsConfirmed($event)"
              >
                我已确认以上 {{ publishWarnings.length }} 项风险警告，确认发布
              </el-checkbox>
            </div>
            <div class="publish-release-note">
              <label class="publish-label" for="publish-release-note">发布说明</label>
              <el-input
                id="publish-release-note"
                type="textarea"
                :rows="3"
                :maxlength="releaseNoteMaxLength"
                show-word-limit
                :model-value="state.releaseNote"
                placeholder="请填写本次发布的制度变化说明（必填，最多 500 字）"
                @update:model-value="edit.updateReleaseNote($event)"
              />
              <p v-if="releaseNoteHint" class="publish-hint" role="status">
                {{ releaseNoteHint }}
              </p>
            </div>
            <p v-if="state.publishError" role="alert" class="zip-error">
              {{ state.publishError }}
            </p>
            <el-button
              v-hasPermi="permissions.publish"
              type="primary"
              :disabled="!state.canPublish"
              :loading="state.publishing"
              @click="edit.publishTemplate()"
              >发布</el-button
            >
            <div class="publish-schedule">
              <label class="publish-label" for="publish-schedule-at">预约发布时间（UTC+8）</label>
              <el-input
                id="publish-schedule-at"
                v-model="scheduleAt"
                type="datetime-local"
                placeholder="请选择预约发布时间"
                aria-label="预约发布时间"
              />
              <p v-if="scheduleAt && scheduleError" class="zip-error" role="alert">
                {{ scheduleError }}
              </p>
              <p v-else-if="state.scheduleLocked" class="publish-hint" role="status">
                已预约发布，取消预约后才能修改与再次预约。
              </p>
              <p v-else class="publish-hint" role="status">
                预约期间锁定未发布版本；到期复验通过才切换当前生效版本，失败保留原版本并记录原因。
              </p>
              <el-button
                v-hasPermi="permissions.publish"
                :disabled="!canSchedule || !scheduleAt || !!scheduleError"
                :loading="state.publishing"
                @click="submitSchedule"
                >预约发布</el-button
              >
            </div>
          </template>
        </section>
        <section class="publish-section">
          <h3>模拟运行</h3>
          <p v-if="!canSimulate" class="publish-placeholder" role="status">
            当前账号没有模拟运行权限（{{ permissions.simulate }}），无法选择申请人或运行模拟。
          </p>
          <p v-else-if="!state.form.id" class="publish-placeholder">
            请先提交保存模板，再按已保存内容进行只读模拟运行。
          </p>
          <p v-else-if="state.form.processSource !== 'VISUAL'" class="publish-placeholder">
            流程 zip 模板不提供业务路径模拟，请使用发布校验。
          </p>
          <div v-else class="simulation-panel">
            <p class="simulation-hint">
              模拟按已保存内容运行，不读取真实报销记录，不产生真实审批、待办、通知、员工历史或业务回写；审批人按当前组织解析。
            </p>
            <p v-if="state.dirty" class="simulation-warning" role="status">
              当前有未保存修改：模拟仍按上次保存内容运行，请先提交保存后再核对结果。
            </p>
            <div class="simulation-form">
              <label class="simulation-label" for="simulation-applicant">模拟申请人</label>
              <el-select
                id="simulation-applicant"
                :model-value="state.simulationApplicantId"
                :loading="state.simulationApplicantsStatus === 'loading'"
                placeholder="输入姓名或账号搜索申请人"
                remote
                :remote-method="edit.loadSimulationApplicants"
                filterable
                @update:model-value="edit.selectSimulationApplicant($event)"
              >
                <el-option
                  v-for="item in state.simulationApplicants"
                  :key="item.id"
                  :label="applicantLabel(item)"
                  :value="item.id"
                />
              </el-select>
              <p v-if="state.simulationApplicantsStatus === 'error'" class="zip-error" role="alert">
                {{ state.simulationApplicantsError }}
                <el-button size="small" @click="edit.loadSimulationApplicants()"
                  >重试读取</el-button
                >
              </p>
              <p
                v-else-if="
                  state.simulationApplicantsStatus === 'ready' && !state.simulationApplicants.length
                "
                class="field-hint"
              >
                授权范围内未找到匹配的启用申请人。
              </p>
              <div v-for="field in simulationFields" :key="field.field" class="simulation-field">
                <label class="simulation-label" :for="`simulation-field-${field.field}`">
                  {{ field.label }}（{{ conditionFieldTypeLabel(field.type) }}）
                </label>
                <el-select
                  v-if="isSimulationMultiSelect(field)"
                  :id="`simulation-field-${field.field}`"
                  :model-value="simulationMultiValue(field.field)"
                  multiple
                  :placeholder="simulationFieldHint(field)"
                  @update:model-value="edit.updateSimulationTestData(field.field, $event)"
                >
                  <el-option
                    v-for="option in field.options ?? []"
                    :key="option.value"
                    :label="option.label"
                    :value="option.value"
                  />
                </el-select>
                <el-input
                  v-else
                  :id="`simulation-field-${field.field}`"
                  :model-value="simulationTextValue(field.field)"
                  :placeholder="simulationFieldHint(field)"
                  @update:model-value="edit.updateSimulationTestData(field.field, $event)"
                />
              </div>
              <p v-if="!simulationFields.length" class="field-hint">
                当前流程没有需要手填的条件字段；申请人与申请部门按所选申请人从组织数据推导。
              </p>
              <el-button
                type="primary"
                :disabled="!state.canRunSimulation"
                :loading="state.simulationRunning"
                @click="edit.runSimulation()"
              >
                运行模拟
              </el-button>
              <p v-if="state.simulationError" role="alert" class="zip-error">
                {{ state.simulationError }}
              </p>
            </div>
            <div v-if="state.simulationResult" class="simulation-result" aria-label="模拟运行结果">
              <p
                class="simulation-result__status"
                :class="state.simulationResult.success ? 'is-success' : 'is-failure'"
              >
                {{ simulationResultStatus(state.simulationResult) }}
                <span
                  v-if="state.simulationResult.contentFingerprint"
                  class="simulation-fingerprint"
                >
                  内容指纹 {{ state.simulationResult.contentFingerprint.slice(0, 12) }}…
                </span>
              </p>
              <p
                v-if="!state.simulationResult.success && state.simulationResult.error"
                role="alert"
                class="zip-error"
              >
                {{ state.simulationResult.error }}
                <span v-if="state.simulationResult.errorNodeName">
                  （节点：{{ state.simulationResult.errorNodeName
                  }}<template v-if="simulationPhaseLabel(state.simulationResult.errorPhase)"
                    >，{{ simulationPhaseLabel(state.simulationResult.errorPhase) }}</template
                  >）
                </span>
              </p>
              <ul
                v-if="state.simulationResult.warnings.length"
                class="simulation-warnings"
                aria-label="模拟风险提示"
              >
                <li v-for="(warning, index) in state.simulationResult.warnings" :key="index">
                  {{ warning }}
                </li>
              </ul>
              <ol class="simulation-steps" aria-label="预计审批路径">
                <li
                  v-for="step in state.simulationResult.steps"
                  :key="`${step.nodeType}-${step.nodeId}`"
                  class="simulation-step"
                  :class="{ 'is-error': !!step.error }"
                >
                  <strong>{{ step.nodeName }}</strong>
                  <span class="simulation-step__type">
                    {{ stepNodeTypeLabel(step.nodeType) }}
                  </span>
                  <span v-if="stepParallelPathText(step)" class="simulation-step__path">
                    并行路径：{{ stepParallelPathText(step) }}
                  </span>
                  <template v-if="step.nodeType === 'PARALLEL'">
                    <span>各路径同时启动，全部通过后自动汇合</span>
                    <span v-if="step.error" class="zip-error">{{ step.error }}</span>
                  </template>
                  <template v-else-if="step.nodeType === 'CONDITION'">
                    <span>命中：{{ stepBranchText(step) }}</span>
                    <span v-if="step.error" class="zip-error">{{ step.error }}</span>
                  </template>
                  <template v-else>
                    <span v-if="step.approvers?.length">
                      预计审批人：{{ stepApproverText(step) }}{{ stepApprovalModeText(step) }}
                    </span>
                    <span v-if="stepBackupApproverText(step)" class="simulation-step__backup">
                      {{ stepBackupApproverText(step) }}
                    </span>
                    <span v-if="step.consecutiveSameApprover">
                      连续同人提示：与上一节点「{{ step.consecutiveWithNodeName }}」预计由同一人处理
                    </span>
                    <span v-if="step.sameApproverAcrossPaths">
                      并行同人多职责提示：与节点「{{
                        step.parallelWithNodeName
                      }}」预计由同一人分别处理
                    </span>
                    <span v-if="step.error" class="zip-error">{{ step.error }}</span>
                  </template>
                </li>
              </ol>
              <p v-if="state.simulationResult.success" class="field-hint">
                预计路径共
                {{ state.simulationResult.steps.length }}
                个节点；审批人按当前组织解析，实际任务创建时以当时组织为准。
              </p>
            </div>
            <div class="simulation-scenario-save">
              <label class="simulation-label" for="simulation-scenario-name"
                >场景名称（可选）</label
              >
              <el-input
                id="simulation-scenario-name"
                :model-value="state.simulationScenarioName"
                :maxlength="100"
                placeholder="留空按顺序命名"
                @update:model-value="edit.updateSimulationScenarioName($event)"
              />
              <el-button
                :disabled="!state.canSaveSimulationScenario"
                :loading="state.simulationScenarioSaving"
                @click="edit.saveSimulationScenario()"
              >
                保存当前输入为场景
              </el-button>
              <p v-if="state.simulationScenarioError" role="alert" class="zip-error">
                {{ state.simulationScenarioError }}
              </p>
            </div>
            <div class="simulation-scenarios" aria-label="已保存模拟场景">
              <h4 class="simulation-scenarios__title">已保存场景</h4>
              <p v-if="state.simulationScenariosStatus === 'error'" role="alert" class="zip-error">
                {{ state.simulationScenariosError }}
                <el-button size="small" @click="edit.loadSimulationScenarios()">重试读取</el-button>
              </p>
              <p v-else-if="!state.simulationScenarios.length" class="field-hint">
                暂无已保存场景：选择申请人并填写测试数据后点击“保存当前输入为场景”。
              </p>
              <ul v-else class="scenario-list">
                <li
                  v-for="scenario in state.simulationScenarios"
                  :key="scenario.id"
                  class="scenario-item"
                >
                  <div class="scenario-item__body">
                    <strong>{{ scenario.name }}</strong>
                    <span>
                      申请人：{{ scenario.applicantName || '—'
                      }}<template v-if="scenario.applicantDeptName">
                        · {{ scenario.applicantDeptName }}</template
                      >
                    </span>
                    <span
                      >测试数据：{{ scenarioTestDataText(scenario, state.conditionFields) }}</span
                    >
                    <span>
                      最近运行：{{
                        scenario.lastSuccess === true
                          ? '成功'
                          : scenario.lastSuccess === false
                            ? '失败'
                            : '未运行'
                      }}
                      <template v-if="scenario.lastContentFingerprint">
                        （内容指纹 {{ scenario.lastContentFingerprint.slice(0, 12) }}…）
                      </template>
                    </span>
                  </div>
                  <el-button
                    size="small"
                    :disabled="String(state.simulationScenarioDeletingId) === String(scenario.id)"
                    @click="edit.deleteSimulationScenario(scenario.id)"
                    >删除</el-button
                  >
                </li>
              </ul>
              <el-button
                type="primary"
                :disabled="!state.canRerunSimulationScenarios"
                :loading="state.simulationScenarioRerunRunning"
                @click="edit.rerunSimulationScenarios()"
              >
                批量重跑并比较路径
              </el-button>
              <p class="field-hint">
                场景基准结果只用于修改前后路径对比；发布检查仍要求当前已保存内容下的成功模拟，旧结果不能用于新版发布。
              </p>
              <p v-if="state.simulationScenarioRerunError" role="alert" class="zip-error">
                {{ state.simulationScenarioRerunError }}
              </p>
            </div>
            <div
              v-if="state.simulationScenarioRerunResult"
              class="scenario-rerun"
              aria-label="批量重跑结果"
            >
              <p class="scenario-rerun__summary">
                共 {{ state.simulationScenarioRerunResult.total }} 个场景，路径变化
                {{ state.simulationScenarioRerunResult.changed }} 个，失败
                {{ state.simulationScenarioRerunResult.failed }} 个。
              </p>
              <ul class="scenario-rerun-list">
                <li
                  v-for="item in state.simulationScenarioRerunResult.items"
                  :key="item.scenarioId"
                  class="scenario-rerun-item"
                  :class="{ 'is-changed': item.changed, 'is-failed': !item.success }"
                >
                  <div class="scenario-rerun-item__head">
                    <strong>{{ item.name }}</strong>
                    <span>{{ item.success ? '运行成功' : '运行失败' }}</span>
                    <span v-if="item.changed" class="scenario-rerun-item__flag">路径已变化</span>
                    <span v-else-if="item.diff?.hasBaseline" class="scenario-rerun-item__flag"
                      >路径无变化</span
                    >
                  </div>
                  <p v-if="item.error" role="alert" class="zip-error">{{ item.error }}</p>
                  <p v-if="item.diff" class="scenario-diff-summary">{{ item.diff.summary }}</p>
                  <ul
                    v-if="item.diff?.changes.length"
                    class="scenario-diff-list"
                    aria-label="路径变化明细"
                  >
                    <li v-for="(change, index) in item.diff.changes" :key="index">
                      {{ change.message }}
                    </li>
                  </ul>
                  <p v-if="item.result" class="scenario-current-path">
                    当前路径：{{ simulationPathSummary(item.result) }}
                  </p>
                </li>
              </ul>
            </div>
          </div>
        </section>
        <section class="publish-section">
          <h3>版本差异</h3>
          <template v-if="publishDiff">
            <p class="publish-diff-summary" aria-label="版本差异摘要">{{ publishDiff.summary }}</p>
            <div v-if="publishDiffRows.length" class="publish-diff-table-wrap">
              <table class="publish-diff-table" aria-label="版本差异明细">
                <thead>
                  <tr>
                    <th>分类</th>
                    <th>变化</th>
                    <th>变更前</th>
                    <th>变更后</th>
                    <th>说明</th>
                  </tr>
                </thead>
                <tbody>
                  <tr
                    v-for="(row, index) in publishDiffRows"
                    :key="`${row.category}:${index}`"
                    class="publish-diff-row"
                  >
                    <td>
                      <span class="publish-diff-category">{{ row.categoryLabel }}</span>
                    </td>
                    <td class="publish-diff-change">{{ row.changeTypeLabel }}</td>
                    <td class="publish-diff-before">{{ row.before }}</td>
                    <td class="publish-diff-after">{{ row.after }}</td>
                    <td class="publish-diff-message">{{ row.message }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </template>
          <p v-else-if="state.publishCheckStatus === 'loading'" role="status">正在读取版本差异…</p>
          <p v-else class="publish-placeholder">保存后读取发布检查，展示与当前生效版本的差异。</p>
        </section>
        <section v-if="state.form.id" class="publish-section">
          <h3>流程产物</h3>
          <p class="publish-hint">
            {{
              state.form.processSource === 'VISUAL'
                ? '导出生成产物：已发布版本返回冻结发布产物，未发布版本按已保存设计确定性生成 BPMN zip。'
                : '下载上传原件：返回上传的原始流程 zip，不包含发布时合成的审批人规则。'
            }}
          </p>
          <el-button :loading="artifactDownloading" @click="downloadArtifact()">
            {{ state.form.processSource === 'VISUAL' ? '导出生成产物' : '下载上传原件' }}
          </el-button>
          <p v-if="artifactError" role="alert" class="zip-error">{{ artifactError }}</p>
        </section>
        <p class="publish-hint">
          发布前由服务端按已保存内容重新校验：可视化版本需有效成功模拟、无阻断错误并确认全部风险警告；上传版本沿用独立发布校验。发布成功后立即切换当前生效版本。
        </p>
      </div>
    </DataCard>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import DataCard from '@/components/DataCard.vue'
import PageHeader from '@/components/PageHeader.vue'
import ProcessDesignCanvas from './ProcessDesignCanvas.vue'
import PackageReportPanel from './PackageReportPanel.vue'
import type { DesignConditionField, DesignDefinition } from '@/config/process-design'
import { conditionFieldTypeLabel, conditionOperatorLabel } from '@/config/process-design'
import {
  DESIGN_EXAMPLE_OPTIONS,
  buildDesignExample,
  designExampleOption,
  type DesignExampleKey,
} from '@/config/process-design-templates'
import {
  PUBLISH_ISSUE_LEVEL_LABELS,
  RELEASE_NOTE_MAX_LENGTH,
  artifactDownloadName,
  coverageSummaryText,
  downloadOriginalRequest,
  exportArtifactRequest,
  mergePublishIssues,
  presentVersionDiffRows,
  publishRevisionMismatch,
  publishScheduleAtError,
  publishStatsOf,
  releaseNoteHint as releaseNoteHintOf,
  simulationInvalidHint,
} from '@/config/process-publish'
import {
  applicantLabel,
  scenarioTestDataText,
  simulationFieldHint,
  simulationInputFields,
  simulationPathSummary,
  simulationPhaseLabel,
  simulationResultStatus,
  stepApprovalModeText,
  stepApproverText,
  stepBackupApproverText,
  stepBranchText,
  stepNodeTypeLabel,
  stepParallelPathText,
} from '@/config/process-simulation'
import {
  APPROVER_SOURCE_OPTIONS,
  TEMPLATE_AUTO_SAVE_DELAY_MS,
  createTemplateEditor,
  formRules,
  templateSaveStatusLabel,
  type TemplateEditorOpening,
} from '@/config/template-editor'
import {
  BUSINESS_TYPE_OPTIONS,
  PROCESS_SOURCE_OPTIONS,
  PROCESS_TEMPLATE_PERMISSIONS,
  TEMPLATE_ICONS,
  TEMPLATE_PURPOSE_OPTIONS,
  canEditTemplate,
  canPublishTemplate,
  canSimulateTemplate,
  processSourceLabel,
  templateEnabledLabel,
  templateStatusLabel,
} from '@/config/process-template'
import { templateSetPath } from '@/router/paths'
import { downloadBlob } from '@/config/user-export'
import { requestBinary } from '@/request/request'
import { openRequestScope } from '@/request/request-scope'
import { failureMessage } from '@/request/request-failure'
import { useUserStore } from '@/store/modules/user'
import { vInert } from '@/utils/inert'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const designer = ref()
const edit = shallowRef<TemplateEditorOpening>()
const state = computed(() => edit.value!.state)
const inspectionDesign = computed(() => edit.value?.state.inspectionDesign)
const wizardSteps = ['基本设置', '表单设置', '流程设计', '发布检查']
const permissions = PROCESS_TEMPLATE_PERMISSIONS
const canSimulate = computed(() => canSimulateTemplate(userStore.permissions))
const simulationFields = computed(() => simulationInputFields(state.value.conditionFields))
const isSimulationMultiSelect = (field: DesignConditionField) =>
  field.type === 'MULTI_OPTION' && (field.options?.length ?? 0) > 0
function simulationTextValue(field: string): string {
  const value = state.value.simulationTestData[field]
  return typeof value === 'string' ? value : ''
}
function simulationMultiValue(field: string): string[] {
  const value = state.value.simulationTestData[field]
  return Array.isArray(value) ? [...value] : []
}
const publishIssues = computed(() =>
  mergePublishIssues(state.value.publishIssues ?? [], state.value.publishCheck),
)
const publishStats = computed(() =>
  publishStatsOf(state.value.publishCheck, state.value.design as DesignDefinition | null),
)
const publishCoverage = computed(() => state.value.publishCheck?.coverage ?? null)
const publishCoverageText = computed(() =>
  publishCoverage.value ? coverageSummaryText(publishCoverage.value) : '',
)
const publishWarnings = computed(() => state.value.publishCheck?.warnings ?? [])
const publishDiff = computed(() => state.value.publishCheck?.diff ?? null)
const publishDiffRows = computed(() => presentVersionDiffRows(publishDiff.value))
const releaseNoteHint = computed(() => {
  if (!state.value.publishCheck) return ''
  return releaseNoteHintOf(state.value.releaseNote ?? '')
})
const scheduleAt = ref('')
const scheduleSubmitError = ref('')
const scheduleAtError = computed(() =>
  scheduleAt.value ? publishScheduleAtError(scheduleAt.value) : '',
)
const scheduleError = computed(() => scheduleSubmitError.value || scheduleAtError.value)
watch(scheduleAt, () => {
  scheduleSubmitError.value = ''
})
const canSchedule = computed(() => state.value.canPublish && !state.value.scheduleLocked)
const artifactDownloading = ref(false)
const artifactError = ref('')
const simulationHint = computed(() => simulationInvalidHint(state.value.publishCheck))
const revisionChanged = computed(() =>
  publishRevisionMismatch(state.value.publishCheck, state.value.form.revision ?? 0),
)
const iconList = TEMPLATE_ICONS
const templateRules = formRules()
const approverSourceOptions = APPROVER_SOURCE_OPTIONS
const processSourceOptions = PROCESS_SOURCE_OPTIONS
const releaseNoteMaxLength = RELEASE_NOTE_MAX_LENGTH
const designExamples = DESIGN_EXAMPLE_OPTIONS
const sourceLabel = computed(() => processSourceLabel(state.value.form.processSource) || '—')
const saveStatusLabel = computed(() => templateSaveStatusLabel(state.value.saveStatus))
const autoSaveHint = computed(() =>
  state.value.form.processSource === 'VISUAL' &&
  state.value.canEdit &&
  !state.value.saveConflict &&
  !state.value.scheduleLocked
    ? `停止编辑 ${Math.round(TEMPLATE_AUTO_SAVE_DELAY_MS / 1000)} 秒后自动保存`
    : '',
)
const canvasDesign = computed(() => state.value.design as unknown as DesignDefinition)
const selectedDesignNodeIds = computed(() => state.value.selectedNodeIds ?? [])
const designMoveTargetId = computed(() => state.value.designMoveTargetId ?? '')
const designMoveTargets = computed(() => state.value.designMoveTargets ?? [])
const designMovePreview = computed(() => state.value.designMovePreview ?? null)
const hasMovableDesignTargets = computed(() =>
  designMoveTargets.value.some((target) => target.valid),
)
const designFragmentSelectionText = computed(() => {
  if (!state.value.canEditDesign) return '只读模式不可保存流程片段。'
  const candidate = state.value.designFragmentCandidate
  if (!candidate) return ''
  return candidate.ok ? `已选：${candidate.summary}` : candidate.reason
})
const canvasRoles = computed(() =>
  state.value.approverRoles.map((item) => ({ id: item.id, name: item.name })),
)
const canvasPosts = computed(() =>
  state.value.approverPosts.map((item) => ({ id: item.id, name: item.name })),
)
const canvasUsers = computed(() =>
  (state.value.approverUsers ?? []).map((item) => ({ id: item.id, name: item.name })),
)
const businessTypeLabel = computed(() => {
  const value = state.value.form.businessType
  return BUSINESS_TYPE_OPTIONS.find((item) => item.value === value)?.label || value || '未选择'
})
const recognition = userStore.recognition
if (!recognition) throw new Error('认出 module 尚未接入')
const editor = createTemplateEditor({
  openScope: () => openRequestScope(recognition, { notifyNormalErrors: false }),
  entryId: () => recognition.capture().entryId,
  canEdit: (targetId) => canEditTemplate(userStore.permissions, targetId),
  canPublish: () => canPublishTemplate(userStore.permissions),
  designer: async () => {
    await nextTick()
    if (!designer.value) throw new Error('表单设计器暂不可用，请重试或返回')
    return designer.value
  },
  confirm: async (message, kind) => {
    const copy = {
      leave: { title: '离开审批模板编辑', confirm: '确认离开', cancel: '继续编辑' },
      'end-editing': {
        title: '结束本次编辑',
        confirm: '结束本次编辑',
        cancel: '保留本次编辑',
      },
      'discard-approvers': {
        title: '提交保存审批模板',
        confirm: '仍要提交保存',
        cancel: '继续编辑',
      },
      'delete-design': {
        title: '删除流程节点',
        confirm: '确认删除',
        cancel: '取消',
      },
      'replace-design': {
        title: '应用流程范例',
        confirm: '确认替换',
        cancel: '保留当前设计',
      },
    }[kind]
    try {
      await ElMessageBox.confirm(message, copy.title, {
        type: 'warning',
        confirmButtonText: copy.confirm,
        cancelButtonText: copy.cancel,
      })
      return true
    } catch {
      return false
    }
  },
  dismissConfirm: () => {
    ElMessageBox.close()
  },
  notify: (message, level) => {
    ElMessage({ message, type: level })
  },
  navigate: (path) => {
    void router.push(path)
  },
  replace: (path) => {
    void router.replace(path)
  },
  openList: (path) => {
    window.open(router.resolve(path).href, '_blank', 'noopener,noreferrer')
  },
})
function open() {
  const raw = route.query.id
  const id = typeof raw === 'string' ? raw.trim() : ''
  const rawStep = route.query.step
  const step =
    typeof rawStep === 'string' && /^\d+$/.test(rawStep.trim()) ? Number(rawStep.trim()) : undefined
  artifactError.value = ''
  const openingId = id === '' ? undefined : id
  edit.value = step == null ? editor.open(openingId) : editor.open(openingId, step)
}
async function submitSchedule() {
  if (!canSchedule.value || !scheduleAt.value) return
  // 预约时间可能已过期：计算属性只在输入变化时重算，提交时必须按当前时刻复验。
  const error = publishScheduleAtError(scheduleAt.value)
  scheduleSubmitError.value = error
  if (error) return
  await edit.value?.scheduleTemplate(scheduleAt.value)
}
async function downloadArtifact() {
  const id = state.value.form.id
  if (!id || artifactDownloading.value) return
  const kind = state.value.form.processSource === 'VISUAL' ? 'export' : 'original'
  artifactDownloading.value = true
  artifactError.value = ''
  try {
    const blob = await requestBinary(
      kind === 'export' ? exportArtifactRequest(id) : downloadOriginalRequest(id),
      { notifyNormalErrors: false },
    )
    downloadBlob(blob, artifactDownloadName(id, state.value.form.versionNo, kind))
  } catch (error: unknown) {
    artifactError.value =
      failureMessage(error) ||
      (error instanceof Error && error.message ? error.message : '') ||
      '下载失败，请重试'
  } finally {
    artifactDownloading.value = false
  }
}
function selectZip(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file) void edit.value?.selectZip(file)
}
function applyDesignExample(key: DesignExampleKey) {
  const option = designExampleOption(key)
  if (!option) return
  void edit.value?.replaceDesign(buildDesignExample(key), key === 'blank' ? '' : option.name)
}
function isEditableKeyboardTarget(target: EventTarget | null): boolean {
  if (!target || typeof target !== 'object') return false
  const element = target as HTMLElement
  if (typeof element.closest === 'function') {
    if (element.closest('input, textarea')) return true
    const editable = element.closest('[contenteditable]')
    if (editable && editable.getAttribute('contenteditable') !== 'false') return true
  }
  return element.isContentEditable === true
}
function onDesignShortcut(event: KeyboardEvent) {
  if (!edit.value) return
  // 输入框/文本域/可编辑区域保留浏览器原生文本撤销，不拦截成流程设计撤销。
  if (isEditableKeyboardTarget(event.target)) return
  if (event.defaultPrevented || event.isComposing) return
  if (!(event.metaKey || event.ctrlKey) || event.altKey) return
  if (event.key.toLowerCase() !== 'z') return
  const current = edit.value.state
  if (current.step !== 2 || current.form.processSource !== 'VISUAL') return
  if (current.phase !== 'ready') return
  if (event.shiftKey) {
    if (!current.canRedoDesign) return
    event.preventDefault()
    event.stopPropagation()
    edit.value.redoDesign()
  } else {
    if (!current.canUndoDesign) return
    event.preventDefault()
    event.stopPropagation()
    edit.value.undoDesign()
  }
}
function environmentChanged() {
  void edit.value?.environmentChanged()
}
onBeforeRouteLeave(() => edit.value?.requestLeave() ?? true)
onBeforeRouteUpdate(async (to, from) => {
  if (to.query.id === from.query.id) return true
  // 新建模板首次保存后由编辑 module 把地址替换为带 id 的编辑地址，不触发离开确认。
  if (String(to.query.id ?? '') === String(state.value.form.id ?? '')) return true
  return (await edit.value?.requestLeave()) ?? true
})
watch(
  () => {
    if (!edit.value) return null
    const current = edit.value.state
    return [
      current.step,
      current.form.id,
      current.form.processSource,
      current.form.revision,
      canSimulate.value,
    ] as const
  },
  (value) => {
    if (!value || !edit.value) return
    const [step, id, source] = value
    if (step !== 3 || !id) return
    void edit.value.loadPublishCheck()
    if (!canSimulate.value || source !== 'VISUAL') return
    if (state.value.simulationApplicantsStatus === 'idle')
      void edit.value.loadSimulationApplicants()
    if (state.value.simulationScenariosStatus === 'idle') void edit.value.loadSimulationScenarios()
  },
)
watch(
  () => route.query.id,
  () => {
    if (route.path !== templateSetPath()) return
    const queried = typeof route.query.id === 'string' ? route.query.id.trim() : ''
    if (queried !== '' && queried === String(edit.value?.state.form.id ?? '')) return
    open()
  },
)
watch(() => userStore.token, environmentChanged)
onMounted(() => {
  open()
  // 另一标签完成登录会让 entryId 变化，focus 是唯一不依赖 token watch 的察觉点。
  window.addEventListener('focus', environmentChanged)
  window.addEventListener('keydown', onDesignShortcut, true)
})
onBeforeUnmount(() => {
  edit.value?.dispose()
  ElMessageBox.close()
  window.removeEventListener('focus', environmentChanged)
  window.removeEventListener('keydown', onDesignShortcut, true)
})
</script>

<style lang="scss" scoped>
.tools {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.basic-form {
  max-width: 560px;
}

.business-form-info {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-width: 720px;
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.business-form-info__lead {
  margin: 0;
  color: var(--ls-text-primary);
  font-weight: 600;
}

.business-form-info h3 {
  margin: 8px 0 0;
  font-size: 14px;
  color: var(--ls-text-primary);
}

.business-field-list {
  margin: 0;
  padding-left: 18px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.business-field-list__ops {
  margin-left: 8px;
  color: var(--ls-text-muted);
}

.field-hint {
  margin: 4px 0 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.version-hint {
  margin: 10px 0 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.editor-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 24px;
  align-items: center;
}

.editor-meta__item {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  font-size: 13px;
}

.editor-meta__label {
  color: var(--ls-text-muted);
}

.editor-meta__value {
  color: var(--ls-text-primary);
  font-weight: 600;
}

.save-status-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 16px;
  margin-top: 10px;
  font-size: 13px;
}

.save-status {
  color: var(--ls-text-secondary);
}

.save-status.is-conflict,
.save-status.is-uncertain,
.save-status.is-locked {
  color: var(--el-color-warning);
  font-weight: 600;
}

.save-status__hint {
  color: var(--ls-text-muted);
  font-size: 12px;
}

.source-hint {
  margin: 6px 0 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.design-examples {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 16px;
}

.design-examples__head h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.design-examples__hint {
  margin: 4px 0 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.design-examples__list {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: 8px;
}

.design-example {
  height: auto;
  padding: 10px 12px;
  align-items: flex-start;
  white-space: normal;
  text-align: left;
}

.design-example__name {
  display: block;
  font-size: 13px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.design-example__desc {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: var(--ls-text-muted);
}

.publish-check {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.publish-section h3 {
  margin: 0 0 8px;
  font-size: 15px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.publish-issues {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.publish-issue {
  display: flex;
  gap: 8px;
  align-items: baseline;
  padding: 8px 10px;
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-surface-subtle);
  font-size: 13px;
}

.publish-issue.is-blocking {
  color: var(--ls-danger);
}

.publish-issue.is-warning {
  color: var(--ls-warning);
}

.publish-issue.is-info {
  color: var(--ls-text-secondary);
}

.publish-issue__level {
  font-weight: 600;
}

.publish-issue__location {
  margin-left: 6px;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.publish-stats,
.publish-coverage-summary {
  margin: 0 0 8px;
  color: var(--ls-text-secondary);
  font-size: 13px;
}

.coverage-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.coverage-list li {
  display: flex;
  gap: 8px;
  align-items: baseline;
}

.coverage-status {
  color: var(--ls-warning);
  font-weight: 600;
}

.coverage-list li.is-covered .coverage-status {
  color: var(--ls-success);
}

.publish-confirm {
  margin: 8px 0;
}

.publish-release-note {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 12px 0;
  max-width: 640px;
}

.publish-label {
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.publish-diff-summary {
  margin: 0 0 8px;
  color: var(--ls-text-secondary);
  font-size: 13px;
  font-weight: 600;
}

.publish-diff-table-wrap {
  overflow-x: auto;
}

.publish-diff-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}

.publish-diff-table th,
.publish-diff-table td {
  padding: 6px 10px;
  border-bottom: 1px solid var(--ls-border);
  text-align: left;
  vertical-align: top;
}

.publish-diff-table th {
  color: var(--ls-text-secondary);
  font-weight: 600;
  white-space: nowrap;
}

.publish-diff-row:nth-child(even) {
  background: var(--ls-surface-subtle);
}

.publish-diff-category {
  display: inline-block;
  padding: 0 6px;
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-primary-tint);
  color: var(--ls-primary);
  font-size: 12px;
  white-space: nowrap;
}

.publish-diff-change,
.publish-diff-before,
.publish-diff-after {
  color: var(--ls-text-secondary);
}

.publish-diff-message {
  color: var(--ls-text-primary);
}

.publish-placeholder,
.publish-hint {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 13px;
}

.simulation-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.simulation-hint,
.simulation-warning {
  margin: 0;
  font-size: 13px;
  color: var(--ls-text-muted);
}

.simulation-warning {
  color: var(--ls-warning);
}

.simulation-form {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-width: 560px;
}

.simulation-label {
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.simulation-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.simulation-result {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-surface-subtle);
}

.simulation-result__status {
  margin: 0;
  font-weight: 600;
  font-size: 14px;
}

.simulation-result__status.is-success {
  color: var(--ls-success, var(--ls-primary));
}

.simulation-result__status.is-failure {
  color: var(--ls-danger);
}

.simulation-fingerprint {
  margin-left: 8px;
  font-weight: 400;
  font-size: 12px;
  color: var(--ls-text-muted);
}

.simulation-warnings {
  margin: 0;
  padding-left: 18px;
  color: var(--ls-warning);
  font-size: 13px;
}

.simulation-steps {
  margin: 0;
  padding-left: 20px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
}

.simulation-step {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 10px;
  align-items: baseline;
  color: var(--ls-text-primary);
}

.simulation-step.is-error {
  color: var(--ls-danger);
}

.simulation-step__type {
  font-size: 12px;
  color: var(--ls-text-muted);
}

.simulation-scenario-save {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-width: 560px;
}

.simulation-scenarios {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.simulation-scenarios__title {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.scenario-list,
.scenario-rerun-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.scenario-item {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
  padding: 8px 10px;
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-surface-subtle);
  font-size: 13px;
}

.scenario-item__body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  color: var(--ls-text-secondary);
}

.scenario-item__body strong,
.scenario-rerun-item__head strong {
  color: var(--ls-text-primary);
}

.scenario-rerun {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-surface-subtle);
}

.scenario-rerun__summary,
.scenario-diff-summary,
.scenario-current-path {
  margin: 0;
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.scenario-rerun-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px 10px;
  border-left: 3px solid var(--ls-border);
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-surface);
  font-size: 13px;
}

.scenario-rerun-item.is-changed {
  border-left-color: var(--ls-warning);
}

.scenario-rerun-item.is-failed {
  border-left-color: var(--ls-danger);
}

.scenario-rerun-item__head {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: baseline;
  font-size: 13px;
}

.scenario-rerun-item__flag {
  font-size: 12px;
  color: var(--ls-warning);
}

.scenario-diff-list {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  color: var(--ls-text-primary);
}

.saving-status {
  margin: 0;
  color: var(--ls-warning);
  font-size: 13px;
}

.result-panel {
  padding: 16px;
  border: 1px solid var(--ls-warning);
  border-radius: var(--ls-radius-lg, 12px);
  background: var(--ls-surface-subtle);
}

.result-panel h2 {
  font-size: 18px;
  margin-top: 0;
  color: var(--ls-text-primary);
}

.result-panel__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}

.design-batch {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 12px;
  padding: 10px 12px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-surface-subtle);
}

.design-batch__head {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.design-batch__head h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.design-fragments {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 12px;
  padding: 10px 12px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-surface-subtle);
}

.design-fragments__head {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.design-fragments__head h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--ls-text-primary);
}

.design-fragments__hint,
.design-fragments__selection,
.design-fragments__anchor,
.design-fragments__empty {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.design-fragments__error {
  margin: 0;
  color: var(--ls-danger);
  font-size: 12px;
}

.design-fragment-save {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.design-fragment-save label {
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.design-fragment-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.design-fragment {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--ls-radius-sm, 8px);
  background: var(--ls-surface);
  font-size: 13px;
}

.design-fragment__body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-right: auto;
  color: var(--ls-text-secondary);
}

.design-fragment__name {
  color: var(--ls-text-primary);
}

.design-batch__hint,
.design-move__preview {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 12px;
}

.design-batch__actions,
.design-move {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.design-move label {
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.design-move__preview {
  color: var(--ls-text-secondary);
}

.designer-mobile-hint {
  display: none;
  margin-bottom: 12px;
  padding: 10px 14px;
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-warning-tint);
  color: var(--ls-warning);
  font-size: 13px;
}

.zip-upload-panel {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.zip-label {
  display: block;
  font-weight: 500;
  color: var(--ls-text-primary);
}

.zip-hint,
.zip-empty,
.approver-hint {
  margin: 0;
  color: var(--ls-text-muted);
  font-size: 13px;
}

.zip-status,
.zip-adopted {
  margin: 0;
  color: var(--ls-primary);
  font-size: 13px;
}

.zip-error {
  color: var(--ls-danger);
  font-size: 13px;
}

.zip-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.approver-section {
  margin-top: 24px;
  padding-top: 20px;
  border-top: 1px solid var(--ls-border);
}

.approver-section h3 {
  font-size: 15px;
  font-weight: 600;
  margin: 0 0 8px;
  color: var(--ls-text-primary);
}

.approver-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin: 12px 0;
  padding: 10px 12px;
  border-radius: var(--ls-radius-md, 10px);
  background: var(--ls-surface-subtle);
  border: 1px solid var(--ls-border);
}

.approver-node {
  min-width: 140px;
  font-weight: 500;
  color: var(--ls-text-primary);
}

.approver-target {
  color: var(--ls-text-secondary);
  font-size: 13px;
}

.approver-missing {
  color: var(--ls-warning);
  font-size: 13px;
}

.template-icon {
  width: 30px;
  height: 30px;
  vertical-align: middle;
  margin-right: 8px;
  border-radius: 6px;
}

.publish-schedule {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  margin-top: 16px;
}

.schedule-lock-hint {
  color: var(--ls-primary);
}

.schedule-failed-hint {
  color: var(--ls-danger);
}

@media (max-width: 900px) {
  .designer-mobile-hint {
    display: block;
  }
}
</style>
