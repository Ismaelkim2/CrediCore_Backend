
package com.example.Credit.management.Model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "tenant_onboarding_invitations",
        indexes = {
                @Index(
                        name = "idx_tenant_invitation_owner",
                        columnList = "owner_id"
                ),
                @Index(
                        name = "idx_tenant_invitation_token",
                        columnList = "token_hash",
                        unique = true
                ),
                @Index(
                        name = "idx_tenant_invitation_status",
                        columnList = "status"
                )
        }
)
@Getter
@Setter
@NoArgsConstructor
public class TenantOnboardingInvitation {

    public enum DeliveryChannel {
        EMAIL,
        SMS,
        MANUAL
    }

    public enum DeliveryStatus {
        EMAIL_PENDING,
        SMS_PENDING,

        EMAIL_SENT,
        SMS_SENT,

        EMAIL_FAILED,
        SMS_FAILED,

        MANUAL_SHARE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(name = "intended_email", length = 160)
    private String intendedEmail;

    @Column(name = "intended_phone", length = 25)
    private String intendedPhone;

    @Column(name = "tenant_name", length = 160)
    private String tenantName;

    @Column(
            name = "token_hash",
            nullable = false,
            unique = true,
            length = 64
    )
    private String tokenHash;

    @Column(name = "encrypted_token", length = 512)
    private String encryptedToken;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DeliveryStatus deliveryStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TenantInvitationStatus status =
            TenantInvitationStatus.PENDING;

    @Column(name = "delivery_reference", length = 100)
    private String deliveryReference;

    @Column(name = "delivery_error", length = 500)
    private String deliveryError;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /**
     * Ensure every invitation has a valid initial delivery status
     * before Hibernate attempts to persist it.
     */
    @PrePersist
    protected void onCreate() {

        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }

        if (status == null) {
            status = TenantInvitationStatus.PENDING;
        }

        if (deliveryStatus == null && channel != null) {

            switch (channel) {

                case EMAIL:
                    deliveryStatus = DeliveryStatus.EMAIL_PENDING;
                    break;

                case SMS:
                    deliveryStatus = DeliveryStatus.SMS_PENDING;
                    break;

                case MANUAL:
                    deliveryStatus = DeliveryStatus.MANUAL_SHARE;
                    break;
            }
        }
    }
}
