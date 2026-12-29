package com.smartstock.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class BatchDeliveryForm {
    private boolean workflow;
    public boolean isWorkflow() { return workflow; }
    public void setWorkflow(boolean workflow) { this.workflow = workflow; }

    @NotNull(message = "A submission ID is required")
    private UUID requestId = UUID.randomUUID();

    public UUID getRequestId() { return requestId; }
    public void setRequestId(UUID requestId) { this.requestId = requestId; }

    @NotNull(message = "Select a movement type")
    private MovementType type = MovementType.STOCK_IN;

    private Long supplierId;
    private boolean creditPurchase;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate expirationDate;

    public LocalDate getExpirationDate() { return expirationDate; }
    public void setExpirationDate(LocalDate expirationDate) { this.expirationDate = expirationDate; }
    @Size(max = 80)
    private String invoiceReference;

    public boolean isCreditPurchase() { return creditPurchase; }
    public void setCreditPurchase(boolean creditPurchase) { this.creditPurchase = creditPurchase; }
    public String getInvoiceReference() { return invoiceReference; }
    public void setInvoiceReference(String invoiceReference) { this.invoiceReference = invoiceReference; }

    @Size(max = 80, message = "Delivery receipt must be at most 80 characters")
    private String deliveryReceiptNumber;

    @NotNull(message = "Select a stock location")
    private Long locationId;

    @NotNull(message = "Select the business date")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate businessDate = LocalDate.now(ZoneId.of("Asia/Manila"));

    @Size(min = 1, max = 256, message = "Enter between 1 and 256 product lines")
    private final List<@NotNull @Valid Line> lines = new ArrayList<>();

    public MovementType getType() { return type; }
    public void setType(MovementType type) { this.type = type; }
    public Long getSupplierId() { return supplierId; }
    public void setSupplierId(Long supplierId) { this.supplierId = supplierId; }
    public String getDeliveryReceiptNumber() { return deliveryReceiptNumber; }
    public void setDeliveryReceiptNumber(String number) { this.deliveryReceiptNumber = number; }
    public Long getLocationId() { return locationId; }
    public void setLocationId(Long locationId) { this.locationId = locationId; }
    public LocalDate getBusinessDate() { return businessDate; }
    public void setBusinessDate(LocalDate businessDate) { this.businessDate = businessDate; }
    public List<Line> getLines() { return lines; }

    public static class Line {
        private Long productId;
        @Size(max = 255)
        private String newProductName;
        public String getNewProductName() { return newProductName; }
        public void setNewProductName(String name) { this.newProductName = name; }

        @NotNull(message = "Enter the weight")
        @DecimalMin(value = "0.001", message = "Enter a positive weight")
        @Digits(integer = 11, fraction = 3, message = "Use up to 11 whole digits and 3 decimals")
        private BigDecimal weightKg;

        @DecimalMin(value = "0.01", message = "Enter a positive purchase cost")
        @Digits(integer = 10, fraction = 2, message = "Use up to 10 whole digits and 2 decimals")
        private BigDecimal purchaseCostPerKg;

        private MovementCategory category;

        @Size(max = 255, message = "Reason must not exceed 255 characters")
        private String reason;

        public Long getProductId() { return productId; }
        public void setProductId(Long productId) { this.productId = productId; }
        public BigDecimal getWeightKg() { return weightKg; }
        public void setWeightKg(BigDecimal weightKg) { this.weightKg = weightKg; }
        public BigDecimal getPurchaseCostPerKg() { return purchaseCostPerKg; }
        public void setPurchaseCostPerKg(BigDecimal costPerKg) { this.purchaseCostPerKg = costPerKg; }
        public MovementCategory getCategory() { return category; }
        public void setCategory(MovementCategory category) { this.category = category; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }
}
