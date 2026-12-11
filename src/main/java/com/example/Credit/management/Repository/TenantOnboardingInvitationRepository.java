
package com.example.Credit.management.Repository;

import com.example.Credit.management.Model.TenantInvitationStatus;
import com.example.Credit.management.Model.TenantOnboardingInvitation;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TenantOnboardingInvitationRepository
        extends JpaRepository<TenantOnboardingInvitation, Long> {

    Optional<TenantOnboardingInvitation> findByTokenHash(
            String tokenHash
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select i
        from TenantOnboardingInvitation i
        where i.tokenHash = :tokenHash
    """)
    Optional<TenantOnboardingInvitation> findByTokenHashForUpdate(
            @Param("tokenHash") String tokenHash
    );

    Optional<TenantOnboardingInvitation> findByIdAndOwner_Id(
            Long id,
            Long ownerId
    );

    List<TenantOnboardingInvitation>
    findByOwner_IdOrderByCreatedAtDesc(Long ownerId);

    boolean existsByTokenHash(String tokenHash);
}
