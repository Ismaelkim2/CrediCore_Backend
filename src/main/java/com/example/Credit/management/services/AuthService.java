package com.example.Credit.management.services;
import com.example.Credit.management.DTO.AdminUserResponse;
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
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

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
// PUBLIC TENANT AGENT REGISTRATION
// All public registrations become TENANT_AGENT.
// Accounts remain PENDING until administrator approval.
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

        LocalDateTime completedAt = LocalDateTime.now(
                ZoneId.of("Africa/Nairobi")
        );

        User user = User.builder()
                .name(name)
                .email(email)
                .phoneNumber(phoneNumber)
                .nationalId(nationalId)
                .password(passwordEncoder.encode(password))

                // PUBLIC REGISTRATION ROLE
                .role(Role.TENANT_AGENT)

                // ADMINISTRATOR MUST APPROVE FIRST
                .status(AccountStatus.PENDING)

                .registrationCompleted(true)
                .registrationCompletedAt(completedAt)
                .build();

        User savedUser = userRepository.save(user);

        Map<String, Object> response = new HashMap<>();

        response.put("success", true);

        response.put(
                "message",
                "Registration successful. Your Tenant Agent account is awaiting administrator approval."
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
                user.getRole() == null
                        ? null
                        : user.getRole().name()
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
                account != null
                        ? account.getAccountNumber()
                        : null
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

        final String invalidCredentialsMessage =
                "We can't recognise your login credentials. Please check your email and password, then try again. If you continue experiencing difficulties, please contact the administrator for technical support.";

        // Validate submitted credentials.
        if (request == null
                || request.getEmail() == null
                || request.getEmail().isBlank()
                || request.getPassword() == null
                || request.getPassword().isBlank()) {

            throw new BadCredentialsException(
                    invalidCredentialsMessage
            );
        }

        // Normalize email before searching.
        String email = normalizeEmail(request.getEmail());

        // Find user without exposing whether the email exists.
        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new BadCredentialsException(
                                invalidCredentialsMessage
                        )
                );

        // Verify password.
        if (user.getPassword() == null
                || !passwordEncoder.matches(
                request.getPassword(),
                user.getPassword()
        )) {

            throw new BadCredentialsException(
                    invalidCredentialsMessage
            );
        }

        // Preserve existing approval, suspension and registration checks.
        ensureLoginAllowed(user);

        // Create session only after successful authentication
        // and account approval.
        return createAuthResponse(
                user,
                "Login successful."
        );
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

// =========================================================
// CHECK WHETHER LOGIN IS ALLOWED
// ALL USERS MUST BE APPROVED BEFORE ACCESS
// =========================================================

    private void ensureLoginAllowed(User user) {

        if (user == null) {
            throw new AccountNotApprovedException(
                    "User account could not be found."
            );
        }

        // 1. Block suspended accounts.
        if (user.getStatus() == AccountStatus.SUSPENDED) {
            throw new AccountNotApprovedException(
                    "Your account has been suspended. Please contact the administrator."
            );
        }

        // 2. Every account must have a configured role.
        if (user.getRole() == null) {
            throw new AccountNotApprovedException(
                    "Your account role has not been configured. Please contact the administrator."
            );
        }

        // 3. Only approved accounts can access CrediCore.
        if (user.getStatus() != AccountStatus.APPROVED) {

            // Registration must be completed before approval.
            if (!Boolean.TRUE.equals(user.getRegistrationCompleted())) {

                throw new AccountNotApprovedException(
                        "Your registration is incomplete. Please complete your registration before attempting to log in."
                );
            }

            // Registration is complete, but approval is pending.
            if (user.getStatus() == AccountStatus.PENDING) {

                if (user.getRole() == Role.TENANT_AGENT) {
                    throw new AccountNotApprovedException(
                            "Your Tenant Agent account is awaiting administrator approval. You will be able to log in once your account has been approved."
                    );
                }

                if (user.getRole() == Role.ADMIN
                        || user.getRole() == Role.DATA_MANAGER) {

                    throw new AccountNotApprovedException(
                            "Your staff account is awaiting administrator approval. You will be able to log in once your account has been approved."
                    );
                }

                throw new AccountNotApprovedException(
                        "Your account is awaiting administrator approval."
                );
            }

            // Handle any unexpected account status.
            throw new AccountNotApprovedException(
                    "Your account is not active. Please contact the administrator."
            );
        }

        /*
         * IMPORTANT:
         * An APPROVED account has already passed the administrator
         * approval workflow. Older approved accounts may have a
         * stale registrationCompleted value from previous versions.
         *
         * Do not lock these users out because of that legacy flag.
         */
    }

// =========================================================
// AUTHENTICATION RESPONSE + LAST LOGIN TRACKING
// =========================================================

    private AuthResponse createAuthResponse(
            User user,
            String message
    ) {

        // Record the successful login timestamp.
        user.setLastLoginAt(
                LocalDateTime.now(ZoneId.of("Africa/Nairobi"))
        );

        userRepository.save(user);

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
    // CHANGE PASSWORD - AUTHENTICATED USERS ONLY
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

        if (passwordEncoder.matches(
                newPassword,
                user.getPassword()
        )) {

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
            throw new IllegalArgumentException(
                    "Email is required."
            );
        }

        return email.trim().toLowerCase(Locale.ROOT);
    }

    // =========================================================
    // NATIONAL ID NORMALIZATION
    // =========================================================

    private String normalizeNationalId(String nationalId) {

        if (nationalId == null || nationalId.isBlank()) {
            throw new IllegalArgumentException(
                    "National ID is required."
            );
        }

        String normalized = nationalId
                .trim()
                .replaceAll("[^0-9]", "");

        if (!normalized.matches("\\d{8,9}")) {
            throw new IllegalArgumentException(
                    "Please enter a valid 8 or 9 digit National ID."
            );
        }

        return normalized;
    }

    // =========================================================
    // KENYAN PHONE NORMALIZATION
    // =========================================================

    private String normalizePhone(String phoneNumber) {

        if (phoneNumber == null || phoneNumber.isBlank()) {
            return "";
        }

        String phone = phoneNumber
                .trim()
                .replaceAll("\\s+", "");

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

    // =========================================================
    // FIND USER USING EMAIL + NATIONAL ID
    //
    // Supports:
    // 1. Email and National ID stored on User.
    // 2. User email and National ID stored on linked Account.
    // 3. Email and National ID stored together on Account.
    //
    // The Account must belong to the same User whose password
    // will be changed.
    // =========================================================

    private User findUserByEmailAndNationalId(
            String email,
            String nationalId
    ) {

        String normalizedEmail = normalizeEmail(email);

        String normalizedNationalId =
                normalizeNationalId(nationalId);

        /*
         * CASE 1:
         * Find User directly by email.
         */
        User user = userRepository.findByEmail(normalizedEmail)
                .orElse(null);

        if (user != null) {

            /*
             * First check the National ID stored on User.
             */
            String userNationalId = user.getNationalId() == null
                    ? ""
                    : user.getNationalId()
                    .trim()
                    .replaceAll("[^0-9]", "");

            if (userNationalId.equals(normalizedNationalId)) {
                return validateRecoveryUser(user);
            }

            /*
             * If User National ID does not match, check whether
             * an Account with the supplied National ID belongs
             * to this exact User.
             */
            Account account = accountRepository
                    .findByNationalId(normalizedNationalId)
                    .orElse(null);

            if (account != null
                    && account.getUser() != null
                    && Objects.equals(
                    account.getUser().getId(),
                    user.getId()
            )) {

                return validateRecoveryUser(user);
            }

            throw invalidRecoveryDetails();
        }

        /*
         * CASE 2:
         * User email was not found.
         *
         * Look for the email on Account instead.
         */
        Account account = accountRepository
                .findByEmailIgnoreCase(normalizedEmail)
                .orElse(null);

        if (account == null) {
            throw invalidRecoveryDetails();
        }

        /*
         * The supplied National ID must match the same Account
         * whose email matched.
         */
        String accountNationalId = account.getNationalId() == null
                ? ""
                : account.getNationalId()
                .trim()
                .replaceAll("[^0-9]", "");

        if (!accountNationalId.equals(normalizedNationalId)) {
            throw invalidRecoveryDetails();
        }

        /*
         * The Account must have a linked User.
         */
        User linkedUser = account.getUser();

        if (linkedUser == null) {
            throw new IllegalArgumentException(
                    "Password recovery is unavailable for this account. Please contact CrediCore support on 0722612266."
            );
        }

        return validateRecoveryUser(linkedUser);
    }

    // =========================================================
    // VALIDATE USER FOR PASSWORD RECOVERY
    // =========================================================

    private User validateRecoveryUser(User user) {

        if (user == null) {
            throw invalidRecoveryDetails();
        }

        if (user.getPassword() == null
                || user.getPassword().isBlank()) {

            throw new IllegalArgumentException(
                    "Password recovery is unavailable for this account. Please contact CrediCore support on 0722612266."
            );
        }

        return user;
    }

    // =========================================================
    // INVALID RECOVERY DETAILS
    // =========================================================

    private IllegalArgumentException invalidRecoveryDetails() {

        return new IllegalArgumentException(
                "The email address and National ID do not match our records. Please check your details and try again."
        );
    }

    // =========================================================
    // VERIFY EMAIL + NATIONAL ID
    // PUBLIC FORGOT-PASSWORD VERIFICATION
    // =========================================================

    @Transactional(readOnly = true)
    public void verifyNationalId(
            String email,
            String nationalId
    ) {

        findUserByEmailAndNationalId(
                email,
                nationalId
        );
    }

    // =========================================================
    // RESET PASSWORD USING EMAIL + NATIONAL ID
    // PUBLIC FORGOT-PASSWORD WORKFLOW
    // =========================================================

    @Transactional
    public void resetPasswordUsingNationalId(
            String email,
            String nationalId,
            String newPassword
    ) {

        /*
         * Validate the new password.
         */
        validatePassword(newPassword);

        /*
         * Resolve the User using the submitted email and
         * National ID together.
         *
         * This is deliberately the same lookup used by
         * verifyNationalId().
         */
        User user = findUserByEmailAndNationalId(
                email,
                nationalId
        );

        /*
         * Prevent reuse of the current password.
         */
        if (passwordEncoder.matches(
                newPassword,
                user.getPassword()
        )) {

            throw new IllegalArgumentException(
                    "Your new password must be different from your current password."
            );
        }

        /*
         * Update the actual authentication password on User.
         */
        user.setPassword(
                passwordEncoder.encode(newPassword)
        );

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


    @Transactional
    public Map<String, Object> reactivateUser(Long userId) {

        if (userId == null) {
            throw new IllegalArgumentException("A valid user ID is required.");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() ->
                        new IllegalArgumentException("User not found.")
                );

        if (user.getStatus() == AccountStatus.APPROVED) {
            throw new IllegalArgumentException(
                    "This account is already active."
            );
        }

        if (user.getStatus() != AccountStatus.SUSPENDED) {
            throw new IllegalArgumentException(
                    "Only suspended accounts can be reactivated. Current status: "
                            + user.getStatus()
            );
        }

        // Restore the previously approved account.
        // Do not require the user to register again.
        // Do not require a linked banking Account.
        user.setStatus(AccountStatus.APPROVED);

        User savedUser = userRepository.saveAndFlush(user);

        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("message", "User account reactivated successfully.");
        response.put("userId", savedUser.getId());
        response.put("name", savedUser.getName());
        response.put("email", savedUser.getEmail());
        response.put("role", savedUser.getRole() != null
                ? savedUser.getRole().name() : null);
        response.put("status", savedUser.getStatus().name());

        return response;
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

// =========================================================
// ADMIN USER RESPONSE WITH LOGIN ACTIVITY
// =========================================================

    public AdminUserResponse toAdminUserResponse(User user) {

        LocalDateTime lastLoginAt = user.getLastLoginAt();

        Long daysSinceLastLogin = null;

        if (lastLoginAt != null) {

            LocalDateTime currentTime = LocalDateTime.now(
                    ZoneId.of("Africa/Nairobi")
            );

            daysSinceLastLogin = ChronoUnit.DAYS.between(
                    lastLoginAt.toLocalDate(),
                    currentTime.toLocalDate()
            );
        }

        return new AdminUserResponse(
                user.getId(),
                user.getNationalId(),
                user.getName(),
                user.getEmail(),
                user.getPhoneNumber(),
                user.getRole() != null
                        ? user.getRole().name()
                        : null,
                user.getStatus() != null
                        ? user.getStatus().name()
                        : null,
                user.getUserImageUrl(),
                user.getRegistrationCompleted(),
                user.getRegistrationCompletedAt(),
                lastLoginAt,
                daysSinceLastLogin
        );
    }

}
