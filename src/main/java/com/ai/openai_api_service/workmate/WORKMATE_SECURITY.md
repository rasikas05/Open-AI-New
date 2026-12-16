# WorkMate dual-identity security

Homepages WorkMate uses **three** principals. The shared Cognito service-user ID token is **never** the employee.

| Principal | Source | Role |
| --- | --- | --- |
| TenantClientPrincipal | ION M2M JWT `client_id` | Tenant authorization via `TenantClientBindingService` |
| EmployeePrincipal | Request `userId` after M2M + allowlist | Audit + confirmation binding (`subject = tenantCode\|userId`) |
| TechnicalMcpPrincipal | Server-held Cognito **ID** token | MCP/Node `_meta` Bearer only |

## Confirmation binding

`McpPendingConfirmationStore` keys pending writes by `McpCallerIdentity.subject`.
WorkMate sets `subject = tenantCode + "|" + userId` so Employee A cannot consume Employee B’s token.
Direct `POST /mcp/chat` is unchanged (Cognito user `sub` remains subject).

## Token rules

- Never forward the Homepages M2M **access** token as `cognito_id_token`.
- Never put the service Cognito ID token in the widget or request body.
- Reject cached technical tokens unless JWT `token_use=id`.
- Allowlist: only `EM47JBNURMACJZ8F_DEM` (config).

## Residual risk

Under M2M, `userId` is tenant-scoped attribution (same class as Comprehend), not a second cryptographic user proof.
