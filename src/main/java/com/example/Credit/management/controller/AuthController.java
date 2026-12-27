package com.example.Credit.management.controller;
import com.example.Credit.management.DTO.AdminUserResponse;
import com.example.Credit.management.Model.*;
import com.example.Credit.management.Repository.UserRepository;
import com.example.Credit.management.SecConfig.AuthResponse;
import com.example.Credit.management.services.AuthService;
import com.example.Credit.management.services.CloudinaryImageStorageService;
import com.example.Credit.management.services.StaffOnboardingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final UserRepository userRepository;
    private final CloudinaryImageStorageService cloudinaryStorage;
    private final StaffOnboardingService staffOnboardingService;

    @Autowired
    public AuthController(
            AuthService authService,
            UserRepository userRepository,
            CloudinaryImageStorageService cloudinaryStorage,
            StaffOnboardingService staffOnboardingService
    ) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.cloudinaryStorage = cloudinaryStorage;
        this.staffOnboardingService = staffOnboardingService;
    }

    // =====================================================
    // PUBLIC APPLICANT REGISTRATION
    // =====================================================

    @PostMapping("/register")
    public ResponseEntity<?> register(
            @RequestBody RegisterRequest request
    ) {
        return ResponseEntity.ok(authService.register(request));
    }

    // =====================================================
    // LOGIN
    // =====================================================

    @PostMapping("/login")
    public ResponseEntity<?> login(
            @RequestBody LoginRequest request
    ) {

        boolean SKIP_OTP = true;

        if (SKIP_OTP) {
            return ResponseEntity.ok(
                    authService.loginAndReturnSession(request)
            );
        }

        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of(
                        "message",
                        "OTP login temporarily disabled"
                ));
    }

    // =====================================================
    // STAFF ONBOARDING - ADMIN ONLY
    // =====================================================

    @PostMapping("/admin/staff")
    public ResponseEntity<?> createStaffInvitation(
            @RequestBody StaffInvitationRequest request
    ) {

        Map<String, Object> response =
                staffOnboardingService.createStaffInvitation(request);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(response);
    }

    // =====================================================
    // GET STAFF DIRECTORY
    // =====================================================

    @GetMapping("/admin/staff")
    public ResponseEntity<?> getAllStaff() {

        return ResponseEntity.ok(
                staffOnboardingService.getAllStaff()
        );
    }

    // =====================================================
    // GET ALL USERS
    // =====================================================

    @GetMapping("/users/all")
    public ResponseEntity<List<AdminUserResponse>> getAllUsers() {

        List<AdminUserResponse> users = userRepository.findAll()
                .stream()
                .map(this::toAdminUserResponse)
                .toList();

        return ResponseEntity.ok(users);
    }

    // =====================================================
    // GET PENDING USERS
    // =====================================================

    @GetMapping("/users/pending")
    public ResponseEntity<Map<String, Object>> getPendingUsers() {

        List<AdminUserResponse> pendingUsers =
                userRepository.findByStatus(AccountStatus.PENDING)
                        .stream()
                        .map(this::toAdminUserResponse)
                        .toList();

        return ResponseEntity.ok(Map.of(
                "count", pendingUsers.size(),
                "pendingUsers", pendingUsers
        ));
    }

    // =====================================================
    // REGENERATE STAFF INVITATION
    // =====================================================

    @PostMapping("/admin/staff/{userId}/invitation")
    public ResponseEntity<?> regenerateStaffInvitation(
            @PathVariable Long userId,
            @RequestParam(defaultValue = "false") boolean sendEmail
    ) {

        return ResponseEntity.ok(
                staffOnboardingService.regenerateStaffInvitation(
                        userId,
                        sendEmail
                )
        );
    }

    // =====================================================
    // VALIDATE STAFF INVITATION
    // =====================================================

    @GetMapping("/invitations/validate")
    public ResponseEntity<?> validateStaffInvitation(
            @RequestParam("token") String token
    ) {

        return ResponseEntity.ok(
                staffOnboardingService.validateInvitation(token)
        );
    }

    // =====================================================
    // COMPLETE STAFF INVITATION
    // =====================================================

    @PostMapping("/invitations/complete")
    public ResponseEntity<?> completeStaffInvitation(
            @RequestBody CompleteInvitationRequest request
    ) {

        return ResponseEntity.ok(
                staffOnboardingService.completeInvitation(request)
        );
    }

// =====================================================
// ROLE ASSIGNMENT
// =====================================================

    @PutMapping("/users/{id}/role")
    public ResponseEntity<?> assignRole(
            @PathVariable Long id,
            @RequestBody Map<String, String> request
    ) {

        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "User not found"
                ));

        String roleName = request == null
                ? null
                : request.get("role");

        if (roleName == null || roleName.isBlank()) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Role is required")
            );
        }

        Role requestedRole;

        try {
            requestedRole = Role.valueOf(
                    roleName.trim().toUpperCase(Locale.ROOT)
            );
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(
                    Map.of("message", "Invalid role supplied")
            );
        }

        // Publicly registered Tenant Agents retain their role.
        if (user.getRole() == Role.TENANT_AGENT
                && requestedRole == Role.TENANT_AGENT) {

            return ResponseEntity.ok(Map.of(
                    "message", "User already has the Tenant Agent role.",
                    "userId", user.getId(),
                    "role", user.getRole().name()
            ));
        }

        // Existing applicants are not automatically converted.
        if (user.getRole() == Role.APPLICANT
                && requestedRole == Role.APPLICANT) {

            return ResponseEntity.ok(Map.of(
                    "message", "User already has the Applicant role.",
                    "userId", user.getId(),
                    "role", user.getRole().name()
            ));
        }

        return ResponseEntity.status(HttpStatus.CONFLICT).body(
                Map.of(
                        "message",
                        "Role changes must follow the authorized onboarding or administration workflow."
                )
        );
    }

    // =====================================================
    // SEND OTP
    // =====================================================

    @PostMapping("/send-otp")
    public ResponseEntity<?> sendOtp(
            @RequestBody Map<String, String> request
    ) {

        String email = request == null
                ? null
                : request.get("email");

        if (email == null || email.isBlank()) {

            return ResponseEntity.badRequest().body(
                    Map.of("error", "Email is required")
            );
        }

        return ResponseEntity.ok(
                authService.sendOtpToBoth(email)
        );
    }

    // =====================================================
    // VERIFY OTP
    // =====================================================

    @PostMapping("/verify-otp")
    public ResponseEntity<?> verifyOtp(
            @RequestBody Map<String, String> request
    ) {

        String email = request == null
                ? null
                : request.get("email");

        String otp = request == null
                ? null
                : request.get("otp");

        AuthResponse response =
                authService.verifyOtpAndReturnSession(email, otp);

        return ResponseEntity.ok(response);
    }

    // =====================================================
    // VERIFY NATIONAL ID FOR PASSWORD RECOVERY
    // =====================================================

    @PostMapping("/verify-national-id")
    public ResponseEntity<?> verifyNationalId(
            @RequestBody VerifyNationalIdRequest request
    ) {

        try {

            if (request == null
                    || request.getEmail() == null
                    || request.getEmail().isBlank()
                    || request.getNationalId() == null
                    || request.getNationalId().isBlank()) {

                return ResponseEntity.badRequest().body(Map.of(
                        "verified", false,
                        "message", "Email and National ID are required."
                ));
            }

            authService.verifyNationalId(
                    request.getEmail(),
                    request.getNationalId()
            );

            return ResponseEntity.ok(Map.of(
                    "verified", true,
                    "message", "National ID verified successfully."
            ));

        } catch (IllegalArgumentException ex) {

            return ResponseEntity.badRequest().body(Map.of(
                    "verified", false,
                    "message", ex.getMessage()
            ));
        }
    }

    // =====================================================
    // FORGOT PASSWORD - NATIONAL ID
    // =====================================================

    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(
            @RequestBody ForgotPasswordRequest request
    ) {

        try {

            if (request == null
                    || request.getEmail() == null
                    || request.getEmail().isBlank()
                    || request.getNationalId() == null
                    || request.getNationalId().isBlank()
                    || request.getNewPassword() == null
                    || request.getNewPassword().isBlank()) {

                return ResponseEntity.badRequest().body(Map.of(
                        "success", false,
                        "message",
                        "Email, National ID and new password are required."
                ));
            }

            authService.resetPasswordUsingNationalId(
                    request.getEmail(),
                    request.getNationalId(),
                    request.getNewPassword()
            );

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "Password reset successfully."
            ));

        } catch (IllegalArgumentException ex) {

            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", ex.getMessage()
            ));
        }
    }

    // =====================================================
    // UPLOAD PROFILE IMAGE - CLOUDINARY
    // =====================================================

    @PostMapping(
            value = "/profile-image",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<?> uploadProfileImage(
            @RequestParam("image") MultipartFile image,
            Authentication authentication
    ) {

        if (!isAuthenticated(authentication)) {

            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Authentication required."));
        }

        if (image == null || image.isEmpty()) {

            return ResponseEntity.badRequest().body(
                    Map.of("message", "Please select an image.")
            );
        }

        String contentType = image.getContentType();

        if (contentType == null
                || !List.of(
                "image/jpeg",
                "image/png",
                "image/webp"
        ).contains(contentType)) {

            return ResponseEntity.badRequest().body(
                    Map.of(
                            "message",
                            "Only JPEG, PNG and WebP images are allowed."
                    )
            );
        }

        if (image.getSize() > 5L * 1024 * 1024) {

            return ResponseEntity.badRequest().body(
                    Map.of("message", "Image must not exceed 5 MB.")
            );
        }

        User user = userRepository.findByEmail(
                authentication.getName()
        ).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "User not found."
        ));

        String imageUrl = cloudinaryStorage.upload(
                image,
                "credicore/users"
        );

        user.setUserImageUrl(imageUrl);
        userRepository.save(user);

        return ResponseEntity.ok(Map.of(
                "message", "Profile photo updated successfully.",
                "userImageUrl", imageUrl
        ));
    }

    // =====================================================
    // GET CURRENT AUTHENTICATED USER
    // =====================================================

    @GetMapping("/me")
    public ResponseEntity<?> getLoggedInUser(
            Authentication authentication
    ) {

        if (!isAuthenticated(authentication)) {

            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Authentication required."));
        }

        return ResponseEntity.ok(
                authService.getCurrentUser(authentication.getName())
        );
    }

    // =====================================================
    // UPDATE AUTHENTICATED USER PROFILE
    // =====================================================

    @PutMapping("/me")
    public ResponseEntity<?> updateLoggedInUser(
            @RequestBody Map<String, String> request,
            Authentication authentication
    ) {

        if (!isAuthenticated(authentication)) {

            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Authentication required."));
        }

        return ResponseEntity.ok(
                authService.updateUserDetails(
                        authentication.getName(),
                        request
                )
        );
    }

    // =====================================================
    // CHANGE PASSWORD - AUTHENTICATED USER
    // =====================================================

    @PutMapping("/change-password")
    public ResponseEntity<?> changePassword(
            @RequestBody(required = false) Map<String, String> request,
            Authentication authentication
    ) {

        if (!isAuthenticated(authentication)) {

            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of(
                            "success", false,
                            "message", "Authentication required."
                    ));
        }

        if (request == null) {

            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", "Password details are required."
            ));
        }

        String currentPassword = request.get("currentPassword");
        String newPassword = request.get("newPassword");

        if (currentPassword == null || currentPassword.isBlank()
                || newPassword == null || newPassword.isBlank()) {

            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message",
                    "Current password and new password are required."
            ));
        }

        try {

            authService.changePassword(
                    authentication.getName(),
                    currentPassword,
                    newPassword
            );

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "Password changed successfully."
            ));

        } catch (IllegalArgumentException ex) {

            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", ex.getMessage()
            ));
        }
    }

    // =====================================================
    // APPROVE USER
    // =====================================================

    @PutMapping("/approve/{id}")
    public ResponseEntity<?> approveUser(
            @PathVariable Long id
    ) {

        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "User not found"
                ));

        if (!Boolean.TRUE.equals(user.getRegistrationCompleted())) {

            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message",
                    "This user must complete registration before approval."
            ));
        }

        user.setStatus(AccountStatus.APPROVED);
        userRepository.save(user);

        return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "User approved successfully."
        ));
    }

    // =====================================================
    // REVERT USER
    // =====================================================

    @PutMapping("/revert/{id}")
    public ResponseEntity<?> revertUser(
            @PathVariable Long id
    ) {

        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "User not found"
                ));

        user.setStatus(AccountStatus.PENDING);
        userRepository.save(user);

        return ResponseEntity.ok(
                Map.of("message", "User reverted successfully")
        );
    }

    // =====================================================
    // SUSPEND USER
    // =====================================================

    @PutMapping("/suspend/{id}")
    public ResponseEntity<?> suspendUser(
            @PathVariable Long id
    ) {

        return ResponseEntity.ok(
                authService.suspendUser(id)
        );
    }

    // =====================================================
    // REACTIVATE USER
    // =====================================================

    @PutMapping("/reactivate/{id}")
    public ResponseEntity<?> reactivateUser(
            @PathVariable Long id
    ) {

        return ResponseEntity.ok(
                authService.reactivateUser(id)
        );
    }

    // =====================================================
    // DELETE USER
    // =====================================================

    @DeleteMapping("/delete/{id}")
    public ResponseEntity<?> deleteUser(
            @PathVariable Long id
    ) {

        try {

            authService.permanentlyDeleteUser(id);

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "User deleted successfully."
            ));

        } catch (DataIntegrityViolationException ex) {

            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of(
                            "success", false,
                            "message",
                            "This user is linked to existing business records and cannot be permanently deleted. Suspend the account instead."
                    ));

        } catch (RuntimeException ex) {

            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message",
                    ex.getMessage() == null
                            ? "Unable to delete user."
                            : ex.getMessage()
            ));
        }
    }

    // =====================================================
    // SAFE ADMIN USER RESPONSE
    //
    // Excludes:
    // - Password
    // - Password hash
    // - Registration token hash
    // - Registration token expiry
    // =====================================================

    private AdminUserResponse toAdminUserResponse(User user) {

        LocalDateTime lastLoginAt = user.getLastLoginAt();

        Long daysSinceLastLogin = lastLoginAt == null
                ? null
                : Math.max(
                0L,
                ChronoUnit.DAYS.between(
                        lastLoginAt.toLocalDate(),
                        LocalDate.now()
                )
        );

        return new AdminUserResponse(
                user.getId(),
                user.getNationalId(),
                user.getName(),
                user.getEmail(),
                user.getPhoneNumber(),
                user.getRole() == null
                        ? null
                        : user.getRole().name(),
                user.getStatus() == null
                        ? null
                        : user.getStatus().name(),
                user.getUserImageUrl(),
                user.getRegistrationCompleted(),
                user.getRegistrationCompletedAt(),
                lastLoginAt,
                daysSinceLastLogin
        );
    }

    // =====================================================
    // AUTHENTICATION HELPER
    // =====================================================

    private boolean isAuthenticated(Authentication authentication) {

        return authentication != null
                && authentication.isAuthenticated()
                && !"anonymousUser".equals(authentication.getPrincipal());
    }
}

