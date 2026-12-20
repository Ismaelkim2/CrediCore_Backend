package com.example.Credit.management.Repository;
import com.example.Credit.management.Model.TenantMaintenanceRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface TenantMaintenanceRequestRepository
        extends JpaRepository<TenantMaintenanceRequest, Long> {

    List<TenantMaintenanceRequest>
    findByOwner_IdOrderByCreatedAtDesc(Long ownerId);

    Optional<TenantMaintenanceRequest>
    findByIdAndOwner_Id(Long id, Long ownerId);

    boolean existsByOwner_IdAndReference(Long ownerId, String reference);
}