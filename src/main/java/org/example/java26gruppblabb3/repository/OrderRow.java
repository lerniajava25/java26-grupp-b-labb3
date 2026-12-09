package org.example.java26gruppblabb3.repository;

import java.time.LocalDateTime;
import java.util.UUID;

public record OrderRow(
        UUID id,
        String customerName,
        String customerContact,
        String address,
        String notes,
        String boundaryJson,
        String status,
        String clearerName,
        String clearerContact,
        String createdBy,
        LocalDateTime createdAt
) {
}
