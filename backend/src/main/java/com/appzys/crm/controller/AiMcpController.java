package com.appzys.crm.controller;

import com.appzys.crm.dto.*;
import com.appzys.crm.model.AiAuditLog;
import com.appzys.crm.model.LeadStatus;
import com.appzys.crm.repository.AiAuditLogRepository;
import com.appzys.crm.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

/**
 * Remote Streamable HTTP MCP (Model Context Protocol) Adapter for ChatGPT & Remote AI Clients.
 * Secured by AuthSecurityFilter on /api/ai/** (requires per-employee AI token; rejects Master Admin & legacy global keys).
 */
@Slf4j
@RestController
@RequestMapping("/api/ai/mcp")
@RequiredArgsConstructor
public class AiMcpController {

    private final CompanyService companyService;
    private final CompanyContactService contactService;
    private final DashboardService dashboardService;
    private final DuplicateDetectionService duplicateDetectionService;
    private final AiAuditLogRepository aiAuditLogRepository;
    private final AuthSessionService authSessionService;
    private final ObjectMapper objectMapper;

    @GetMapping
    public ResponseEntity<Void> handleGet() {
        // Per MCP Streamable HTTP spec, servers without unsolicited SSE streams return 405 Method Not Allowed
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build();
    }

    @DeleteMapping
    public ResponseEntity<Void> handleDelete() {
        return ResponseEntity.ok().build();
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> handleMcpPost(
            @RequestBody Map<String, Object> req,
            HttpServletRequest httpRequest
    ) {
        Object id = req.get("id");
        String method = req.get("method") != null ? req.get("method").toString() : "";
        @SuppressWarnings("unchecked")
        Map<String, Object> params = req.get("params") instanceof Map<?, ?> m
                ? (Map<String, Object>) m
                : Collections.emptyMap();

        if (method.startsWith("notifications/") || (id == null && !method.isBlank() && !"initialize".equals(method))) {
            return ResponseEntity.accepted().build();
        }

        if ("initialize".equals(method)) {
            String requestedVersion = params.get("protocolVersion") != null ? params.get("protocolVersion").toString() : "2025-03-26";
            String negotiatedVersion = Set.of("2025-06-18", "2025-03-26", "2024-11-05").contains(requestedVersion)
                    ? requestedVersion
                    : "2025-03-26";
            Map<String, Object> result = Map.of(
                    "protocolVersion", negotiatedVersion,
                    "capabilities", Map.of("tools", Map.of("listChanged", false)),
                    "serverInfo", Map.of("name", "appzys-crm-remote-mcp", "version", "1.0.0")
            );
            String tokenId = getAttr(httpRequest, "authenticated_ai_token_id", UUID.randomUUID().toString());
            return ResponseEntity.ok()
                    .header("Mcp-Session-Id", tokenId)
                    .body(jsonRpcResult(id, result));
        }

        if ("ping".equals(method)) {
            return ResponseEntity.ok(jsonRpcResult(id, Collections.emptyMap()));
        }

        if ("tools/list".equals(method)) {
            return ResponseEntity.ok(jsonRpcResult(id, Map.of("tools", getApprovedTools())));
        }

        if ("tools/call".equals(method)) {
            String toolName = params.get("name") != null ? params.get("name").toString() : "";
            @SuppressWarnings("unchecked")
            Map<String, Object> args = params.get("arguments") instanceof Map<?, ?> a
                    ? (Map<String, Object>) a
                    : Collections.emptyMap();
            try {
                Object data = executeTool(toolName, args, httpRequest);
                String jsonText = objectMapper.writeValueAsString(data);
                return ResponseEntity.ok(jsonRpcResult(id, Map.of(
                        "content", List.of(Map.of("type", "text", "text", jsonText)),
                        "isError", false
                )));
            } catch (Exception e) {
                return ResponseEntity.ok(jsonRpcResult(id, Map.of(
                        "content", List.of(Map.of("type", "text", "text", e.getMessage() != null ? e.getMessage() : "Tool execution failed")),
                        "isError", true
                )));
            }
        }

        return ResponseEntity.ok(Map.of(
                "jsonrpc", "2.0",
                "id", id != null ? id : "",
                "error", Map.of("code", -32601, "message", "Method not found: " + method)
        ));
    }

    private void requireScope(HttpServletRequest request, String requiredScope) {
        String granted = getAttr(request, "authenticated_ai_scopes", "");
        if (!AuthSessionService.hasAiScope(granted, requiredScope)) {
            recordAudit(request, "MCP_SCOPE_DENIED", "SECURITY", null, "Missing required scope: " + requiredScope, "FORBIDDEN");
            throw new SecurityException("Insufficient AI token scope: requires " + requiredScope);
        }
    }

    private Object executeTool(String toolName, Map<String, Object> args, HttpServletRequest request) {
        return switch (toolName) {
            case "get_dashboard_overview" -> {
                requireScope(request, "READ");
                DashboardOverviewDto dto = dashboardService.getDashboardOverview();
                recordAudit(request, "MCP_DASHBOARD_READ", "DASHBOARD", null, "Read dashboard overview via remote MCP", "SUCCESS");
                yield dto;
            }
            case "check_duplicate" -> {
                requireScope(request, "READ");
                String name = reqStr(args.get("name"), "name");
                String website = reqStr(args.get("officialWebsite"), "officialWebsite");
                DuplicateCheckResponse dup = duplicateDetectionService.checkDuplicate(name, website, str(args.get("sourceUrl")));
                recordAudit(request, "MCP_DUPLICATE_CHECK", "COMPANY", null, "Checked duplicate via remote MCP: " + name, "SUCCESS");
                yield dup;
            }
            case "search_companies" -> {
                requireScope(request, "READ");
                String search = str(args.get("search"));
                String status = str(args.get("status"));
                List<CompanyDetailDto> results = companyService.getAllCompanies(search, status, null, null, null, null, "NEW");
                List<CompanyDetailDto> limited = results.size() > 50 ? results.subList(0, 50) : results;
                recordAudit(request, "MCP_COMPANY_SEARCH", "COMPANY", null, "Searched companies via remote MCP (" + limited.size() + " results)", "SUCCESS");
                yield limited;
            }
            case "get_company" -> {
                requireScope(request, "READ");
                Long id = toLong(args.get("id"), "id");
                CompanyDetailDto dto = companyService.getCompanyById(id);
                recordAudit(request, "MCP_COMPANY_READ", "COMPANY", id, "Read company #" + id + " via remote MCP", "SUCCESS");
                yield dto;
            }
            case "create_company" -> {
                requireScope(request, "WRITE_LEADS");
                String name = reqStr(args.get("name"), "name");
                String website = reqStr(args.get("officialWebsite"), "officialWebsite");
                DuplicateCheckResponse dup = duplicateDetectionService.checkDuplicate(name, website, null);
                if (dup.isDuplicateFound()) {
                    Long matchedId = (dup.getMatchingCompanies() != null && !dup.getMatchingCompanies().isEmpty())
                            ? dup.getMatchingCompanies().get(0).getId() : null;
                    recordAudit(request, "MCP_LEAD_CREATE_CONFLICT", "COMPANY", matchedId, "Duplicate rejected via remote MCP: " + name, "CONFLICT");
                    throw new IllegalStateException("Duplicate company rejected: " + dup.getReason());
                }
                LeadCreateRequest leadReq = new LeadCreateRequest();
                leadReq.setName(name);
                leadReq.setOfficialWebsite(website);
                leadReq.setContactPerson(str(args.get("contactPerson")));
                leadReq.setEmail(str(args.get("email")));
                leadReq.setPhone(str(args.get("phone")));
                String source = str(args.get("source"));
                leadReq.setSourcePlatform(source != null && source.toLowerCase().contains("website") ? "Company Website" : (source != null ? source : "LinkedIn"));
                leadReq.setSourceUrl(website);
                leadReq.setSourceNotes(args.get("notes") != null ? args.get("notes").toString() : "Created via Remote MCP");
                if (args.get("nextFollowUpDate") != null && !args.get("nextFollowUpDate").toString().isBlank()) {
                    leadReq.setFollowUpDate(LocalDate.parse(args.get("nextFollowUpDate").toString().trim()));
                }
                leadReq.setFollowUpReason(str(args.get("followUpReason")));
                CompanyDetailDto created = companyService.createLead(leadReq);
                if (args.get("status") != null && !args.get("status").toString().isBlank()) {
                    created = companyService.updateStatus(created.getId(), LeadStatus.valueOf(args.get("status").toString().trim().toUpperCase()));
                }
                recordAudit(request, "MCP_LEAD_CREATED", "COMPANY", created.getId(), "Created company via remote MCP: " + created.getName(), "SUCCESS");
                yield created;
            }
            case "update_company" -> {
                requireScope(request, "WRITE_LEADS");
                Long id = toLong(args.get("id"), "id");
                LeadUpdateRequest upd = new LeadUpdateRequest();
                upd.setName(str(args.get("name")));
                upd.setOfficialWebsite(str(args.get("officialWebsite")));
                upd.setContactPerson(str(args.get("contactPerson")));
                upd.setEmail(str(args.get("email")));
                upd.setPhone(str(args.get("phone")));
                if (args.get("status") != null && !args.get("status").toString().isBlank()) {
                    upd.setStatus(LeadStatus.valueOf(args.get("status").toString().trim().toUpperCase()));
                }
                CompanyDetailDto updated = companyService.updateLead(id, upd);
                recordAudit(request, "MCP_LEAD_UPDATED", "COMPANY", id, "Updated company via remote MCP: " + updated.getName(), "SUCCESS");
                yield updated;
            }
            case "update_company_status" -> {
                requireScope(request, "WRITE_LEADS");
                Long id = toLong(args.get("id"), "id");
                LeadStatus st = LeadStatus.valueOf(reqStr(args.get("status"), "status").toUpperCase());
                CompanyDetailDto updated = companyService.updateStatus(id, st);
                recordAudit(request, "MCP_STATUS_UPDATED", "COMPANY", id, "Updated status via remote MCP to " + st.name(), "SUCCESS");
                yield updated;
            }
            case "list_contacts" -> {
                requireScope(request, "READ");
                Long companyId = toLong(args.get("companyId"), "companyId");
                List<CompanyContactDto> list = contactService.getContactsForCompany(companyId);
                recordAudit(request, "MCP_CONTACTS_READ", "CONTACT", companyId, "Listed contacts via remote MCP for company #" + companyId, "SUCCESS");
                yield list;
            }
            case "get_contact" -> {
                requireScope(request, "READ");
                Long companyId = toLong(args.get("companyId"), "companyId");
                Long contactId = toLong(args.get("contactId"), "contactId");
                CompanyContactDto dto = contactService.getContactById(companyId, contactId);
                recordAudit(request, "MCP_CONTACT_READ", "CONTACT", contactId, "Read contact #" + contactId + " via remote MCP", "SUCCESS");
                yield dto;
            }
            case "create_contact" -> {
                requireScope(request, "WRITE_CONTACTS");
                Long companyId = toLong(args.get("companyId"), "companyId");
                CompanyContactCreateRequest cReq = new CompanyContactCreateRequest();
                cReq.setPersonName(reqStr(args.get("name"), "name"));
                cReq.setDesignation(str(args.get("role")));
                cReq.setEmail(str(args.get("email")));
                cReq.setPhone(str(args.get("phone")));
                cReq.setLinkedinUrl(str(args.get("linkedinUrl")));
                CompanyContactDto created = contactService.createContact(companyId, cReq);
                recordAudit(request, "MCP_CONTACT_ADDED", "CONTACT", created.getId(), "Added contact via remote MCP", "SUCCESS");
                yield created;
            }
            case "update_contact" -> {
                requireScope(request, "WRITE_CONTACTS");
                Long companyId = toLong(args.get("companyId"), "companyId");
                Long contactId = toLong(args.get("contactId"), "contactId");
                CompanyContactUpdateRequest uReq = new CompanyContactUpdateRequest();
                uReq.setPersonName(reqStr(args.get("personName"), "personName"));
                uReq.setDesignation(str(args.get("designation")));
                uReq.setEmail(str(args.get("email")));
                uReq.setPhone(str(args.get("phone")));
                uReq.setLinkedinUrl(str(args.get("linkedinUrl")));
                CompanyContactDto updated = contactService.updateContact(companyId, contactId, uReq);
                recordAudit(request, "MCP_CONTACT_UPDATED", "CONTACT", contactId, "Updated contact via remote MCP", "SUCCESS");
                yield updated;
            }
            case "update_contact_status" -> {
                requireScope(request, "WRITE_CONTACTS");
                Long companyId = toLong(args.get("companyId"), "companyId");
                Long contactId = toLong(args.get("contactId"), "contactId");
                CompanyContactDto updated = contactService.updateContactStatus(companyId, contactId, reqStr(args.get("status"), "status"));
                recordAudit(request, "MCP_CONTACT_STATUS_UPDATED", "CONTACT", contactId, "Updated contact status via remote MCP", "SUCCESS");
                yield updated;
            }
            case "schedule_followup" -> {
                requireScope(request, "WRITE_FOLLOWUPS");
                Long companyId = toLong(args.get("companyId"), "companyId");
                ScheduleFollowUpRequest fReq = new ScheduleFollowUpRequest();
                fReq.setScheduledDate(LocalDate.parse(reqStr(args.get("date"), "date")));
                fReq.setReason(reqStr(args.get("reason"), "reason"));
                CompanyDetailDto updated = companyService.scheduleFollowUp(companyId, fReq);
                recordAudit(request, "MCP_FOLLOW_UP_SCHEDULED", "COMPANY", companyId, "Scheduled follow-up via remote MCP", "SUCCESS");
                yield updated;
            }
            case "complete_followup" -> {
                requireScope(request, "WRITE_FOLLOWUPS");
                Long companyId = toLong(args.get("companyId"), "companyId");
                Long followUpId = toLong(args.get("followUpId"), "followUpId");
                CompanyDetailDto updated = companyService.completeFollowUp(companyId, followUpId);
                recordAudit(request, "MCP_FOLLOW_UP_COMPLETED", "FOLLOW_UP", followUpId, "Completed follow-up via remote MCP", "SUCCESS");
                yield updated;
            }
            case "log_company_activity" -> {
                requireScope(request, "WRITE_ACTIVITIES");
                Long companyId = toLong(args.get("companyId"), "companyId");
                AddActivityRequest aReq = new AddActivityRequest();
                String type = reqStr(args.get("type"), "type");
                aReq.setActivityType(type);
                aReq.setTitle(type);
                aReq.setDescription(reqStr(args.get("description"), "description"));
                aReq.setPlatform(getAttr(request, "authenticated_ai_agent", "MCP"));
                CompanyDetailDto.ActivityDto dto = companyService.addManualActivity(companyId, aReq);
                recordAudit(request, "MCP_ACTIVITY_LOGGED", "COMPANY", companyId, "Logged company activity via remote MCP", "SUCCESS");
                yield dto;
            }
            case "log_contact_activity" -> {
                requireScope(request, "WRITE_ACTIVITIES");
                Long companyId = toLong(args.get("companyId"), "companyId");
                Long contactId = toLong(args.get("contactId"), "contactId");
                AddPersonActivityRequest pReq = new AddPersonActivityRequest();
                pReq.setActivityType(reqStr(args.get("activityType"), "activityType"));
                pReq.setPlatform(str(args.get("platform")));
                if (args.get("activityDate") != null && !args.get("activityDate").toString().isBlank()) {
                    pReq.setActivityDate(LocalDate.parse(args.get("activityDate").toString().trim()));
                }
                pReq.setDescription(reqStr(args.get("description"), "description"));
                CompanyDetailDto.ActivityDto dto = contactService.addPersonActivity(companyId, contactId, pReq);
                recordAudit(request, "MCP_CONTACT_ACTIVITY_LOGGED", "CONTACT", contactId, "Logged contact activity via remote MCP", "SUCCESS");
                yield dto;
            }
            case "get_contact_activities" -> {
                requireScope(request, "READ");
                Long companyId = toLong(args.get("companyId"), "companyId");
                Long contactId = toLong(args.get("contactId"), "contactId");
                List<CompanyDetailDto.ActivityDto> list = contactService.getPersonActivities(companyId, contactId);
                recordAudit(request, "MCP_CONTACT_ACTIVITIES_READ", "CONTACT", contactId, "Read contact activities via remote MCP", "SUCCESS");
                yield list;
            }
            default -> throw new IllegalArgumentException("Unknown MCP tool: " + toolName);
        };
    }

    public List<Map<String, Object>> getApprovedTools() {
        return List.of(
                tool("get_dashboard_overview", "Get CRM dashboard summary.", Map.of("type", "object", "properties", Map.of())),
                tool("check_duplicate", "Check whether a company already exists in the CRM by name or website.", Map.of("type", "object", "required", List.of("name", "officialWebsite"), "properties", Map.of("name", Map.of("type", "string"), "officialWebsite", Map.of("type", "string"), "sourceUrl", Map.of("type", "string")))),
                tool("search_companies", "Search companies by keyword and/or status.", Map.of("type", "object", "properties", Map.of("search", Map.of("type", "string"), "status", Map.of("type", "string")))),
                tool("get_company", "Get full company details by ID.", Map.of("type", "object", "required", List.of("id"), "properties", Map.of("id", Map.of("type", "number")))),
                tool("create_company", "Create a new company lead with duplicate protection.", Map.of("type", "object", "required", List.of("name", "officialWebsite"), "properties", Map.of("name", Map.of("type", "string"), "officialWebsite", Map.of("type", "string"), "contactPerson", Map.of("type", "string"), "email", Map.of("type", "string"), "phone", Map.of("type", "string"), "source", Map.of("type", "string"), "notes", Map.of("type", "string"), "status", Map.of("type", "string"), "nextFollowUpDate", Map.of("type", "string"), "followUpReason", Map.of("type", "string")))),
                tool("update_company", "Update company details.", Map.of("type", "object", "required", List.of("id"), "properties", Map.of("id", Map.of("type", "number"), "name", Map.of("type", "string"), "officialWebsite", Map.of("type", "string"), "contactPerson", Map.of("type", "string"), "email", Map.of("type", "string"), "phone", Map.of("type", "string"), "status", Map.of("type", "string")))),
                tool("update_company_status", "Update company pipeline status.", Map.of("type", "object", "required", List.of("id", "status"), "properties", Map.of("id", Map.of("type", "number"), "status", Map.of("type", "string")))),
                tool("list_contacts", "List contacts for a company.", Map.of("type", "object", "required", List.of("companyId"), "properties", Map.of("companyId", Map.of("type", "number")))),
                tool("get_contact", "Get a specific contact under a company.", Map.of("type", "object", "required", List.of("companyId", "contactId"), "properties", Map.of("companyId", Map.of("type", "number"), "contactId", Map.of("type", "number")))),
                tool("create_contact", "Add a contact person to a company.", Map.of("type", "object", "required", List.of("companyId", "name"), "properties", Map.of("companyId", Map.of("type", "number"), "name", Map.of("type", "string"), "role", Map.of("type", "string"), "email", Map.of("type", "string"), "phone", Map.of("type", "string"), "linkedinUrl", Map.of("type", "string")))),
                tool("update_contact", "Update an existing contact person.", Map.of("type", "object", "required", List.of("companyId", "contactId", "personName"), "properties", Map.of("companyId", Map.of("type", "number"), "contactId", Map.of("type", "number"), "personName", Map.of("type", "string"), "designation", Map.of("type", "string"), "email", Map.of("type", "string"), "phone", Map.of("type", "string"), "linkedinUrl", Map.of("type", "string")))),
                tool("update_contact_status", "Update a contact pipeline status.", Map.of("type", "object", "required", List.of("companyId", "contactId", "status"), "properties", Map.of("companyId", Map.of("type", "number"), "contactId", Map.of("type", "number"), "status", Map.of("type", "string")))),
                tool("schedule_followup", "Schedule or reschedule a company follow-up.", Map.of("type", "object", "required", List.of("companyId", "date", "reason"), "properties", Map.of("companyId", Map.of("type", "number"), "date", Map.of("type", "string"), "reason", Map.of("type", "string")))),
                tool("complete_followup", "Mark a company follow-up as completed.", Map.of("type", "object", "required", List.of("companyId", "followUpId"), "properties", Map.of("companyId", Map.of("type", "number"), "followUpId", Map.of("type", "number")))),
                tool("log_company_activity", "Log a company-level outreach activity.", Map.of("type", "object", "required", List.of("companyId", "type", "description"), "properties", Map.of("companyId", Map.of("type", "number"), "type", Map.of("type", "string"), "description", Map.of("type", "string")))),
                tool("log_contact_activity", "Log a person-specific outreach activity.", Map.of("type", "object", "required", List.of("companyId", "contactId", "activityType", "description"), "properties", Map.of("companyId", Map.of("type", "number"), "contactId", Map.of("type", "number"), "activityType", Map.of("type", "string"), "platform", Map.of("type", "string"), "activityDate", Map.of("type", "string"), "description", Map.of("type", "string")))),
                tool("get_contact_activities", "Read outreach activities for a specific contact person.", Map.of("type", "object", "required", List.of("companyId", "contactId"), "properties", Map.of("companyId", Map.of("type", "number"), "contactId", Map.of("type", "number"))))
        );
    }

    private Map<String, Object> tool(String name, String description, Map<String, Object> inputSchema) {
        return Map.of("name", name, "description", description, "inputSchema", inputSchema);
    }

    private Map<String, Object> jsonRpcResult(Object id, Object result) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("result", result);
        return resp;
    }

    private String getAttr(HttpServletRequest request, String name, String fallback) {
        Object val = request.getAttribute(name);
        return val != null ? val.toString() : fallback;
    }

    private void recordAudit(HttpServletRequest request, String action, String entityType, Long entityId, String summary, String outcome) {
        try {
            String agentId = getAttr(request, "authenticated_ai_agent", "AI:Unknown");
            String memberId = getAttr(request, "crm_member_id", null);
            String memberName = getAttr(request, "crm_member_name", null);
            String tokenId = getAttr(request, "authenticated_ai_token_id", null);
            String clientIp = authSessionService.extractClientIp(request);
            aiAuditLogRepository.save(AiAuditLog.builder()
                    .agentId(memberId != null ? memberId + ":" + agentId : agentId)
                    .memberId(memberId)
                    .memberName(memberName)
                    .clientType(agentId)
                    .tokenId(tokenId)
                    .action(action)
                    .entityType(entityType)
                    .entityId(entityId)
                    .summary(summary != null && summary.length() > 255 ? summary.substring(0, 255) : summary)
                    .outcome(outcome != null ? outcome : "SUCCESS")
                    .ipAddress(clientIp)
                    .build());
        } catch (Exception e) {
            log.warn("Failed to write MCP audit log: {}", e.getMessage());
        }
    }

    private String str(Object val) {
        return val != null && !val.toString().isBlank() ? val.toString().trim() : null;
    }

    private String reqStr(Object val, String field) {
        String s = str(val);
        if (s == null) throw new IllegalArgumentException("Missing required field: " + field);
        return s;
    }

    private Long toLong(Object val, String field) {
        if (val == null) throw new IllegalArgumentException("Missing required field: " + field);
        if (val instanceof Number n) return n.longValue();
        return Long.parseLong(val.toString().trim());
    }
}
