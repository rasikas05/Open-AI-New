package com.ai.openai_api_service.workmate.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class WorkMateIdentitySupportTest {

    @Test
    void employeeSubjectKey_joinsTenantAndUser() {
        assertEquals(
                "EM47JBNURMACJZ8F_DEM|USER01",
                WorkMateIdentitySupport.employeeSubjectKey("EM47JBNURMACJZ8F_DEM", "USER01")
        );
    }

    @Test
    void employeeSubjectKey_differsAcrossUsers() {
        String a = WorkMateIdentitySupport.employeeSubjectKey("EM47JBNURMACJZ8F_DEM", "A");
        String b = WorkMateIdentitySupport.employeeSubjectKey("EM47JBNURMACJZ8F_DEM", "B");
        assertNotEquals(a, b);
    }
}
