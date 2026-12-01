package com.appzys.crm.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "crm_ai_tokens")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AiToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "token_id", nullable = false, unique = true, length = 64)
    private String tokenId;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "member_id", nullable = false, length = 32)
    private String memberId;

    @Column(name = "client_type", nullable = false, length = 32)
    private String clientType; // CHATGPT, ANTIGRAVITY

    @Column(nullable = false, length = 100)
    private String label;

    @Column(nullable = false, length = 255)
    @Builder.Default
    private String scopes = "READ,WRITE_LEADS,WRITE_CONTACTS,WRITE_FOLLOWUPS,WRITE_ACTIVITIES";

    @Column(name = "is_revoked", nullable = false)
    @Builder.Default
    private Boolean isRevoked = false;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        if (isRevoked == null) isRevoked = false;
        if (scopes == null || scopes.isBlank()) {
            scopes = "READ,WRITE_LEADS,WRITE_CONTACTS,WRITE_FOLLOWUPS,WRITE_ACTIVITIES";
        }
    }
}
