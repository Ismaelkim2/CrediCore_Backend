package com.example.Credit.management.services;
import com.example.Credit.management.DTO.*;
import com.example.Credit.management.Model.*;
import com.example.Credit.management.Repository.TenantOnboardingInvitationRepository;
import com.example.Credit.management.Repository.UserRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

@Service
public class TenantOnboardingService {

    private final TenantOnboardingInvitationRepository invitationRepository;
    private final UserRepository userRepository;
    private final TenantResidentService tenantResidentService;
    private final SendGridEmailService sendGridEmailService;
    private final SmsService smsService;

    private final SecureRandom secureRandom = new SecureRandom();

    @Value("${app.frontend.base-url:https://creditbank-frontend.onrender.com}")
    private String frontendBaseUrl;

    @Value("${app.frontend.tenant-invitation-path:/tenant-onboarding}")
    private String invitationPath;

    public TenantOnboardingService(
            TenantOnboardingInvitationRepository invitationRepository,
            UserRepository userRepository,
            TenantResidentService tenantResidentService,
            SendGridEmailService sendGridEmailService,
            SmsService smsService
    ) {
        this.invitationRepository = invitationRepository;
        this.userRepository = userRepository;
        this.tenantResidentService = tenantResidentService;
        this.sendGridEmailService = sendGridEmailService;
        this.smsService = smsService;
    }

    // =========================================================
    // CREATE AND SEND INVITATION
    // =========================================================


    @Transactional
    public TenantInvitationResponse createInvitation(
            TenantInvitationRequest request,
            String authenticatedEmail
    ) {

        if (request == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invitation details are required."
            );
        }

        User owner = userRepository.findByEmail(
                authenticatedEmail.trim()
        ).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Authenticated user was not found."
        ));

        String tenantName = request.tenantName() == null
                ? null
                : request.tenantName().trim();

        if (tenantName == null ||
                tenantName.length() < 5 ||
                tenantName.length() > 160) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Enter a tenant name between 5 and 160 characters."
            );
        }

        TenantOnboardingInvitation.DeliveryChannel channel;

        try {
            if (request.channel() == null ||
                    request.channel().isBlank()) {
                throw new IllegalArgumentException("Missing channel");
            }

            channel = TenantOnboardingInvitation.DeliveryChannel.valueOf(
                    request.channel().trim().toUpperCase(Locale.ROOT)
            );

        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Select EMAIL or SMS as the invitation channel."
            );
        }

        String email = null;
        String phone = null;

        if (channel == TenantOnboardingInvitation.DeliveryChannel.EMAIL) {

            email = request.email() == null
                    ? null
                    : request.email().trim().toLowerCase(Locale.ROOT);

            if (email == null ||
                    !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") ||
                    email.length() > 160) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "A valid recipient email address is required."
                );
            }

        } else if (channel == TenantOnboardingInvitation.DeliveryChannel.SMS) {

            phone = normalizeKenyanPhone(request.phoneNumber());

        } else {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Only EMAIL and SMS invitations are supported."
            );
        }

        // =====================================================
        // 1. GENERATE SECURE INVITATION TOKEN
        // =====================================================

        String rawToken = generateSecureToken();
        String tokenHash = hashToken(rawToken);

        LocalDateTime now = LocalDateTime.now();

        TenantOnboardingInvitation invitation =
                new TenantOnboardingInvitation();

        invitation.setOwner(owner);
        invitation.setTenantName(tenantName);
        invitation.setIntendedEmail(email);
        invitation.setIntendedPhone(phone);
        invitation.setTokenHash(tokenHash);
        invitation.setChannel(channel);
        invitation.setStatus(TenantInvitationStatus.PENDING);
        invitation.setExpiresAt(now.plusHours(48));

        // =====================================================
        // 2. INITIALIZE DELIVERY STATUS BEFORE FIRST SAVE
        // =====================================================

        if (channel == TenantOnboardingInvitation.DeliveryChannel.EMAIL) {

            invitation.setDeliveryStatus(
                    TenantOnboardingInvitation.DeliveryStatus.EMAIL_PENDING
            );

        } else {

            invitation.setDeliveryStatus(
                    TenantOnboardingInvitation.DeliveryStatus.SMS_PENDING
            );
        }

        // Persist invitation before attempting external delivery.
        invitationRepository.saveAndFlush(invitation);

        // Generate the URL using the RAW token.
        // The database stores only its SHA-256 hash.
        String invitationUrl = buildInvitationUrl(rawToken);

        // =====================================================
        // 3. ATTEMPT AUTOMATIC EMAIL / SMS DELIVERY
        // =====================================================

        boolean deliverySuccessful = false;

        try {

            if (channel == TenantOnboardingInvitation.DeliveryChannel.EMAIL) {

                sendGridEmailService.sendTenantInvitationEmail(
                        email,
                        tenantName,
                        invitationUrl
                );

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.EMAIL_SENT
                );

            } else {

                String sid = smsService.sendTenantInvitationSms(
                        phone,
                        tenantName,
                        invitationUrl
                );

                invitation.setDeliveryReference(sid);

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.SMS_SENT
                );
            }

            invitation.setDeliveryError(null);
            deliverySuccessful = true;

        } catch (Exception ex) {

            // =================================================
            // 4. AUTOMATIC DELIVERY FAILED
            // Keep invitation valid for manual sharing.
            // =================================================

            if (channel == TenantOnboardingInvitation.DeliveryChannel.EMAIL) {

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.EMAIL_FAILED
                );

            } else {

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.SMS_FAILED
                );
            }

            invitation.setDeliveryError(
                    safeError(ex.getMessage())
            );

            // IMPORTANT:
            // Do not expire, revoke or delete the invitation.
            // Its original invitation URL remains valid.
        }

        // =====================================================
        // 5. SAVE DELIVERY RESULT
        // =====================================================

        TenantOnboardingInvitation saved =
                invitationRepository.saveAndFlush(invitation);

        // =====================================================
        // 6. RETURN LINK EVEN IF EMAIL / SMS FAILED
        // =====================================================

        return toInvitationResponse(
                saved,
                invitationUrl
        );
    }


    // =========================================================
    // LIST INVITATIONS
    // =========================================================

    @Transactional(readOnly = true)
    public List<TenantInvitationResponse> getInvitations(
            String authenticatedEmail
    ) {

        User owner = getOwner(authenticatedEmail);

        return invitationRepository
                .findByOwner_IdOrderByCreatedAtDesc(owner.getId())
                .stream()
                .map(invitation -> toInvitationResponse(
                        invitation,
                        null
                ))
                .toList();
    }

    // =========================================================
    // VALIDATE PUBLIC INVITATION
    // =========================================================

    @Transactional
    public TenantInvitationValidationResponse validateInvitation(
            String token
    ) {

        if (token == null || token.isBlank()) {
            return invalidInvitation();
        }

        TenantOnboardingInvitation invitation =
                invitationRepository.findByTokenHash(hashToken(token))
                        .orElse(null);

        if (invitation == null) {
            return invalidInvitation();
        }

        if (invitation.getStatus() != TenantInvitationStatus.PENDING) {
            return invalidInvitation();
        }

        if (!invitation.getExpiresAt().isAfter(LocalDateTime.now())) {

            invitation.setStatus(TenantInvitationStatus.EXPIRED);

            return invalidInvitation();
        }

        return new TenantInvitationValidationResponse(
                true,
                invitation.getTenantName(),
                invitation.getExpiresAt(),
                "Invitation is valid. You may complete your registration."
        );
    }

    // =========================================================
    // PUBLIC TENANT REGISTRATION
    // =========================================================

    @Transactional
    public TenantResidentResponse registerTenant(
            String token,
            TenantResidentRequest request,
            MultipartFile image
    ) {

        if (token == null || token.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invitation token is required."
            );
        }

        TenantOnboardingInvitation invitation =
                invitationRepository
                        .findByTokenHashForUpdate(hashToken(token))
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "Invitation is invalid or no longer available."
                        ));

        if (invitation.getStatus() != TenantInvitationStatus.PENDING) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This invitation has already been used or revoked."
            );
        }

        if (!invitation.getExpiresAt().isAfter(LocalDateTime.now())) {

            invitation.setStatus(TenantInvitationStatus.EXPIRED);

            invitationRepository.save(invitation);

            throw new ResponseStatusException(
                    HttpStatus.GONE,
                    "This invitation has expired. Contact your Agent."
            );
        }

        TenantResidentResponse registered =
                tenantResidentService.createPendingFromInvitation(
                        request,
                        invitation,
                        image
                );

        invitation.setStatus(TenantInvitationStatus.COMPLETED);
        invitation.setCompletedAt(LocalDateTime.now());

        invitationRepository.save(invitation);

        return registered;
    }

    // =========================================================
    // GET PENDING TENANTS
    // =========================================================

    @Transactional(readOnly = true)
    public List<TenantResidentResponse> getPendingRegistrations(
            String authenticatedEmail
    ) {

        return tenantResidentService.getPendingRegistrations(
                authenticatedEmail
        );
    }

    // =========================================================
    // APPROVE TENANT
    // =========================================================

    @Transactional
    public TenantResidentResponse approveTenant(
            Long tenantId,
            String authenticatedEmail
    ) {

        return tenantResidentService.approveRegistration(
                tenantId,
                authenticatedEmail
        );
    }

    // =========================================================
    // REJECT TENANT
    // =========================================================

    @Transactional
    public TenantResidentResponse rejectTenant(
            Long tenantId,
            String reason,
            String authenticatedEmail
    ) {

        return tenantResidentService.rejectRegistration(
                tenantId,
                reason,
                authenticatedEmail
        );
    }

    // =========================================================
    // REVOKE INVITATION
    // =========================================================

    @Transactional
    public void revokeInvitation(
            Long invitationId,
            String authenticatedEmail
    ) {

        User owner = getOwner(authenticatedEmail);

        TenantOnboardingInvitation invitation =
                invitationRepository.findByIdAndOwner_Id(
                        invitationId,
                        owner.getId()
                ).orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Invitation was not found."
                ));

        if (invitation.getStatus() != TenantInvitationStatus.PENDING) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only pending invitations can be revoked."
            );
        }

        invitation.setStatus(TenantInvitationStatus.REVOKED);

        invitationRepository.save(invitation);
    }

    // =========================================================
    // HELPERS
    // =========================================================

    private User getOwner(String email) {

        return userRepository.findByEmail(email.trim())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authenticated user was not found."
                ));
    }

    private String generateSecureToken() {

        byte[] bytes = new byte[32];

        secureRandom.nextBytes(bytes);

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(bytes);
    }

    private String hashToken(String token) {

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    token.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (Exception ex) {

            throw new IllegalStateException(
                    "Unable to securely process invitation token.",
                    ex
            );
        }
    }

    private String buildInvitationUrl(String token) {

        String base = frontendBaseUrl.trim()
                .replaceAll("/+$", "");

        String path = invitationPath.trim();

        if (!path.startsWith("/")) {
            path = "/" + path;
        }

        return base + path + "?token=" + token;
    }

    private String normalizeKenyanPhone(String value) {

        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Recipient phone number is required."
            );
        }

        String phone = value.trim().replaceAll("[\\s()-]", "");

        if (phone.startsWith("0")) {
            phone = "+254" + phone.substring(1);
        } else if (phone.startsWith("254")) {
            phone = "+" + phone;
        }

        if (!phone.matches("^\\+254[17][0-9]{8}$")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Enter a valid Kenyan mobile number."
            );
        }

        return phone;
    }

    private String safeError(String error) {

        if (error == null || error.isBlank()) {
            return "Invitation delivery failed. Share the link manually.";
        }

        String clean = error.replaceAll("[\\r\\n]", " ");

        return clean.length() > 450
                ? clean.substring(0, 450)
                : clean;
    }

    private TenantInvitationValidationResponse invalidInvitation() {

        return new TenantInvitationValidationResponse(
                false,
                null,
                null,
                "This invitation is invalid, expired or has already been used."
        );
    }

    private TenantInvitationResponse toInvitationResponse(
            TenantOnboardingInvitation invitation,
            String invitationUrl
    ) {

        return new TenantInvitationResponse(
                invitation.getId(),
                invitation.getTenantName(),
                invitation.getIntendedEmail(),
                invitation.getIntendedPhone(),
                invitation.getChannel(),
                invitation.getDeliveryStatus(),
                invitation.getStatus(),
                invitationUrl,
                invitation.getExpiresAt(),
                invitation.getCreatedAt(),
                invitation.getDeliveryError()
        );
    }

    @Transactional
    public TenantResidentResponse registerTenant(
            String token,
            TenantResidentRequest request
    ) {
        return registerTenant(token, request, null);
    }
}
