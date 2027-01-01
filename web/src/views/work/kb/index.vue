<template>
  <div class="ls-page kb-work-page">
    <PageHeader title="知识库" subtitle="浏览有权限的知识空间、目录树与协作者权限">
      <template #actions>
        <el-button v-if="canManageMembers" type="primary" plain @click="openSpaceMembersDrawer">
          空间成员与权限
        </el-button>
      </template>
    </PageHeader>

    <div v-if="spaces.length === 0 && !loadingSpaces" class="kb-empty-wrap">
      <DataCard>
        <!-- 从日程纪要跳到无权访问的文档时，用户可能一个空间都看不到；提示必须在这个分支
             里也能出现，否则「无权访问」被空态吞掉（#395）。 -->
        <el-alert
          v-if="docLoadError"
          type="warning"
          :title="docLoadError"
          show-icon
          :closable="false"
          class="kb-empty-alert"
        />
        <ListLoadError
          v-if="spacesError"
          status="failed"
          :error="spacesError"
          @retry="loadSpaces"
        />
        <el-empty v-else description="暂无有权限的知识空间" />
      </DataCard>
    </div>

    <div v-else class="kb-layout">
      <DataCard class="kb-sidebar">
        <div class="kb-space-bar">
          <el-select
            v-model="spaceSelectValue"
            placeholder="选择知识空间"
            style="width: 100%"
            @change="handleSpaceChange"
          >
            <el-option
              v-for="space in spaces"
              :key="space.id"
              :label="space.status === 0 ? `${space.name}（已归档）` : space.name"
              :value="space.id"
            />
          </el-select>
          <div v-if="currentSpace" class="kb-space-meta">
            <el-tag :type="roleTagType(currentSpace.myRole)" size="small">
              {{ roleLabel(currentSpace.myRole) }}
            </el-tag>
            <el-tag v-if="currentSpace.status === 0" type="info" size="small">已归档·只读</el-tag>
          </div>
        </div>

        <div class="kb-search-bar">
          <el-input
            v-model="searchKeyword"
            placeholder="按标题检索当前空间"
            clearable
            @keyup.enter="runSearch"
            @clear="clearSearch"
          >
            <template #append>
              <el-button @click="runSearch">搜索</el-button>
            </template>
          </el-input>
        </div>

        <div class="kb-tree-toolbar">
          <span class="kb-tree-heading">{{ searchActive ? '检索结果' : '目录与文档' }}</span>
          <div v-if="canEditSpace && !searchActive" class="kb-tree-toolbar-actions">
            <el-button type="primary" link @click="openCreateFolder(0)">+ 新建目录</el-button>
            <el-button type="primary" link @click="openCreateDoc(0)">+ 新建文档</el-button>
          </div>
        </div>

        <div v-loading="loadingTree" class="kb-tree-body">
          <ListLoadError v-if="treeError" status="failed" :error="treeError" @retry="loadTree" />
          <template v-else-if="searchActive">
            <el-empty
              v-if="searchResults.length === 0"
              description="未找到匹配节点"
              :image-size="60"
            />
            <!-- 可点击项用原生 button：div + @click 拿不到键盘焦点，读屏也不会念成可操作项。 -->
            <button
              v-for="item in searchResults"
              :key="item.id"
              type="button"
              class="kb-search-item"
              :class="{ 'is-active': selectedNode?.id === item.id }"
              @click="selectNode(item)"
            >
              <span class="kb-node-type">{{ item.nodeType === 'FOLDER' ? '目录' : '文档' }}</span>
              <span class="kb-node-title">{{ item.title }}</span>
              <el-tag v-if="item.status === 0" type="warning" size="small">草稿</el-tag>
            </button>
          </template>
          <template v-else>
            <el-tree
              ref="treeRef"
              :data="treeNodes"
              node-key="id"
              :props="{ label: 'title', children: 'children' }"
              default-expand-all
              highlight-current
              @node-click="handleNodeClick"
            >
              <template #default="{ data }">
                <div class="kb-tree-node">
                  <span class="kb-tree-node-main">
                    <span class="kb-node-type">{{
                      data.nodeType === 'FOLDER' ? '目录' : '文档'
                    }}</span>
                    <span class="kb-node-title">{{ data.title }}</span>
                    <el-tag v-if="data.status === 0" type="warning" size="small">草稿</el-tag>
                  </span>
                </div>
              </template>
            </el-tree>
          </template>
        </div>
      </DataCard>

      <DataCard class="kb-content">
        <!-- 新建 / 编辑文档工作区 -->
        <template v-if="editingDoc">
          <div class="kb-detail-header">
            <div class="kb-edit-title-wrap">
              <el-input
                v-model="docForm.title"
                maxlength="100"
                show-word-limit
                placeholder="请输入文档标题"
              />
            </div>
            <div class="kb-detail-actions">
              <el-button @click="cancelEditDoc">取消</el-button>
              <template v-if="docForm.id == null || docForm.status === 0">
                <el-button :loading="savingDoc" @click="submitDoc(0)">保存草稿</el-button>
                <el-button type="primary" :loading="savingDoc" @click="submitDoc(1)">
                  {{ docForm.id == null ? '直接发布' : '保存并发布' }}
                </el-button>
              </template>
              <template v-else>
                <el-button type="primary" :loading="savingDoc" @click="submitDoc(1)">
                  保存更新
                </el-button>
              </template>
            </div>
          </div>
          <el-divider />
          <!-- 编辑基线冲突（#648，ADR 0110）：保留编辑态与本地修改，差异用纯文本插值渲染 -->
          <el-alert
            v-if="docConflict"
            type="error"
            title="文档已被他人修改，本地修改尚未保存"
            description="保存所基于的版本已过期。请先对比差异，再选择载入最新版本或放弃本地修改；在此之前不会覆盖他人内容。"
            show-icon
            :closable="false"
            class="kb-conflict-alert"
          />
          <div v-if="docConflict" class="kb-conflict-actions">
            <el-button size="small" :loading="docConflict.loadingDiff" @click="loadConflictDiff">
              查看差异
            </el-button>
            <el-button size="small" type="primary" plain @click="loadLatestDocVersion">
              载入最新版本
            </el-button>
            <el-button size="small" @click="discardLocalChanges">放弃本地修改</el-button>
            <span v-if="docConflict.diff?.currentVersionNo != null" class="kb-conflict-meta">
              对比基准：当前版本 V{{ docConflict.diff.currentVersionNo }}
            </span>
          </div>
          <p v-if="docConflict?.diffError" role="alert" class="kb-conflict-error">
            {{ docConflict.diffError }}
          </p>
          <div
            v-if="docConflict?.diff"
            class="kb-conflict-diff"
            aria-label="本地修改与当前内容的差异"
          >
            <p class="kb-conflict-title">
              <template v-if="docConflict.diff.titleChanged">
                标题：<del>{{ docConflict.diff.fromTitle }}</del> →
                <ins>{{ docConflict.diff.toTitle }}</ins>
              </template>
              <template v-else>标题无变化</template>
            </p>
            <p
              v-for="(op, index) in docConflict.diff.ops"
              :key="index"
              class="kb-diff-op"
              :class="`kb-diff-op--${op.type}`"
            >
              <del v-if="op.type === 'delete'">{{ op.blocks.join(' ') }}</del>
              <ins v-else-if="op.type === 'insert'">{{ op.blocks.join(' ') }}</ins>
              <template v-else>{{ op.blocks.join(' ') }}</template>
            </p>
          </div>
          <div class="kb-editor-wrap">
            <QuillEditor
              ref="quillRef"
              v-model="docForm.content"
              :image-path-pattern="KB_IMAGE_PATH"
              image-url-prefix="/admin/kb/images/"
              origin-attribute="data-kb-src"
              :load-image="fetchKbImageBlob"
              placeholder="请输入文档正文"
              @image="chooseKbImage"
            />
            <input
              ref="imageFileInput"
              type="file"
              accept="image/jpeg,image/png,image/gif,image/webp"
              hidden
              @change="onKbImageFileChange"
            />
            <p v-if="uploadingImage" role="status" class="kb-uploading-hint">图片上传中…</p>
          </div>
          <KbDocAttachments
            v-if="docDetail && docForm.id != null"
            :attachments="docDetail.attachments"
            :can-edit="docDetail.canEdit"
            :uploading="uploadingAttachment"
            @upload="chooseAttachment"
            @download="downloadAttachment"
            @remove="removeAttachment"
          />
          <p v-else class="kb-attachments-empty">保存文档后可上传文末独立附件。</p>
        </template>

        <!-- 目录 / 文档只读工作区 -->
        <template v-else-if="selectedNode">
          <div class="kb-detail-header">
            <div>
              <h3 class="kb-detail-title">
                {{ docDetail?.title || selectedNode.title }}
                <el-tag
                  v-if="selectedNode.nodeType === 'DOC'"
                  :type="(docDetail?.status ?? selectedNode.status) === 1 ? 'success' : 'warning'"
                  size="small"
                >
                  {{ (docDetail?.status ?? selectedNode.status) === 1 ? '已发布' : '草稿' }}
                </el-tag>
                <!-- 当前版本号（#648，ADR 0110）：草稿恒 0 不显示 -->
                <el-tag
                  v-if="(docDetail?.currentVersion ?? 0) > 0"
                  type="info"
                  size="small"
                  class="kb-version-tag"
                >
                  V{{ docDetail?.currentVersion }}
                </el-tag>
              </h3>
              <p class="kb-detail-meta">
                类型：{{ selectedNode.nodeType === 'FOLDER' ? '知识目录' : '知识文档' }} ·
                创建人：{{
                  docDetail?.createdByName || selectedNode.createdByName || selectedNode.createdBy
                }}
                · 最近编辑：{{
                  docDetail?.updatedByName || selectedNode.updatedByName || selectedNode.updatedBy
                }}
                <span v-if="docDetail?.updateTime || selectedNode.updateTime">
                  （{{ docDetail?.updateTime || selectedNode.updateTime }}）
                </span>
                <span v-if="docDetail?.publishTime"> · 发布于 {{ docDetail.publishTime }}</span>
              </p>
            </div>
            <div class="kb-detail-actions">
              <el-button
                v-if="selectedNode.nodeType === 'FOLDER' && selectedNode.canEdit"
                size="small"
                @click="openCreateFolder(selectedNode.id)"
              >
                新建子目录
              </el-button>
              <el-button
                v-if="selectedNode.nodeType === 'FOLDER' && selectedNode.canEdit"
                size="small"
                type="primary"
                plain
                @click="openCreateDoc(selectedNode.id)"
              >
                新建文档
              </el-button>
              <el-button
                v-if="selectedNode.nodeType === 'FOLDER' && selectedNode.canEdit"
                size="small"
                @click="openRenameFolder(selectedNode)"
              >
                重命名
              </el-button>
              <el-button
                v-if="selectedNode.nodeType === 'DOC' && docDetail?.canEdit"
                size="small"
                type="primary"
                @click="startEditDoc"
              >
                编辑
              </el-button>
              <el-button
                v-if="
                  selectedNode.nodeType === 'DOC' && docDetail?.canEdit && docDetail.status === 0
                "
                size="small"
                type="success"
                plain
                @click="publishSelectedDoc"
              >
                发布
              </el-button>
              <el-button
                v-if="selectedNode.nodeType === 'DOC' && docDetail?.canWithdraw"
                size="small"
                type="warning"
                plain
                @click="withdrawSelectedDoc"
              >
                撤回为草稿
              </el-button>
              <!-- 版本历史入口（#648，ADR 0110）：服务端读面要求可读且有效角色 ≥ EDIT，与 canEdit 同口径 -->
              <el-button
                v-if="selectedNode.nodeType === 'DOC' && docDetail?.canEdit"
                size="small"
                @click="openVersionHistory"
              >
                版本历史
              </el-button>
              <el-button
                v-if="selectedNode.canEdit"
                size="small"
                @click="openMoveDialog(selectedNode)"
              >
                移动
              </el-button>
              <el-button
                v-if="selectedNode.canShare"
                size="small"
                type="primary"
                plain
                @click="openDocMembersDrawer(selectedNode)"
              >
                文档分享
              </el-button>
              <el-button
                v-if="selectedNode.nodeType === 'FOLDER' && selectedNode.canDelete"
                size="small"
                type="danger"
                plain
                @click="handleDeleteFolder(selectedNode)"
              >
                删除目录
              </el-button>
              <el-button
                v-if="
                  selectedNode.nodeType === 'DOC' &&
                  (docDetail?.canDelete ?? selectedNode.canDelete)
                "
                size="small"
                type="danger"
                plain
                @click="deleteSelectedDoc"
              >
                删除文档
              </el-button>
            </div>
          </div>
          <el-divider />
          <div v-if="selectedNode.nodeType === 'FOLDER'" class="kb-detail-placeholder">
            <p>当前选中为目录节点，可在此管理子目录、新建文档、重命名或同空间移动。</p>
          </div>
          <div v-else v-loading="loadingDoc" class="kb-doc-body">
            <SafeRichText
              v-if="docDetail?.content"
              :html="docDetail.content"
              :image-path-pattern="KB_IMAGE_PATH"
              :load-image="fetchKbImageBlob"
            />
            <p v-else class="kb-detail-placeholder">暂无正文内容</p>

            <el-divider />
            <KbDocAttachments
              v-if="docDetail"
              :attachments="docDetail.attachments"
              :can-edit="docDetail.canEdit"
              :uploading="uploadingAttachment"
              @upload="chooseAttachment"
              @download="downloadAttachment"
              @remove="removeAttachment"
            />
          </div>
        </template>
        <el-alert
          v-else-if="docLoadError"
          type="warning"
          :title="docLoadError"
          show-icon
          :closable="false"
        />
        <el-empty v-else description="请在左侧选择目录或文档" />
        <input ref="attachmentFileInput" type="file" hidden @change="onAttachmentFileChange" />
      </DataCard>
    </div>

    <!-- 新建/重命名目录弹窗 -->
    <el-dialog
      v-model="folderDialogVisible"
      :title="folderForm.id ? '重命名目录' : '新建目录'"
      width="440px"
      destroy-on-close
    >
      <el-form :model="folderForm" label-width="90px">
        <el-form-item label="目录名称">
          <el-input v-model="folderForm.title" maxlength="100" placeholder="请输入目录名称" />
        </el-form-item>
        <el-form-item label="同级排序">
          <el-input-number v-model="folderForm.sortNo" :min="0" :step="1" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="folderDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingFolder" @click="submitFolder">确定</el-button>
      </template>
    </el-dialog>

    <!-- 同空间移动节点弹窗 -->
    <el-dialog v-model="moveDialogVisible" title="同空间移动" width="440px" destroy-on-close>
      <el-form :model="moveForm" label-width="100px">
        <el-form-item label="目标父目录">
          <el-select v-model="moveForm.targetParentId" style="width: 100%">
            <el-option
              v-for="opt in moveTargetOptions"
              :key="opt.id"
              :label="opt.label"
              :value="opt.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="同级排序">
          <el-input-number v-model="moveForm.sortNo" :min="0" :step="1" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="moveDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="movingNode" @click="submitMove">确定</el-button>
      </template>
    </el-dialog>

    <!-- 协作者抽屉（空间成员 / 文档分享共用） -->
    <el-drawer
      v-model="memberDrawerVisible"
      :title="memberDrawerMode === 'space' ? '空间成员与权限' : '文档协作者分享'"
      size="520px"
      destroy-on-close
    >
      <div v-if="canEditMembersInDrawer" class="kb-member-form">
        <el-select
          v-model="memberForm.targetType"
          style="width: 100px"
          @change="memberForm.targetId = undefined"
        >
          <el-option label="用户" value="USER" />
          <el-option label="部门" value="DEPT" />
        </el-select>
        <el-select v-model="memberForm.targetId" filterable placeholder="选择目标" style="flex: 1">
          <template v-if="memberForm.targetType === 'USER'">
            <el-option v-for="u in userOptions" :key="u.id" :label="u.displayName" :value="u.id" />
          </template>
          <template v-else>
            <el-option v-for="d in deptOptions" :key="d.id" :label="d.name" :value="d.id" />
          </template>
        </el-select>
        <el-select v-model="memberForm.role" style="width: 120px">
          <el-option
            v-for="opt in memberRoleOptions"
            :key="opt.value"
            :label="opt.label"
            :value="opt.value"
          />
        </el-select>
        <el-button type="primary" :loading="savingMember" @click="submitMember"
          >添加/更新</el-button
        >
      </div>

      <el-table v-loading="loadingMembers" :data="members" empty-text="暂无协作者" stripe>
        <el-table-column label="类型" width="80" align="center">
          <template #default="{ row }">{{ row.targetType === 'USER' ? '用户' : '部门' }}</template>
        </el-table-column>
        <el-table-column prop="targetName" label="名称" min-width="140" show-overflow-tooltip />
        <el-table-column label="权限" width="110" align="center">
          <template #default="{ row }">
            <el-tag :type="roleTagType(row.role)" size="small">{{ roleLabel(row.role) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="canEditMembersInDrawer" label="操作" width="90" align="center">
          <template #default="{ row }">
            <el-button link type="danger" @click="handleRemoveMember(row as KbMemberRecord)">
              移除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-drawer>

    <!-- 版本历史抽屉（#648，ADR 0110）：本票只做列表的最小渲染；对比视图与恢复是 T09/T10 -->
    <el-drawer v-model="versionsDrawerOpen" title="版本历史" size="520px" destroy-on-close>
      <p v-if="versionsError" role="alert" class="kb-versions-error">
        {{ versionsError }}
        <el-button link type="primary" @click="openVersionHistory">重试</el-button>
      </p>
      <el-table v-loading="loadingVersions" :data="versions" empty-text="暂无版本" stripe>
        <el-table-column label="版本" width="80" align="center">
          <template #default="{ row }">V{{ row.versionNo }}</template>
        </el-table-column>
        <el-table-column prop="title" label="标题" min-width="160" show-overflow-tooltip />
        <el-table-column label="编辑人" width="100" show-overflow-tooltip>
          <template #default="{ row }">{{ row.editorName || row.editorId }}</template>
        </el-table-column>
        <el-table-column prop="publishTime" label="时间" width="160" />
      </el-table>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'

import {
  createDoc,
  createFolder,
  diffDocAgainstCurrent,
  fetchKbImageBlob,
  getDocAttachmentDownloadUrl,
  getDocDetail,
  getSpaceTree,
  listDocMembers,
  listDocVersions,
  listSpaceMembers,
  listWorkDepts,
  listWorkSpaces,
  listWorkUsers,
  moveNode,
  publishDoc,
  removeDoc,
  removeDocAttachment,
  removeDocMember,
  removeFolder,
  removeSpaceMember,
  searchSpaceNodes,
  updateDoc,
  updateFolder,
  uploadDocAttachment,
  uploadKbImage,
  upsertDocMember,
  upsertSpaceMember,
  withdrawDoc,
} from '@/api/kb'
import DataCard from '@/components/DataCard.vue'
import ListLoadError from '@/components/ListLoadError.vue'
import PageHeader from '@/components/PageHeader.vue'
import QuillEditor from '@/richtext/QuillEditor.vue'
import KbDocAttachments from './KbDocAttachments.vue'
import { KB_IMAGE_PATH } from '@/richtext/rich-images'
import SafeRichText from '@/richtext/SafeRichText.vue'
import {
  createKbWork,
  flattenFolderOptions,
  isSpaceActive,
  KB_DOC_ROLE_OPTIONS,
  KB_SPACE_ROLE_OPTIONS,
  parseQueryDocId,
  roleLabel,
  roleTagType,
  validateFolderForm,
  type KbDeptRef,
  type KbDocTreeNode,
  type KbMemberRecord,
  type KbRole,
  type KbTargetType,
  type KbUserRef,
} from '@/config/kb'

interface KbTreeHandle {
  setCurrentKey(key?: number | null): void
}

defineOptions({ name: 'WorkKbPage' })
const route = useRoute()
const quillRef = ref<InstanceType<typeof QuillEditor> | null>(null)
const imageFileInput = ref<HTMLInputElement | null>(null)
const attachmentFileInput = ref<HTMLInputElement | null>(null)
const treeRef = ref<KbTreeHandle>()

const kb = createKbWork({
  listSpaces: listWorkSpaces,
  getTree: getSpaceTree,
  searchNodes: searchSpaceNodes,
  getDocDetail,
  createDoc,
  updateDoc,
  publishDoc,
  withdrawDoc,
  removeDoc,
  uploadKbImage,
  uploadDocAttachment,
  getDocAttachmentDownloadUrl,
  removeDocAttachment,
  listDocVersions,
  diffDocAgainstCurrent,
  confirm: (message, title) =>
    ElMessageBox.confirm(message, title, { type: 'warning' })
      .then(() => true)
      .catch(() => false),
  notify: (type, message) => {
    if (type === 'success') ElMessage.success(message)
    else if (type === 'warning') ElMessage.warning(message)
    else ElMessage.error(message)
  },
  openUrl: (url) => window.open(url, '_blank', 'noopener'),
  insertImage: (url) => quillRef.value?.insertImage(url),
})

const {
  spaces,
  currentSpaceId,
  loadingSpaces,
  spacesError,
  treeNodes,
  loadingTree,
  treeError,
  selectedNode,
  docDetail,
  docLoadError,
  loadingDoc,
  editingDoc,
  savingDoc,
  uploadingImage,
  uploadingAttachment,
  docForm,
  searchKeyword,
  searchActive,
  searchResults,
  docConflict,
  versions,
  loadingVersions,
  versionsError,
  versionsDrawerOpen,
  currentSpace,
  canEditSpace,
  canManageMembers,
  loadSpaces,
  loadTree,
  runSearch,
  clearSearch,
  changeSpace,
  selectNode,
  openDocByQuery,
  startEditDoc,
  openCreateDoc,
  cancelEditDoc,
  submitDoc,
  loadConflictDiff,
  loadLatestDocVersion,
  discardLocalChanges,
  openVersionHistory,
  publishDoc: publishSelectedDoc,
  withdrawDoc: withdrawSelectedDoc,
  deleteDoc: deleteSelectedDoc,
  uploadImage,
  uploadAttachment,
  downloadAttachment,
  removeAttachment,
  init,
} = kb

const spaceSelectValue = ref<number | undefined>(undefined)
watch(
  currentSpaceId,
  (value) => {
    spaceSelectValue.value = value
  },
  { immediate: true },
)

async function handleSpaceChange(nextSpaceId: number | undefined) {
  const changed = await changeSpace(nextSpaceId)
  if (!changed) spaceSelectValue.value = currentSpaceId.value
}

async function handleNodeClick(node: KbDocTreeNode) {
  const applied = await selectNode(node)
  if (!applied) {
    await nextTick()
    treeRef.value?.setCurrentKey?.(selectedNode.value?.id ?? null)
  }
}

// 目录弹窗
const folderDialogVisible = ref(false)
const savingFolder = ref(false)
const folderForm = reactive({
  id: null as number | null,
  parentId: 0,
  title: '',
  sortNo: 0,
})

// 移动弹窗
const moveDialogVisible = ref(false)
const movingNode = ref(false)
const moveTargetNodeId = ref<number | null>(null)
const moveForm = reactive({
  targetParentId: 0,
  sortNo: 0,
})
const moveTargetOptions = computed(() =>
  flattenFolderOptions(treeNodes.value, moveTargetNodeId.value),
)

// 协作者抽屉
const memberDrawerVisible = ref(false)
const memberDrawerMode = ref<'space' | 'doc'>('space')
const memberDocId = ref<number | null>(null)
const loadingMembers = ref(false)
const savingMember = ref(false)
const members = ref<KbMemberRecord[]>([])
const userOptions = ref<KbUserRef[]>([])
const deptOptions = ref<KbDeptRef[]>([])

const memberForm = reactive({
  targetType: 'USER' as KbTargetType,
  targetId: undefined as number | undefined,
  role: 'READ' as KbRole,
})

const memberRoleOptions = computed(() =>
  memberDrawerMode.value === 'space' ? KB_SPACE_ROLE_OPTIONS : KB_DOC_ROLE_OPTIONS,
)
const canEditMembersInDrawer = computed(() => isSpaceActive(currentSpace.value))

function chooseKbImage() {
  imageFileInput.value?.click()
}

async function onKbImageFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  await uploadImage(file)
}

function chooseAttachment() {
  attachmentFileInput.value?.click()
}

async function onAttachmentFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  await uploadAttachment(file)
}

function openCreateFolder(parentId: number) {
  folderForm.id = null
  folderForm.parentId = parentId
  folderForm.title = ''
  folderForm.sortNo = 0
  folderDialogVisible.value = true
}

function openRenameFolder(node: KbDocTreeNode) {
  folderForm.id = node.id
  folderForm.parentId = node.parentId
  folderForm.title = node.title
  folderForm.sortNo = node.sortNo ?? 0
  folderDialogVisible.value = true
}

async function submitFolder() {
  if (currentSpaceId.value == null) return
  const errorMessage = validateFolderForm(folderForm.title)
  if (errorMessage) {
    ElMessage.warning(errorMessage)
    return
  }
  const title = folderForm.title.trim()
  savingFolder.value = true
  try {
    if (folderForm.id == null) {
      await createFolder({
        spaceId: currentSpaceId.value,
        parentId: folderForm.parentId,
        title,
        sortNo: folderForm.sortNo,
      })
      ElMessage.success('新建目录成功')
    } else {
      await updateFolder({
        id: folderForm.id,
        title,
        sortNo: folderForm.sortNo,
      })
      ElMessage.success('目录已更新')
    }
    folderDialogVisible.value = false
    await loadTree()
  } finally {
    savingFolder.value = false
  }
}

function openMoveDialog(node: KbDocTreeNode) {
  moveTargetNodeId.value = node.id
  moveForm.targetParentId = node.parentId ?? 0
  moveForm.sortNo = node.sortNo ?? 0
  moveDialogVisible.value = true
}

async function submitMove() {
  if (moveTargetNodeId.value == null) return
  movingNode.value = true
  try {
    await moveNode(moveTargetNodeId.value, {
      targetParentId: moveForm.targetParentId,
      sortNo: moveForm.sortNo,
    })
    ElMessage.success('移动成功')
    moveDialogVisible.value = false
    await loadTree()
  } finally {
    movingNode.value = false
  }
}

async function handleDeleteFolder(node: KbDocTreeNode) {
  const confirmed = await ElMessageBox.confirm(`确认删除空目录「${node.title}」吗？`, '删除确认', {
    type: 'warning',
  }).catch(() => false)
  if (!confirmed) return
  await removeFolder(node.id)
  ElMessage.success('目录已删除')
  selectedNode.value = null
  await loadTree()
}

async function ensureMemberOptionsLoaded() {
  if (userOptions.value.length === 0) {
    userOptions.value = await listWorkUsers()
  }
  if (deptOptions.value.length === 0) {
    deptOptions.value = await listWorkDepts()
  }
}

async function openSpaceMembersDrawer() {
  if (currentSpaceId.value == null) return
  memberDrawerMode.value = 'space'
  memberDocId.value = null
  memberForm.targetType = 'USER'
  memberForm.targetId = undefined
  memberForm.role = 'READ'
  memberDrawerVisible.value = true
  await ensureMemberOptionsLoaded()
  await reloadMembers()
}

async function openDocMembersDrawer(node: KbDocTreeNode) {
  memberDrawerMode.value = 'doc'
  memberDocId.value = node.id
  memberForm.targetType = 'USER'
  memberForm.targetId = undefined
  memberForm.role = 'READ'
  memberDrawerVisible.value = true
  await ensureMemberOptionsLoaded()
  await reloadMembers()
}

async function reloadMembers() {
  loadingMembers.value = true
  try {
    if (memberDrawerMode.value === 'space' && currentSpaceId.value != null) {
      members.value = await listSpaceMembers(currentSpaceId.value)
    } else if (memberDrawerMode.value === 'doc' && memberDocId.value != null) {
      members.value = await listDocMembers(memberDocId.value)
    }
  } finally {
    loadingMembers.value = false
  }
}

async function submitMember() {
  if (memberForm.targetId == null) {
    ElMessage.warning('请选择用户或部门')
    return
  }
  savingMember.value = true
  try {
    const payload = {
      targetType: memberForm.targetType,
      targetId: memberForm.targetId,
      role: memberForm.role,
    }
    if (memberDrawerMode.value === 'space' && currentSpaceId.value != null) {
      await upsertSpaceMember(currentSpaceId.value, payload)
    } else if (memberDrawerMode.value === 'doc' && memberDocId.value != null) {
      await upsertDocMember(memberDocId.value, payload)
    }
    ElMessage.success('协作者权限已保存')
    await reloadMembers()
  } finally {
    savingMember.value = false
  }
}

async function handleRemoveMember(row: KbMemberRecord) {
  if (memberDrawerMode.value === 'space' && currentSpaceId.value != null) {
    await removeSpaceMember(currentSpaceId.value, row.id)
  } else if (memberDrawerMode.value === 'doc' && memberDocId.value != null) {
    await removeDocMember(memberDocId.value, row.id)
  }
  ElMessage.success('已移除协作者')
  await reloadMembers()
}

watch(
  () => route.query.docId,
  (next) => {
    const id = parseQueryDocId(next)
    if (id != null && docDetail.value?.id !== id) {
      void openDocByQuery(id)
    }
  },
)

onMounted(async () => {
  await init(parseQueryDocId(route.query.docId))
})
</script>

<style lang="scss" scoped>
.kb-layout {
  display: grid;
  grid-template-columns: 320px 1fr;
  gap: 16px;
  align-items: start;
}

.kb-space-bar {
  margin-bottom: 12px;
}

.kb-space-meta {
  display: flex;
  gap: 6px;
  margin-top: 8px;
}

.kb-search-bar {
  margin-bottom: 12px;
}

.kb-tree-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.kb-tree-toolbar-actions {
  display: flex;
  gap: 8px;
}

.kb-edit-title-wrap {
  flex: 1;
}

.kb-editor-wrap {
  margin-bottom: 16px;
}

.kb-uploading-hint {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--ls-text-secondary);
}

.kb-attachments-section {
  margin-top: 12px;
}

.kb-attachments-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.kb-attachments-title {
  font-size: 14px;
  font-weight: 600;
}

.kb-attachments-empty {
  font-size: 13px;
  color: var(--ls-text-muted);
}

.kb-attachment-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.kb-attachment-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
}

.kb-attachment-name {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kb-attachment-size {
  font-size: 12px;
  color: var(--ls-text-muted);
}

.kb-attachment-ops {
  display: flex;
  gap: 6px;
}

.kb-tree-heading {
  font-size: 13px;
  font-weight: 600;
  color: var(--ls-text-secondary);
}

.kb-tree-body {
  min-height: 240px;
}

.kb-search-item {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  padding: 6px 8px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;

  &:hover,
  &.is-active {
    background: var(--el-fill-color-light);
  }
}

.kb-tree-node {
  display: flex;
  align-items: center;
  width: 100%;
  overflow: hidden;
}

.kb-tree-node-main {
  display: flex;
  align-items: center;
  gap: 6px;
  overflow: hidden;
}

.kb-node-type {
  font-size: 12px;
  color: var(--ls-text-muted);
  flex-shrink: 0;
}

.kb-node-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kb-detail-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.kb-detail-title {
  margin: 0 0 6px;
  font-size: 18px;
}

.kb-detail-meta {
  margin: 0;
  font-size: 13px;
  color: var(--ls-text-secondary);
}

.kb-detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.kb-detail-placeholder {
  color: var(--ls-text-secondary);
  line-height: 1.6;
}

.kb-member-form {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
}

.kb-version-tag {
  margin-left: 6px;
}

/* 编辑基线冲突（#648）：差异用语义标签着色——新增绿、删除红（ADR 0110） */
.kb-conflict-alert {
  margin-bottom: 12px;
}

.kb-conflict-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.kb-conflict-meta {
  font-size: 12px;
  color: var(--ls-text-muted);
}

.kb-conflict-error {
  margin: 0 0 12px;
  font-size: 13px;
  color: var(--ls-danger);
}

.kb-conflict-diff {
  margin-bottom: 16px;
  padding: 12px 16px;
  border: 1px solid var(--ls-border);
  border-radius: var(--ls-radius-md);
  background: var(--ls-surface-subtle);
  max-height: 320px;
  overflow: auto;
}

.kb-conflict-title {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 600;
}

.kb-diff-op {
  margin: 4px 0;
  padding: 2px 6px;
  border-radius: var(--ls-radius-sm);
  font-size: 13px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
}

.kb-diff-op--equal {
  color: var(--ls-text-primary);
}

.kb-diff-op--insert {
  background: var(--ls-success-tint);
  color: var(--ls-success);
}

.kb-diff-op--delete {
  background: var(--ls-danger-tint);
  color: var(--ls-danger);
}

.kb-diff-op--insert ins,
.kb-diff-op--delete del {
  text-decoration: none;
}

.kb-versions-error {
  margin: 0 0 12px;
  font-size: 13px;
  color: var(--ls-danger);
}

@media (max-width: 900px) {
  .kb-layout {
    grid-template-columns: 1fr;
  }
}
</style>
