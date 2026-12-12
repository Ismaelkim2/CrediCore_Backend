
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

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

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

    private static final int TOKEN_BYTES = 32;
    private static final int GCM_NONCE_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int INVITATION_VALIDITY_HOURS = 48;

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

    @Value("${app.tenant-invitation.encryption-key}")
    private String invitationEncryptionKey;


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

        User owner = getOwner(authenticatedEmail);

        String tenantName = request.tenantName() == null
                ? null
                : request.tenantName().trim();

        if (tenantName == null
                || tenantName.length() < 5
                || tenantName.length() > 160) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Enter a tenant name between 5 and 160 characters."
            );
        }

        TenantOnboardingInvitation.DeliveryChannel channel;

        try {

            if (request.channel() == null
                    || request.channel().isBlank()) {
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

            if (email == null
                    || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
                    || email.length() > 160) {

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

        // Generate the secure invitation token.
        String rawToken = generateSecureToken();

        TenantOnboardingInvitation invitation =
                new TenantOnboardingInvitation();

        invitation.setOwner(owner);
        invitation.setTenantName(tenantName);
        invitation.setIntendedEmail(email);
        invitation.setIntendedPhone(phone);

        // SHA-256 hash is used for registration validation.
        invitation.setTokenHash(hashToken(rawToken));

        // AES-GCM encrypted token allows secure same-link resend.
        invitation.setEncryptedToken(encryptToken(rawToken));

        invitation.setChannel(channel);
        invitation.setStatus(TenantInvitationStatus.PENDING);
        invitation.setExpiresAt(
                LocalDateTime.now().plusHours(INVITATION_VALIDITY_HOURS)
        );

        initializeDeliveryStatus(invitation);

        // Save before attempting external delivery.
        invitationRepository.saveAndFlush(invitation);

        String invitationUrl = buildInvitationUrl(rawToken);

        // Attempt automatic email or SMS delivery.
        deliverInvitation(invitation, invitationUrl);

        TenantOnboardingInvitation saved =
                invitationRepository.saveAndFlush(invitation);

        // Return the URL even if automatic delivery fails.
        return toInvitationResponse(saved, invitationUrl);
    }


    // =========================================================
    // LIST INVITATIONS
    // =========================================================

    @Transactional(readOnly = true)
    public List<TenantInvitationResponse> getInvitations(
            String authenticatedEmail
    ) {

        User owner = getOwner(authenticatedEmail);

        LocalDateTime now = LocalDateTime.now();

        return invitationRepository
                .findByOwner_IdOrderByCreatedAtDesc(owner.getId())
                .stream()
                .map(invitation -> {

                    String invitationUrl = null;

                    boolean isActive =
                            invitation.getStatus() == TenantInvitationStatus.PENDING
                                    && invitation.getExpiresAt() != null
                                    && invitation.getExpiresAt().isAfter(now);

                    if (isActive
                            && invitation.getEncryptedToken() != null
                            && !invitation.getEncryptedToken().isBlank()) {

                        String rawToken = decryptToken(
                                invitation.getEncryptedToken()
                        );

                        // Extra integrity check before exposing the URL.
                        if (!hashToken(rawToken).equals(invitation.getTokenHash())) {
                            throw new IllegalStateException(
                                    "Invitation token integrity validation failed."
                            );
                        }

                        invitationUrl = buildInvitationUrl(rawToken);
                    }

                    return toInvitationResponse(
                            invitation,
                            invitationUrl
                    );
                })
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

            invitationRepository.save(invitation);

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
    // PUBLIC TENANT REGISTRATION - WITH IMAGE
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

        // Remove recoverable token after successful registration.
        invitation.setEncryptedToken(null);

        invitationRepository.save(invitation);

        return registered;
    }


    // =========================================================
    // PUBLIC TENANT REGISTRATION - JSON COMPATIBILITY
    // =========================================================

    @Transactional
    public TenantResidentResponse registerTenant(
            String token,
            TenantResidentRequest request
    ) {
        return registerTenant(token, request, null);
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
    // RESEND EXISTING INVITATION
    // Same token, same URL, same expiry.
    // =========================================================

    @Transactional
    public TenantInvitationResponse resendInvitation(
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
                    "Only pending invitations can be resent."
            );
        }

        if (!invitation.getExpiresAt().isAfter(LocalDateTime.now())) {

            invitation.setStatus(TenantInvitationStatus.EXPIRED);

            // Do not throw here: a thrown exception would roll back
            // this status update under the default transaction rules.
            invitationRepository.saveAndFlush(invitation);

            throw new ResponseStatusException(
                    HttpStatus.GONE,
                    "This invitation has expired. Generate a new invitation."
            );
        }

        if (invitation.getEncryptedToken() == null
                || invitation.getEncryptedToken().isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This older invitation cannot be resent. Generate a new invitation link."
            );
        }

        String rawToken = decryptToken(
                invitation.getEncryptedToken()
        );

        if (!hashToken(rawToken).equals(invitation.getTokenHash())) {
            throw new IllegalStateException(
                    "Invitation token integrity validation failed."
            );
        }

        String invitationUrl = buildInvitationUrl(rawToken);

        // Does not modify the token or expiry.
        deliverInvitation(invitation, invitationUrl);

        TenantOnboardingInvitation saved =
                invitationRepository.saveAndFlush(invitation);

        return toInvitationResponse(saved, invitationUrl);
    }


    // =========================================================
    // REGENERATE INVITATION
    // Replaces the previous token with a new token.
    // =========================================================

    @Transactional
    public TenantInvitationResponse regenerateInvitation(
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

        if (invitation.getStatus() == TenantInvitationStatus.COMPLETED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A completed invitation cannot be regenerated."
            );
        }

        // Only pending, expired or revoked invitations can be regenerated.
        if (invitation.getStatus() != TenantInvitationStatus.PENDING
                && invitation.getStatus() != TenantInvitationStatus.EXPIRED
                && invitation.getStatus() != TenantInvitationStatus.REVOKED) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This invitation cannot be regenerated."
            );
        }

        String rawToken = generateSecureToken();

        // Replace old token hash: the old link immediately becomes invalid.
        invitation.setTokenHash(hashToken(rawToken));

        // Store only the encrypted recoverable token.
        invitation.setEncryptedToken(encryptToken(rawToken));

        invitation.setStatus(TenantInvitationStatus.PENDING);

        invitation.setExpiresAt(
                LocalDateTime.now().plusHours(INVITATION_VALIDITY_HOURS)
        );

        invitation.setCompletedAt(null);
        invitation.setDeliveryReference(null);
        invitation.setDeliveryError(null);

        String invitationUrl = buildInvitationUrl(rawToken);

        // Deliver the new link using the original channel.
        deliverInvitation(invitation, invitationUrl);

        TenantOnboardingInvitation saved =
                invitationRepository.saveAndFlush(invitation);

        return toInvitationResponse(saved, invitationUrl);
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

        // No need to retain a recoverable token for a revoked invitation.
        invitation.setEncryptedToken(null);

        invitationRepository.save(invitation);
    }


    // =========================================================
    // INITIALIZE DELIVERY STATUS
    // =========================================================

    private void initializeDeliveryStatus(
            TenantOnboardingInvitation invitation
    ) {

        if (invitation.getChannel()
                == TenantOnboardingInvitation.DeliveryChannel.EMAIL) {

            invitation.setDeliveryStatus(
                    TenantOnboardingInvitation.DeliveryStatus.EMAIL_PENDING
            );

        } else if (invitation.getChannel()
                == TenantOnboardingInvitation.DeliveryChannel.SMS) {

            invitation.setDeliveryStatus(
                    TenantOnboardingInvitation.DeliveryStatus.SMS_PENDING
            );

        } else {

            invitation.setDeliveryStatus(
                    TenantOnboardingInvitation.DeliveryStatus.MANUAL_SHARE
            );
        }
    }


    // =========================================================
    // SHARED EMAIL / SMS DELIVERY
    // =========================================================

    private void deliverInvitation(
            TenantOnboardingInvitation invitation,
            String invitationUrl
    ) {

        invitation.setDeliveryError(null);
        invitation.setDeliveryReference(null);

        try {

            if (invitation.getChannel()
                    == TenantOnboardingInvitation.DeliveryChannel.EMAIL) {

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.EMAIL_PENDING
                );

                sendGridEmailService.sendTenantInvitationEmail(
                        invitation.getIntendedEmail(),
                        invitation.getTenantName(),
                        invitationUrl
                );

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.EMAIL_SENT
                );

            } else if (invitation.getChannel()
                    == TenantOnboardingInvitation.DeliveryChannel.SMS) {

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.SMS_PENDING
                );

                String sid = smsService.sendTenantInvitationSms(
                        invitation.getIntendedPhone(),
                        invitation.getTenantName(),
                        invitationUrl
                );

                invitation.setDeliveryReference(sid);

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.SMS_SENT
                );

            } else {

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.MANUAL_SHARE
                );
            }

        } catch (Exception ex) {

            if (invitation.getChannel()
                    == TenantOnboardingInvitation.DeliveryChannel.EMAIL) {

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.EMAIL_FAILED
                );

            } else if (invitation.getChannel()
                    == TenantOnboardingInvitation.DeliveryChannel.SMS) {

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.SMS_FAILED
                );

            } else {

                invitation.setDeliveryStatus(
                        TenantOnboardingInvitation.DeliveryStatus.MANUAL_SHARE
                );
            }

            invitation.setDeliveryError(
                    safeError(ex.getMessage())
            );
        }
    }


    // =========================================================
    // GET AUTHENTICATED OWNER
    // =========================================================

    private User getOwner(String email) {

        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authenticated user was not found."
            );
        }

        return userRepository.findByEmail(email.trim())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authenticated user was not found."
                ));
    }


    // =========================================================
    // GENERATE SECURE TOKEN
    // =========================================================

    private String generateSecureToken() {

        byte[] bytes = new byte[TOKEN_BYTES];

        secureRandom.nextBytes(bytes);

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(bytes);
    }


    // =========================================================
    // SHA-256 TOKEN HASH
    // =========================================================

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


    // =========================================================
    // BUILD FRONTEND INVITATION URL
    // =========================================================

    private String buildInvitationUrl(String token) {

        String base = frontendBaseUrl.trim()
                .replaceAll("/+$", "");

        String path = invitationPath.trim();

        if (!path.startsWith("/")) {
            path = "/" + path;
        }

        return base + path + "?token=" + token;
    }


    // =========================================================
    // NORMALIZE KENYAN PHONE NUMBER
    // =========================================================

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


    // =========================================================
    // SANITIZE DELIVERY ERROR
    // =========================================================

    private String safeError(String error) {

        if (error == null || error.isBlank()) {
            return "Invitation delivery failed. Share the link manually.";
        }

        String clean = error.replaceAll("[\\r\\n]", " ");

        return clean.length() > 450
                ? clean.substring(0, 450)
                : clean;
    }


    // =========================================================
    // INVALID INVITATION RESPONSE
    // =========================================================

    private TenantInvitationValidationResponse invalidInvitation() {

        return new TenantInvitationValidationResponse(
                false,
                null,
                null,
                "This invitation is invalid, expired or has already been used."
        );
    }


    // =========================================================
    // MAP ENTITY TO RESPONSE DTO
    // =========================================================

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


    // =========================================================
    // AES-256-GCM TOKEN ENCRYPTION
    // =========================================================

    private String encryptToken(String rawToken) {

        try {

            byte[] keyBytes = getEncryptionKeyBytes();

            byte[] nonce = new byte[GCM_NONCE_BYTES];

            secureRandom.nextBytes(nonce);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");

            SecretKeySpec key = new SecretKeySpec(
                    keyBytes,
                    "AES"
            );

            GCMParameterSpec parameterSpec = new GCMParameterSpec(
                    GCM_TAG_BITS,
                    nonce
            );

            cipher.init(
                    Cipher.ENCRYPT_MODE,
                    key,
                    parameterSpec
            );

            byte[] encrypted = cipher.doFinal(
                    rawToken.getBytes(StandardCharsets.UTF_8)
            );

            byte[] combined = new byte[
                    nonce.length + encrypted.length
                    ];

            System.arraycopy(
                    nonce,
                    0,
                    combined,
                    0,
                    nonce.length
            );

            System.arraycopy(
                    encrypted,
                    0,
                    combined,
                    nonce.length,
                    encrypted.length
            );

            return Base64.getEncoder().encodeToString(combined);

        } catch (Exception ex) {

            throw new IllegalStateException(
                    "Unable to encrypt invitation token.",
                    ex
            );
        }
    }


    // =========================================================
    // AES-256-GCM TOKEN DECRYPTION
    // =========================================================

    private String decryptToken(String encryptedToken) {

        try {

            byte[] keyBytes = getEncryptionKeyBytes();

            byte[] combined = Base64.getDecoder().decode(
                    encryptedToken
            );

            if (combined.length <= GCM_NONCE_BYTES) {
                throw new IllegalStateException(
                        "Stored invitation token is invalid."
                );
            }

            byte[] nonce = new byte[GCM_NONCE_BYTES];

            byte[] encrypted = new byte[
                    combined.length - GCM_NONCE_BYTES
                    ];

            System.arraycopy(
                    combined,
                    0,
                    nonce,
                    0,
                    nonce.length
            );

            System.arraycopy(
                    combined,
                    nonce.length,
                    encrypted,
                    0,
                    encrypted.length
            );

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");

            SecretKeySpec key = new SecretKeySpec(
                    keyBytes,
                    "AES"
            );

            GCMParameterSpec parameterSpec = new GCMParameterSpec(
                    GCM_TAG_BITS,
                    nonce
            );

            cipher.init(
                    Cipher.DECRYPT_MODE,
                    key,
                    parameterSpec
            );

            byte[] decrypted = cipher.doFinal(encrypted);

            return new String(
                    decrypted,
                    StandardCharsets.UTF_8
            );

        } catch (Exception ex) {

            throw new IllegalStateException(
                    "Unable to decrypt invitation token. Check the encryption key.",
                    ex
            );
        }
    }


    // =========================================================
    // LOAD AND VALIDATE AES ENCRYPTION KEY
    // =========================================================

    private byte[] getEncryptionKeyBytes() {

        if (invitationEncryptionKey == null
                || invitationEncryptionKey.isBlank()) {

            throw new IllegalStateException(
                    "Tenant invitation encryption key is not configured."
            );
        }

        try {

            byte[] keyBytes = Base64.getDecoder().decode(
                    invitationEncryptionKey.trim()
            );

            if (keyBytes.length != 32) {
                throw new IllegalStateException(
                        "Tenant invitation encryption key must decode to exactly 32 bytes."
                );
            }

            return keyBytes;

        } catch (IllegalArgumentException ex) {

            throw new IllegalStateException(
                    "Tenant invitation encryption key must be valid Base64.",
                    ex
            );
        }
    }

}
