package com.example.Credit.management.Model;

public class VerifyNationalIdRequest {

    private String email;
    private String nationalId;

    public VerifyNationalIdRequest() {
    }

    public VerifyNationalIdRequest(String email, String nationalId) {
        this.email = email;
        this.nationalId = nationalId;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getNationalId() {
        return nationalId;
    }

    public void setNationalId(String nationalId) {
        this.nationalId = nationalId;
    }
}