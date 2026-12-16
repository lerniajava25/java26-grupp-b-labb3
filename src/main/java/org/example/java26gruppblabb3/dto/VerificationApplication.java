package org.example.java26gruppblabb3.dto;

import java.time.LocalDateTime;

public record VerificationApplication(
        String username,
        String applicantName,
        String contact,
        String experience,
        String status,
        LocalDateTime submittedAt,
        String reviewedBy,
        LocalDateTime reviewedAt
) {
}