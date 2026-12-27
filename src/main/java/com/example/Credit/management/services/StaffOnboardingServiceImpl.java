package com.example.Credit.management.services;

import com.example.Credit.management.Model.*;
import com.example.Credit.management.Repository.StaffRepository;
import com.example.Credit.management.Repository.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
public class StaffOnboardingServiceImpl implements StaffOnboardingService {

    private static final Logger logger =
            LoggerFactory.getLogger(StaffOnboardingServiceImpl.class);

    private static final int INVITATION_VALIDITY_HOURS = 24;

    private static final ZoneId NAIROBI_ZONE =
            ZoneId.of("Africa/Nairobi");

    private final UserRepository userRepository;
    private final StaffRepository staffRepository;
    private final PasswordEncoder passwordEncoder;
    private final SendGridEmailService emailService;

    private final SecureRandom secureRandom = new SecureRandom();

    @Value("${app.frontend.base-url:https://creditbank-frontend.onrender.com}")
    private String frontendBaseUrl;

    @Value("${app.frontend.staff-invitation-path:/staff-invitation}")
    private String invitationPath;

    public StaffOnboardingServiceImpl(
            UserRepository userRepository,
            StaffRepository staffRepository,
            PasswordEncoder passwordEncoder,
            SendGridEmailService emailService
    ) {
        this.userRepository = userRepository;
        this.staffRepository = staffRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
    }

    // =====================================================
    // CREATE STAFF AND GENERATE INVITATION
    //
    // Administrator selects the staff role.
    // Account is created as PENDING.
    // Staff member must complete registration.
    // Administrator must subsequently approve the account.
    // =====================================================

    @Override
    @Transactional
    public Map<String, Object> createStaffInvitation(
            StaffInvitationRequest request
    ) {

        if (request == null) {
            throw badRequest("Staff details are required.");
        }

        String name = clean(request.getName());

        String email = clean(request.getEmail())
                .toLowerCase(Locale.ROOT);

        String nationalId = normalizeNationalId(
                request.getNationalId()
        );

        String phone = clean(request.getPhone());

        String department = clean(request.getDepartment());

        Role role = request.getRole();

        // -------------------------------------------------
        // VALIDATE REQUIRED FIELDS
        // -------------------------------------------------

        if (name.isBlank()
                || email.isBlank()
                || nationalId.isBlank()
                || phone.isBlank()
                || department.isBlank()) {

            throw badRequest(
                    "Name, email, national ID, phone and department are required."
            );
        }

        if (name.length() > 150) {
            throw badRequest("Name cannot exceed 150 characters.");
        }

        if (email.length() > 254
                || !email.matches(
                "^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$"
        )) {
            throw badRequest("Enter a valid email address.");
        }

        if (phone.length() > 30) {
            throw badRequest("Phone number cannot exceed 30 characters.");
        }

        if (department.length() > 150) {
            throw badRequest("Department cannot exceed 150 characters.");
        }

        // -------------------------------------------------
        // ONLY PERMITTED STAFF ROLES
        // -------------------------------------------------

        if (!isAllowedStaffRole(role)) {
            throw badRequest(
                    "Select a valid staff role: ADMIN, DATA_MANAGER or TENANT_AGENT."
            );
        }

        // -------------------------------------------------
        // CHECK DUPLICATE RECORDS
        // -------------------------------------------------

        if (userRepository.existsByEmail(email)) {
            throw conflict(
                    "A user with this email already exists."
            );
        }

        if (userRepository.existsByNationalId(nationalId)) {
            throw conflict(
                    "A user with this national ID already exists."
            );
        }

        if (staffRepository.existsByEmailIgnoreCase(email)) {
            throw conflict(
                    "A staff profile with this email already exists."
            );
        }

        // -------------------------------------------------
        // GENERATE SECURE INVITATION TOKEN
        // -------------------------------------------------

        String rawToken = generateToken();

        String tokenHash = hashToken(rawToken);

        LocalDateTime now = nowNairobi();

        LocalDateTime expiry = now.plusHours(
                INVITATION_VALIDITY_HOURS
        );

        // Staff have not selected their password yet.
        // Store a random encoded temporary password.
        String temporaryPassword = generateToken();

        // -------------------------------------------------
        // CREATE USER ACCOUNT
        // -------------------------------------------------

        User user = new User();

        user.setName(name);
        user.setEmail(email);
        user.setNationalId(nationalId);
        user.setPhoneNumber(phone);

        user.setPassword(
                passwordEncoder.encode(temporaryPassword)
        );

        // Preserve the role selected by the administrator.
        user.setRole(role);

        // All invited users must await administrator approval.
        user.setStatus(AccountStatus.PENDING);

        // Registration is incomplete until the invitation is used.
        user.setRegistrationCompleted(false);
        user.setRegistrationCompletedAt(null);

        user.setRegistrationTokenHash(tokenHash);
        user.setRegistrationTokenExpiry(expiry);

        User savedUser = userRepository.save(user);

        // -------------------------------------------------
        // CREATE LINKED STAFF PROFILE
        // -------------------------------------------------

        Staff staff = new Staff();

        staff.setName(name);
        staff.setEmail(email);
        staff.setPhone(phone);
        staff.setDepartment(department);
        staff.setUser(savedUser);

        Staff savedStaff = staffRepository.save(staff);

        // -------------------------------------------------
        // BUILD INVITATION URL
        // -------------------------------------------------

        String invitationUrl = buildInvitationUrl(rawToken);

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("success", true);

        result.put(
                "message",
                "Staff invitation created successfully. The account is awaiting registration and administrator approval."
        );

        result.put("userId", savedUser.getId());
        result.put("staffId", savedStaff.getId());
        result.put("name", savedUser.getName());
        result.put("email", savedUser.getEmail());

        result.put(
                "role",
                savedUser.getRole().name()
        );

        result.put(
                "status",
                savedUser.getStatus().name()
        );

        result.put("registrationCompleted", false);
        result.put("invitationUrl", invitationUrl);
        result.put("expiresAt", expiry);
        result.put("deliveryStatus", "MANUAL_SHARE");

        // -------------------------------------------------
        // OPTIONAL EMAIL DELIVERY
        // -------------------------------------------------

        if (request.isSendEmail()) {

            try {

                logger.info(
                        "Starting staff invitation email delivery for user ID {}.",
                        savedUser.getId()
                );

                emailService.sendStaffInvitationEmail(
                        email,
                        name,
                        invitationUrl
                );

                result.put("deliveryStatus", "EMAIL_SENT");

                result.put(
                        "message",
                        "Staff invitation created and email accepted by the email provider. The account still requires administrator approval."
                );

                logger.info(
                        "Staff invitation email request completed for user ID {} and recipient {}.",
                        savedUser.getId(),
                        email
                );

            } catch (Exception ex) {

                // Never log the raw invitation token or URL.
                logger.error(
                        "Staff invitation email operation failed for user ID {} and recipient {}.",
                        savedUser.getId(),
                        email,
                        ex
                );

                result.put("deliveryStatus", "EMAIL_FAILED");

                result.put(
                        "emailError",
                        "The email could not be submitted successfully. Copy and share the invitation link manually."
                );
            }

        } else {

            logger.info(
                    "Staff invitation created for user ID {}. Email delivery was not requested.",
                    savedUser.getId()
            );
        }

        return result;
    }

    // =====================================================
    // VALIDATE STAFF INVITATION
    //
    // This method only validates the invitation.
    // It never approves or activates the account.
    // =====================================================

    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> validateInvitation(String token) {

        User user = findValidInvitation(token);

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("valid", true);
        result.put("name", user.getName());
        result.put("email", user.getEmail());
        result.put("role", user.getRole().name());
        result.put("status", user.getStatus().name());

        result.put(
                "expiresAt",
                user.getRegistrationTokenExpiry()
        );

        return result;
    }

    // =====================================================
    // COMPLETE STAFF REGISTRATION
    //
    // IMPORTANT:
    // 1. Role remains the role originally assigned by admin.
    // 2. Registration becomes complete.
    // 3. Invitation token is invalidated.
    // 4. Account remains PENDING.
    // 5. Administrator approval is still mandatory.
    // =====================================================

    @Override
    @Transactional
    public Map<String, Object> completeInvitation(
            CompleteInvitationRequest request
    ) {

        if (request == null) {
            throw badRequest("Invitation details are required.");
        }

        String newPassword = request.getNewPassword();

        String confirmPassword = request.getConfirmPassword();

        if (newPassword == null
                || confirmPassword == null
                || newPassword.isBlank()) {

            throw badRequest(
                    "Password and password confirmation are required."
            );
        }

        if (!Objects.equals(newPassword, confirmPassword)) {
            throw badRequest("Passwords do not match.");
        }

        validatePassword(newPassword);

        // Lock the user record while completing registration.
        User user = findValidInvitationForUpdate(
                request.getToken()
        );

        // -------------------------------------------------
        // SET USER-SELECTED PASSWORD
        // -------------------------------------------------

        user.setPassword(
                passwordEncoder.encode(newPassword)
        );

        // -------------------------------------------------
        // MARK REGISTRATION AS COMPLETE
        // -------------------------------------------------

        user.setRegistrationCompleted(true);

        user.setRegistrationCompletedAt(
                nowNairobi()
        );

        // -------------------------------------------------
        // INVALIDATE INVITATION
        // -------------------------------------------------

        user.setRegistrationTokenHash(null);

        user.setRegistrationTokenExpiry(null);

        // -------------------------------------------------
        // ADMIN APPROVAL IS STILL REQUIRED
        // -------------------------------------------------

        user.setStatus(AccountStatus.PENDING);

        // IMPORTANT:
        // Do not change user.getRole().
        // The role assigned during invitation creation
        // must remain unchanged.

        User savedUser = userRepository.save(user);

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("success", true);

        result.put(
                "message",
                "Registration completed successfully. Your account is awaiting administrator approval."
        );

        result.put("userId", savedUser.getId());

        result.put(
                "registrationCompleted",
                Boolean.TRUE.equals(
                        savedUser.getRegistrationCompleted()
                )
        );

        result.put(
                "registrationCompletedAt",
                savedUser.getRegistrationCompletedAt()
        );

        result.put(
                "role",
                savedUser.getRole().name()
        );

        result.put(
                "status",
                savedUser.getStatus().name()
        );

        return result;
    }

    // =====================================================
    // FIND AND VALIDATE INVITATION
    // READ-ONLY VALIDATION
    // =====================================================

    private User findValidInvitation(String rawToken) {

        String tokenHash = validateAndHashToken(rawToken);

        User user = userRepository
                .findByRegistrationTokenHash(tokenHash)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invitation is invalid or has already been used."
                ));

        validateInvitationUser(user);

        return user;
    }

    // =====================================================
    // FIND INVITATION FOR UPDATE
    // PREVENT CONCURRENT TOKEN REUSE
    // =====================================================

    private User findValidInvitationForUpdate(String rawToken) {

        String tokenHash = validateAndHashToken(rawToken);

        User user = userRepository
                .findByRegistrationTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invitation is invalid or has already been used."
                ));

        validateInvitationUser(user);

        return user;
    }

    // =====================================================
    // CENTRAL INVITATION VALIDATION
    // =====================================================

    private void validateInvitationUser(User user) {

        if (user == null) {
            throw badRequest("Invitation is invalid.");
        }

        if (user.getRegistrationTokenExpiry() == null
                || !user.getRegistrationTokenExpiry().isAfter(
                nowNairobi()
        )) {

            throw badRequest(
                    "This invitation has expired. Please request a new invitation from the administrator."
            );
        }

        if (Boolean.TRUE.equals(
                user.getRegistrationCompleted()
        )) {

            throw badRequest(
                    "Registration has already been completed."
            );
        }

        if (!isAllowedStaffRole(user.getRole())) {

            throw badRequest(
                    "This invitation is not valid for staff registration."
            );
        }

        if (user.getStatus() != AccountStatus.PENDING) {

            throw badRequest(
                    "This staff invitation is no longer active."
            );
        }
    }

    // =====================================================
    // SECURE TOKEN GENERATION
    // =====================================================

    private String generateToken() {

        byte[] bytes = new byte[32];

        secureRandom.nextBytes(bytes);

        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(bytes);
    }

    // =====================================================
    // TOKEN VALIDATION AND HASHING
    // =====================================================

    private String validateAndHashToken(String rawToken) {

        if (rawToken == null || rawToken.isBlank()) {
            throw badRequest("Invitation token is required.");
        }

        String token = rawToken.trim();

        if (token.length() > 200) {
            throw badRequest("Invitation token is invalid.");
        }

        return hashToken(token);
    }

    private String hashToken(String token) {

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    token.getBytes(StandardCharsets.UTF_8)
            );

            return Base64.getEncoder()
                    .encodeToString(hash);

        } catch (Exception ex) {

            throw new IllegalStateException(
                    "Unable to process invitation token.",
                    ex
            );
        }
    }

    // =====================================================
    // BUILD STAFF INVITATION URL
    // =====================================================

    private String buildInvitationUrl(String token) {

        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException(
                    "Invitation token cannot be empty."
            );
        }

        if (frontendBaseUrl == null
                || frontendBaseUrl.isBlank()) {

            throw new IllegalStateException(
                    "Frontend base URL is not configured."
            );
        }

        if (invitationPath == null
                || invitationPath.isBlank()) {

            throw new IllegalStateException(
                    "Staff invitation path is not configured."
            );
        }

        String baseUrl = frontendBaseUrl.trim()
                .replaceAll("/+$", "");

        String path = invitationPath.trim();

        if (!path.startsWith("/")) {
            path = "/" + path;
        }

        if (path.contains("?") || path.contains("#")) {
            throw new IllegalStateException(
                    "Staff invitation path must not contain query parameters or fragments."
            );
        }

        String encodedToken = URLEncoder.encode(
                token,
                StandardCharsets.UTF_8
        );

        return baseUrl + path + "?token=" + encodedToken;
    }

    // =====================================================
    // GET ALL STAFF
    // =====================================================

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getAllStaff() {

        List<Staff> staffList = staffRepository.findAll();

        return staffList.stream()
                .map(this::toStaffResponse)
                .toList();
    }

    private Map<String, Object> toStaffResponse(Staff staff) {

        User user = staff.getUser();

        Map<String, Object> item = new LinkedHashMap<>();

        item.put("staffId", staff.getId());
        item.put("name", staff.getName());
        item.put("email", staff.getEmail());
        item.put("phone", staff.getPhone());
        item.put("department", staff.getDepartment());

        if (user == null) {

            item.put("userId", null);
            item.put("role", null);
            item.put("status", null);
            item.put("registrationCompleted", false);
            item.put("invitationPending", false);
            item.put("registrationCompletedAt", null);
            item.put("invitationExpiresAt", null);

            return item;
        }

        item.put("userId", user.getId());

        item.put(
                "role",
                user.getRole() != null
                        ? user.getRole().name()
                        : null
        );

        item.put(
                "status",
                user.getStatus() != null
                        ? user.getStatus().name()
                        : null
        );

        boolean registrationCompleted =
                Boolean.TRUE.equals(
                        user.getRegistrationCompleted()
                );

        boolean invitationPending =
                user.getRegistrationTokenHash() != null
                        && !user.getRegistrationTokenHash().isBlank()
                        && user.getRegistrationTokenExpiry() != null
                        && user.getRegistrationTokenExpiry().isAfter(
                        nowNairobi()
                )
                        && !registrationCompleted
                        && user.getStatus() == AccountStatus.PENDING;

        item.put(
                "registrationCompleted",
                registrationCompleted
        );

        item.put(
                "invitationPending",
                invitationPending
        );

        item.put(
                "registrationCompletedAt",
                user.getRegistrationCompletedAt()
        );

        item.put(
                "invitationExpiresAt",
                user.getRegistrationTokenExpiry()
        );

        return item;
    }

    // =====================================================
    // REGENERATE STAFF INVITATION
    //
    // Only an invited user who has not completed registration
    // and remains PENDING can receive a replacement invitation.
    // =====================================================

    @Override
    @Transactional
    public Map<String, Object> regenerateStaffInvitation(
            Long userId,
            boolean sendEmail
    ) {

        if (userId == null) {
            throw badRequest("User ID is required.");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Staff user was not found."
                ));

        if (!isAllowedStaffRole(user.getRole())) {
            throw badRequest(
                    "This user is not an eligible staff member."
            );
        }

        if (Boolean.TRUE.equals(
                user.getRegistrationCompleted()
        )) {

            throw badRequest(
                    "Registration is already completed. No invitation is required."
            );
        }

        if (user.getStatus() != AccountStatus.PENDING) {
            throw badRequest(
                    "Only pending staff accounts can receive invitations."
            );
        }

        // Ensure the staff business profile exists.
        Staff staff = staffRepository.findByUser_Id(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Linked staff profile was not found."
                ));

        // Generate a new token.
        // The previous token becomes invalid.
        String rawToken = generateToken();

        String tokenHash = hashToken(rawToken);

        LocalDateTime expiry = nowNairobi()
                .plusHours(INVITATION_VALIDITY_HOURS);

        user.setRegistrationTokenHash(tokenHash);

        user.setRegistrationTokenExpiry(expiry);

        userRepository.save(user);

        String invitationUrl = buildInvitationUrl(rawToken);

        Map<String, Object> result = new LinkedHashMap<>();

        result.put("success", true);

        result.put(
                "message",
                "Staff invitation regenerated successfully."
        );

        result.put("userId", user.getId());
        result.put("staffId", staff.getId());
        result.put("name", user.getName());
        result.put("email", user.getEmail());

        result.put(
                "role",
                user.getRole().name()
        );

        result.put(
                "status",
                user.getStatus().name()
        );

        result.put("registrationCompleted", false);
        result.put("invitationUrl", invitationUrl);
        result.put("expiresAt", expiry);
        result.put("deliveryStatus", "MANUAL_SHARE");

        // -------------------------------------------------
        // OPTIONAL EMAIL DELIVERY
        // -------------------------------------------------

        if (sendEmail) {

            try {

                logger.info(
                        "Starting regenerated staff invitation email delivery for user ID {}.",
                        user.getId()
                );

                emailService.sendStaffInvitationEmail(
                        user.getEmail(),
                        user.getName(),
                        invitationUrl
                );

                result.put("deliveryStatus", "EMAIL_SENT");

                result.put(
                        "message",
                        "Invitation regenerated and email accepted by the email provider. Administrator approval is still required after registration."
                );

                logger.info(
                        "Regenerated staff invitation email request completed for user ID {} and recipient {}.",
                        user.getId(),
                        user.getEmail()
                );

            } catch (Exception ex) {

                logger.error(
                        "Regenerated staff invitation email operation failed for user ID {} and recipient {}.",
                        user.getId(),
                        user.getEmail(),
                        ex
                );

                result.put("deliveryStatus", "EMAIL_FAILED");

                result.put(
                        "emailError",
                        "The email could not be submitted successfully. Copy and share the new invitation link manually."
                );
            }

        } else {

            logger.info(
                    "Invitation regenerated for user ID {}. Email delivery was not requested.",
                    user.getId()
            );
        }

        return result;
    }

    // =====================================================
    // ALLOWED STAFF ROLES
    // =====================================================

    private boolean isAllowedStaffRole(Role role) {

        return role == Role.ADMIN
                || role == Role.DATA_MANAGER
                || role == Role.TENANT_AGENT;
    }

    // =====================================================
    // PASSWORD VALIDATION
    // =====================================================

    private void validatePassword(String password) {

        if (password == null
                || password.length() < 8
                || !password.matches(
                "^(?=.*[A-Za-z])(?=.*\\d).+$"
        )) {

            throw badRequest(
                    "Password must contain at least 8 characters, including letters and numbers."
            );
        }
    }

    // =====================================================
    // NATIONAL ID NORMALIZATION
    // =====================================================

    private String normalizeNationalId(String nationalId) {

        String normalized = clean(nationalId)
                .replaceAll("[^0-9]", "");

        if (!normalized.matches("\\d{8,9}")) {
            throw badRequest(
                    "National ID must contain 8 or 9 digits."
            );
        }

        return normalized;
    }

    // =====================================================
    // INPUT CLEANING
    // =====================================================

    private String clean(String value) {

        return value == null
                ? ""
                : value.trim();
    }

    // =====================================================
    // NAIROBI TIME
    // =====================================================

    private LocalDateTime nowNairobi() {

        return LocalDateTime.now(NAIROBI_ZONE);
    }

    // =====================================================
    // HTTP EXCEPTION HELPERS
    // =====================================================

    private ResponseStatusException badRequest(String message) {

        return new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                message
        );
    }

    private ResponseStatusException conflict(String message) {

        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                message
        );
    }
}