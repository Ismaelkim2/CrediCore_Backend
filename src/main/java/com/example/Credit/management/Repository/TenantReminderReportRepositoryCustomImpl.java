package com.example.Credit.management.Repository;

import com.example.Credit.management.Model.TenantReminder;
import com.example.Credit.management.Model.TenantResident;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Repository
public class TenantReminderReportRepositoryCustomImpl
        implements TenantReminderReportRepositoryCustom {

    private final EntityManager entityManager;

    public TenantReminderReportRepositoryCustomImpl(
            EntityManager entityManager
    ) {
        this.entityManager = entityManager;
    }

    @Override
    public Page<TenantReminder> searchDeliveryReportsDynamic(
            Long ownerId,
            TenantReminder.ReminderStatus status,
            TenantReminder.ReminderChannel channel,
            TenantReminder.ReminderType type,
            Long tenantId,
            LocalDateTime fromDate,
            LocalDateTime toDate,
            Pageable pageable
    ) {

        CriteriaBuilder cb = entityManager.getCriteriaBuilder();

        CriteriaQuery<TenantReminder> query =
                cb.createQuery(TenantReminder.class);

        Root<TenantReminder> root = query.from(TenantReminder.class);

        List<Predicate> predicates = buildPredicates(
                cb, query, root, ownerId, status, channel,
                type, tenantId, fromDate, toDate
        );

        query.select(root)
                .where(predicates.toArray(new Predicate[0]))
                .orderBy(cb.desc(root.get("createdAt")));

        TypedQuery<TenantReminder> typedQuery =
                entityManager.createQuery(query);

        typedQuery.setFirstResult(
                Math.toIntExact(pageable.getOffset())
        );
        typedQuery.setMaxResults(pageable.getPageSize());

        List<TenantReminder> results = typedQuery.getResultList();

        CriteriaQuery<Long> countQuery = cb.createQuery(Long.class);
        Root<TenantReminder> countRoot =
                countQuery.from(TenantReminder.class);

        List<Predicate> countPredicates = buildPredicates(
                cb, countQuery, countRoot, ownerId, status, channel,
                type, tenantId, fromDate, toDate
        );

        countQuery.select(cb.count(countRoot))
                .where(countPredicates.toArray(new Predicate[0]));

        long total = entityManager.createQuery(countQuery)
                .getSingleResult();

        return new PageImpl<>(results, pageable, total);
    }

    @Override
    public long countDeliveryReportsDynamic(
            Long ownerId,
            LocalDateTime fromDate,
            LocalDateTime toDate,
            Long tenantId
    ) {

        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> query = cb.createQuery(Long.class);
        Root<TenantReminder> root = query.from(TenantReminder.class);

        List<Predicate> predicates = buildPredicates(
                cb, query, root, ownerId, null, null,
                null, tenantId, fromDate, toDate
        );

        query.select(cb.count(root))
                .where(predicates.toArray(new Predicate[0]));

        return entityManager.createQuery(query).getSingleResult();
    }

    @Override
    public long countDeliveryReportsByStatusDynamic(
            Long ownerId,
            LocalDateTime fromDate,
            LocalDateTime toDate,
            Long tenantId,
            TenantReminder.ReminderStatus status
    ) {

        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> query = cb.createQuery(Long.class);
        Root<TenantReminder> root = query.from(TenantReminder.class);

        List<Predicate> predicates = buildPredicates(
                cb, query, root, ownerId, status, null,
                null, tenantId, fromDate, toDate
        );

        query.select(cb.count(root))
                .where(predicates.toArray(new Predicate[0]));

        return entityManager.createQuery(query).getSingleResult();
    }

    private List<Predicate> buildPredicates(
            CriteriaBuilder cb,
            CriteriaQuery<?> query,
            Root<TenantReminder> root,
            Long ownerId,
            TenantReminder.ReminderStatus status,
            TenantReminder.ReminderChannel channel,
            TenantReminder.ReminderType type,
            Long tenantId,
            LocalDateTime fromDate,
            LocalDateTime toDate
    ) {

        List<Predicate> predicates = new ArrayList<>();

        // Tenant agents see reminders belonging to their residents.
        // Admin passes null and retains the existing all-records access.
        if (ownerId != null) {

            Subquery<Long> residentQuery =
                    query.subquery(Long.class);

            Root<TenantResident> resident =
                    residentQuery.from(TenantResident.class);

            residentQuery.select(resident.get("id"));

            residentQuery.where(
                    cb.equal(
                            resident.get("id"),
                            root.get("tenantId")
                    ),
                    cb.equal(
                            resident.get("owner").get("id"),
                            ownerId
                    )
            );

            predicates.add(cb.exists(residentQuery));
        }

        if (status != null) {
            predicates.add(cb.equal(root.get("status"), status));
        }

        if (channel != null) {
            predicates.add(cb.equal(root.get("channel"), channel));
        }

        if (type != null) {
            predicates.add(cb.equal(root.get("type"), type));
        }

        if (tenantId != null) {
            predicates.add(
                    cb.equal(root.<Long>get("tenantId"), tenantId)
            );
        }

        if (fromDate != null) {
            predicates.add(
                    cb.greaterThanOrEqualTo(
                            root.<LocalDateTime>get("createdAt"),
                            fromDate
                    )
            );
        }

        if (toDate != null) {
            predicates.add(
                    cb.lessThanOrEqualTo(
                            root.<LocalDateTime>get("createdAt"),
                            toDate
                    )
            );
        }

        return predicates;
    }
}