package com.example.Credit.management.services;

import com.example.Credit.management.Model.User;
import com.example.Credit.management.Repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TenantPortfolioImportServiceTest {
    @Mock private TenantPortfolioImportRepository importRepository;
    @Mock private TenantPortfolioImportRowRepository rowRepository;
    @Mock private UserRepository userRepository;
    @Mock private TenantPropertyRepository propertyRepository;
    @Mock private TenantUnitRepository unitRepository;
    @Mock private TenantResidentRepository residentRepository;
    @Mock private TenantLeaseRepository leaseRepository;

    private TenantPortfolioImportService service;

    @BeforeEach
    void setUp() {
        service = new TenantPortfolioImportService(importRepository, rowRepository, userRepository,
                propertyRepository, unitRepository, residentRepository, leaseRepository, new ObjectMapper());
    }

    @Test
    void rejectsEmptyFileWithoutAccessingRepositories() {
        MockMultipartFile file = new MockMultipartFile("file", "portfolio.csv", "text/csv", new byte[0]);
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.upload("owner@example.com", file));
        assertEquals(400, exception.getStatusCode().value());
        verifyNoInteractions(importRepository, rowRepository, userRepository, propertyRepository,
                unitRepository, residentRepository, leaseRepository);
    }

    @Test
    void rejectsUnsupportedFileTypeWithoutAccessingRepositories() {
        MockMultipartFile file = new MockMultipartFile("file", "portfolio.txt", "text/plain", "sample data".getBytes());
        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.upload("owner@example.com", file));
        assertEquals(400, exception.getStatusCode().value());
        verifyNoInteractions(importRepository, rowRepository, userRepository, propertyRepository,
                unitRepository, residentRepository, leaseRepository);
    }

    @Test
    void stagesValidCsvWithoutCreatingLivePortfolioRecords() {
        User owner = new User();
        owner.setId(42L);
        owner.setEmail("owner@example.com");
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(importRepository.existsByOwner_IdAndFileSha256(eq(42L), any())).thenReturn(false);
        when(importRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(propertyRepository.findByOwner_IdOrderByCreatedAtDesc(42L)).thenReturn(List.of());
        when(residentRepository.findByOwner_IdOrderByCreatedAtDesc(42L)).thenReturn(List.of());

        String csv = "Property Name,Property Type,County,Town,Unit Number,Monthly Rent,Deposit Amount,Resident Name,Identification Type,Identification Number,Phone Number,Email\n"
                + "Sunrise Apartments,RESIDENTIAL,Nakuru,Nakuru,A01,12000,12000,John Kamau,NATIONAL_ID,12345678,0712345678,john@example.com\n";
        MockMultipartFile file = new MockMultipartFile("file", "portfolio.csv", "text/csv", csv.getBytes());

        var response = service.upload("owner@example.com", file);

        assertEquals(1, response.totalRows());
        assertEquals(1, response.validRows());
        assertEquals(0, response.warningRows());
        assertEquals(0, response.errorRows());
        assertEquals("READY_FOR_REVIEW", response.status().name());
        verify(importRepository, times(2)).save(any());
        verify(rowRepository).saveAll(argThat(rows -> ((java.util.Collection<?>) rows).size() == 1));
        verify(propertyRepository, never()).save(any());
        verify(unitRepository, never()).save(any());
        verify(residentRepository, never()).save(any());
        verify(leaseRepository, never()).save(any());
    }

    @Test
    void rejectsDuplicateUploadForSameOwner() {
        User owner = new User();
        owner.setId(42L);
        owner.setEmail("owner@example.com");
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(importRepository.existsByOwner_IdAndFileSha256(eq(42L), any())).thenReturn(true);

        MockMultipartFile file = new MockMultipartFile("file", "portfolio.csv", "text/csv",
                "Property Name,Unit Number\nSunrise Apartments,A01\n".getBytes());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.upload("owner@example.com", file));

        assertEquals(409, exception.getStatusCode().value());
        verify(importRepository, never()).save(any());
        verifyNoInteractions(rowRepository, propertyRepository, unitRepository, residentRepository, leaseRepository);
    }

    @Test
    void rejectsUploadWhenAuthenticatedOwnerCannotBeFound() {
        when(userRepository.findByEmail("missing@example.com")).thenReturn(Optional.empty());
        MockMultipartFile file = new MockMultipartFile("file", "portfolio.csv", "text/csv",
                "Property Name,Unit Number\nSunrise Apartments,A01\n".getBytes());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.upload("missing@example.com", file));

        assertEquals(401, exception.getStatusCode().value());
        verifyNoInteractions(importRepository, rowRepository, propertyRepository, unitRepository,
                residentRepository, leaseRepository);
    }


    @Test
    void stagesInvalidKenyanPhoneNumberAsWarning() {
        User owner = new User();
        owner.setId(42L);
        owner.setEmail("owner@example.com");
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(importRepository.existsByOwner_IdAndFileSha256(eq(42L), any())).thenReturn(false);
        when(importRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(propertyRepository.findByOwner_IdOrderByCreatedAtDesc(42L)).thenReturn(List.of());
        when(residentRepository.findByOwner_IdOrderByCreatedAtDesc(42L)).thenReturn(List.of());

        String csv = "Property Name,Property Type,County,Town,Unit Number,Monthly Rent,Deposit Amount,Resident Name,Identification Type,Identification Number,Phone Number,Email\n"
                + "Sunrise Apartments,RESIDENTIAL,Nakuru,Nakuru,A01,12000,12000,John Kamau,NATIONAL_ID,12345678,12345,john@example.com\n";
        MockMultipartFile file = new MockMultipartFile("file", "portfolio.csv", "text/csv", csv.getBytes());

        var response = service.upload("owner@example.com", file);

        assertEquals(1, response.totalRows());
        assertEquals(0, response.validRows());
        assertEquals(1, response.warningRows());
        assertEquals(0, response.errorRows());
        assertEquals("READY_FOR_REVIEW", response.status().name());
        verify(rowRepository).saveAll(argThat(rows -> {
            java.util.Collection<?> staged = (java.util.Collection<?>) rows;
            if (staged.size() != 1) return false;
            com.example.Credit.management.Model.TenantPortfolioImportRow row = (com.example.Credit.management.Model.TenantPortfolioImportRow) staged.iterator().next();
            return row.getStatus() == com.example.Credit.management.Model.TenantPortfolioImportRow.RowStatus.WARNING
                    && row.getIssuesJson().contains("Phone number must be a valid Kenyan mobile number");
        }));
        verify(propertyRepository, never()).save(any());
        verify(unitRepository, never()).save(any());
        verify(residentRepository, never()).save(any());
        verify(leaseRepository, never()).save(any());
    }

}
