package com.medistock.service;

import com.medistock.dto.DispenseRequest;
import com.medistock.dto.StockMovementRequest;
import com.medistock.entity.Inventory;
import com.medistock.entity.StockLog;
import com.medistock.repository.InventoryRepository;
import com.medistock.repository.MedicineRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FefoServiceTest {

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private MedicineRepository medicineRepository;

    @Mock
    private StockMovementService stockMovementService;

    private FefoService fefoService;

    @BeforeEach
    void setUp() {
        fefoService = new FefoService(inventoryRepository, medicineRepository, stockMovementService);
    }

    private Inventory buildBatch(Long inventoryId, Long medicineId, String batchNumber, int qty, LocalDate expiryDate) {
        Inventory inv = new Inventory();
        inv.setInventoryId(inventoryId);
        inv.setMedicineId(medicineId);
        inv.setBatchNumber(batchNumber);
        inv.setQuantity(qty);
        inv.setExpiryDate(expiryDate);
        return inv;
    }

    @Test
    @DisplayName("Dispenses across earliest-expiring batch first and carries remainder to next batch")
    @SuppressWarnings("unchecked")
    void testDispenseSplitsAcrossBatchesInFefoOrder() {
        Inventory earlyBatch = buildBatch(101L, 1L, "BATCH-EARLY", 4, LocalDate.now().plusDays(15));
        Inventory lateBatch = buildBatch(102L, 1L, "BATCH-LATE", 10, LocalDate.now().plusDays(90));

        DispenseRequest request = new DispenseRequest();
        request.setMedicineId(1L);
        request.setQuantity(7);
        request.setNotes("Ward 2 prescription");

        when(medicineRepository.existsById(1L)).thenReturn(true);
        when(inventoryRepository.findEligibleBatchesForFefo(eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(earlyBatch, lateBatch));
        when(stockMovementService.recordMovement(any(StockMovementRequest.class), eq(99L)))
                .thenReturn(new StockLog());

        Map<String, Object> result = fefoService.dispense(request, 99L);

        assertEquals(7, result.get("dispensedQuantity"));
        List<Map<String, Object>> batches = (List<Map<String, Object>>) result.get("dispensedBatches");
        assertEquals(2, batches.size());
        assertEquals("BATCH-EARLY", batches.get(0).get("batchNumber"));
        assertEquals(4, batches.get(0).get("dispensedQuantity"));
        assertEquals(0, batches.get(0).get("remainingQuantity"));
        assertEquals("BATCH-LATE", batches.get(1).get("batchNumber"));
        assertEquals(3, batches.get(1).get("dispensedQuantity"));
        assertEquals(7, batches.get(1).get("remainingQuantity"));

        ArgumentCaptor<StockMovementRequest> captor = ArgumentCaptor.forClass(StockMovementRequest.class);
        verify(stockMovementService, times(2)).recordMovement(captor.capture(), eq(99L));
        List<StockMovementRequest> movements = captor.getAllValues();
        assertEquals(101L, movements.get(0).getInventoryId());
        assertEquals("OUT", movements.get(0).getMovementType());
        assertEquals(4, movements.get(0).getChangeQuantity());
        assertTrue(movements.get(0).getNotes().contains("Ward 2 prescription"));
        assertEquals(102L, movements.get(1).getInventoryId());
        assertEquals(3, movements.get(1).getChangeQuantity());
    }

    @Test
    @DisplayName("Throws 409 CONFLICT when total unexpired stock is insufficient")
    void testDispenseInsufficientStockThrowsConflict() {
        Inventory batch = buildBatch(101L, 1L, "BATCH-1", 3, LocalDate.now().plusDays(30));

        DispenseRequest request = new DispenseRequest();
        request.setMedicineId(1L);
        request.setQuantity(10);

        when(medicineRepository.existsById(1L)).thenReturn(true);
        when(inventoryRepository.findEligibleBatchesForFefo(eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(batch));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> fefoService.dispense(request, 99L));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(stockMovementService, never()).recordMovement(any(), any());
    }

    @Test
    @DisplayName("Throws 400 BAD_REQUEST for invalid quantity or missing medicine ID")
    void testDispenseInvalidInputThrowsBadRequest() {
        DispenseRequest request = new DispenseRequest();
        request.setMedicineId(1L);
        request.setQuantity(0);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> fefoService.dispense(request, 99L));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(inventoryRepository, stockMovementService);
    }

    @Test
    @DisplayName("Throws 404 NOT_FOUND when medicine does not exist")
    void testDispenseUnknownMedicineThrowsNotFound() {
        DispenseRequest request = new DispenseRequest();
        request.setMedicineId(999L);
        request.setQuantity(2);

        when(medicineRepository.existsById(999L)).thenReturn(false);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> fefoService.dispense(request, 99L));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verifyNoInteractions(inventoryRepository, stockMovementService);
    }
}

