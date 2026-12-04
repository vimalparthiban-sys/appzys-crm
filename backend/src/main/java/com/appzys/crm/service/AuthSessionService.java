package com.appzys.crm.service;

import com.appzys.crm.dto.AuthLoginRequest;
import com.appzys.crm.dto.InviteExchangeRequest;
import com.appzys.crm.dto.InviteExchangeResponse;
import com.appzys.crm.model.AdminSetting;
import com.appzys.crm.model.AiToken;
import com.appzys.crm.model.AuthInvite;
import com.appzys.crm.model.Employee;
import com.appzys.crm.model.MemberSession;
import com.appzys.crm.repository.AdminSettingRepository;
import com.appzys.crm.repository.AiTokenRepository;
import com.appzys.crm.repository.AuthInviteRepository;
import com.appzys.crm.repository.EmployeeRepository;
import com.appzys.crm.repository.MemberSessionRepository;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class AuthSessionService {

    private final AuthInviteRepository authInviteRepository;
    private final MemberSessionRepository memberSessionRepository;
    private final EmployeeRepository employeeRepository;
    private final AiTokenRepository aiTokenRepository;

    @Autowired(required = false)
    private AdminSettingRepository adminSettingRepository;

    public AuthSessionService() {
        this(null, null, null, null);
    }

    public AuthSessionService(AuthInviteRepository authInviteRepository,
                              MemberSessionRepository memberSessionRepository,
                              EmployeeRepository employeeRepository) {
        this(authInviteRepository, memberSessionRepository, employeeRepository, null);
    }

    @Autowired
    public AuthSessionService(AuthInviteRepository authInviteRepository,
                              MemberSessionRepository memberSessionRepository,
                              EmployeeRepository employeeRepository,
                              AiTokenRepository aiTokenRepository) {
        this.authInviteRepository = authInviteRepository;
        this.memberSessionRepository = memberSessionRepository;
        this.employeeRepository = employeeRepository;
        this.aiTokenRepository = aiTokenRepository;
    }

    @Value("${crm.security.auth-secret:local-development-transient-secret-key-minimum-32-chars}")
    private String authSecret;

    @Value("${crm.security.master-admin-key:appzys-master-admin-key-minimum-32-chars}")
    private String masterAdminKey;

    @Value("${crm.security.shared-username:appzys}")
    private String sharedUsername = "appzys";

    @Value("${crm.ai.shared-key:appzys-crm-ai-key-2026}")
    private String sharedAiKey = "appzys-crm-ai-key-2026";

    @Value("${crm.ai.shared-key-crud-enabled:true}")
    private boolean sharedAiKeyCrudEnabled = true;

    @Value("${crm.security.token-validity-hours:720}") // Retained for compatibility
    private int tokenValidityHours;

    @Value("${crm.security.max-login-attempts:5}")
    private int maxLoginAttempts;

    @Value("${crm.security.lockout-minutes:15}")
    private int lockoutMinutes;

    @Value("${crm.ai.antigravity-key:ag-ai-key-sec-antigravity-crm-2026-v2}")
    private String aiAntigravityKey;

    @Value("${crm.ai.chatgpt-key:cg-ai-key-sec-chatgptwork-crm-2026-v2}")
    private String aiChatgptKey;

    @Value("${crm.ai.rate-limit-per-minute:60}")
    private int aiRateLimitPerMinute = 60;

    @Value("${crm.ai.legacy-keys-enabled:true}")
    private boolean legacyAiKeysEnabled = true;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final SecureRandom secureRandom = new SecureRandom();

    // Multi-instance synchronization: 5-second TTL ensures any backend instance re-validates against TiDB
    private static final long CACHE_TTL_MILLIS = 5000L;

    // Fast in-memory cache backed by TiDB Cloud database
    private final Map<String, CachedSession> sessionCache = new ConcurrentHashMap<>();
    private final Map<String, CachedStatus> employeeStatusCache = new ConcurrentHashMap<>();
    private final Map<String, RateLimitTracker> rateLimitMap = new ConcurrentHashMap<>();
    private final Map<String, CachedAiToken> aiTokenCache = new ConcurrentHashMap<>();
    private final Map<String, AiRateBucket> aiRateLimits = new ConcurrentHashMap<>();

    // Administrative staging of initial enrollment links (never logged, queryable only by Master Admin)
    private final Map<String, AdminInviteRecord> initialInviteLinks = new LinkedHashMap<>();

    public record CachedSession(
            String sessionId,
            String memberId,
            String memberName,
            boolean isPermanent,
            long expiresAtMillis,
            boolean isRevoked,
            long cachedAtMillis
    ) {
        public boolean isStale() {
            return (System.currentTimeMillis() - cachedAtMillis) > CACHE_TTL_MILLIS;
        }
    }

    public record CachedStatus(boolean active, long cachedAtMillis) {
        public boolean isStale() {
            return (System.currentTimeMillis() - cachedAtMillis) > CACHE_TTL_MILLIS;
        }
    }

    public record AdminInviteRecord(
            String memberId,
            String memberName,
            String rawCode,
            String rawPin,
            LocalDateTime createdAt
    ) {}

    public record AiPrincipal(
            String tokenId,
            String memberId,
            String memberName,
            String clientType,
            String scopes,
            boolean legacyGlobalKey
    ) {}

    public record CachedAiToken(
            String tokenId,
            String tokenHash,
            String memberId,
            String memberName,
            String clientType,
            String scopes,
            boolean isRevoked,
            long expiresAtMillis,
            long cachedAtMillis
    ) {
        public boolean isStale() {
            return (System.currentTimeMillis() - cachedAtMillis) > CACHE_TTL_MILLIS;
        }
    }

    public record AiTokenCreationResult(
            String tokenId,
            String rawToken,
            String memberId,
            String memberName,
            String clientType,
            String label,
            String scopes,
            LocalDateTime createdAt
    ) {}

    public static class AiRateBucket {
        private long windowStartMillis = System.currentTimeMillis();
        private int count = 0;

        public synchronized boolean tryAcquire(int limitPerMinute) {
            long now = System.currentTimeMillis();
            if (now - windowStartMillis >= 60_000L) {
                windowStartMillis = now;
                count = 0;
            }
            if (count >= limitPerMinute) {
                return false;
            }
            count++;
            return true;
        }

        public synchronized long getRetryAfterSeconds() {
            long elapsed = System.currentTimeMillis() - windowStartMillis;
            return Math.max(1L, (60_000L - elapsed + 999L) / 1000L);
        }
    }

    public static class RateLimitTracker {
        private int failedAttempts = 0;
        private long lockedUntil = 0;

        public synchronized boolean isLocked() {
            if (lockedUntil > 0 && System.currentTimeMillis() < lockedUntil) {
                return true;
            }
            if (lockedUntil > 0 && System.currentTimeMillis() >= lockedUntil) {
                failedAttempts = 0;
                lockedUntil = 0;
            }
            return false;
        }

        public synchronized long getRemainingLockoutSeconds() {
            if (isLocked()) {
                return Math.max(1, (lockedUntil - System.currentTimeMillis()) / 1000);
            }
            return 0;
        }

        public synchronized void recordFailure(int maxAttempts, int lockoutMinutes) {
            failedAttempts++;
            if (failedAttempts >= maxAttempts) {
                lockedUntil = System.currentTimeMillis() + (lockoutMinutes * 60L * 1000L);
            }
        }

        public synchronized void reset() {
            failedAttempts = 0;
            lockedUntil = 0;
        }

        public synchronized int getFailedAttempts() {
            return failedAttempts;
        }
    }

    @PostConstruct
    public void init() {
        boolean isProduction = System.getenv("RENDER") != null ||
                "prod".equalsIgnoreCase(System.getenv("CRM_ENV")) ||
                "production".equalsIgnoreCase(System.getenv("CRM_ENV"));

        if (isProduction) {
            if (authSecret == null || authSecret.trim().length() < 32 ||
                    "local-development-transient-secret-key-minimum-32-chars".equals(authSecret.trim())) {
                log.warn("SECURITY NOTICE: CRM_AUTH_SECRET is using default or short secret. For production hardening, configure CRM_AUTH_SECRET with 32+ characters.");
            }
            if (masterAdminKey == null || masterAdminKey.trim().length() < 32 ||
                    "appzys-master-admin-key-minimum-32-chars".equals(masterAdminKey.trim())) {
                log.warn("SECURITY NOTICE: CRM_MASTER_ADMIN_KEY is not set in Render environment. Please add CRM_MASTER_ADMIN_KEY in Render Dashboard.");
            }
            if (aiAntigravityKey == null || aiAntigravityKey.trim().length() < 32) {
                log.info("AI NOTICE: CRM_AI_ANTIGRAVITY_KEY is using default configuration.");
            }
            if (aiChatgptKey == null || aiChatgptKey.trim().length() < 32) {
                log.info("AI NOTICE: CRM_AI_CHATGPT_KEY is using default configuration.");
            }
        }

        // Initialize 4 team member records and initial invites if database has none
        initializeMemberInvitesIfEmpty();
        ensureAdminPasswordInitialized();
        log.info("AuthSessionService initialized successfully. Mode: {}", isProduction ? "PRODUCTION" : "LOCAL_DEV");
    }

    /**
     * Seeds initial 4 employee identities (ACTIVE) and initial enrollment invites if database is fresh.
     * Ensures NO secrets or PINs are emitted in logs.
     */
    @Transactional
    public synchronized void initializeMemberInvitesIfEmpty() {
        if (employeeRepository == null || authInviteRepository == null) return;
        try {
            String[][] members = {
                    {"emp1", "Vimal P"},
                    {"emp2", "Madhan"},
                    {"emp3", "Employee 3"},
                    {"emp4", "Employee 4"}
            };

            for (String[] m : members) {
                String memberId = m[0];
                String memberName = m[1];
                if (!employeeRepository.existsById(memberId)) {
                    employeeRepository.save(Employee.builder()
                            .memberId(memberId)
                            .memberName(memberName)
                            .status("ACTIVE")
                            .build());
                } else if ("emp2".equals(memberId)) {
                    // Ensure emp2 name is synchronized to Madhan
                    employeeRepository.findById(memberId).ifPresent(emp -> {
                        if (!"Madhan".equals(emp.getMemberName())) {
                            emp.setMemberName("Madhan");
                            employeeRepository.save(emp);
                        }
                    });
                }
            }

            long inviteCount = authInviteRepository.count();
            if (inviteCount > 0) {
                return; // Invites already exist
            }

            // Single Employee Onboarding: Only emp2 (Madhan) receives an initial enrollment invitation.
            // emp1, emp3, and emp4 remain in crm_employees as ACTIVE accounts, but receive ZERO invitations.
            String initialOnboardingMemberId = "emp2";
            String initialOnboardingMemberName = getMemberName(initialOnboardingMemberId);
            if (initialOnboardingMemberName == null || initialOnboardingMemberName.isBlank() || "emp2".equals(initialOnboardingMemberName)) {
                initialOnboardingMemberName = "Madhan";
            }

            log.info("Seeding single initial employee enrollment record for [{}] ({}) (no secrets logged)...", initialOnboardingMemberName, initialOnboardingMemberId);

            byte[] codeBytes = new byte[16];
            secureRandom.nextBytes(codeBytes);
            String rawCode = "INV-" + Base64.getUrlEncoder().withoutPadding().encodeToString(codeBytes);

            int pinNum = 100000 + secureRandom.nextInt(900000);
            String rawPin = String.valueOf(pinNum);

            String inviteHash = sha256(rawCode);
            String pinHash = passwordEncoder.encode(rawPin);

            AuthInvite invite = AuthInvite.builder()
                    .memberId(initialOnboardingMemberId)
                    .memberName(initialOnboardingMemberName)
                    .inviteHash(inviteHash)
                    .pinHash(pinHash)
                    .expiresAt(LocalDateTime.now().plusYears(1)) // Valid until consumed or revoked
                    .isConsumed(false)
                    .build();

            authInviteRepository.save(invite);
            initialInviteLinks.put(initialOnboardingMemberId, new AdminInviteRecord(initialOnboardingMemberId, initialOnboardingMemberName, rawCode, rawPin, LocalDateTime.now()));
            // CRITICAL HYGIENE: Never log raw PIN or invite code
            log.info("Seeded initial enrollment invitation record strictly for employee [{}] ({})", initialOnboardingMemberName, initialOnboardingMemberId);
        } catch (Exception e) {
            log.warn("Database employee/invite seeding deferred: {}", e.getMessage());
        }
    }

    /**
     * Master-admin query for initial invite records.
     */
    public Map<String, AdminInviteRecord> getInitialInviteLinks() {
        return Collections.unmodifiableMap(initialInviteLinks);
    }

    /**
     * Purges transient initial invite secrets from in-memory cache after administrator retrieval.
     */
    public void purgeInitialInviteLinks() {
        initialInviteLinks.clear();
        log.info("Administrative purge: Transient setup invitation credentials purged from memory.");
    }

    public record ExchangeResult(
            boolean success,
            boolean rateLimited,
            long retryAfterSeconds,
            InviteExchangeResponse response
    ) {}

    /**
     * Atomically exchange an invite code + 6-digit PIN for a PERMANENT device session.
     * Enforces:
     * 1. Rate limiting on PIN attempts (5 max, 15m lockout)
     * 2. Employee must be in ACTIVE status
     * 3. Atomic database consumption (no replay or race conditions)
     * 4. Issuance of permanent session (no periodic reactivation or daily PIN requirement)
     */
    @Transactional
    public ExchangeResult exchangeInvite(InviteExchangeRequest request, HttpServletRequest httpRequest) {
        String clientIp = extractClientIp(httpRequest);
        RateLimitTracker tracker = rateLimitMap.computeIfAbsent(clientIp, k -> new RateLimitTracker());

        if (tracker.isLocked()) {
            long remaining = tracker.getRemainingLockoutSeconds();
            return new ExchangeResult(false, true, remaining,
                    InviteExchangeResponse.builder()
                            .authenticated(false)
                            .message("Too many failed attempts. Device locked for " + remaining + " seconds.")
                            .build()
            );
        }

        String inviteHash = sha256(request.getInviteCode().trim());
        Optional<AuthInvite> inviteOpt = authInviteRepository.findByInviteHashAndIsConsumedFalse(inviteHash);

        if (inviteOpt.isEmpty()) {
            tracker.recordFailure(maxLoginAttempts, lockoutMinutes);
            int left = Math.max(0, maxLoginAttempts - tracker.getFailedAttempts());
            return new ExchangeResult(false, tracker.isLocked(), tracker.getRemainingLockoutSeconds(),
                    InviteExchangeResponse.builder()
                            .authenticated(false)
                            .message("Invalid, expired, or already consumed invitation link. " + left + " attempt(s) remaining.")
                            .build()
            );
        }

        AuthInvite invite = inviteOpt.get();

        // Check if employee account is revoked
        if (employeeRepository != null) {
            Optional<Employee> empOpt = employeeRepository.findById(invite.getMemberId());
            if (empOpt.isEmpty() || !empOpt.get().isActive()) {
                return new ExchangeResult(false, false, 0,
                        InviteExchangeResponse.builder()
                                .authenticated(false)
                                .message("This employee account has been revoked by the administrator.")
                                .build()
                );
            }
        }

        // Check expiration
        if (invite.getExpiresAt() != null && invite.getExpiresAt().isBefore(LocalDateTime.now())) {
            return new ExchangeResult(false, false, 0,
                    InviteExchangeResponse.builder()
                            .authenticated(false)
                            .message("This invitation link has expired. Please contact the administrator.")
                            .build()
            );
        }

        // Verify 6-digit PIN with BCrypt
        if (!passwordEncoder.matches(request.getPin().trim(), invite.getPinHash())) {
            tracker.recordFailure(maxLoginAttempts, lockoutMinutes);
            int left = Math.max(0, maxLoginAttempts - tracker.getFailedAttempts());
            if (tracker.isLocked()) {
                long remaining = tracker.getRemainingLockoutSeconds();
                return new ExchangeResult(false, true, remaining,
                        InviteExchangeResponse.builder()
                                .authenticated(false)
                                .message("Account locked due to 5 failed attempts. Please retry after " + remaining + " seconds.")
                                .build()
                );
            }
            return new ExchangeResult(false, false, 0,
                    InviteExchangeResponse.builder()
                            .authenticated(false)
                            .message("Incorrect 6-digit activation PIN. " + left + " attempt(s) remaining.")
                            .build()
            );
        }

        // Atomic database consumption (Race-condition protection)
        int updated = authInviteRepository.consumeAtomic(inviteHash, LocalDateTime.now());
        if (updated == 0) {
            return new ExchangeResult(false, false, 0,
                    InviteExchangeResponse.builder()
                            .authenticated(false)
                            .message("Invitation link has already been consumed.")
                            .build()
            );
        }

        // Success: Reset rate limiter
        tracker.reset();

        // Create PERMANENT individual device session in TiDB database
        String sessionId = UUID.randomUUID().toString();
        String userAgent = httpRequest.getHeader("User-Agent");
        String deviceName = parseDeviceName(userAgent);

        MemberSession session = MemberSession.builder()
                .sessionId(sessionId)
                .memberId(invite.getMemberId())
                .memberName(invite.getMemberName())
                .deviceName(deviceName)
                .isPermanent(true)
                .expiresAt(null) // NULL indicates permanent session
                .isRevoked(false)
                .userAgent(userAgent != null ? userAgent : "Unknown Device")
                .ipAddress(clientIp)
                .build();

        memberSessionRepository.save(session);

        // Cache in memory with timestamp
        long nowMillis = System.currentTimeMillis();
        sessionCache.put(sessionId, new CachedSession(
                sessionId,
                invite.getMemberId(),
                invite.getMemberName(),
                true,
                0L,
                false,
                nowMillis
        ));
        employeeStatusCache.put(invite.getMemberId(), new CachedStatus(true, nowMillis));

        // Create permanent signed token: payload.signature (expiresAt = 0 for permanent)
        String token = createSignedToken(sessionId, 0L);

        log.info("Employee [{}] ({}) permanently enrolled device '{}' (session: {}) from IP: {}",
                invite.getMemberName(), invite.getMemberId(), deviceName, sessionId, clientIp);

        return new ExchangeResult(true, false, 0,
                InviteExchangeResponse.builder()
                        .authenticated(true)
                        .token(token)
                        .memberId(invite.getMemberId())
                        .memberName(invite.getMemberName())
                        .expiresInSeconds(-1L) // -1 indicates permanent session until revoked
                        .message("Device enrollment successful. Permanent access granted.")
                        .build()
        );
    }

    /**
     * Validates member session token on EVERY protected API request.
     * Enforces:
     * 1. Cryptographic signature check
     * 2. Device session not revoked in TiDB
     * 3. Employee account is in ACTIVE status (not revoked)
     * 4. Multi-instance & restart survival via TiDB backing
     */
    public boolean validateMemberToken(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }

        try {
            String[] parts = token.split("\\.");
            if (parts.length != 2) return false;

            String payloadBase64 = parts[0];
            String signatureBase64 = parts[1];

            byte[] expectedSig = computeHmacSha256(payloadBase64.getBytes(StandardCharsets.UTF_8));
            byte[] providedSig = Base64.getUrlDecoder().decode(signatureBase64);

            if (!MessageDigest.isEqual(expectedSig, providedSig)) {
                return false;
            }

            String payload = new String(Base64.getUrlDecoder().decode(payloadBase64), StandardCharsets.UTF_8);
            String[] payloadParts = payload.split(":");
            if (payloadParts.length != 2) return false;

            String sessionId = payloadParts[0];
            long expiresAtMillis = Long.parseLong(payloadParts[1]);

            // If a non-zero expiry is set, check time. If 0, it's permanent.
            if (expiresAtMillis > 0 && System.currentTimeMillis() > expiresAtMillis) {
                sessionCache.remove(sessionId);
                return false;
            }

            // Check in-memory cache if not stale (5-second TTL ensures cross-instance revocation)
            CachedSession cached = sessionCache.get(sessionId);
            if (cached != null && !cached.isStale()) {
                if (cached.isRevoked()) {
                    sessionCache.remove(sessionId);
                    return false;
                }
                // Verify employee status is still ACTIVE
                if (!isEmployeeActive(cached.memberId())) {
                    sessionCache.remove(sessionId);
                    return false;
                }
                return true;
            }

            // Fallback to TiDB Database (handles backend restarts, multi-instance, cross-device)
            Optional<MemberSession> dbSession = memberSessionRepository.findBySessionIdAndIsRevokedFalse(sessionId);
            if (dbSession.isEmpty()) {
                sessionCache.remove(sessionId);
                return false;
            }

            MemberSession s = dbSession.get();
            if (s.getExpiresAt() != null) {
                long dbExpiresMillis = s.getExpiresAt().toEpochSecond(java.time.ZoneOffset.UTC) * 1000L;
                if (System.currentTimeMillis() > dbExpiresMillis) {
                    sessionCache.remove(sessionId);
                    return false;
                }
            }

            // Verify employee status in database
            if (!isEmployeeActive(s.getMemberId())) {
                sessionCache.remove(sessionId);
                return false;
            }

            // Re-populate cache with timestamp
            sessionCache.put(sessionId, new CachedSession(
                    sessionId,
                    s.getMemberId(),
                    s.getMemberName(),
                    Boolean.TRUE.equals(s.getIsPermanent()),
                    s.getExpiresAt() != null ? s.getExpiresAt().toEpochSecond(java.time.ZoneOffset.UTC) * 1000L : 0L,
                    false,
                    System.currentTimeMillis()
            ));
            return true;
        } catch (Exception e) {
            log.debug("Member token validation failed: {}", e.getMessage());
            return false;
        }
    }

    private boolean isEmployeeActive(String memberId) {
        if (employeeRepository == null) return true;
        CachedStatus cached = employeeStatusCache.get(memberId);
        if (cached != null && !cached.isStale()) {
            return cached.active();
        }
        Optional<Employee> emp = employeeRepository.findById(memberId);
        boolean active = emp.isPresent() && emp.get().isActive();
        employeeStatusCache.put(memberId, new CachedStatus(active, System.currentTimeMillis()));
        return active;
    }

    /**
     * Resolves member details from active token.
     */
    public Optional<CachedSession> getSessionFromToken(String token) {
        if (!validateMemberToken(token)) return Optional.empty();
        try {
            String payloadBase64 = token.split("\\.")[0];
            String payload = new String(Base64.getUrlDecoder().decode(payloadBase64), StandardCharsets.UTF_8);
            String sessionId = payload.split(":")[0];
            return Optional.ofNullable(sessionCache.get(sessionId));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /**
     * Centralized Administrator Revocation:
     * Immediately revokes an employee across ALL browsers, devices, and sessions globally.
     * 1. Sets crm_employees.status = 'REVOKED'
     * 2. Sets all sessions for memberId to is_revoked = true in TiDB
     * 3. Instantly evicts in-memory caches
     * 4. Other 3 employees remain unaffected
     */
    @Transactional
    public int revokeEmployee(String memberId) {
        if (memberId == null || memberId.isBlank()) return 0;
        LocalDateTime now = LocalDateTime.now();

        if (employeeRepository != null) {
            employeeRepository.revokeEmployee(memberId, now);
        }

        int revokedSessions = memberSessionRepository.revokeAllByMemberId(memberId, now);
        if (aiTokenRepository != null) {
            aiTokenRepository.revokeAllByMemberId(memberId, now);
        }

        // Instant cache eviction
        employeeStatusCache.put(memberId, new CachedStatus(false, System.currentTimeMillis()));
        sessionCache.entrySet().removeIf(entry -> entry.getValue().memberId().equalsIgnoreCase(memberId));
        aiTokenCache.entrySet().removeIf(entry -> entry.getValue().memberId().equalsIgnoreCase(memberId));

        log.warn("ADMIN REVOCATION: Employee [{}] has been REVOKED globally. Total sessions invalidated: {}",
                memberId, revokedSessions);
        return revokedSessions;
    }

    /**
     * Centralized Administrator Restoration:
     * Restores a previously revoked employee to ACTIVE status upon explicit authorization.
     */
    @Transactional
    public boolean restoreEmployee(String memberId) {
        if (memberId == null || memberId.isBlank()) return false;
        LocalDateTime now = LocalDateTime.now();

        if (employeeRepository != null) {
            employeeRepository.restoreEmployee(memberId, now);
            employeeStatusCache.put(memberId, new CachedStatus(true, System.currentTimeMillis()));
            log.info("ADMIN RESTORATION: Employee [{}] status restored to ACTIVE.", memberId);
            return true;
        }
        return false;
    }

    /**
     * Generates a secure one-time enrollment link + PIN for an employee to enroll a new browser or computer.
     * Keeps access permanent on that new device once activated.
     */
    @Transactional
    public AdminInviteRecord generateDeviceEnrollment(String memberId) {
        if (employeeRepository != null) {
            Employee emp = employeeRepository.findById(memberId)
                    .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + memberId));
            if (!emp.isActive()) {
                throw new IllegalStateException("Cannot generate enrollment for revoked employee: " + memberId);
            }
        }

        byte[] codeBytes = new byte[16];
        secureRandom.nextBytes(codeBytes);
        String rawCode = "INV-" + Base64.getUrlEncoder().withoutPadding().encodeToString(codeBytes);

        int pinNum = 100000 + secureRandom.nextInt(900000);
        String rawPin = String.valueOf(pinNum);

        String inviteHash = sha256(rawCode);
        String pinHash = passwordEncoder.encode(rawPin);

        String memberName = getMemberName(memberId);

        AuthInvite invite = AuthInvite.builder()
                .memberId(memberId)
                .memberName(memberName)
                .inviteHash(inviteHash)
                .pinHash(pinHash)
                .expiresAt(LocalDateTime.now().plusDays(30)) // Valid until consumed
                .isConsumed(false)
                .build();

        authInviteRepository.save(invite);
        AdminInviteRecord record = new AdminInviteRecord(memberId, memberName, rawCode, rawPin, LocalDateTime.now());
        initialInviteLinks.put(memberId, record);

        log.info("Generated new device enrollment invite for employee [{}] ({})", memberName, memberId);
        return record;
    }

    private String getMemberName(String memberId) {
        if (employeeRepository != null) {
            return employeeRepository.findById(memberId).map(Employee::getMemberName).orElse(memberId);
        }
        return switch (memberId) {
            case "emp1" -> "Vimal P";
            case "emp2" -> "Madhan";
            case "emp3" -> "Employee 3";
            case "emp4" -> "Employee 4";
            default -> memberId;
        };
    }

    /**
     * Generates a cryptographically secure, SHA-256 hashed AI token bound strictly to an active employee.
     * Raw token is returned ONCE in the result and never persisted or logged.
     */
    @Transactional
    public AiTokenCreationResult generateAiToken(String memberId, String clientType, String label, String scopes) {
        if (aiTokenRepository == null) {
            throw new IllegalStateException("AI token repository is not configured.");
        }
        if (memberId == null || memberId.isBlank()) {
            throw new IllegalArgumentException("memberId is required");
        }
        String normalizedClient = clientType != null ? clientType.trim().toUpperCase(Locale.ROOT) : "";
        if (!"CHATGPT".equals(normalizedClient) && !"ANTIGRAVITY".equals(normalizedClient)) {
            throw new IllegalArgumentException("clientType must be CHATGPT or ANTIGRAVITY");
        }
        if (employeeRepository != null) {
            Employee emp = employeeRepository.findById(memberId)
                    .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + memberId));
            if (!emp.isActive()) {
                throw new IllegalStateException("Cannot generate AI token for revoked employee: " + memberId);
            }
        }

        byte[] tokenBytes = new byte[32];
        secureRandom.nextBytes(tokenBytes);
        String rawToken = "appzys_ai_" + Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        String tokenHash = sha256(rawToken);
        String tokenId = UUID.randomUUID().toString();
        String effectiveLabel = (label != null && !label.isBlank())
                ? label.trim()
                : getMemberName(memberId) + " " + normalizedClient;
        String effectiveScopes = (scopes != null && !scopes.isBlank())
                ? scopes.trim()
                : "READ,WRITE_LEADS,WRITE_CONTACTS,WRITE_FOLLOWUPS,WRITE_ACTIVITIES";

        AiToken entity = AiToken.builder()
                .tokenId(tokenId)
                .tokenHash(tokenHash)
                .memberId(memberId)
                .clientType(normalizedClient)
                .label(effectiveLabel)
                .scopes(effectiveScopes)
                .isRevoked(false)
                .createdAt(LocalDateTime.now())
                .build();

        aiTokenRepository.save(entity);
        String memberName = getMemberName(memberId);
        log.info("ADMIN AI TOKEN PROVISIONED: Created {} AI credential (tokenId: {}) for [{}] ({})",
                normalizedClient, tokenId, memberName, memberId);

        return new AiTokenCreationResult(
                tokenId,
                rawToken,
                memberId,
                memberName,
                normalizedClient,
                effectiveLabel,
                effectiveScopes,
                entity.getCreatedAt()
        );
    }

    /**
     * Validates a per-employee AI token against crm_ai_tokens with a 5-second cache TTL
     * and enforces active employee status. Never logs raw tokens.
     */
    @Transactional
    public Optional<AiPrincipal> validateEmployeeAiToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        if (aiTokenRepository != null) {
            String tokenHash = sha256(rawToken);
            CachedAiToken cached = aiTokenCache.get(tokenHash);
            if (cached != null && !cached.isStale()) {
                if (cached.isRevoked()) {
                    aiTokenCache.remove(tokenHash);
                    return Optional.empty();
                }
                if (cached.expiresAtMillis() > 0 && System.currentTimeMillis() > cached.expiresAtMillis()) {
                    aiTokenCache.remove(tokenHash);
                    return Optional.empty();
                }
                if (!isEmployeeActive(cached.memberId())) {
                    aiTokenCache.remove(tokenHash);
                    return Optional.empty();
                }
                return Optional.of(new AiPrincipal(
                        cached.tokenId(),
                        cached.memberId(),
                        cached.memberName(),
                        cached.clientType(),
                        cached.scopes(),
                        false
                ));
            }

            Optional<AiToken> tokenOpt = aiTokenRepository.findByTokenHashAndIsRevokedFalse(tokenHash);
            if (tokenOpt.isPresent()) {
                AiToken t = tokenOpt.get();
                long expiresMillis = 0L;
                if (t.getExpiresAt() != null) {
                    expiresMillis = t.getExpiresAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
                    if (System.currentTimeMillis() > expiresMillis) {
                        aiTokenCache.remove(tokenHash);
                        return Optional.empty();
                    }
                }
                if (!isEmployeeActive(t.getMemberId())) {
                    aiTokenCache.remove(tokenHash);
                    return Optional.empty();
                }

                String memberName = getMemberName(t.getMemberId());
                aiTokenRepository.updateLastUsedAt(t.getTokenId(), LocalDateTime.now());
                aiTokenCache.put(tokenHash, new CachedAiToken(
                        t.getTokenId(),
                        tokenHash,
                        t.getMemberId(),
                        memberName,
                        t.getClientType(),
                        t.getScopes(),
                        false,
                        expiresMillis,
                        System.currentTimeMillis()
                ));
                return Optional.of(new AiPrincipal(
                        t.getTokenId(),
                        t.getMemberId(),
                        memberName,
                        t.getClientType(),
                        t.getScopes(),
                        false
                ));
            }
        }
        return Optional.empty();
    }

    public static boolean hasAiScope(String grantedScopes, String requiredScope) {
        if (requiredScope == null || requiredScope.isBlank()) return true;
        if (grantedScopes == null || grantedScopes.isBlank()) return false;
        String target = requiredScope.trim().toUpperCase(Locale.ROOT);
        for (String s : grantedScopes.split(",")) {
            String trimmed = s.trim().toUpperCase(Locale.ROOT);
            if (trimmed.equals(target) || trimmed.equals("ALL") || trimmed.equals("*")) {
                return true;
            }
        }
        return false;
    }

    public boolean checkAiRateLimit(String rateKey) {
        if (rateKey == null || rateKey.isBlank()) return true;
        AiRateBucket bucket = aiRateLimits.computeIfAbsent(rateKey, k -> new AiRateBucket());
        return bucket.tryAcquire(aiRateLimitPerMinute);
    }

    public long getAiRateLimitRetryAfterSeconds(String rateKey) {
        AiRateBucket bucket = aiRateLimits.get(rateKey);
        return bucket != null ? bucket.getRetryAfterSeconds() : 60L;
    }

    @Transactional
    public boolean revokeAiToken(String tokenId) {
        if (aiTokenRepository == null || tokenId == null || tokenId.isBlank()) return false;
        int updated = aiTokenRepository.revokeByTokenId(tokenId, LocalDateTime.now());
        aiTokenCache.entrySet().removeIf(entry -> entry.getValue().tokenId().equals(tokenId));
        if (updated > 0) {
            log.warn("ADMIN AI TOKEN REVOKED: tokenId={}", tokenId);
            return true;
        }
        return false;
    }

    @Transactional
    public int revokeAllAiTokensForEmployee(String memberId) {
        if (aiTokenRepository == null || memberId == null || memberId.isBlank()) return 0;
        int count = aiTokenRepository.revokeAllByMemberId(memberId, LocalDateTime.now());
        aiTokenCache.entrySet().removeIf(entry -> entry.getValue().memberId().equalsIgnoreCase(memberId));
        log.warn("ADMIN AI TOKENS REVOKED: memberId={}, count={}", memberId, count);
        return count;
    }

    @Transactional(readOnly = true)
    public List<AiToken> listAiTokensForEmployee(String memberId) {
        if (aiTokenRepository == null || memberId == null || memberId.isBlank()) return Collections.emptyList();
        return aiTokenRepository.findByMemberIdOrderByCreatedAtDesc(memberId);
    }

    /**
     * Validates dedicated M2M AI agent tokens (Antigravity and ChatGPT Work).
     */
    public Optional<String> validateAiToken(String token) {
        if (!legacyAiKeysEnabled || token == null || token.isBlank()) return Optional.empty();

        if (constantTimeEquals(token, aiAntigravityKey)) {
            return Optional.of("AI:Antigravity");
        }
        if (constantTimeEquals(token, aiChatgptKey)) {
            return Optional.of("AI:ChatGPT-Work");
        }
        return Optional.empty();
    }

    public void setLegacyAiKeysEnabled(boolean legacyAiKeysEnabled) {
        this.legacyAiKeysEnabled = legacyAiKeysEnabled;
    }

    public boolean validateMasterAdminKey(String key) {
        if (key == null || key.isBlank()) return false;
        return constantTimeEquals(key, masterAdminKey);
    }

    public void clearCache() {
        sessionCache.clear();
        employeeStatusCache.clear();
        aiTokenCache.clear();
    }

    public void setAiRateLimitPerMinute(int aiRateLimitPerMinute) {
        this.aiRateLimitPerMinute = aiRateLimitPerMinute;
    }

    public void setAuthSecret(String authSecret) {
        this.authSecret = authSecret;
    }

    public void setAiAntigravityKey(String aiAntigravityKey) {
        this.aiAntigravityKey = aiAntigravityKey;
    }

    public void setAiChatgptKey(String aiChatgptKey) {
        this.aiChatgptKey = aiChatgptKey;
    }

    public void setMasterAdminKey(String masterAdminKey) {
        this.masterAdminKey = masterAdminKey;
    }

    public void setTokenValidityHours(int tokenValidityHours) {
        this.tokenValidityHours = tokenValidityHours;
    }

    public void setMaxLoginAttempts(int maxLoginAttempts) {
        this.maxLoginAttempts = maxLoginAttempts;
    }

    public void setLockoutMinutes(int lockoutMinutes) {
        this.lockoutMinutes = lockoutMinutes;
    }

    public String createSignedToken(String sessionId, long expiresAtMillis) {
        String payload = sessionId + ":" + expiresAtMillis;
        String payloadBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        byte[] sig = computeHmacSha256(payloadBase64.getBytes(StandardCharsets.UTF_8));
        String sigBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        return payloadBase64 + "." + sigBase64;
    }

    private byte[] computeHmacSha256(byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKeySpec = new SecretKeySpec(authSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(secretKeySpec);
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to calculate HMAC-SHA256", e);
        }
    }

    public String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            throw new RuntimeException("SHA-256 algorithm not available", e);
        }
    }

    private boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        byte[] aBytes = a.getBytes(StandardCharsets.UTF_8);
        byte[] bBytes = b.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(aBytes, bBytes);
    }

    private String parseDeviceName(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) return "Unknown Device";
        String browser = "Browser";
        if (userAgent.contains("Edg/")) browser = "Edge";
        else if (userAgent.contains("Chrome/")) browser = "Chrome";
        else if (userAgent.contains("Safari/")) browser = "Safari";
        else if (userAgent.contains("Firefox/")) browser = "Firefox";

        String os = "Device";
        if (userAgent.contains("Windows")) os = "Windows";
        else if (userAgent.contains("Macintosh")) os = "Mac";
        else if (userAgent.contains("Linux")) os = "Linux";
        else if (userAgent.contains("Android")) os = "Android";
        else if (userAgent.contains("iPhone") || userAgent.contains("iPad")) os = "iOS";

        return browser + " on " + os;
    }

    public String extractClientIp(HttpServletRequest request) {
        String peerIp = request.getRemoteAddr() != null ? request.getRemoteAddr() : "127.0.0.1";
        if (!isTrustedProxy(peerIp)) {
            return sanitizeIp(peerIp);
        }
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isBlank()) {
            String[] hops = xForwardedFor.split(",");
            for (int i = hops.length - 1; i >= 0; i--) {
                String candidate = sanitizeIp(hops[i].trim());
                if (!candidate.isEmpty() && !isTrustedProxy(candidate)) {
                    return candidate;
                }
            }
            String rightmost = sanitizeIp(hops[hops.length - 1].trim());
            if (!rightmost.isEmpty()) return rightmost;
        }
        return sanitizeIp(peerIp);
    }

    public boolean isTrustedProxy(String ip) {
        if (ip == null || ip.isBlank()) return false;
        String clean = sanitizeIp(ip);
        return clean.equals("127.0.0.1") ||
               clean.equals("::1") ||
               clean.equals("0:0:0:0:0:0:0:1") ||
               clean.startsWith("10.") ||
               clean.startsWith("192.168.") ||
               clean.startsWith("169.254.") ||
               isRfc1918ClassB(clean);
    }

    private boolean isRfc1918ClassB(String ip) {
        if (ip.startsWith("172.")) {
            String[] parts = ip.split("\\.");
            if (parts.length >= 2) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {}
            }
        }
        return false;
    }

    private String sanitizeIp(String ip) {
        if (ip == null) return "";
        String clean = ip.trim();
        if (clean.contains(":") && !clean.contains("::")) {
            clean = clean.substring(0, clean.indexOf(':'));
        }
        return clean;
    }

    // =========================================================================
    // SHARED USERNAME + UNIQUE PER-MEMBER PASSWORD LOGIN
    // =========================================================================

    private static final String ADMIN_PASSWORD_KEY = "ADMIN_PASSWORD_HASH";
    private static final String SHARED_AI_KEY_SETTING = "SHARED_AI_KEY";

    /**
     * Seeds the initial BCrypt-hashed admin password in crm_admin_settings if not already stored.
     */
    @Transactional
    public synchronized void ensureAdminPasswordInitialized() {
        if (adminSettingRepository == null) return;
        try {
            if (!adminSettingRepository.existsById(ADMIN_PASSWORD_KEY)) {
                String initial = (masterAdminKey != null && !masterAdminKey.isBlank())
                        ? masterAdminKey.trim()
                        : "admin123";
                adminSettingRepository.save(AdminSetting.builder()
                        .settingKey(ADMIN_PASSWORD_KEY)
                        .settingValue(passwordEncoder.encode(initial))
                        .build());
                log.info("Seeded initial admin password hash in crm_admin_settings.");
            }
        } catch (Exception e) {
            log.warn("Unable to initialize admin password setting: {}", e.getMessage());
        }
    }

    /**
     * Authenticates a team member using the shared username and their unique password.
     * Issues a permanent DB-backed session token that is immediately invalidated if the member is deactivated.
     */
    @Transactional
    public ExchangeResult loginWithPassword(AuthLoginRequest request, HttpServletRequest httpRequest) {
        String clientIp = extractClientIp(httpRequest);
        String rateKey = "login:" + clientIp;
        RateLimitTracker tracker = rateLimitMap.computeIfAbsent(rateKey, k -> new RateLimitTracker());

        if (tracker.isLocked()) {
            long retryAfter = tracker.getRemainingLockoutSeconds();
            return new ExchangeResult(false, true, retryAfter,
                    InviteExchangeResponse.builder()
                            .authenticated(false)
                            .message("Too many failed login attempts. Try again in " + retryAfter + " seconds.")
                            .build());
        }

        String inputUser = request.getUsername() != null ? request.getUsername().trim() : "";
        String inputPass = request.getPassword() != null ? request.getPassword() : "";
        String expectedUser = sharedUsername != null && !sharedUsername.isBlank() ? sharedUsername.trim() : "appzys";

        if (!expectedUser.equalsIgnoreCase(inputUser) || inputPass.isEmpty()) {
            tracker.recordFailure(maxLoginAttempts, lockoutMinutes);
            return new ExchangeResult(false, false, 0,
                    InviteExchangeResponse.builder()
                            .authenticated(false)
                            .message("Invalid username or password.")
                            .build());
        }

        List<Employee> employees = employeeRepository != null
                ? employeeRepository.findAllByOrderByMemberIdAsc()
                : Collections.emptyList();

        Employee matched = null;
        for (Employee emp : employees) {
            if (emp.hasPassword() && passwordEncoder.matches(inputPass, emp.getPasswordHash())) {
                matched = emp;
                break;
            }
        }

        if (matched == null) {
            tracker.recordFailure(maxLoginAttempts, lockoutMinutes);
            return new ExchangeResult(false, false, 0,
                    InviteExchangeResponse.builder()
                            .authenticated(false)
                            .message("Invalid username or password.")
                            .build());
        }

        if (!matched.isActive()) {
            return new ExchangeResult(false, false, 0,
                    InviteExchangeResponse.builder()
                            .authenticated(false)
                            .message("Your account has been deactivated by the administrator.")
                            .build());
        }

        tracker.reset();

        String sessionId = UUID.randomUUID().toString();
        String userAgent = httpRequest.getHeader("User-Agent");
        String deviceName = parseDeviceName(userAgent);

        MemberSession session = MemberSession.builder()
                .sessionId(sessionId)
                .memberId(matched.getMemberId())
                .memberName(matched.getMemberName())
                .deviceName(deviceName)
                .isPermanent(true)
                .expiresAt(null)
                .isRevoked(false)
                .userAgent(userAgent != null && userAgent.length() > 250 ? userAgent.substring(0, 250) : userAgent)
                .ipAddress(clientIp)
                .build();
        memberSessionRepository.save(session);

        sessionCache.put(sessionId, new CachedSession(
                sessionId,
                matched.getMemberId(),
                matched.getMemberName(),
                true,
                0L,
                false,
                System.currentTimeMillis()
        ));

        String payload = sessionId + ":0";
        String payloadBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String signatureBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(
                computeHmacSha256(payloadBase64.getBytes(StandardCharsets.UTF_8))
        );
        String token = payloadBase64 + "." + signatureBase64;

        log.info("Team member logged in: {} ({}) from {}", matched.getMemberName(), matched.getMemberId(), deviceName);
        return new ExchangeResult(true, false, 0,
                InviteExchangeResponse.builder()
                        .authenticated(true)
                        .token(token)
                        .memberId(matched.getMemberId())
                        .memberName(matched.getMemberName())
                        .expiresInSeconds(0L)
                        .message("Login successful.")
                        .build());
    }

    /**
     * Logs out the current browser session by revoking its DB session record.
     */
    @Transactional
    public void logoutSession(String token) {
        if (token == null || token.isBlank()) return;
        try {
            String payloadBase64 = token.split("\\.")[0];
            String payload = new String(Base64.getUrlDecoder().decode(payloadBase64), StandardCharsets.UTF_8);
            String sessionId = payload.split(":")[0];
            sessionCache.remove(sessionId);
            if (memberSessionRepository != null) {
                memberSessionRepository.findById(sessionId).ifPresent(s -> {
                    s.setIsRevoked(true);
                    s.setRevokedAt(LocalDateTime.now());
                    memberSessionRepository.save(s);
                });
            }
        } catch (Exception ignored) {}
    }

    // =========================================================================
    // ADMIN PASSWORD AUTHENTICATION (SESSION-ONLY, DB-STORED, CHANGEABLE)
    // =========================================================================

    private String getCurrentAdminPasswordHash() {
        if (adminSettingRepository != null) {
            Optional<AdminSetting> setting = adminSettingRepository.findById(ADMIN_PASSWORD_KEY);
            if (setting.isPresent() && !setting.get().getSettingValue().isBlank()) {
                return setting.get().getSettingValue();
            }
        }
        return null;
    }

    private boolean matchesAdminPassword(String candidate) {
        if (candidate == null || candidate.isBlank()) return false;
        String dbHash = getCurrentAdminPasswordHash();
        if (dbHash != null) {
            return passwordEncoder.matches(candidate, dbHash);
        }
        return masterAdminKey != null && constantTimeEquals(masterAdminKey.trim(), candidate.trim());
    }

    public record AdminLoginResult(boolean success, boolean rateLimited, long retryAfterSeconds, String token, String message) {}

    /**
     * Verifies the admin password and issues a signed admin session token tied to the current password hash version.
     */
    public AdminLoginResult loginAdmin(String password, HttpServletRequest httpRequest) {
        String clientIp = extractClientIp(httpRequest);
        String rateKey = "admin:" + clientIp;
        RateLimitTracker tracker = rateLimitMap.computeIfAbsent(rateKey, k -> new RateLimitTracker());

        if (tracker.isLocked()) {
            long retryAfter = tracker.getRemainingLockoutSeconds();
            return new AdminLoginResult(false, true, retryAfter, null,
                    "Too many failed admin attempts. Try again in " + retryAfter + " seconds.");
        }

        if (!matchesAdminPassword(password)) {
            tracker.recordFailure(maxLoginAttempts, lockoutMinutes);
            return new AdminLoginResult(false, false, 0, null, "Invalid admin password.");
        }

        tracker.reset();
        String version = sha256(Optional.ofNullable(getCurrentAdminPasswordHash()).orElse(masterAdminKey)).substring(0, 12);
        long expiresAt = System.currentTimeMillis() + (12L * 60L * 60L * 1000L); // 12 hours max
        String payload = "ADMIN:" + expiresAt + ":" + version;
        String payloadBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String signatureBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(
                computeHmacSha256(payloadBase64.getBytes(StandardCharsets.UTF_8))
        );
        return new AdminLoginResult(true, false, 0, payloadBase64 + "." + signatureBase64, "Admin authenticated.");
    }

    /**
     * Validates either a signed admin session token or the raw masterAdminKey (for CLI/automation).
     */
    public boolean validateAdminToken(String token) {
        if (token == null || token.isBlank()) return false;
        if (validateMasterAdminKey(token)) return true;

        try {
            String[] parts = token.split("\\.");
            if (parts.length != 2) return false;
            byte[] expectedSig = computeHmacSha256(parts[0].getBytes(StandardCharsets.UTF_8));
            byte[] providedSig = Base64.getUrlDecoder().decode(parts[1]);
            if (!MessageDigest.isEqual(expectedSig, providedSig)) return false;

            String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            String[] p = payload.split(":");
            if (p.length != 3 || !"ADMIN".equals(p[0])) return false;

            long expiresAt = Long.parseLong(p[1]);
            if (System.currentTimeMillis() > expiresAt) return false;

            String expectedVersion = sha256(Optional.ofNullable(getCurrentAdminPasswordHash()).orElse(masterAdminKey)).substring(0, 12);
            return constantTimeEquals(expectedVersion, p[2]);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Changes the admin password in crm_admin_settings after verifying the current password.
     */
    @Transactional
    public void changeAdminPassword(String currentPassword, String newPassword) {
        if (!matchesAdminPassword(currentPassword)) {
            throw new IllegalArgumentException("Current admin password is incorrect.");
        }
        if (newPassword == null || newPassword.trim().length() < 4) {
            throw new IllegalArgumentException("New admin password must be at least 4 characters.");
        }
        adminSettingRepository.save(AdminSetting.builder()
                .settingKey(ADMIN_PASSWORD_KEY)
                .settingValue(passwordEncoder.encode(newPassword.trim()))
                .build());
    }

    /**
     * Assigns or updates a unique password for a specific team member.
     * Rejects duplicates so no two members share the same password under the shared username.
     */
    @Transactional
    public void setMemberPassword(String memberId, String newPassword) {
        if (newPassword == null || newPassword.trim().length() < 4) {
            throw new IllegalArgumentException("Member password must be at least 4 characters.");
        }
        String cleanPass = newPassword.trim();
        Employee target = employeeRepository.findById(memberId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + memberId));

        for (Employee other : employeeRepository.findAllByOrderByMemberIdAsc()) {
            if (!other.getMemberId().equals(memberId) && other.hasPassword()
                    && passwordEncoder.matches(cleanPass, other.getPasswordHash())) {
                throw new IllegalArgumentException("This password is already used by " + other.getMemberName() + ". Each member must have a unique password.");
            }
        }

        target.setPasswordHash(passwordEncoder.encode(cleanPass));
        employeeRepository.save(target);
    }

    /**
     * Updates a team member's display name.
     */
    @Transactional
    public void updateMemberName(String memberId, String memberName) {
        if (memberName == null || memberName.trim().isBlank()) {
            throw new IllegalArgumentException("Member name cannot be empty.");
        }
        Employee target = employeeRepository.findById(memberId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + memberId));
        target.setMemberName(memberName.trim());
        employeeRepository.save(target);
    }

    /**
     * Creates a new team member with a unique password and ACTIVE status.
     */
    @Transactional
    public Employee createMember(String memberName, String password) {
        if (memberName == null || memberName.trim().isBlank()) {
            throw new IllegalArgumentException("Member name cannot be empty.");
        }
        if (password == null || password.trim().length() < 4) {
            throw new IllegalArgumentException("Password must be at least 4 characters.");
        }
        String cleanPass = password.trim();
        List<Employee> all = employeeRepository.findAllByOrderByMemberIdAsc();

        for (Employee existing : all) {
            if (existing.hasPassword() && passwordEncoder.matches(cleanPass, existing.getPasswordHash())) {
                throw new IllegalArgumentException("This password is already used by " + existing.getMemberName() + ". Please choose a unique password.");
            }
        }

        int maxNum = 0;
        for (Employee e : all) {
            String id = e.getMemberId();
            if (id != null && id.startsWith("emp")) {
                try {
                    int n = Integer.parseInt(id.substring(3));
                    if (n > maxNum) maxNum = n;
                } catch (NumberFormatException ignored) {}
            }
        }
        String nextId = "emp" + (maxNum + 1);

        Employee created = Employee.builder()
                .memberId(nextId)
                .memberName(memberName.trim())
                .status("ACTIVE")
                .passwordHash(passwordEncoder.encode(cleanPass))
                .build();
        return employeeRepository.save(created);
    }

    /**
     * Revokes a single browser/device session immediately without affecting the member's other devices.
     */
    @Transactional
    public boolean revokeSingleSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank() || memberSessionRepository == null) return false;
        Optional<MemberSession> opt = memberSessionRepository.findById(sessionId.trim());
        if (opt.isEmpty()) return false;
        MemberSession session = opt.get();
        session.setIsRevoked(true);
        session.setRevokedAt(LocalDateTime.now());
        memberSessionRepository.save(session);
        sessionCache.remove(session.getSessionId());
        return true;
    }

    /**
     * Permanently deletes a team member and invalidates all their sessions and AI tokens.
     */
    @Transactional
    public void deleteMember(String memberId) {
        Employee target = employeeRepository.findById(memberId)
                .orElseThrow(() -> new IllegalArgumentException("Member not found: " + memberId));

        if (memberSessionRepository != null) {
            List<MemberSession> sessions = memberSessionRepository.findByMemberIdOrderByCreatedAtDesc(memberId);
            for (MemberSession s : sessions) {
                sessionCache.remove(s.getSessionId());
            }
            memberSessionRepository.deleteAll(sessions);
        }

        revokeAllAiTokensForEmployee(memberId);
        employeeStatusCache.remove(memberId);
        employeeRepository.delete(target);
        log.warn("ADMIN DELETION: Permanently deleted member [{}] ({})", target.getMemberName(), memberId);
    }

    public String getSharedUsername() {
        return sharedUsername != null && !sharedUsername.isBlank() ? sharedUsername.trim() : "appzys";
    }

    // =========================================================================
    // SHARED AI KEY FOR ANY AI CLIENT (CHATGPT / CLAUDE / GEMINI / ANTIGRAVITY)
    // =========================================================================

    public String getEffectiveSharedAiKey() {
        if (adminSettingRepository != null) {
            Optional<AdminSetting> setting = adminSettingRepository.findById(SHARED_AI_KEY_SETTING);
            if (setting.isPresent() && !setting.get().getSettingValue().isBlank()) {
                return setting.get().getSettingValue().trim();
            }
        }
        return sharedAiKey != null ? sharedAiKey.trim() : "";
    }

    @Transactional
    public String updateSharedAiKey(String newKey) {
        if (newKey == null || newKey.trim().length() < 8) {
            throw new IllegalArgumentException("Shared AI key must be at least 8 characters.");
        }
        String trimmed = newKey.trim();
        adminSettingRepository.save(AdminSetting.builder()
                .settingKey(SHARED_AI_KEY_SETTING)
                .settingValue(trimmed)
                .build());
        return trimmed;
    }

    public boolean validateSharedAiKey(String token) {
        if (token == null || token.isBlank()) return false;
        String effective = getEffectiveSharedAiKey();
        if (!effective.isEmpty() && constantTimeEquals(effective, token.trim())) {
            return true;
        }
        return false;
    }

    public boolean isSharedAiKeyCrudEnabled() {
        return sharedAiKeyCrudEnabled;
    }
}
