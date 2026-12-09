package com.lautung.lingshu.oa.kb.service;

import com.lautung.lingshu.oa.vo.kb.KbSpaceSaveRequest;
import com.lautung.lingshu.oa.vo.kb.KbSpaceUpdateRequest;
import com.lautung.lingshu.oa.vo.kb.KbSpaceVo;
import com.lautung.lingshu.oa.vo.kb.KbUserRefVo;

import java.util.List;

/**
 * 后台知识空间管理服务（#393，ADR 0081）。
 */
public interface KbSpaceService {

    List<KbSpaceVo> listAll();

    KbSpaceVo save(Long currentUserId, KbSpaceSaveRequest request);

    KbSpaceVo update(KbSpaceUpdateRequest request);

    KbSpaceVo changeStatus(Long id, Integer status);

    void remove(Long id);

    List<KbUserRefVo> listEnabledUsers();
}
