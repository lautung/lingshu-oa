package com.lautung.lingshu.oa.model.hr;

import com.lautung.lingshu.oa.model.system.SysUser;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HrEmployeeToStringTest {

    @Test
    void hrEmployeeToStringExcludesSensitivePiiFields() {
        HrEmployee employee = new HrEmployee();
        employee.setId(1L);
        employee.setEmployeeNo("EMP0001");
        employee.setUserId(10L);
        employee.setName("张三");
        employee.setPhone("13800131234");
        employee.setGender(1);
        employee.setBirthday(LocalDate.of(1990, 3, 7));
        employee.setIdCard("110101199003071234");
        employee.setEmergencyContactName("李四");
        employee.setEmergencyContactPhone("13900139000");
        employee.setDeptId(100L);
        employee.setPostId(200L);
        employee.setHireDate(LocalDate.of(2025, 1, 2));
        employee.setStatus(HrEmployee.STATUS_ACTIVE);
        employee.setRemark("正常在职");

        String text = employee.toString();

        assertTrue(text.contains("EMP0001"), text);
        assertTrue(text.contains("张三"), text);
        assertTrue(text.contains("正常在职"), text);

        assertFalse(text.contains("13800131234"), text);
        assertFalse(text.contains("phone="), text);
        assertFalse(text.contains("110101199003071234"), text);
        assertFalse(text.contains("idCard="), text);
        assertFalse(text.contains("李四"), text);
        assertFalse(text.contains("emergencyContactName="), text);
        assertFalse(text.contains("13900139000"), text);
        assertFalse(text.contains("emergencyContactPhone="), text);
    }

    @Test
    void sysUserToStringExcludesPassword() {
        SysUser user = new SysUser();
        user.setUsername("alice");
        user.setPassword("plain-secret-pw");

        String text = user.toString();

        assertTrue(text.contains("alice"), text);
        assertFalse(text.contains("plain-secret-pw"), text);
        assertFalse(text.contains("password="), text);
    }
}
