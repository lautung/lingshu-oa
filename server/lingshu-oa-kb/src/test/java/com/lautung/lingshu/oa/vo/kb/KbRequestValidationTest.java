package com.lautung.lingshu.oa.vo.kb;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** #506：知识库请求 DTO 的 JSR-303 值域、元素与上限约束，与 service 既有 201 文案对齐。 */
class KbRequestValidationTest {

    private static final Validator VALIDATOR =
            Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void memberRequestConstraints() {
        assertEquals(Set.of(), messages(validMember()));

        KbMemberRequest badType = validMember();
        badType.setTargetType("ROLE");
        assertEquals(Set.of("协作者目标类型不合法"), messages(badType));

        KbMemberRequest blankType = validMember();
        blankType.setTargetType(" ");
        assertEquals(Set.of("目标类型不能为空"), messages(blankType));

        KbMemberRequest badRole = validMember();
        badRole.setRole("OWNER");
        assertEquals(Set.of("协作者角色不合法"), messages(badRole));

        // ADMIN 是合法空间角色字面量，文档级禁止由服务层按上下文拒绝。
        KbMemberRequest adminRole = validMember();
        adminRole.setRole("ADMIN");
        assertEquals(Set.of(), messages(adminRole));

        KbMemberRequest zeroTarget = validMember();
        zeroTarget.setTargetId(0L);
        assertEquals(Set.of("目标 id 不合法"), messages(zeroTarget));

        KbMemberRequest negativeTarget = validMember();
        negativeTarget.setTargetId(-1L);
        assertEquals(Set.of("目标 id 不合法"), messages(negativeTarget));
    }

    @Test
    void spaceSaveAndUpdateConstraints() {
        assertEquals(Set.of(), messages(validSpaceSave()));

        KbSpaceSaveRequest badVisibility = validSpaceSave();
        badVisibility.setVisibility("PUBLIC");
        assertEquals(Set.of("空间可见范围不合法"), messages(badVisibility));

        KbSpaceSaveRequest nullElement = validSpaceSave();
        nullElement.setAdminUserIds(new ArrayList<>(List.of(1L)) {{
            add(null);
        }});
        assertEquals(Set.of("管理员用户标识不能为空"), messages(nullElement));

        KbSpaceSaveRequest zeroAdmin = validSpaceSave();
        zeroAdmin.setAdminUserIds(List.of(0L));
        assertEquals(Set.of("管理员用户标识不合法"), messages(zeroAdmin));

        KbSpaceSaveRequest tooManyAdmins = validSpaceSave();
        List<Long> admins = new ArrayList<>();
        for (long i = 1; i <= 101; i++) {
            admins.add(i);
        }
        tooManyAdmins.setAdminUserIds(admins);
        assertEquals(Set.of("空间管理员不能超过 100 人"), messages(tooManyAdmins));

        KbSpaceSaveRequest oneHundredAdmins = validSpaceSave();
        oneHundredAdmins.setAdminUserIds(admins.subList(0, 100));
        assertEquals(Set.of(), messages(oneHundredAdmins));

        KbSpaceUpdateRequest badUpdateVisibility = validSpaceUpdate();
        badUpdateVisibility.setVisibility("PUBLIC");
        assertEquals(Set.of("空间可见范围不合法"), messages(badUpdateVisibility));

        KbSpaceUpdateRequest zeroId = validSpaceUpdate();
        zeroId.setId(0L);
        assertEquals(Set.of("知识空间不存在"), messages(zeroId));
    }

    @Test
    void docAndFolderConstraints() {
        assertEquals(Set.of(), messages(validDocSave()));
        assertEquals(Set.of(), messages(validDocUpdate()));
        assertEquals(Set.of(), messages(validFolderSave()));
        assertEquals(Set.of(), messages(validFolderUpdate()));
        assertEquals(Set.of(), messages(validMove()));

        KbDocSaveRequest badStatus = validDocSave();
        badStatus.setStatus(2);
        assertEquals(Set.of("文档状态不合法"), messages(badStatus));

        KbDocSaveRequest zeroSpace = validDocSave();
        zeroSpace.setSpaceId(0L);
        assertEquals(Set.of("知识空间不存在"), messages(zeroSpace));

        KbDocSaveRequest negativeParent = validDocSave();
        negativeParent.setParentId(-1L);
        assertEquals(Set.of("目标父目录不存在或不是有效目录"), messages(negativeParent));

        KbDocUpdateRequest zeroDoc = validDocUpdate();
        zeroDoc.setId(0L);
        assertEquals(Set.of("文档不存在"), messages(zeroDoc));

        KbFolderSaveRequest negativeFolderParent = validFolderSave();
        negativeFolderParent.setParentId(-1L);
        assertEquals(Set.of("目标父目录不存在或不是有效目录"), messages(negativeFolderParent));

        KbFolderUpdateRequest zeroFolder = validFolderUpdate();
        zeroFolder.setId(0L);
        assertEquals(Set.of("目录不存在"), messages(zeroFolder));

        KbNodeMoveRequest negativeTarget = validMove();
        negativeTarget.setTargetParentId(-1L);
        assertEquals(Set.of("目标父节点必须为同空间有效目录"), messages(negativeTarget));
    }

    private static KbMemberRequest validMember() {
        KbMemberRequest request = new KbMemberRequest();
        request.setTargetType("USER");
        request.setTargetId(1L);
        request.setRole("READ");
        return request;
    }

    private static KbSpaceSaveRequest validSpaceSave() {
        KbSpaceSaveRequest request = new KbSpaceSaveRequest();
        request.setName("空间");
        request.setVisibility("ALL_READ");
        request.setAdminUserIds(List.of(1L));
        return request;
    }

    private static KbSpaceUpdateRequest validSpaceUpdate() {
        KbSpaceUpdateRequest request = new KbSpaceUpdateRequest();
        request.setId(1L);
        request.setName("空间");
        request.setVisibility("ALL_READ");
        return request;
    }

    private static KbDocSaveRequest validDocSave() {
        KbDocSaveRequest request = new KbDocSaveRequest();
        request.setSpaceId(1L);
        request.setTitle("文档");
        return request;
    }

    private static KbDocUpdateRequest validDocUpdate() {
        KbDocUpdateRequest request = new KbDocUpdateRequest();
        request.setId(1L);
        request.setTitle("文档");
        return request;
    }

    private static KbFolderSaveRequest validFolderSave() {
        KbFolderSaveRequest request = new KbFolderSaveRequest();
        request.setSpaceId(1L);
        request.setTitle("目录");
        return request;
    }

    private static KbFolderUpdateRequest validFolderUpdate() {
        KbFolderUpdateRequest request = new KbFolderUpdateRequest();
        request.setId(1L);
        request.setTitle("目录");
        return request;
    }

    private static KbNodeMoveRequest validMove() {
        KbNodeMoveRequest request = new KbNodeMoveRequest();
        request.setTargetParentId(0L);
        return request;
    }

    private static Set<String> messages(Object request) {
        return VALIDATOR.validate(request).stream()
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.toSet());
    }
}
