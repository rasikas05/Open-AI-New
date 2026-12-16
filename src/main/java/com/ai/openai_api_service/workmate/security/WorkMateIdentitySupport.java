package com.ai.openai_api_service.workmate.security;

/**
 * Builds the EmployeePrincipal confirmation key.
 * Must never equal the Cognito service-user {@code sub}.
 */
public final class WorkMateIdentitySupport {

    private WorkMateIdentitySupport() {
    }

    /**
     * Confirmation-store subject for WorkMate: {@code tenantCode|userId}.
     */
    public static String employeeSubjectKey(String tenantCode, String userId) {
        String tenant = tenantCode == null ? "" : tenantCode.trim();
        String user = userId == null ? "" : userId.trim();
        return tenant + "|" + user;
    }
}
