package org.example.java26gruppblabb3.controller;

import org.example.java26gruppblabb3.dto.ClaimRequest;
import org.example.java26gruppblabb3.dto.GeoPoint;
import org.example.java26gruppblabb3.dto.OrderDetails;
import org.example.java26gruppblabb3.dto.OrderSummary;
import org.example.java26gruppblabb3.dto.OrderUpdateRequest;
import org.example.java26gruppblabb3.dto.PhotoUpload;
import org.example.java26gruppblabb3.service.OrderService;
import org.example.java26gruppblabb3.service.VerificationService;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    private static final TypeReference<List<GeoPoint>> BOUNDARY_TYPE = new TypeReference<>() {
    };

    private final OrderService orderService;
    private final VerificationService verificationService;
    private final ObjectMapper objectMapper;
    private final boolean imageAnalysisEnabled;

    public OrderController(OrderService orderService, VerificationService verificationService,
                           ObjectMapper objectMapper,
                           @Value("${snowclear.image-analysis.enabled:false}") boolean imageAnalysisEnabled) {
        this.orderService = orderService;
        this.verificationService = verificationService;
        this.objectMapper = objectMapper;
        this.imageAnalysisEnabled = imageAnalysisEnabled;
    }

    @GetMapping("/config")
    public Map<String, Boolean> getConfig() {
        return Map.of("imageAnalysisEnabled", imageAnalysisEnabled);
    }

    @GetMapping
    public List<OrderSummary> getOrders(Authentication authentication) {
        return orderService.getOrders(authentication.getName(), isClearer(authentication));
    }

    @GetMapping("/{orderId}")
    public OrderDetails getOrder(@PathVariable UUID orderId, Authentication authentication) {
        return orderService.getOrder(orderId, authentication.getName(), isClearer(authentication));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<OrderDetails> createOrder(
            @RequestParam String customerName,
            @RequestParam(required = false) String customerContact,
            @RequestParam String address,
            @RequestParam(defaultValue = "") String notes,
            @RequestParam String boundary,
            @RequestParam(required = false) MultipartFile[] photos,
            Authentication authentication
    ) {
        List<GeoPoint> points;
        try {
            points = objectMapper.readValue(boundary, BOUNDARY_TYPE);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("The selected area must be valid JSON.");
        }

        List<PhotoUpload> photoUploads = new ArrayList<>();
        if (photos != null) {
            for (MultipartFile photo : photos) {
                try {
                    photoUploads.add(new PhotoUpload(photo.getOriginalFilename(), photo.getContentType(), photo.getBytes()));
                } catch (IOException exception) {
                    throw new IllegalArgumentException("A photo could not be read.");
                }
            }
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(orderService.createOrder(
                authentication.getName(), customerName, customerContact, address, notes, points, photoUploads));
    }

    @PostMapping("/{orderId}/claim")
    public OrderDetails claimOrder(
            @PathVariable UUID orderId,
            @RequestBody ClaimRequest request,
            Authentication authentication
    ) {
        return orderService.claimOrder(orderId, authentication.getName(), request.clearerName(), request.clearerContact());
    }

    @PutMapping("/{orderId}")
    public OrderDetails updateOrder(
            @PathVariable UUID orderId,
            @RequestBody OrderUpdateRequest request,
            Authentication authentication
    ) {
        return orderService.updateOrder(orderId, authentication.getName(), request);
    }

    @DeleteMapping("/{orderId}")
    public ResponseEntity<Void> deleteOrder(@PathVariable UUID orderId, Authentication authentication) {
        orderService.deleteOrder(orderId, authentication.getName());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{orderId}/photos/{photoId}")
    public ResponseEntity<byte[]> getPhoto(
            @PathVariable UUID orderId,
            @PathVariable UUID photoId,
            Authentication authentication
    ) {
        boolean clearer = isClearer(authentication);
        String contentType = orderService.getPhotoContentType(orderId, photoId, authentication.getName(), clearer);
        byte[] image = orderService.getPhoto(orderId, photoId, authentication.getName(), clearer);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .cacheControl(CacheControl.noCache())
                .header("X-Content-Type-Options", "nosniff")
                .body(image);
    }

    private boolean isClearer(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_CLEARER"));
    }
}
