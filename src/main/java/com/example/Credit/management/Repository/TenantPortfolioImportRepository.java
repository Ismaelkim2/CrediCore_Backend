package com.example.Credit.management.Repository;

import com.example.Credit.management.Model.TenantPortfolioImport;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

public interface TenantPortfolioImportRepository extends JpaRepository<TenantPortfolioImport, Long> {
    Optional<TenantPortfolioImport> findByIdAndOwner_Id(Long id, Long ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from TenantPortfolioImport i where i.id = :id and i.owner.id = :ownerId")
    Optional<TenantPortfolioImport> findByIdAndOwner_IdForUpdate(@Param("id") Long id, @Param("ownerId") Long ownerId);
    List<TenantPortfolioImport> findByOwner_IdOrderByCreatedAtDesc(Long ownerId);
    boolean existsByOwner_IdAndFileSha256(Long ownerId, String fileSha256);
}