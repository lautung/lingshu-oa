import request from '@/request/request'
import type {
  KbDeptRef,
  KbDocTreeNode,
  KbFolderSavePayload,
  KbFolderUpdatePayload,
  KbMemberPayload,
  KbMemberRecord,
  KbNodeMovePayload,
  KbSpaceRecord,
  KbSpaceSavePayload,
  KbSpaceUpdatePayload,
  KbUserRef,
} from '@/config/kb'

const SPACE_ADMIN_BASE = '/admin/kb/spaces'
const WORK_BASE = '/admin/kb/work'

export function listBackofficeSpaces(): Promise<KbSpaceRecord[]> {
  return request<KbSpaceRecord[]>({ url: SPACE_ADMIN_BASE, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function listBackofficeSpaceUsers(): Promise<KbUserRef[]> {
  return request<KbUserRef[]>({ url: `${SPACE_ADMIN_BASE}/users`, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function saveSpace(data: KbSpaceSavePayload): Promise<KbSpaceRecord> {
  return request<KbSpaceRecord>({ url: `${SPACE_ADMIN_BASE}/save`, method: 'post', data }).then(
    (res) => res.data,
  )
}

export function updateSpace(data: KbSpaceUpdatePayload): Promise<KbSpaceRecord> {
  return request<KbSpaceRecord>({ url: `${SPACE_ADMIN_BASE}/update`, method: 'put', data }).then(
    (res) => res.data,
  )
}

export function changeSpaceStatus(id: number, status: number): Promise<KbSpaceRecord> {
  return request<KbSpaceRecord>({
    url: `${SPACE_ADMIN_BASE}/${id}/status/${status}`,
    method: 'post',
  }).then((res) => res.data)
}

export function removeSpace(id: number): Promise<void> {
  return request({ url: `${SPACE_ADMIN_BASE}/remove/${id}`, method: 'delete' }).then(
    () => undefined,
  )
}

export function listWorkSpaces(): Promise<KbSpaceRecord[]> {
  return request<KbSpaceRecord[]>({ url: `${WORK_BASE}/spaces`, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function listWorkUsers(): Promise<KbUserRef[]> {
  return request<KbUserRef[]>({ url: `${WORK_BASE}/users`, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function listWorkDepts(): Promise<KbDeptRef[]> {
  return request<KbDeptRef[]>({ url: `${WORK_BASE}/depts`, method: 'get' }).then(
    (res) => res.data ?? [],
  )
}

export function listSpaceMembers(spaceId: number): Promise<KbMemberRecord[]> {
  return request<KbMemberRecord[]>({
    url: `${WORK_BASE}/spaces/${spaceId}/members`,
    method: 'get',
  }).then((res) => res.data ?? [])
}

export function upsertSpaceMember(spaceId: number, data: KbMemberPayload): Promise<KbMemberRecord> {
  return request<KbMemberRecord>({
    url: `${WORK_BASE}/spaces/${spaceId}/members`,
    method: 'put',
    data,
  }).then((res) => res.data)
}

export function removeSpaceMember(spaceId: number, memberId: number): Promise<void> {
  return request({
    url: `${WORK_BASE}/spaces/${spaceId}/members/${memberId}`,
    method: 'delete',
  }).then(() => undefined)
}

export function listDocMembers(docId: number): Promise<KbMemberRecord[]> {
  return request<KbMemberRecord[]>({
    url: `${WORK_BASE}/docs/${docId}/members`,
    method: 'get',
  }).then((res) => res.data ?? [])
}

export function upsertDocMember(docId: number, data: KbMemberPayload): Promise<KbMemberRecord> {
  return request<KbMemberRecord>({
    url: `${WORK_BASE}/docs/${docId}/members`,
    method: 'put',
    data,
  }).then((res) => res.data)
}

export function removeDocMember(docId: number, memberId: number): Promise<void> {
  return request({
    url: `${WORK_BASE}/docs/${docId}/members/${memberId}`,
    method: 'delete',
  }).then(() => undefined)
}

export function getSpaceTree(spaceId: number): Promise<KbDocTreeNode[]> {
  return request<KbDocTreeNode[]>({
    url: `${WORK_BASE}/spaces/${spaceId}/tree`,
    method: 'get',
  }).then((res) => res.data ?? [])
}

export function searchSpaceNodes(spaceId: number, keyword: string): Promise<KbDocTreeNode[]> {
  return request<KbDocTreeNode[]>({
    url: `${WORK_BASE}/spaces/${spaceId}/search`,
    method: 'get',
    params: { keyword },
  }).then((res) => res.data ?? [])
}

export function createFolder(data: KbFolderSavePayload): Promise<KbDocTreeNode> {
  return request<KbDocTreeNode>({ url: `${WORK_BASE}/folders`, method: 'post', data }).then(
    (res) => res.data,
  )
}

export function updateFolder(data: KbFolderUpdatePayload): Promise<KbDocTreeNode> {
  return request<KbDocTreeNode>({ url: `${WORK_BASE}/folders`, method: 'put', data }).then(
    (res) => res.data,
  )
}

export function moveNode(nodeId: number, data: KbNodeMovePayload): Promise<KbDocTreeNode> {
  return request<KbDocTreeNode>({
    url: `${WORK_BASE}/nodes/${nodeId}/move`,
    method: 'put',
    data,
  }).then((res) => res.data)
}

export function removeFolder(folderId: number): Promise<void> {
  return request({ url: `${WORK_BASE}/folders/${folderId}`, method: 'delete' }).then(
    () => undefined,
  )
}
