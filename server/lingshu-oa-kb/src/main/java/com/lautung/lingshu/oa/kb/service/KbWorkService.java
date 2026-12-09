package com.lautung.lingshu.oa.kb.service;

import com.lautung.lingshu.oa.vo.kb.KbDeptRefVo;
import com.lautung.lingshu.oa.vo.kb.KbDocDetailVo;
import com.lautung.lingshu.oa.vo.kb.KbDocSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbDocTreeNodeVo;
import com.lautung.lingshu.oa.vo.kb.KbDocUpdateRequest;
import com.lautung.lingshu.oa.vo.kb.KbFolderSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbFolderUpdateRequest;
import com.lautung.lingshu.oa.vo.kb.KbMemberRequest;
import com.lautung.lingshu.oa.vo.kb.KbMemberVo;
import com.lautung.lingshu.oa.vo.kb.KbNodeMoveRequest;
import com.lautung.lingshu.oa.vo.kb.KbSpaceVo;
import com.lautung.lingshu.oa.vo.kb.KbUserRefVo;

import java.util.List;

/**
 * 办事面知识库协同服务（#393，ADR 0081）。
 */
public interface KbWorkService {

    List<KbSpaceVo> listVisibleSpaces(Long userId);

    List<KbUserRefVo> listEnabledUsers();

    List<KbDeptRefVo> listEnabledDepts();

    List<KbMemberVo> listSpaceMembers(Long userId, Long spaceId);

    KbMemberVo upsertSpaceMember(Long userId, Long spaceId, KbMemberRequest request);

    void removeSpaceMember(Long userId, Long spaceId, Long memberId);

    List<KbMemberVo> listDocMembers(Long userId, Long docId);

    KbMemberVo upsertDocMember(Long userId, Long docId, KbMemberRequest request);

    void removeDocMember(Long userId, Long docId, Long memberId);

    List<KbDocTreeNodeVo> getTree(Long userId, Long spaceId);

    List<KbDocTreeNodeVo> searchByTitle(Long userId, Long spaceId, String keyword);

    KbDocTreeNodeVo createFolder(Long userId, KbFolderSaveRequest request);

    KbDocTreeNodeVo updateFolder(Long userId, KbFolderUpdateRequest request);

    KbDocTreeNodeVo moveNode(Long userId, Long nodeId, KbNodeMoveRequest request);

    void removeFolder(Long userId, Long folderId);

    KbDocDetailVo getDocDetail(Long userId, Long docId);

    KbDocDetailVo createDoc(Long userId, KbDocSaveRequest request);

    KbDocDetailVo updateDoc(Long userId, KbDocUpdateRequest request);

    KbDocDetailVo publishDoc(Long userId, Long docId);

    KbDocDetailVo withdrawDoc(Long userId, Long docId);

    void removeDoc(Long userId, Long docId);
}
