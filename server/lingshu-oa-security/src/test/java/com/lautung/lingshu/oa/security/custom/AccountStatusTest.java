package com.lautung.lingshu.oa.security.custom;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountStatusTest {

    @Test
    void onlyStatusOneIsEnabled() {
        assertTrue(AccountStatus.isEnabled(1));
        assertFalse(AccountStatus.isEnabled(0));
        assertFalse(AccountStatus.isEnabled(null));
        assertFalse(AccountStatus.isEnabled(2));
        assertFalse(AccountStatus.isEnabled(-1));
    }
}
