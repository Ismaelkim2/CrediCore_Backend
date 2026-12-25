
package com.example.Credit.management.services;

import com.example.Credit.management.DTO.EmailRequestDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;

@Service
@RequiredArgsConstructor
public class EmailServiceImpl implements MailService {

    private final SendGridEmailService sendGridEmailService;

    @Override
    public void sendEmail(EmailRequestDTO request) {

        if (request == null) {
            throw new IllegalArgumentException(
                    "Email request cannot be null."
            );
        }

        if (!StringUtils.hasText(request.getTo())) {
            throw new IllegalArgumentException(
                    "Recipient email address is required."
            );
        }

        if (!StringUtils.hasText(request.getSubject())) {
            throw new IllegalArgumentException(
                    "Email subject is required."
            );
        }

        if (!StringUtils.hasText(request.getMessage())) {
            throw new IllegalArgumentException(
                    "Email message is required."
            );
        }

        try {
            sendGridEmailService.sendTransactionalEmail(
                    request.getTo().trim(),
                    request.getSubject().trim(),
                    request.getMessage()
            );

        } catch (IOException ex) {
            throw new IllegalStateException(
                    "CrediCore could not send the email through Resend: "
                            + ex.getMessage(),
                    ex
            );
        }
    }
}
