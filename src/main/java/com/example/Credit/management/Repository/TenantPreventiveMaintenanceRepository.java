package com.example.Credit.management.Repository;
import com.example.Credit.management.Model.TenantPreventiveMaintenanceTask;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface TenantPreventiveMaintenanceRepository
        extends JpaRepository<TenantPreventiveMaintenanceTask, Long> {

    List<TenantPreventiveMaintenanceTask>
    findByOwner_IdOrderByNextDueAsc(Long ownerId);

    Optional<TenantPreventiveMaintenanceTask>
    findByIdAndOwner_Id(Long id, Long ownerId);
}