package org.example.java26gruppblabb3.dto;

import java.util.List;

public record OrderUpdateRequest(
        String customerName,
        String customerContact,
        String address,
        String notes,
        List<GeoPoint> boundary
) {
}
