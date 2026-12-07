package com.medistock.service;

import com.medistock.dto.ExpiredWriteOffRequest;
import com.medistock.dto.MedicineReturnDecisionRequest;
import com.medistock.dto.MedicineReturnRequest;
import com.medistock.entity.Inventory;
import com.medistock.entity.MedicineReturn;
import com.medistock.entity.Role;
import com.medistock.entity.StockLog;
import com.medistock.entity.Supplier;
import com.medistock.entity.User;
import com.medistock.repository.InventoryRepository;
import com.medistock.repository.MedicineReturnRepository;
import com.medistock.repository.StockLogRepository;
import com.medistock.repository.SupplierRepository;
import com.medistock.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MedicineReturnServiceTest {

    @Mock
    private MedicineReturnRepository returnRepository;

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private SupplierRepository supplierRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private StockLogRepository stockLogRepository;

    private MedicineReturnService medicineReturnService;

    @BeforeEach
    void setUp() {
        medicineReturnService = new MedicineReturnService(
                returnRepository,
                inventoryRepository,
                supplierRepository,
                userRepository,
                stockLogRepository
        );
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void mockAuthenticatedUser(String email, String roleName, Long userId) {
        Role role = new Role();
        role.setRoleName(roleName);

        User user = new User();
        user.setUserId(userId);
        user.setEmail(email);
        user.setRole(role);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(email, "N/A", List.of())
        );
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
    }

    @Test
    @DisplayName("Supplier creates PENDING supplier return for their own inventory")
    void testCreateReturnAsSupplierSucceeds() {
        mockAuthenticatedUser("sup@medistock.com", "SUPPLIER", 20L);

        Supplier supplier = new Supplier();
        supplier.setSupplierId(7L);
        supplier.setEmail("sup@medistock.com");
        supplier.setActive(true);

        Inventory inv = new Inventory();
        inv.setInventoryId(50L);
        inv.setSupplierId(7L);
        inv.setQuantity(25);

        MedicineReturnRequest req = new MedicineReturnRequest();
        req.setReturnType("SUPPLIER_RETURN");
        req.setInventoryId(50L);
        req.setReturnQuantity(5);
        req.setReturnReason("Damaged packaging");
        req.setMedicineCondition("DAMAGED");

        when(supplierRepository.findByEmailIgnoreCase("sup@medistock.com")).thenReturn(Optional.of(supplier));
        when(inventoryRepository.findById(50L)).thenReturn(Optional.of(inv));
        when(returnRepository.save(any(MedicineReturn.class))).thenAnswer(i -> i.getArgument(0));

        MedicineReturn created = medicineReturnService.createReturn(req);

        assertEquals("SUPPLIER_RETURN", created.getReturnType());
        assertEquals("PENDING", created.getReturnStatus());
        assertEquals("DAMAGED", created.getMedicineCondition());
        assertEquals(5, created.getReturnQuantity());
        assertEquals(7L, created.getSupplierId());
    }

    @Test
    @DisplayName("Supplier cannot submit return for another supplier's inventory batch")
    void testCreateReturnForOtherSupplierForbidden() {
        mockAuthenticatedUser("sup@medistock.com", "SUPPLIER", 20L);

        Supplier supplier = new Supplier();
        supplier.setSupplierId(7L);
        supplier.setActive(true);

        Inventory otherSupplierInv = new Inventory();
        otherSupplierInv.setInventoryId(51L);
        otherSupplierInv.setSupplierId(99L);
        otherSupplierInv.setQuantity(25);

        MedicineReturnRequest req = new MedicineReturnRequest();
        req.setReturnType("SUPPLIER_RETURN");
        req.setInventoryId(51L);
        req.setReturnQuantity(2);
        req.setReturnReason("Recall");
        req.setMedicineCondition("DEFECTIVE");

        when(supplierRepository.findByEmailIgnoreCase("sup@medistock.com")).thenReturn(Optional.of(supplier));
        when(inventoryRepository.findById(51L)).thenReturn(Optional.of(otherSupplierInv));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> medicineReturnService.createReturn(req));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(returnRepository, never()).save(any());
    }

    @Test
    @DisplayName("Pharmacist approving supplier return deducts stock and records StockLog")
    void testProcessReturnApproveDeductsStock() {
        mockAuthenticatedUser("pharm@medistock.com", "PHARMACIST", 12L);

        MedicineReturn pending = new MedicineReturn();
        pending.setReturnId(30L);
        pending.setReturnType("SUPPLIER_RETURN");
        pending.setReturnStatus("PENDING");
        pending.setInventoryId(50L);
        pending.setSupplierId(7L);
        pending.setReturnQuantity(6);

        Inventory inv = new Inventory();
        inv.setInventoryId(50L);
        inv.setSupplierId(7L);
        inv.setQuantity(20);

        MedicineReturnDecisionRequest decision = new MedicineReturnDecisionRequest();
        decision.setDecision("APPROVE");
        decision.setNotes("Verified damaged seals");

        when(returnRepository.findById(30L)).thenReturn(Optional.of(pending));
        when(inventoryRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(inv));
        when(returnRepository.save(any(MedicineReturn.class))).thenAnswer(i -> i.getArgument(0));

        MedicineReturn processed = medicineReturnService.processReturn(30L, decision);

        assertEquals("APPROVED", processed.getReturnStatus());
        assertEquals(14, inv.getQuantity());
        verify(inventoryRepository).save(inv);
        verify(stockLogRepository).save(any(StockLog.class));
    }

    @Test
    @DisplayName("Pharmacist rejecting supplier return leaves inventory untouched")
    void testProcessReturnRejectLeavesStockUnchanged() {
        mockAuthenticatedUser("pharm@medistock.com", "PHARMACIST", 12L);

        MedicineReturn pending = new MedicineReturn();
        pending.setReturnId(31L);
        pending.setReturnType("SUPPLIER_RETURN");
        pending.setReturnStatus("PENDING");
        pending.setInventoryId(50L);
        pending.setSupplierId(7L);
        pending.setReturnQuantity(6);

        MedicineReturnDecisionRequest decision = new MedicineReturnDecisionRequest();
        decision.setDecision("REJECT");
        decision.setNotes("Batch matches invoice");

        when(returnRepository.findById(31L)).thenReturn(Optional.of(pending));
        when(returnRepository.save(any(MedicineReturn.class))).thenAnswer(i -> i.getArgument(0));

        MedicineReturn processed = medicineReturnService.processReturn(31L, decision);

        assertEquals("REJECTED", processed.getReturnStatus());
        verifyNoInteractions(inventoryRepository, stockLogRepository);
    }

    @Test
    @DisplayName("Pharmacist write-off for expired batch approves immediately and deducts stock")
    void testWriteOffExpiredBatchSucceeds() {
        mockAuthenticatedUser("pharm@medistock.com", "PHARMACIST", 12L);

        Inventory expiredBatch = new Inventory();
        expiredBatch.setInventoryId(60L);
        expiredBatch.setSupplierId(7L);
        expiredBatch.setQuantity(10);
        expiredBatch.setExpiryDate(LocalDate.now().minusDays(5));

        ExpiredWriteOffRequest req = new ExpiredWriteOffRequest();
        req.setInventoryId(60L);
        req.setReturnQuantity(4);
        req.setReturnReason("Expired shelf stock disposal");
        req.setNotes("Incineration bin #2");

        when(inventoryRepository.findByIdForUpdate(60L)).thenReturn(Optional.of(expiredBatch));
        when(returnRepository.save(any(MedicineReturn.class))).thenAnswer(i -> {
            MedicineReturn mr = i.getArgument(0);
            mr.setReturnId(77L);
            return mr;
        });

        MedicineReturn saved = medicineReturnService.writeOffExpired(req);

        assertEquals("EXPIRED_WRITE_OFF", saved.getReturnType());
        assertEquals("APPROVED", saved.getReturnStatus());
        assertEquals("EXPIRED", saved.getMedicineCondition());
        assertEquals(6, expiredBatch.getQuantity());
        verify(inventoryRepository).save(expiredBatch);
        verify(stockLogRepository).save(any(StockLog.class));
    }

    @Test
    @DisplayName("Rejects expired write-off for unexpired inventory batch")
    void testWriteOffUnexpiredBatchThrowsBadRequest() {
        mockAuthenticatedUser("pharm@medistock.com", "PHARMACIST", 12L);

        Inventory activeBatch = new Inventory();
        activeBatch.setInventoryId(61L);
        activeBatch.setQuantity(10);
        activeBatch.setExpiryDate(LocalDate.now().plusDays(30));

        ExpiredWriteOffRequest req = new ExpiredWriteOffRequest();
        req.setInventoryId(61L);
        req.setReturnQuantity(2);
        req.setReturnReason("Disposal");

        when(inventoryRepository.findByIdForUpdate(61L)).thenReturn(Optional.of(activeBatch));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> medicineReturnService.writeOffExpired(req));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertEquals(10, activeBatch.getQuantity());
        verify(returnRepository, never()).save(any());
        verify(stockLogRepository, never()).save(any());
    }

    @Test
    @DisplayName("Supplier getAllReturns only queries SUPPLIER_RETURN records")
    void testGetAllReturnsAsSupplierExcludesWriteOffs() {
        mockAuthenticatedUser("sup@medistock.com", "SUPPLIER", 20L);

        Supplier supplier = new Supplier();
        supplier.setSupplierId(7L);
        supplier.setActive(true);

        when(supplierRepository.findByEmailIgnoreCase("sup@medistock.com")).thenReturn(Optional.of(supplier));
        when(returnRepository.findBySupplierIdAndReturnTypeOrderByCreatedAtDesc(7L, "SUPPLIER_RETURN"))
                .thenReturn(List.of());

        medicineReturnService.getAllReturns();

        verify(returnRepository).findBySupplierIdAndReturnTypeOrderByCreatedAtDesc(7L, "SUPPLIER_RETURN");
        verify(returnRepository, never()).findAllByOrderByCreatedAtDesc();
    }
}

