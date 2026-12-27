package com.example.Credit.management.Model;

import lombok.Data;

@Data
public class ForgotPasswordRequest {
    private String email;
    private String nationalId;
    private String newPassword;
}