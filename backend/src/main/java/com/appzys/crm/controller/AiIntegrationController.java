package com.appzys.crm.controller;

import com.appzys.crm.dto.*;
import com.appzys.crm.model.AiAuditLog;
import com.appzys.crm.model.LeadStatus;
import com.appzys.crm.repository.AiAuditLogRepository;
import com.appzys.crm.service.AuthSessionService;
import com.appzys.crm.service.CompanyContactService;
import com.appzys.crm.service.CompanyService;
import com.appzys.crm.service.DashboardService;
import com.appzys.crm.service.DuplicateDetectionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiIntegrationController {

    private final CompanyService companyService;
    private final CompanyContactService contactService;
    private final DashboardService dashboardService;
    private final DuplicateDetectionService duplicateDetectionService;
    private final AiAuditLogRepository aiAuditLogRepository;
    private final AuthSessionService authSessionService;

    private String getAttr(HttpServletRequest request, String name, String fallback) {
        Object val = request.getAttribute(name);
        return val != null ? val.toString() : fallback;
    }

    private ResponseEntity<?> checkScope(HttpServletRequest request, String requiredScope) {
        String granted = getAttr(request, "authenticated_ai_scopes", "");
        if (!AuthSessionService.hasAiScope(granted, requiredScope)) {
            recordAudit(request, "SCOPE_DENIED", "SECURITY", null, "Missing required scope: " + requiredScope, "FORBIDDEN");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "error", "Forbidden",
                    "message", "Insufficient AI token scope: requires " + requiredScope
            ));
        }
        return null;
    }

    private void recordAudit(HttpServletRequest request, String action, String entityType, Long entityId, String summary, String outcome) {
        try {
            String agentId = getAttr(request, "authenticated_ai_agent", "AI:Unknown");
            String memberId = getAttr(request, "crm_member_id", null);
            String memberName = getAttr(request, "crm_member_name", null);
            String tokenId = getAttr(request, "authenticated_ai_token_id", null);
            String clientIp = authSessionService.extractClientIp(request);
            AiAuditLog logEntry = AiAuditLog.builder()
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
                    .build();
            aiAuditLogRepository.save(logEntry);
        } catch (Exception e) {
            log.warn("Failed to write AI audit log: {}", e.getMessage());
        }
    }

    // =========================================================================
    // HEALTH CHECK (Non-CRUD, accessible to legacy keys & employee AI tokens)
    // =========================================================================

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health(HttpServletRequest request) {
        String agentId = getAttr(request, "authenticated_ai_agent", "AI:Unknown");
        String memberId = getAttr(request, "crm_member_id", null);
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "agent", agentId,
                "employeeScoped", memberId != null
        ));
    }

    // =========================================================================
    // DASHBOARD OVERVIEW
    // =========================================================================

    @GetMapping("/dashboard/overview")
    public ResponseEntity<?> getDashboardOverview(HttpServletRequest request) {
        ResponseEntity<?> denied = checkScope(request, "READ");
        if (denied != null) return denied;
        DashboardOverviewDto overview = dashboardService.getDashboardOverview();
        recordAudit(request, "DASHBOARD_READ", "DASHBOARD", null, "Read CRM dashboard overview", "SUCCESS");
        return ResponseEntity.ok(overview);
    }

    // =========================================================================
    // COMPANIES CRUD (NO DELETE)
    // =========================================================================

    @PostMapping("/companies/check-duplicate")
    public ResponseEntity<?> checkDuplicate(
            @RequestParam("name") String name,
            @RequestParam("officialWebsite") String officialWebsite,
            @RequestParam(name = "sourceUrl", required = false) String sourceUrl,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "READ");
        if (denied != null) return denied;
        DuplicateCheckResponse res = duplicateDetectionService.checkDuplicate(name, officialWebsite, sourceUrl);
        recordAudit(request, "DUPLICATE_CHECK", "COMPANY", null, "Checked duplicate for " + name, "SUCCESS");
        return ResponseEntity.ok(res);
    }

    @GetMapping("/companies/search")
    public ResponseEntity<?> searchLeads(
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "status", required = false) String status,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "READ");
        if (denied != null) return denied;
        List<CompanyDetailDto> results = companyService.getAllCompanies(search, status, null, null, null, null, "NEW");
        if (results.size() > 50) {
            results = results.subList(0, 50);
        }
        recordAudit(request, "COMPANY_SEARCH", "COMPANY", null, "Searched companies (" + results.size() + " results)", "SUCCESS");
        return ResponseEntity.ok(results);
    }

    @GetMapping("/companies/{id}")
    public ResponseEntity<?> getCompanyById(@PathVariable("id") Long id, HttpServletRequest request) {
        ResponseEntity<?> denied = checkScope(request, "READ");
        if (denied != null) return denied;
        CompanyDetailDto dto = companyService.getCompanyById(id);
        recordAudit(request, "COMPANY_READ", "COMPANY", id, "Read company #" + id, "SUCCESS");
        return ResponseEntity.ok(dto);
    }

    @PostMapping("/companies")
    public ResponseEntity<?> createLead(
            @Valid @RequestBody AiLeadCreateRequest req,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_LEADS");
        if (denied != null) return denied;
        DuplicateCheckResponse dup = duplicateDetectionService.checkDuplicate(req.getName(), req.getOfficialWebsite(), null);
        if (dup.isDuplicateFound()) {
            Long matchedId = (dup.getMatchingCompanies() != null && !dup.getMatchingCompanies().isEmpty())
                    ? dup.getMatchingCompanies().get(0).getId() : null;
            String matchedName = (dup.getMatchingCompanies() != null && !dup.getMatchingCompanies().isEmpty())
                    ? dup.getMatchingCompanies().get(0).getName() : "Unknown";
            recordAudit(request, "LEAD_CREATE_CONFLICT", "COMPANY", matchedId,
                    "Duplicate rejected for " + req.getName(), "CONFLICT");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "status", "DUPLICATE_REJECTED",
                    "message", dup.getReason() != null ? dup.getReason() : "Duplicate company detected",
                    "matchedCompanyId", matchedId != null ? matchedId : 0L,
                    "matchedCompanyName", matchedName
            ));
        }

        LocalDate followUpDate = null;
        if (req.getNextFollowUpDate() != null && !req.getNextFollowUpDate().isBlank()) {
            try {
                followUpDate = LocalDate.parse(req.getNextFollowUpDate().trim());
            } catch (Exception e) {
                return ResponseEntity.badRequest().body(Map.of("message", "Invalid nextFollowUpDate format. Use YYYY-MM-DD."));
            }
        }

        LeadStatus requestedStatus = null;
        if (req.getStatus() != null && !req.getStatus().isBlank()) {
            try {
                requestedStatus = LeadStatus.valueOf(req.getStatus().trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                return ResponseEntity.badRequest().body(Map.of("message", "Invalid status: " + req.getStatus()));
            }
        }

        String sourcePlatform = (req.getSource() != null && req.getSource().toLowerCase().contains("website"))
                ? "Company Website" : (req.getSource() != null && !req.getSource().isBlank() ? req.getSource().trim() : "LinkedIn");

        LeadCreateRequest leadReq = new LeadCreateRequest();
        leadReq.setName(req.getName());
        leadReq.setOfficialWebsite(req.getOfficialWebsite());
        leadReq.setContactPerson(req.getContactPerson());
        leadReq.setEmail(req.getEmail());
        leadReq.setPhone(req.getPhone());
        leadReq.setSourcePlatform(sourcePlatform);
        leadReq.setSourceUrl(req.getOfficialWebsite());
        leadReq.setSourceNotes(req.getNotes() != null ? req.getNotes() : "Created via AI Agent");
        leadReq.setFollowUpDate(followUpDate);
        leadReq.setFollowUpReason(req.getFollowUpReason());

        CompanyDetailDto created = companyService.createLead(leadReq);
        if (requestedStatus != null && requestedStatus != LeadStatus.FOUND) {
            created = companyService.updateStatus(created.getId(), requestedStatus);
        }

        recordAudit(request, "LEAD_CREATED", "COMPANY", created.getId(),
                "Created company lead: " + created.getName() + " via " + sourcePlatform, "SUCCESS");

        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/companies/{id}")
    public ResponseEntity<?> updateLead(
            @PathVariable("id") Long id,
            @RequestBody LeadUpdateRequest req,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_LEADS");
        if (denied != null) return denied;
        CompanyDetailDto updated = companyService.updateLead(id, req);
        recordAudit(request, "LEAD_UPDATED", "COMPANY", id,
                "Updated company details: " + updated.getName(), "SUCCESS");
        return ResponseEntity.ok(updated);
    }

    @PatchMapping("/companies/{id}/status")
    public ResponseEntity<?> updateStatus(
            @PathVariable("id") Long id,
            @RequestBody Map<String, String> body,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_LEADS");
        if (denied != null) return denied;
        String statusStr = body.get("status");
        if (statusStr == null || statusStr.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Status string is required"));
        }

        try {
            LeadStatus status = LeadStatus.valueOf(statusStr.trim().toUpperCase());
            CompanyDetailDto updated = companyService.updateStatus(id, status);
            recordAudit(request, "STATUS_UPDATED", "COMPANY", id, "Updated pipeline status to " + status.name(), "SUCCESS");
            return ResponseEntity.ok(updated);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid status: " + statusStr));
        }
    }

    // =========================================================================
    // CONTACTS CRUD (NO DELETE)
    // =========================================================================

    @GetMapping("/companies/{companyId}/contacts")
    public ResponseEntity<?> getContacts(@PathVariable("companyId") Long companyId, HttpServletRequest request) {
        ResponseEntity<?> denied = checkScope(request, "READ");
        if (denied != null) return denied;
        List<CompanyContactDto> list = contactService.getContactsForCompany(companyId);
        recordAudit(request, "CONTACTS_READ", "CONTACT", companyId, "Listed contacts for company #" + companyId, "SUCCESS");
        return ResponseEntity.ok(list);
    }

    @GetMapping("/companies/{companyId}/contacts/{contactId}")
    public ResponseEntity<?> getContact(
            @PathVariable("companyId") Long companyId,
            @PathVariable("contactId") Long contactId,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "READ");
        if (denied != null) return denied;
        CompanyContactDto dto = contactService.getContactById(companyId, contactId);
        recordAudit(request, "CONTACT_READ", "CONTACT", contactId, "Read contact #" + contactId + " for company #" + companyId, "SUCCESS");
        return ResponseEntity.ok(dto);
    }

    @PostMapping("/companies/{companyId}/contacts")
    public ResponseEntity<?> addContact(
            @PathVariable("companyId") Long companyId,
            @Valid @RequestBody AiContactCreateRequest req,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_CONTACTS");
        if (denied != null) return denied;
        CompanyContactCreateRequest contactReq = new CompanyContactCreateRequest();
        contactReq.setPersonName(req.getName());
        contactReq.setDesignation(req.getRole());
        contactReq.setEmail(req.getEmail());
        contactReq.setPhone(req.getPhone());
        contactReq.setLinkedinUrl(req.getLinkedinUrl());

        CompanyContactDto created = contactService.createContact(companyId, contactReq);
        recordAudit(request, "CONTACT_ADDED", "CONTACT", created.getId(),
                "Added contact " + created.getPersonName() + " to company #" + companyId, "SUCCESS");

        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/companies/{companyId}/contacts/{contactId}")
    public ResponseEntity<?> updateContact(
            @PathVariable("companyId") Long companyId,
            @PathVariable("contactId") Long contactId,
            @Valid @RequestBody CompanyContactUpdateRequest req,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_CONTACTS");
        if (denied != null) return denied;
        CompanyContactDto updated = contactService.updateContact(companyId, contactId, req);
        recordAudit(request, "CONTACT_UPDATED", "CONTACT", contactId,
                "Updated contact " + updated.getPersonName() + " on company #" + companyId, "SUCCESS");
        return ResponseEntity.ok(updated);
    }

    @PatchMapping("/companies/{companyId}/contacts/{contactId}/status")
    public ResponseEntity<?> updateContactStatus(
            @PathVariable("companyId") Long companyId,
            @PathVariable("contactId") Long contactId,
            @Valid @RequestBody ContactStatusUpdateRequest req,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_CONTACTS");
        if (denied != null) return denied;
        CompanyContactDto updated = contactService.updateContactStatus(companyId, contactId, req.getStatus());
        recordAudit(request, "CONTACT_STATUS_UPDATED", "CONTACT", contactId,
                "Updated contact #" + contactId + " status to " + updated.getStatus(), "SUCCESS");
        return ResponseEntity.ok(updated);
    }

    @PostMapping("/companies/{companyId}/contacts/{contactId}/activities")
    public ResponseEntity<?> addPersonActivity(
            @PathVariable("companyId") Long companyId,
            @PathVariable("contactId") Long contactId,
            @Valid @RequestBody AddPersonActivityRequest req,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_ACTIVITIES");
        if (denied != null) return denied;
        CompanyDetailDto.ActivityDto created = contactService.addPersonActivity(companyId, contactId, req);
        recordAudit(request, "CONTACT_ACTIVITY_LOGGED", "CONTACT", contactId,
                "Logged " + req.getActivityType() + " for contact #" + contactId, "SUCCESS");
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/companies/{companyId}/contacts/{contactId}/activities")
    public ResponseEntity<?> getPersonActivities(
            @PathVariable("companyId") Long companyId,
            @PathVariable("contactId") Long contactId,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "READ");
        if (denied != null) return denied;
        List<CompanyDetailDto.ActivityDto> list = contactService.getPersonActivities(companyId, contactId);
        recordAudit(request, "CONTACT_ACTIVITIES_READ", "CONTACT", contactId, "Read activities for contact #" + contactId, "SUCCESS");
        return ResponseEntity.ok(list);
    }

    // =========================================================================
    // FOLLOW-UPS & ACTIVITIES
    // =========================================================================

    @PostMapping("/companies/{companyId}/follow-ups")
    public ResponseEntity<?> scheduleFollowUp(
            @PathVariable("companyId") Long companyId,
            @RequestBody Map<String, String> body,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_FOLLOWUPS");
        if (denied != null) return denied;
        String dateStr = body.get("date");
        String reason = body.get("reason");

        if (dateStr == null || dateStr.isBlank() || reason == null || reason.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Both 'date' (YYYY-MM-DD) and 'reason' are required."));
        }

        LocalDate scheduledDate = LocalDate.parse(dateStr.trim());
        ScheduleFollowUpRequest req = new ScheduleFollowUpRequest();
        req.setScheduledDate(scheduledDate);
        req.setReason(reason);

        CompanyDetailDto updated = companyService.scheduleFollowUp(companyId, req);
        recordAudit(request, "FOLLOW_UP_SCHEDULED", "COMPANY", companyId,
                "Scheduled follow-up for " + scheduledDate + " - " + reason, "SUCCESS");

        return ResponseEntity.ok(updated);
    }

    @PatchMapping("/companies/{companyId}/follow-ups/{followUpId}/complete")
    public ResponseEntity<?> completeFollowUp(
            @PathVariable("companyId") Long companyId,
            @PathVariable("followUpId") Long followUpId,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_FOLLOWUPS");
        if (denied != null) return denied;
        CompanyDetailDto updated = companyService.completeFollowUp(companyId, followUpId);
        recordAudit(request, "FOLLOW_UP_COMPLETED", "FOLLOW_UP", followUpId,
                "Completed follow-up #" + followUpId + " for company #" + companyId, "SUCCESS");
        return ResponseEntity.ok(updated);
    }

    @PostMapping("/companies/{companyId}/activities")
    public ResponseEntity<?> logActivity(
            @PathVariable("companyId") Long companyId,
            @Valid @RequestBody AiActivityCreateRequest req,
            HttpServletRequest request
    ) {
        ResponseEntity<?> denied = checkScope(request, "WRITE_ACTIVITIES");
        if (denied != null) return denied;
        AddActivityRequest activityReq = new AddActivityRequest();
        activityReq.setActivityType(req.getType() != null ? req.getType() : "NOTE");
        activityReq.setTitle(req.getType() != null ? req.getType() : "Activity");
        activityReq.setDescription(req.getDescription());
        activityReq.setPlatform(getAttr(request, "authenticated_ai_agent", "AI Agent"));

        CompanyDetailDto.ActivityDto updatedActivity = companyService.addManualActivity(companyId, activityReq);
        recordAudit(request, "ACTIVITY_LOGGED", "COMPANY", companyId,
                "Logged " + req.getType() + ": " + req.getDescription(), "SUCCESS");

        return ResponseEntity.status(HttpStatus.CREATED).body(updatedActivity);
    }

    /**
     * Scoped audit log endpoint: an employee AI token can ONLY read its own member_id logs.
     */
    @GetMapping("/audit-logs")
    public ResponseEntity<?> getOwnAuditLogs(HttpServletRequest request) {
        ResponseEntity<?> denied = checkScope(request, "READ");
        if (denied != null) return denied;
        String memberId = getAttr(request, "crm_member_id", null);
        if (memberId == null) {
            return ResponseEntity.ok(Collections.emptyList());
        }
        return ResponseEntity.ok(aiAuditLogRepository.findTop50ByMemberIdOrderByCreatedAtDesc(memberId));
    }
}
