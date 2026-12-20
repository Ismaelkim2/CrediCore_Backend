package com.example.Credit.management.DTO;

import java.math.BigDecimal;

public record TenantMaintenanceStatisticsDTO(
        long totalRequests,
        long pendingRequests,
        long assignedRequests,
        long inProgressRequests,
        long overdueRequests,
        long completedRequests,
        long cancelledRequests,
        BigDecimal estimatedCost,
        BigDecimal actualCost
) {}