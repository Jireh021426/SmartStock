package com.smartstock.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

public class BatchDeliveryForm {
    @NotNull(message = "Select an active supplier")
    private Long supplierId;

    @NotBlank(message = "Enter a delivery receipt or invoice number")
    @Size(max = 80, message = "Delivery receipt must be at most 80 characters")
    private String deliveryReceiptNumber;

    @NotNull(message = "Select a receiving location")
    private Long locationId;

    @NotNull(message = "Select the business date")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate businessDate = LocalDate.now(ZoneId.of("Asia/Manila"));

    @Size(min = 1, max = 256, message = "Enter between 1 and 256 product lines")
    private final List<@NotNull @Valid Line> lines = new ArrayList<>();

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
        @NotNull(message = "Select a product")
        private Long productId;

        @NotNull(message = "Enter the weight")
        @DecimalMin(value = "0.001", message = "Enter a positive weight")
        @Digits(integer = 11, fraction = 3, message = "Use up to 11 whole digits and 3 decimals")
        private BigDecimal weightKg;

        @NotNull(message = "Enter the purchase cost per kg")
        @DecimalMin(value = "0.01", message = "Enter a positive purchase cost")
        @Digits(integer = 10, fraction = 2, message = "Use up to 10 whole digits and 2 decimals")
        private BigDecimal purchaseCostPerKg;

        public Long getProductId() { return productId; }
        public void setProductId(Long productId) { this.productId = productId; }
        public BigDecimal getWeightKg() { return weightKg; }
        public void setWeightKg(BigDecimal weightKg) { this.weightKg = weightKg; }
        public BigDecimal getPurchaseCostPerKg() { return purchaseCostPerKg; }
        public void setPurchaseCostPerKg(BigDecimal costPerKg) { this.purchaseCostPerKg = costPerKg; }
    }
}
