
package com.example.Credit.management.services;

import com.example.Credit.management.Model.*;
import com.example.Credit.management.Repository.AccountRepository;
import com.example.Credit.management.Repository.StaffRepository;
import com.example.Credit.management.Repository.UserRepository;
import com.example.Credit.management.SecConfig.AuthResponse;
import com.example.Credit.management.SecConfig.JwtUtil;
import com.twilio.Twilio;
import com.twilio.rest.api.v2010.account.Message;
import com.twilio.type.PhoneNumber;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final AccountRepository accountRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final StaffRepository staffRepository;

    @Autowired(required = false)
    private SendGridEmailService sendGridEmailService;

    // =========================================================
    // TWILIO CONFIGURATION
    // =========================================================

    @Value("${twilio.account.sid:}")
    private String twilioAccountSid;

    @Value("${twilio.auth.token:}")
    private String twilioAuthToken;

    @Value("${twilio.phone.number:}")
    private String twilioPhoneNumber;

    // =========================================================
    // OTP STORAGE
    // =========================================================

    private static final Map<String, OtpData> otpStore =
            new ConcurrentHashMap<>();

    private static final SecureRandom SECURE_RANDOM =
            new SecureRandom();

    private static class OtpData {

        private final String otp;
        private final LocalDateTime expiryTime;

        private OtpData(String otp, LocalDateTime expiryTime) {
            this.otp = otp;
            this.expiryTime = expiryTime;
        }
    }

    // =========================================================
    // PUBLIC APPLICANT REGISTRATION
    // =========================================================

    @Transactional
    public Map<String, Object> register(RegisterRequest request) {

        if (request == null) {
            throw new IllegalArgumentException(
                    "Registration details are required."
            );
        }

        String name = request.getName() == null
                ? ""
                : request.getName().trim();

        String email = normalizeEmail(request.getEmail());

        String nationalId = request.getNationalId() == null
                ? ""
                : request.getNationalId().trim();

        String phoneNumber = request.getPhoneNumber() == null
                ? ""
                : request.getPhoneNumber().trim();

        String password = request.getPassword();

        if (name.isBlank() || name.length() > 150) {
            throw new IllegalArgumentException(
                    "A valid full name is required."
            );
        }

        if (!email.matches(
                "^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$"
        )) {
            throw new IllegalArgumentException(
                    "A valid email address is required."
            );
        }

        if (!nationalId.matches("^\\d{8,9}$")) {
            throw new IllegalArgumentException(
                    "National ID must contain 8 or 9 digits."
            );
        }

        if (phoneNumber.isBlank()) {
            throw new IllegalArgumentException(
                    "Phone number is required."
            );
        }

        validatePassword(password);

        if (userRepository.existsByEmail(email)) {
            throw new IllegalArgumentException(
                    "An account with this email address already exists."
            );
        }

        if (userRepository.existsByNationalId(nationalId)) {
            throw new IllegalArgumentException(
                    "A profile with this National ID already exists."
            );
        }

        LocalDateTime completedAt = LocalDateTime.now();

        User user = User.builder()
                .name(name)
                .email(email)
                .phoneNumber(phoneNumber)
                .nationalId(nationalId)
                .password(passwordEncoder.encode(password))
                .role(Role.APPLICANT)
                .status(AccountStatus.PENDING)
                .registrationCompleted(true)
                .registrationCompletedAt(completedAt)
                .build();

        User savedUser = userRepository.save(user);

        Map<String, Object> response = new HashMap<>();

        response.put("success", true);
        response.put(
                "message",
                "Registration successful. Your account is awaiting administrator approval."
        );
        response.put("userId", savedUser.getId());
        response.put("name", savedUser.getName());
        response.put("email", savedUser.getEmail());
        response.put("role", savedUser.getRole().name());
        response.put("status", savedUser.getStatus().name());
        response.put("registrationCompleted", true);

        return response;
    }

    // =========================================================
    // CURRENT USER PROFILE
    // =========================================================

    public Map<String, Object> getCurrentUser(String email) {

        User user = userRepository.findByEmail(
                normalizeEmail(email)
        ).orElseThrow(() ->
                new RuntimeException("User not found.")
        );

        Account account = user.getNationalId() == null
                ? null
                : accountRepository.findByNationalId(
                user.getNationalId()
        ).orElse(null);

        Map<String, Object> response = new HashMap<>();

        response.put("name", user.getName());
        response.put("email", user.getEmail());
        response.put(
                "role",
                user.getRole() == null ? null : user.getRole().name()
        );
        response.put("nationalId", user.getNationalId());

        response.put(
                "phoneNumber",
                account != null && account.getPhoneNumber() != null
                        ? account.getPhoneNumber()
                        : user.getPhoneNumber()
        );

        response.put(
                "accountNumber",
                account != null ? account.getAccountNumber() : null
        );

        response.put(
                "branch",
                account != null && account.getBranch() != null
                        ? account.getBranch()
                        : "Head Office"
        );

        String imageUrl = user.getUserImageUrl();

        if (imageUrl == null || imageUrl.isBlank()) {
            imageUrl = account != null
                    ? account.getImageUrl()
                    : null;
        }

        if (imageUrl == null || imageUrl.isBlank()) {
            imageUrl = "assets/default-admin.png";
        }

        response.put("userImageUrl", imageUrl);

        return response;
    }

    // =========================================================
    // PASSWORD LOGIN
    // =========================================================

    public AuthResponse loginAndReturnSession(LoginRequest request) {

        if (request == null
                || request.getEmail() == null
                || request.getEmail().isBlank()
                || request.getPassword() == null) {

            throw new RuntimeException("Invalid credentials.");
        }

        String email = normalizeEmail(request.getEmail());

        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new RuntimeException("Invalid credentials.")
                );

        if (user.getPassword() == null
                || !passwordEncoder.matches(
                request.getPassword(),
                user.getPassword()
        )) {

            throw new RuntimeException("Invalid credentials.");
        }

        ensureLoginAllowed(user);

        return createAuthResponse(user, "Login successful.");
    }

    // =========================================================
    // OTP DELIVERY
    // =========================================================

    private void sendOtpToUser(User user) {

        ensureLoginAllowed(user);

        String otp = generateOtp();

        OtpData otpData = new OtpData(
                otp,
                LocalDateTime.now().plusMinutes(5)
        );

        String emailKey = normalizeEmail(user.getEmail());

        otpStore.put(emailKey, otpData);

        if (user.getPhoneNumber() != null
                && !user.getPhoneNumber().isBlank()) {

            String normalizedPhone = normalizePhone(
                    user.getPhoneNumber()
            );

            otpStore.put(normalizedPhone, otpData);

            if (twilioAccountSid != null
                    && !twilioAccountSid.isBlank()
                    && twilioAuthToken != null
                    && !twilioAuthToken.isBlank()
                    && twilioPhoneNumber != null
                    && !twilioPhoneNumber.isBlank()) {

                try {
                    Twilio.init(
                            twilioAccountSid,
                            twilioAuthToken
                    );

                    Message.creator(
                            new PhoneNumber(normalizedPhone),
                            new PhoneNumber(twilioPhoneNumber),
                            "Your CrediCore verification code is: "
                                    + otp
                                    + ". Valid for 5 minutes."
                    ).create();

                } catch (Exception e) {
                    System.err.println(
                            "Twilio SMS delivery failed: "
                                    + e.getMessage()
                    );
                }
            }
        }

        try {
            if (sendGridEmailService != null) {
                sendGridEmailService.sendOtpEmail(
                        user.getEmail(),
                        otp
                );
            }
        } catch (Exception e) {
            System.err.println(
                    "OTP email delivery failed: " + e.getMessage()
            );
        }
    }

    // =========================================================
    // SEND OTP TO EMAIL AND PHONE
    // =========================================================

    public Map<String, Object> sendOtpToBoth(String email) {

        User user = userRepository.findByEmail(
                normalizeEmail(email)
        ).orElseThrow(() ->
                new RuntimeException("User not found.")
        );

        sendOtpToUser(user);

        Map<String, Object> response = new HashMap<>();

        response.put(
                "message",
                "OTP generated. Delivery depends on configured channels."
        );
        response.put("email", user.getEmail());
        response.put("phoneNumber", user.getPhoneNumber());

        return response;
    }

    // =========================================================
    // VERIFY OTP
    // =========================================================

    public boolean verifyOtp(String identifier, String otp) {

        if (identifier == null
                || identifier.isBlank()
                || otp == null
                || otp.isBlank()) {
            return false;
        }

        String value = identifier.trim();

        List<String> possibleKeys = new ArrayList<>();

        if (value.contains("@")) {
            possibleKeys.add(normalizeEmail(value));
        } else {
            possibleKeys.add(normalizePhone(value));
            possibleKeys.add(value);
        }

        for (String key : possibleKeys) {

            OtpData otpData = otpStore.get(key);

            if (otpData == null) {
                continue;
            }

            if (otpData.expiryTime.isBefore(LocalDateTime.now())) {
                removeOtp(otpData);
                return false;
            }

            if (otpData.otp.equals(otp.trim())) {
                removeOtp(otpData);
                return true;
            }
        }

        return false;
    }

    private void removeOtp(OtpData otpData) {
        otpStore.entrySet().removeIf(
                entry -> entry.getValue() == otpData
        );
    }

    // =========================================================
    // VERIFY OTP AND RETURN SESSION
    // =========================================================

    public AuthResponse verifyOtpAndReturnSession(
            String email,
            String otp
    ) {

        String normalizedEmail = normalizeEmail(email);

        User user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() ->
                        new RuntimeException("User not found.")
                );

        ensureLoginAllowed(user);

        if (!verifyOtp(normalizedEmail, otp)) {
            throw new RuntimeException("Invalid or expired OTP.");
        }

        return createAuthResponse(
                user,
                "OTP verified successfully."
        );
    }

    private void ensureLoginAllowed(User user) {

        if (user.getStatus() == AccountStatus.SUSPENDED) {
            throw new AccountNotApprovedException(
                    "Your account has been suspended. Please contact the administrator or confirm your subscription payment."
            );
        }

        if (user.getRole() == null) {
            throw new AccountNotApprovedException(
                    "Account role has not been configured. Contact the administrator."
            );
        }

        boolean registrationIncomplete =
                !Boolean.TRUE.equals(user.getRegistrationCompleted());

        boolean hasInvitationToken =
                user.getRegistrationTokenHash() != null
                        && !user.getRegistrationTokenHash().isBlank();

        /*
         * Only block incomplete accounts that actually have
         * an outstanding staff invitation.
         *
         * This preserves the invitation security workflow without
         * locking out older approved accounts.
         */
        if (registrationIncomplete && hasInvitationToken) {
            throw new AccountNotApprovedException(
                    "Registration is incomplete. Please open your staff invitation link and complete registration."
            );
        }

        if (user.getStatus() != AccountStatus.APPROVED) {

            if (user.getRole() == Role.APPLICANT) {
                throw new AccountNotApprovedException(
                        "Your CrediCore application is awaiting administrator approval. For assistance, contact CrediCore support on 0722612266."
                );
            }

            throw new AccountNotApprovedException(
                    "Your staff account is awaiting administrator approval. Please contact the administrator."
            );
        }
    }

    // =========================================================
    // AUTHENTICATION RESPONSE
    // =========================================================

    private AuthResponse createAuthResponse(
            User user,
            String message
    ) {

        String token = jwtUtil.generateToken(
                user.getEmail(),
                user.getRole().name(),
                user.getName()
        );

        return AuthResponse.builder()
                .token(token)
                .name(user.getName())
                .email(user.getEmail())
                .role(user.getRole().name())
                .nationalId(user.getNationalId())
                .phoneNumber(user.getPhoneNumber())
                .userImageUrl(user.getUserImageUrl())
                .build();
    }

    // =========================================================
    // UPDATE USER PROFILE
    // =========================================================

    public Map<String, Object> updateUserDetails(
            String authenticatedEmail,
            Map<String, String> request
    ) {

        User existingUser = userRepository.findByEmail(
                normalizeEmail(authenticatedEmail)
        ).orElseThrow(() ->
                new RuntimeException("User not found.")
        );

        if (request == null) {
            throw new IllegalArgumentException(
                    "Profile details are required."
            );
        }

        String name = request.get("name");
        String phoneNumber = request.get("phoneNumber");

        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Name is required.");
        }

        if (name.trim().length() > 150) {
            throw new IllegalArgumentException("Name is too long.");
        }

        if (phoneNumber != null && phoneNumber.trim().length() > 30) {
            throw new IllegalArgumentException(
                    "Phone number is too long."
            );
        }

        existingUser.setName(name.trim());

        existingUser.setPhoneNumber(
                phoneNumber == null || phoneNumber.isBlank()
                        ? null
                        : phoneNumber.trim()
        );

        userRepository.save(existingUser);

        return getCurrentUser(existingUser.getEmail());
    }

    // =========================================================
    // CHANGE PASSWORD
    // =========================================================

    public void changePassword(
            String authenticatedEmail,
            String currentPassword,
            String newPassword
    ) {

        User user = userRepository.findByEmail(
                normalizeEmail(authenticatedEmail)
        ).orElseThrow(() ->
                new RuntimeException("User not found.")
        );

        if (currentPassword == null || currentPassword.isBlank()) {
            throw new IllegalArgumentException(
                    "Current password is required."
            );
        }

        validatePassword(newPassword);

        if (user.getPassword() == null
                || !passwordEncoder.matches(
                currentPassword,
                user.getPassword()
        )) {

            throw new IllegalArgumentException(
                    "Current password is incorrect."
            );
        }

        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            throw new IllegalArgumentException(
                    "New password must be different from the current password."
            );
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
    }

    // =========================================================
    // PASSWORD VALIDATION
    // =========================================================

    private void validatePassword(String password) {

        if (password == null
                || password.length() < 8
                || !password.matches(
                "^(?=.*[A-Za-z])(?=.*\\d).+$"
        )) {

            throw new IllegalArgumentException(
                    "Password must contain at least 8 characters, including letters and numbers."
            );
        }
    }

    // =========================================================
    // OTP GENERATION
    // =========================================================

    private String generateOtp() {
        return String.format(
                "%06d",
                SECURE_RANDOM.nextInt(1_000_000)
        );
    }

    // =========================================================
    // EMAIL NORMALIZATION
    // =========================================================

    private String normalizeEmail(String email) {

        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email is required.");
        }

        return email.trim().toLowerCase(Locale.ROOT);
    }

    // =========================================================
    // KENYAN PHONE NORMALIZATION
    // =========================================================

    private String normalizePhone(String phoneNumber) {

        if (phoneNumber == null || phoneNumber.isBlank()) {
            return "";
        }

        String phone = phoneNumber.trim().replaceAll("\\s+", "");

        if (phone.startsWith("+")) {
            return phone;
        }

        if (phone.startsWith("0")) {
            return "+254" + phone.substring(1);
        }

        if (phone.startsWith("254")) {
            return "+" + phone;
        }

        return phone;
    }

    // =========================================================
    // UNAPPROVED ACCOUNT EXCEPTION
    // =========================================================

    public static class AccountNotApprovedException
            extends RuntimeException {

        public AccountNotApprovedException(String message) {
            super(message);
        }
    }

    @Transactional(readOnly = true)
    public void verifyNationalId(String email, String nationalId) {

        String normalizedEmail = normalizeEmail(email);

        if (nationalId == null || nationalId.isBlank()) {
            throw new IllegalArgumentException(
                    "Please enter your National ID."
            );
        }

        // Normalize the supplied National ID.
        String normalizedNationalId = nationalId.trim().replaceAll("\\D", "");

        if (!normalizedNationalId.matches("\\d{8,9}")) {
            throw new IllegalArgumentException(
                    "Please enter a valid 8 or 9 digit National ID."
            );
        }

        // First identify the user using their registered email.
        User user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException(
                        "The email address and National ID do not match our records. Please check your details and try again."
                ));

        boolean nationalIdMatches = false;

        // Check 1: National ID stored directly on the User record.
        if (user.getNationalId() != null) {

            String userNationalId = user.getNationalId()
                    .trim()
                    .replaceAll("\\D", "");

            nationalIdMatches = userNationalId.equals(normalizedNationalId);
        }

        // Check 2: National ID stored on the Account belonging to this User.
        if (!nationalIdMatches) {

            Account account = accountRepository
                    .findByNationalId(normalizedNationalId)
                    .orElse(null);

            if (account != null
                    && account.getUser() != null
                    && account.getUser().getId() != null
                    && account.getUser().getId().equals(user.getId())) {

                String accountNationalId = account.getNationalId()
                        .trim()
                        .replaceAll("\\D", "");

                nationalIdMatches = accountNationalId.equals(normalizedNationalId);
            }
        }

        if (!nationalIdMatches) {
            throw new IllegalArgumentException(
                    "The email address and National ID do not match our records. Please check your details and try again."
            );
        }

        // Do not allow password recovery for records without a usable password.
        if (user.getPassword() == null || user.getPassword().isBlank()) {
            throw new IllegalArgumentException(
                    "Password recovery is currently unavailable for this account. Please contact CrediCore support on 0722612266."
            );
        }
    }

    @Transactional
    public void resetPasswordUsingNationalId(
            String email,
            String nationalId,
            String newPassword
    ) {

        String normalizedEmail = normalizeEmail(email);

        validatePassword(newPassword);

        // Verify the registered email and National ID together.
        verifyNationalId(normalizedEmail, nationalId);

        User user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException(
                        "The supplied details could not be verified."
                ));

        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            throw new IllegalArgumentException(
                    "Your new password must be different from your current password."
            );
        }

        user.setPassword(passwordEncoder.encode(newPassword));

        userRepository.save(user);
    }

    // =========================================================
    // SUSPEND USER
    // =========================================================

    @Transactional
    public Map<String, Object> suspendUser(Long userId) {

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new RuntimeException("User not found.")
                );

        if (user.getStatus() == AccountStatus.SUSPENDED) {
            throw new IllegalArgumentException(
                    "This account is already suspended."
            );
        }

        if (user.getStatus() != AccountStatus.APPROVED) {
            throw new IllegalArgumentException(
                    "Only approved accounts can be suspended."
            );
        }

        user.setStatus(AccountStatus.SUSPENDED);
        userRepository.save(user);

        return Map.of(
                "success", true,
                "message", "User account suspended successfully.",
                "userId", user.getId(),
                "status", user.getStatus().name()
        );
    }

    // =========================================================
    // REACTIVATE USER
    // =========================================================

    @Transactional
    public Map<String, Object> reactivateUser(Long userId) {

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new RuntimeException("User not found.")
                );

        if (user.getStatus() == AccountStatus.APPROVED) {
            throw new IllegalArgumentException(
                    "This account is already active."
            );
        }

        if (user.getStatus() != AccountStatus.SUSPENDED) {
            throw new IllegalArgumentException(
                    "Only suspended accounts can be reactivated."
            );
        }

        if (!Boolean.TRUE.equals(user.getRegistrationCompleted())) {
            throw new IllegalArgumentException(
                    "Registration must be completed before reactivation."
            );
        }

        user.setStatus(AccountStatus.APPROVED);
        userRepository.save(user);

        return Map.of(
                "success", true,
                "message", "User account reactivated successfully.",
                "userId", user.getId(),
                "status", user.getStatus().name()
        );
    }

    // =========================================================
    // PERMANENTLY DELETE USER
    // =========================================================

    @Transactional
    public void permanentlyDeleteUser(Long userId) {

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new RuntimeException("User not found.")
                );

        staffRepository.findByUser_Id(userId)
                .ifPresent(staffRepository::delete);

        userRepository.delete(user);
        userRepository.flush();
    }
}
