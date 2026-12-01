# APPZYS CRM — Employee AI Integration Guide (Madhan / `emp2`)

## 1. Overview & Data Consistency
This integration connects **ChatGPT** and **Antigravity** directly to the APPZYS Client Acquisition CRM production backend (`https://appzys-crm-backend.onrender.com`).

- **Single Shared Database:** Every company, contact, follow-up, and outreach activity created or updated through AI writes directly to the same TiDB Cloud (`appzys_crm`) tables used by `https://appzys-crm-frontend.onrender.com`.
- **Safe Boundary:** AI tokens are restricted to `/api/ai/**`. Destructive `DELETE` routes and `/api/admin/**` routes are strictly blocked (`403 Forbidden` / `401 Unauthorized`).
- **Employee Attribution & Audit:** Every request is authenticated via Madhan's personal SHA-256 hashed bearer token, bound to `member_id = emp2`, rate-limited (60 req/min), and logged in `crm_ai_audit_logs`.

---

## 2. Integration URLs
- **Production Backend Base URL:** `https://appzys-crm-backend.onrender.com`
- **Remote Streamable HTTP MCP URL (ChatGPT):** `https://appzys-crm-backend.onrender.com/api/ai/mcp`
- **Employee Integration Page:** `https://appzys-crm-frontend.onrender.com/ai-integration/emp2`
- **OpenAPI 3.1 Specification:** `https://appzys-crm-backend.onrender.com/docs/openapi-ai.yaml`
- **Admin Provisioning Portal (Admin-only):** `https://appzys-crm-frontend.onrender.com/admin/ai-integrations`

---

## 3. ChatGPT Setup Instructions (Remote MCP & OpenAPI)
> **Important Platform Notice:** OpenAI is retiring legacy Custom GPTs on **December 11, 2026** (Custom GPT Actions do not transfer). Use the **Remote Streamable HTTP MCP** integration below for long-term support.

### Option A — Remote Streamable HTTP MCP (Recommended)
1. In ChatGPT Settings &rarr; **Apps / Connectors**, select **Add custom MCP server**.
2. Enter the Remote MCP URL: `https://appzys-crm-backend.onrender.com/api/ai/mcp`.
3. Select **Bearer Token** authentication and paste Madhan's **CHATGPT (`emp2`)** token.
4. Confirm write operations when prompted and test with: `"Show today's CRM dashboard summary."`

### Option B — Legacy Custom GPT Actions (OpenAPI 3.1, Transitional)
1. In Custom GPT **Configure &rarr; Actions**, import `https://appzys-crm-backend.onrender.com/docs/openapi-ai.yaml`.
2. Set **Authentication** to **API Key** &rarr; **Auth Type: Bearer** with Madhan's **CHATGPT (`emp2`)** token.

---

## 4. Antigravity MCP Setup Instructions
The repository includes a zero-dependency Node.js MCP server at `appzys-crm-mcp/index.js`.

Add the following to your Antigravity MCP configuration (using environment variables — **never** commit or hardcode raw tokens):

```json
{
  "mcpServers": {
    "appzys-crm": {
      "command": "node",
      "args": ["D:/Client Acquisition CRM/appzys-crm-mcp/index.js"],
      "env": {
        "APPZYS_CRM_BASE_URL": "https://appzys-crm-backend.onrender.com",
        "APPZYS_CRM_API_TOKEN": "<MADHAN_EMP2_ANTIGRAVITY_TOKEN>"
      }
    }
  }
}
```

---

## 5. Example CRM Prompts
- *"Show today's CRM dashboard summary."* (`GET /api/ai/dashboard/overview`)
- *"Find all companies with status Interested."* (`GET /api/ai/companies/search?status=INTERESTED`)
- *"Add a company named ABC Technologies with website https://abctech.example.com."* (`POST /api/ai/companies/check-duplicate` then `POST /api/ai/companies`)
- *"Update the company website for company #12."* (`PUT /api/ai/companies/12`)
- *"Add a contact named Priya Sharma to company #12."* (`POST /api/ai/companies/12/contacts`)
- *"Schedule a follow-up for tomorrow for company #12."* (`POST /api/ai/companies/12/follow-ups`)
- *"Mark follow-up #45 on company #12 as completed."* (`PATCH /api/ai/companies/12/follow-ups/45/complete`)

---

## 6. Troubleshooting & Error Codes
| HTTP Status | Meaning | Resolution |
| :--- | :--- | :--- |
| `401 Unauthorized` | Missing, invalid, or revoked token (or `emp2` is revoked) | Request a new token from Admin |
| `403 Forbidden` | AI token tried to access human-only `/api/**` routes | Use `/api/ai/**` routes only |
| `409 Conflict` | Duplicate company detected | Review `matchedCompanyId` and update existing company instead |
| `429 Too Many Requests` | Exceeded 60 requests/minute | Wait for `Retry-After` seconds |

---

## 7. Disabling Legacy Global AI Keys (Post-Verification)
Legacy environment keys (`CRM_AI_ANTIGRAVITY_KEY` and `CRM_AI_CHATGPT_KEY`) are already blocked from all employee-scoped CRUD (`/api/ai/companies/**`, `/api/ai/dashboard/**`, `/api/ai/mcp`) and permitted only on `GET /api/ai/health`. Once Madhan's `emp2` tokens are verified in production, set `CRM_AI_LEGACY_KEYS_ENABLED=false` in Render Backend Environment Variables to disable them completely.
