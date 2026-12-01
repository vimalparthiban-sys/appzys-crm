package com.appzys.crm.repository;

import com.appzys.crm.model.AiToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface AiTokenRepository extends JpaRepository<AiToken, Long> {

    Optional<AiToken> findByTokenHashAndIsRevokedFalse(String tokenHash);

    Optional<AiToken> findByTokenId(String tokenId);

    List<AiToken> findByMemberIdOrderByCreatedAtDesc(String memberId);

    @Modifying
    @Query("UPDATE AiToken t SET t.isRevoked = true, t.revokedAt = :now WHERE t.tokenId = :tokenId AND t.isRevoked = false")
    int revokeByTokenId(@Param("tokenId") String tokenId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE AiToken t SET t.isRevoked = true, t.revokedAt = :now WHERE t.memberId = :memberId AND t.isRevoked = false")
    int revokeAllByMemberId(@Param("memberId") String memberId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE AiToken t SET t.lastUsedAt = :now WHERE t.tokenId = :tokenId")
    int updateLastUsedAt(@Param("tokenId") String tokenId, @Param("now") LocalDateTime now);
}
