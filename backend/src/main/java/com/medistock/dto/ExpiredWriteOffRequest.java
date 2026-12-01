
package com.medistock.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Pharmacist-initiated write-off of an expired inventory batch.
 * Recorded immediately as an approved return and deducted from stock.
 */
public class ExpiredWriteOffRequest {

    @NotNull(message = "Inventory batch is required")
    private Long inventoryId;

    @NotNull(message = "Write-off quantity is required")
    @Min(value = 1, message = "Write-off quantity must be at least 1")
    private Integer returnQuantity;

    @NotBlank(message = "Write-off reason is required")
    @Size(max = 500, message = "Reason cannot exceed 500 characters")
    private String returnReason;

    @Size(max = 500, message = "Notes cannot exceed 500 characters")
    private String notes;

    public Long getInventoryId() {
        return inventoryId;
    }

    public void setInventoryId(Long inventoryId) {
        this.inventoryId = inventoryId;
    }

    public Integer getReturnQuantity() {
        return returnQuantity;
    }

    public void setReturnQuantity(Integer returnQuantity) {
        this.returnQuantity = returnQuantity;
    }

    public String getReturnReason() {
        return returnReason;
    }

    public void setReturnReason(String returnReason) {
        this.returnReason = returnReason;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }
}
