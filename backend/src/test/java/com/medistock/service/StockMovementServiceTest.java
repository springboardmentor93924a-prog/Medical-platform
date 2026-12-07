package com.medistock.service;

import com.medistock.dto.StockMovementRequest;
import com.medistock.entity.Inventory;
import com.medistock.entity.StockLog;
import com.medistock.repository.InventoryRepository;
import com.medistock.repository.StockLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StockMovementServiceTest {

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private StockLogRepository stockLogRepository;

    @Mock
    private AuditService auditService;

    @Mock
    private NotificationService notificationService;

    private StockMovementService stockMovementService;

    @BeforeEach
    void setUp() {
        stockMovementService = new StockMovementService(
                inventoryRepository,
                stockLogRepository,
                auditService,
                notificationService
        );
    }

    private Inventory buildInventory(Long id, String batchNumber, int qty) {
        Inventory inv = new Inventory();
        inv.setInventoryId(id);
        inv.setMedicineId(1L);
        inv.setBatchNumber(batchNumber);
        inv.setQuantity(qty);
        return inv;
    }

    @Test
    @DisplayName("Records IN movement, increases stock, logs audit and checks low stock")
    void testRecordStockInIncreasesQuantity() {
        Inventory inv = buildInventory(10L, "B-100", 12);
        StockMovementRequest req = new StockMovementRequest();
        req.setInventoryId(10L);
        req.setMovementType("in");
        req.setChangeQuantity(8);
        req.setNotes("Supplier delivery");

        when(inventoryRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(inv));
        when(stockLogRepository.save(any(StockLog.class))).thenAnswer(i -> i.getArgument(0));

        StockLog log = stockMovementService.recordMovement(req, 5L);

        assertEquals(20, inv.getQuantity());
        assertEquals("IN", log.getMovementType());
        assertEquals(8, log.getChangeQuantity());
        verify(inventoryRepository).save(inv);
        verify(auditService).record(eq("STOCK_IN"), eq("INVENTORY"), eq(10L), anyString());
        verify(notificationService).notifyLowStock(inv);
    }

    @Test
    @DisplayName("Records OUT movement with negative StockLog delta")
    void testRecordStockOutDecreasesQuantity() {
        Inventory inv = buildInventory(10L, "B-100", 15);
        StockMovementRequest req = new StockMovementRequest();
        req.setInventoryId(10L);
        req.setMovementType("OUT");
        req.setChangeQuantity(6);
        req.setNotes("FEFO dispensing");

        when(inventoryRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(inv));
        when(stockLogRepository.save(any(StockLog.class))).thenAnswer(i -> i.getArgument(0));

        StockLog log = stockMovementService.recordMovement(req, 5L);

        assertEquals(9, inv.getQuantity());
        assertEquals("OUT", log.getMovementType());
        assertEquals(-6, log.getChangeQuantity());
        verify(inventoryRepository).save(inv);
        verify(auditService).record(eq("STOCK_OUT"), eq("INVENTORY"), eq(10L), anyString());
        verify(notificationService).notifyLowStock(inv);
    }

    @Test
    @DisplayName("Rejects OUT movement when requested quantity exceeds available stock")
    void testRecordStockOutInsufficientStockThrowsBadRequest() {
        Inventory inv = buildInventory(10L, "B-100", 4);
        StockMovementRequest req = new StockMovementRequest();
        req.setInventoryId(10L);
        req.setMovementType("OUT");
        req.setChangeQuantity(10);

        when(inventoryRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(inv));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> stockMovementService.recordMovement(req, 5L));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertEquals(4, inv.getQuantity());
        verify(inventoryRepository, never()).save(any());
        verify(stockLogRepository, never()).save(any());
    }

    @Test
    @DisplayName("Rejects unsupported movement types")
    void testRecordMovementInvalidTypeThrowsBadRequest() {
        StockMovementRequest req = new StockMovementRequest();
        req.setInventoryId(10L);
        req.setMovementType("TRANSFER");
        req.setChangeQuantity(2);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> stockMovementService.recordMovement(req, 5L));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(inventoryRepository, stockLogRepository);
    }
}

