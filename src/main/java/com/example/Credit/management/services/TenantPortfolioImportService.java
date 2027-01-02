package com.example.Credit.management.services;

import com.example.Credit.management.DTO.TenantPortfolioImportResponse;
import com.example.Credit.management.Model.*;
import com.example.Credit.management.Repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.csv.*;
import org.apache.poi.ss.usermodel.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;

@Service
public class TenantPortfolioImportService {
    private final TenantPortfolioImportRepository importRepository;
    private final TenantPortfolioImportRowRepository rowRepository;
    private final UserRepository userRepository;
    private final TenantPropertyRepository propertyRepository;
    private final TenantUnitRepository unitRepository;
    private final TenantResidentRepository residentRepository;
    private final TenantLeaseRepository leaseRepository;
    private final ObjectMapper objectMapper;
    public TenantPortfolioImportService(TenantPortfolioImportRepository importRepository, TenantPortfolioImportRowRepository rowRepository, UserRepository userRepository, TenantPropertyRepository propertyRepository, TenantUnitRepository unitRepository, TenantResidentRepository residentRepository, TenantLeaseRepository leaseRepository, ObjectMapper objectMapper) {
        this.importRepository = importRepository; this.rowRepository = rowRepository; this.userRepository = userRepository; this.propertyRepository = propertyRepository; this.unitRepository = unitRepository; this.residentRepository = residentRepository; this.leaseRepository = leaseRepository; this.objectMapper = objectMapper;
    }
    @Transactional
    public TenantPortfolioImportResponse upload(String email, MultipartFile file) {
        if (file == null || file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please select a non-empty Excel or CSV file.");
        if (file.getSize() > 10L * 1024 * 1024) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Portfolio import files must not exceed 10 MB.");
        String filename = Optional.ofNullable(file.getOriginalFilename()).orElse("portfolio-upload");
        String lower = filename.toLowerCase(Locale.ROOT);
        TenantPortfolioImport.FileType type;
        if (lower.endsWith(".xlsx")) type = TenantPortfolioImport.FileType.XLSX;
        else if (lower.endsWith(".csv")) type = TenantPortfolioImport.FileType.CSV;
        else throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only .xlsx and .csv files are supported.");
        User owner = userRepository.findByEmail(email).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authenticated user was not found."));
        try {
            byte[] bytes = file.getBytes();
            String hash = sha256(bytes);
            if (importRepository.existsByOwner_IdAndFileSha256(owner.getId(), hash)) throw new ResponseStatusException(HttpStatus.CONFLICT, "This file has already been uploaded to your account.");
            List<String> headers = new ArrayList<>();
            List<Map<String,String>> records = type == TenantPortfolioImport.FileType.XLSX ? readExcel(bytes, headers) : readCsv(bytes, headers);
            if (headers.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The file does not contain a header row.");
            validateImportHeaders(headers);
            if (records.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The file contains headers but no data rows.");
            if (records.size() > 5000) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "A portfolio import cannot contain more than 5,000 data rows.");
            Map<String,String> mapping = suggestMapping(headers);
            TenantPortfolioImport session = new TenantPortfolioImport();
            session.setOwner(owner); session.setOriginalFilename(filename); session.setFileType(type); session.setFileSha256(hash); session.setFileSizeBytes((long) bytes.length);
            session.setHeadersJson(objectMapper.writeValueAsString(headers)); session.setMappingJson(objectMapper.writeValueAsString(mapping));
            session.setTotalRows(records.size()); session.setValidRows(0); session.setWarningRows(records.size()); session.setErrorRows(0);
            session.setStatus(TenantPortfolioImport.ImportStatus.READY_FOR_REVIEW);
            session = importRepository.save(session);
            List<TenantPortfolioImportRow> staged = new ArrayList<>();
            int rowNumber = 1, validRows = 0, warningRows = 0;
            for (Map<String,String> record : records) {
                TenantPortfolioImportRow row = new TenantPortfolioImportRow();
                row.setPortfolioImport(session); row.setRowNumber(rowNumber++);
                row.setRawDataJson(objectMapper.writeValueAsString(record));
                row.setNormalizedDataJson(objectMapper.writeValueAsString(normalizeRecord(record, mapping)));
                List<String> issues = initialIssues(record, mapping);
                analyseMatches(row, normalizeRecord(record, mapping), owner.getId(), issues);
                row.setStatus(issues.isEmpty() ? TenantPortfolioImportRow.RowStatus.VALID : TenantPortfolioImportRow.RowStatus.WARNING);
                row.setRowDecision(TenantPortfolioImportRow.RowDecision.REVIEW);
                row.setIssuesJson(objectMapper.writeValueAsString(issues));
                if (issues.isEmpty()) validRows++; else warningRows++;
                staged.add(row);
            }
            rowRepository.saveAll(staged);
            session.setValidRows(validRows); session.setWarningRows(warningRows);
            session = importRepository.save(session);
            session.setValidRows(validRows); session.setWarningRows(warningRows);
            return toResponse(session);
        } catch (ResponseStatusException ex) { throw ex; }
        catch (Exception ex) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unable to read the uploaded file: " + ex.getMessage()); }
    }
    @Transactional(readOnly = true)
    public List<TenantPortfolioImportResponse> list(String email) {
        User owner = userRepository.findByEmail(email).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authenticated user was not found."));
        return importRepository.findByOwner_IdOrderByCreatedAtDesc(owner.getId()).stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public TenantPortfolioImportResponse get(String email, Long importId) {
        return toResponse(findOwnedImport(email, importId));
    }

    @Transactional(readOnly = true)
    public List<com.example.Credit.management.DTO.TenantPortfolioImportRowResponse> getRows(String email, Long importId) {
        TenantPortfolioImport session = findOwnedImport(email, importId);
        return rowRepository.findByPortfolioImport_IdOrderByRowNumberAsc(session.getId()).stream().map(row -> new com.example.Credit.management.DTO.TenantPortfolioImportRowResponse(row.getId(), row.getRowNumber(), row.getRawDataJson(), row.getNormalizedDataJson(), row.getStatus(), row.getRowDecision(), row.getIssuesJson(), row.getMatchedPropertyId(), row.getMatchedUnitId(), row.getMatchedResidentId(), row.getMatchedLeaseId(), row.getCreatedPropertyId(), row.getCreatedUnitId(), row.getCreatedResidentId(), row.getCreatedLeaseId())).toList();
    }


    @Transactional
    public com.example.Credit.management.DTO.TenantPortfolioImportRowResponse updateRowDecision(
            String email,
            Long importId,
            Long rowId,
            com.example.Credit.management.DTO.TenantPortfolioImportRowDecisionRequest request) {

        if (request == null || request.decision() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A row decision is required.");
        }

        User owner = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Authenticated user was not found."));

        TenantPortfolioImport session = importRepository
                .findByIdAndOwner_IdForUpdate(importId, owner.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Portfolio import was not found."));

        if (session.getStatus() != TenantPortfolioImport.ImportStatus.UPLOADED
                && session.getStatus() != TenantPortfolioImport.ImportStatus.READY_FOR_REVIEW) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This import status does not allow row decisions.");
        }

        TenantPortfolioImportRow row = rowRepository
                .findByPortfolioImport_IdOrderByRowNumberAsc(session.getId())
                .stream()
                .filter(r -> r.getId().equals(rowId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Import row was not found."));

        if (row.getStatus() == TenantPortfolioImportRow.RowStatus.COMMITTED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A committed row cannot be changed.");
        }

        TenantPortfolioImportRow.RowDecision decision = request.decision();

        List<String> blockingIssues = new ArrayList<>();
        List<String> validationIssues = new ArrayList<>();

        try {
            Map<String, String> mapping = objectMapper.readValue(
                    session.getMappingJson(),
                    new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {});

            /*
             * Always prefer saved normalized data.
             * This preserves manually edited values.
             */
            Map<String, String> rowData;

            if (row.getNormalizedDataJson() != null
                    && !row.getNormalizedDataJson().isBlank()) {

                rowData = objectMapper.readValue(
                        row.getNormalizedDataJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {});

            } else {

                Map<String, String> raw = objectMapper.readValue(
                        row.getRawDataJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {});

                rowData = normalizeRecord(raw, mapping);
            }

            // Ensure all supported fields exist.
            for (String field : portfolioImportFields()) {
                rowData.putIfAbsent(field, "");
            }

            // Reset previous match references before re-evaluating this row.
            row.setMatchedPropertyId(null);
            row.setMatchedUnitId(null);
            row.setMatchedResidentId(null);
            row.setMatchedLeaseId(null);

            blockingIssues = validateNormalizedData(rowData, mapping.keySet());

            /*
             * MERGE can satisfy missing association fields through
             * explicitly selected existing records.
             */
            if (decision == TenantPortfolioImportRow.RowDecision.MERGE) {

                if (request.matchedPropertyId() != null
                        || request.matchedUnitId() != null) {

                    blockingIssues.removeIf(issue ->
                            issue.equals("Provide a property name or property code.")
                                    || issue.equals("Map a property name or property code to associate units with a property.")
                                    || issue.equals("Provide or map a property name or property code to associate units with a property."));
                }

                if (request.matchedUnitId() != null) {

                    blockingIssues.removeIf(issue ->
                            issue.equals("Unit number is missing.")
                                    || issue.equals("Map a unit number to associate lease records.")
                                    || issue.equals("Provide or map a unit number to associate lease records."));
                }

                if (request.matchedResidentId() != null) {

                    blockingIssues.removeIf(issue ->
                            issue.equals("Resident name is missing.")
                                    || issue.equals("Map a resident name or identification number to associate lease records.")
                                    || issue.equals("Provide or map a resident name or identification number to associate lease records."));
                }
            }

            /*
             * Determine the entity groups represented by this row.
             * Mapping and manually edited values are both considered.
             */
            boolean propertyMappedForCreation =
                    mapping.containsKey("property_name")
                            || mapping.containsKey("property_code")
                            || mapping.containsKey("property_type")
                            || !clean(rowData.get("property_name")).isBlank()
                            || !clean(rowData.get("property_code")).isBlank()
                            || !clean(rowData.get("property_type")).isBlank();

            boolean unitMapped =
                    mapping.containsKey("unit_number")
                            || mapping.containsKey("unit_type")
                            || mapping.containsKey("floor")
                            || mapping.containsKey("monthly_rent")
                            || mapping.containsKey("deposit_amount")
                            || !clean(rowData.get("unit_number")).isBlank()
                            || !clean(rowData.get("unit_type")).isBlank()
                            || !clean(rowData.get("floor")).isBlank()
                            || !clean(rowData.get("monthly_rent")).isBlank()
                            || !clean(rowData.get("deposit_amount")).isBlank();

            boolean residentMapped =
                    mapping.containsKey("resident_name")
                            || mapping.containsKey("identification_type")
                            || mapping.containsKey("identification_number")
                            || mapping.containsKey("phone_number")
                            || mapping.containsKey("email")
                            || !clean(rowData.get("resident_name")).isBlank()
                            || !clean(rowData.get("identification_type")).isBlank()
                            || !clean(rowData.get("identification_number")).isBlank()
                            || !clean(rowData.get("phone_number")).isBlank()
                            || !clean(rowData.get("email")).isBlank();

            /*
             * Additional CREATE validations.
             */
            if (decision == TenantPortfolioImportRow.RowDecision.CREATE) {

                if (propertyMappedForCreation
                        && clean(rowData.get("property_name")).isBlank()
                        && clean(rowData.get("property_code")).isBlank()) {

                    blockingIssues.add(
                            "Property name or property code is required when creating a property.");
                }

                if (unitMapped
                        && clean(rowData.get("unit_number")).isBlank()) {

                    blockingIssues.add(
                            "Unit number is required when creating a unit.");
                }

                if (unitMapped
                        && clean(rowData.get("monthly_rent")).isBlank()) {

                    blockingIssues.add(
                            "Monthly rent is required when creating a new unit.");
                }

                if (residentMapped) {

                    if (clean(rowData.get("resident_name")).isBlank()) {
                        blockingIssues.add(
                                "Resident full name is required when creating a resident.");
                    }

                    if (clean(rowData.get("identification_type")).isBlank()) {
                        blockingIssues.add(
                                "Identification type must be NATIONAL_ID or PASSPORT.");
                    }

                    if (clean(rowData.get("identification_number")).isBlank()) {
                        blockingIssues.add(
                                "Identification number is required when creating a resident.");
                    }

                    if (clean(rowData.get("phone_number")).isBlank()) {
                        blockingIssues.add(
                                "Phone number is required when creating a resident.");
                    }
                }
            }

            validationIssues = new ArrayList<>(blockingIssues);

            /*
             * Detect exact and possible existing records using edited values.
             */
            analyseMatches(
                    row,
                    rowData,
                    owner.getId(),
                    validationIssues);

            /*
             * Persist normalized data without rebuilding it from raw spreadsheet data.
             */
            row.setNormalizedDataJson(
                    objectMapper.writeValueAsString(rowData));

            row.setIssuesJson(
                    objectMapper.writeValueAsString(validationIssues));

        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unable to validate this import row: " + ex.getMessage());
        }

        /*
         * CREATE and MERGE must not proceed with blocking validation errors.
         */
        if ((decision == TenantPortfolioImportRow.RowDecision.CREATE
                || decision == TenantPortfolioImportRow.RowDecision.MERGE)
                && !blockingIssues.isEmpty()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Resolve the row validation errors before accepting this decision: "
                            + String.join("; ", blockingIssues));
        }

        /*
         * MERGE must specify at least one existing record.
         */
        if (decision == TenantPortfolioImportRow.RowDecision.MERGE
                && request.matchedPropertyId() == null
                && request.matchedUnitId() == null
                && request.matchedResidentId() == null) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Select at least one existing property, unit or resident to merge.");
        }

        /*
         * CREATE must not duplicate an exact existing match.
         */
        if (decision == TenantPortfolioImportRow.RowDecision.CREATE
                && (row.getMatchedPropertyId() != null
                || row.getMatchedUnitId() != null
                || row.getMatchedResidentId() != null)) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "An exact existing record match was detected. Choose MERGE or SKIP.");
        }

        /*
         * Validate explicitly selected MERGE records against the owner.
         */
        if (decision == TenantPortfolioImportRow.RowDecision.MERGE) {

            Long propertyId = request.matchedPropertyId();
            Long unitId = request.matchedUnitId();
            Long residentId = request.matchedResidentId();

            TenantProperty property = null;
            TenantUnit unit = null;

            if (propertyId != null) {

                property = propertyRepository
                        .findByIdAndOwner_Id(propertyId, owner.getId())
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.BAD_REQUEST,
                                "Selected property is not in your portfolio."));
            }

            if (unitId != null) {

                unit = unitRepository.findById(unitId)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.BAD_REQUEST,
                                "Selected unit was not found."));

                if (unit.getProperty() == null
                        || unit.getProperty().getOwner() == null
                        || !unit.getProperty().getOwner().getId().equals(owner.getId())) {

                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Selected unit is not in your portfolio.");
                }

                if (property != null
                        && !unit.getProperty().getId().equals(property.getId())) {

                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "The selected unit does not belong to the selected property.");
                }

                // The selected unit determines its parent property.
                property = unit.getProperty();
                propertyId = property.getId();
            }

            if (residentId != null) {

                residentRepository.findByIdAndOwner_Id(residentId, owner.getId())
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.BAD_REQUEST,
                                "Selected resident is not in your portfolio."));
            }

            row.setMatchedPropertyId(propertyId);
            row.setMatchedUnitId(unitId);
            row.setMatchedResidentId(residentId);
        }

        /*
         * Apply the requested row decision.
         */
        row.setRowDecision(decision);

        switch (decision) {

            case SKIP:
                row.setMatchedPropertyId(null);
                row.setMatchedUnitId(null);
                row.setMatchedResidentId(null);
                row.setMatchedLeaseId(null);
                row.setStatus(TenantPortfolioImportRow.RowStatus.SKIPPED);
                break;

            case REVIEW:
                row.setStatus(TenantPortfolioImportRow.RowStatus.WARNING);
                break;

            case CREATE:
            case MERGE:
                row.setStatus(TenantPortfolioImportRow.RowStatus.VALID);
                break;

            default:
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Unsupported import row decision.");
        }

        row = rowRepository.save(row);

        refreshImportCounts(session);

        return toRowResponse(row);
    }


    @Transactional
    public com.example.Credit.management.DTO.TenantPortfolioImportRowResponse updateRowData(
            String email,
            Long importId,
            Long rowId,
            com.example.Credit.management.DTO.TenantPortfolioImportRowDataRequest request) {

        if (request == null || request.data() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Edited row data is required.");
        }

        User owner = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Authenticated user was not found."));

        TenantPortfolioImport session = importRepository
                .findByIdAndOwner_IdForUpdate(importId, owner.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Portfolio import was not found."));

        if (session.getStatus() != TenantPortfolioImport.ImportStatus.UPLOADED
                && session.getStatus() != TenantPortfolioImport.ImportStatus.READY_FOR_REVIEW) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This import no longer allows row editing.");
        }

        TenantPortfolioImportRow row = rowRepository
                .findByPortfolioImport_IdOrderByRowNumberAsc(session.getId())
                .stream()
                .filter(r -> r.getId().equals(rowId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Import row was not found."));

        if (row.getStatus() == TenantPortfolioImportRow.RowStatus.COMMITTED
                || row.getStatus() == TenantPortfolioImportRow.RowStatus.SKIPPED
                || row.getRowDecision() == TenantPortfolioImportRow.RowDecision.SKIP) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Committed or skipped rows cannot be edited.");
        }

        Set<String> allowedFields = portfolioImportFields();

        try {
            Map<String, String> normalized = new LinkedHashMap<>();

            if (row.getNormalizedDataJson() != null
                    && !row.getNormalizedDataJson().isBlank()) {
                normalized = objectMapper.readValue(
                        row.getNormalizedDataJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {});
            }

            for (String field : allowedFields) {
                normalized.putIfAbsent(field, "");
            }

            for (Map.Entry<String, String> entry : request.data().entrySet()) {

                String field = entry.getKey();

                if (!allowedFields.contains(field)) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Unsupported import field: " + field);
                }

                normalized.put(field, clean(entry.getValue()));
            }

            Map<String, String> mapping = objectMapper.readValue(
                    session.getMappingJson(),
                    new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {});

            Map<String, String> raw = objectMapper.readValue(
                    row.getRawDataJson(),
                    new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {});

            /*
             * Synchronize edited mapped values back to their original spreadsheet
             * columns. Unmapped edited fields remain safely stored in normalizedDataJson.
             */
            for (Map.Entry<String, String> mappingEntry : mapping.entrySet()) {

                String field = mappingEntry.getKey();
                String header = mappingEntry.getValue();

                if (header != null && normalized.containsKey(field)) {
                    raw.put(header, clean(normalized.get(field)));
                }
            }

            List<String> issues = validateNormalizedData(normalized, mapping.keySet());

            row.setMatchedPropertyId(null);
            row.setMatchedUnitId(null);
            row.setMatchedResidentId(null);
            row.setMatchedLeaseId(null);

            analyseMatches(row, normalized, owner.getId(), issues);

            row.setRawDataJson(objectMapper.writeValueAsString(raw));
            row.setNormalizedDataJson(objectMapper.writeValueAsString(normalized));
            row.setIssuesJson(objectMapper.writeValueAsString(issues));

            // Any data edit invalidates the previous decision and requires review.
            row.setRowDecision(TenantPortfolioImportRow.RowDecision.REVIEW);

            row.setStatus(issues.isEmpty()
                    ? TenantPortfolioImportRow.RowStatus.VALID
                    : TenantPortfolioImportRow.RowStatus.WARNING);

            row = rowRepository.save(row);

            refreshImportCounts(session);

            return toRowResponse(row);

        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unable to save edited import row: " + ex.getMessage());
        }
    }


    @Transactional
    public TenantPortfolioImportResponse approve(String email, Long importId) {
        User owner = userRepository.findByEmail(email).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authenticated user was not found."));
        TenantPortfolioImport session = importRepository.findByIdAndOwner_IdForUpdate(importId, owner.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Portfolio import was not found."));
        if (session.getStatus() != TenantPortfolioImport.ImportStatus.READY_FOR_REVIEW) throw new ResponseStatusException(HttpStatus.CONFLICT, "Only imports ready for review can be approved. Current status: " + session.getStatus());
        List<TenantPortfolioImportRow> rows = rowRepository.findByPortfolioImport_IdOrderByRowNumberAsc(session.getId());
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "There are no rows to approve.");
        List<Integer> undecided = rows.stream().filter(r -> r.getRowDecision() == TenantPortfolioImportRow.RowDecision.REVIEW).map(TenantPortfolioImportRow::getRowNumber).toList();
        if (!undecided.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Review or skip every remaining row before approval. Rows: " + undecided);
        int properties = 0, units = 0, residents = 0, leases = 0;
        Map<String,TenantProperty> importedProperties = new HashMap<>();
        Map<String,TenantUnit> importedUnits = new HashMap<>();
        Map<String,TenantResident> importedResidents = new HashMap<>();
        for (TenantPortfolioImportRow row : rows) {
            if (row.getRowDecision() == TenantPortfolioImportRow.RowDecision.SKIP) {
                row.setStatus(TenantPortfolioImportRow.RowStatus.SKIPPED);
                continue;
            }
            if (row.getRowDecision() != TenantPortfolioImportRow.RowDecision.CREATE && row.getRowDecision() != TenantPortfolioImportRow.RowDecision.MERGE) throw new ResponseStatusException(HttpStatus.CONFLICT, "Row " + row.getRowNumber() + " has an unsupported decision.");
            try {
                int[] created = commitImportRow(session, row, importedProperties, importedUnits, importedResidents);
                properties += created[0]; units += created[1]; residents += created[2]; leases += created[3];
                row.setStatus(TenantPortfolioImportRow.RowStatus.COMMITTED);
            } catch (ResponseStatusException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Import row " + row.getRowNumber() + " could not be committed: " + ex.getMessage());
            }
        }
        rowRepository.saveAll(rows);
        session.setCreatedProperties(properties); session.setCreatedUnits(units); session.setCreatedResidents(residents); session.setCreatedLeases(leases);
        session.setApprovedAt(java.time.LocalDateTime.now()); session.setCompletedAt(java.time.LocalDateTime.now());
        session.setStatus(TenantPortfolioImport.ImportStatus.COMPLETED); session.setErrorMessage(null);
        return toResponse(importRepository.save(session));
    }
    private int[] commitImportRow(TenantPortfolioImport session, TenantPortfolioImportRow row, Map<String,TenantProperty> importedProperties, Map<String,TenantUnit> importedUnits, Map<String,TenantResident> importedResidents) throws Exception {
        Map<String,String> data = objectMapper.readValue(row.getNormalizedDataJson(), new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String,String>>() {});
        User owner = session.getOwner(); Long ownerId = owner.getId(); int[] created = new int[4];
        TenantProperty property = null; TenantUnit unit = null; TenantResident resident = null;
        if (row.getMatchedPropertyId() != null) property = propertyRepository.findByIdAndOwner_Id(row.getMatchedPropertyId(), ownerId).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected property is no longer available in your portfolio."));
        if (row.getMatchedUnitId() != null) { unit = unitRepository.findById(row.getMatchedUnitId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected unit no longer exists.")); if (!unit.getProperty().getOwner().getId().equals(ownerId) || (property != null && !unit.getProperty().getId().equals(property.getId()))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected unit does not belong to the selected property."); property = unit.getProperty(); }
        if (row.getMatchedResidentId() != null) resident = residentRepository.findByIdAndOwner_Id(row.getMatchedResidentId(), ownerId).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected resident is no longer available in your portfolio."));
        String importedPropertyCode = clean(data.get("property_code")); String importedPropertyName = clean(data.get("property_name"));
        if (property != null && !importedPropertyCode.isBlank() && !clean(property.getPropertyCode()).equalsIgnoreCase(importedPropertyCode)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected property code does not match the imported property code.");
        if (property != null && !importedPropertyName.isBlank() && !clean(property.getName()).equalsIgnoreCase(importedPropertyName)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected property name does not match the imported property name.");
        String importedUnitNumber = clean(data.get("unit_number"));
        if (unit != null && !importedUnitNumber.isBlank() && !clean(unit.getUnitNumber()).equalsIgnoreCase(importedUnitNumber)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected unit number does not match the imported unit number.");
        String importedIdType = clean(data.get("identification_type")); String importedIdNumber = clean(data.get("identification_number"));
        if (resident != null && !importedIdType.isBlank() && (resident.getIdentificationType() == null || !resident.getIdentificationType().name().equalsIgnoreCase(importedIdType))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected resident identification type does not match the imported identification type.");
        if (resident != null && !importedIdNumber.isBlank() && !clean(resident.getIdentificationNumber()).equalsIgnoreCase(importedIdNumber)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected resident identification number does not match the imported identification number.");
        if (resident != null && importedIdType.isBlank() && importedIdNumber.isBlank() && !clean(data.get("resident_name")).isBlank() && !clean(resident.getFullName()).equalsIgnoreCase(clean(data.get("resident_name")))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected resident name does not match the imported resident name.");
        boolean propertyMapped = data.containsKey("property_name") || data.containsKey("property_code") || data.containsKey("property_type");
        boolean unitMapped = data.containsKey("unit_number") || data.containsKey("unit_type") || data.containsKey("floor") || data.containsKey("monthly_rent") || data.containsKey("deposit_amount");
        boolean residentMapped = data.containsKey("resident_name") || data.containsKey("identification_type") || data.containsKey("identification_number") || data.containsKey("phone_number") || data.containsKey("email");
        String startText = clean(data.get("lease_start_date")), endText = clean(data.get("lease_end_date"));
        boolean hasLeaseDates = !startText.isBlank() || !endText.isBlank();
        if (property == null && propertyMapped) {
            String propertyCodeKey = clean(data.get("property_code")); String propertyKey = propertyCodeKey.isBlank() ? ("NAME:" + clean(data.get("property_name")).toLowerCase(Locale.ROOT) + "|" + clean(data.get("county")).toLowerCase(Locale.ROOT) + "|" + clean(data.get("town")).toLowerCase(Locale.ROOT) + "|" + clean(data.get("address")).toLowerCase(Locale.ROOT)) : "CODE:" + propertyCodeKey.toLowerCase(Locale.ROOT);
            property = importedProperties.get(propertyKey);
            if (property == null) {
            String name = clean(data.get("property_name")); if (name.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Property name is required when creating a property.");
            TenantProperty createdProperty = new TenantProperty(); createdProperty.setOwner(owner); createdProperty.setName(name);
            String code = clean(data.get("property_code")); createdProperty.setPropertyCode(code.isBlank() ? ("IMP-" + session.getId() + "-" + row.getRowNumber()) : code);
            String type = clean(data.get("property_type")); createdProperty.setPropertyType(type.isBlank() ? TenantProperty.PropertyType.OTHER : TenantProperty.PropertyType.valueOf(type.toUpperCase(Locale.ROOT).replace(" ","_").replace("-","_")));
            createdProperty.setCounty(clean(data.get("county"))); createdProperty.setTown(clean(data.get("town"))); createdProperty.setAddress(clean(data.get("address")));
            property = propertyRepository.saveAndFlush(createdProperty); row.setCreatedPropertyId(property.getId()); created[0]++;
            importedProperties.put(propertyKey, property);
            }
            if (property != null) row.setCreatedPropertyId(property.getId());
        }
        if (unit == null && unitMapped) {
            String unitNumberKey = clean(data.get("unit_number")); String unitKey = property == null ? "" : property.getId() + "|" + unitNumberKey.toLowerCase(Locale.ROOT);
            unit = importedUnits.get(unitKey);
            if (unit == null) {
            if (property == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A property must be selected or created before importing its units.");
            String number = clean(data.get("unit_number")); if (number.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unit number is required.");
            if (unitRepository.existsByProperty_IdAndUnitNumberIgnoreCase(property.getId(), number)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Unit " + number + " already exists under property " + property.getName() + ". Select the existing unit to merge.");
            String rentText = clean(data.get("monthly_rent")).replace(",",""); if (rentText.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Monthly rent is required when creating a unit.");
            TenantUnit newUnit = new TenantUnit(); newUnit.setProperty(property); newUnit.setUnitNumber(number); newUnit.setFloor(clean(data.get("floor"))); newUnit.setUnitType(clean(data.get("unit_type"))); newUnit.setMonthlyRent(new java.math.BigDecimal(rentText));
            String depositText = clean(data.get("deposit_amount")).replace(",",""); newUnit.setDepositAmount(depositText.isBlank() ? java.math.BigDecimal.ZERO : new java.math.BigDecimal(depositText)); newUnit.setStatus(TenantUnit.UnitStatus.VACANT);
            unit = unitRepository.saveAndFlush(newUnit); row.setCreatedUnitId(unit.getId()); created[1]++;
            importedUnits.put(unitKey, unit);
            }
            if (unit != null) row.setCreatedUnitId(unit.getId());
        }
        if (resident == null && residentMapped) {
            String residentIdKey = clean(data.get("identification_type")).toUpperCase(Locale.ROOT) + "|" + clean(data.get("identification_number")).toLowerCase(Locale.ROOT);
            resident = importedResidents.get(residentIdKey);
            if (resident == null) {
            String name = clean(data.get("resident_name")), idNumber = clean(data.get("identification_number")), phone = clean(data.get("phone_number"));
            if (name.isBlank() || idNumber.isBlank() || phone.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Creating a resident requires full name, identification number and phone number.");
            String idTypeText = clean(data.get("identification_type")); if (idTypeText.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Identification type must be NATIONAL_ID or PASSPORT.");
            TenantResident.IdentificationType idType = TenantResident.IdentificationType.valueOf(idTypeText.toUpperCase(Locale.ROOT));
            if (residentRepository.existsByOwner_IdAndIdentificationTypeAndIdentificationNumber(ownerId, idType, idNumber)) throw new ResponseStatusException(HttpStatus.CONFLICT, "This resident identification already exists in your portfolio. Select the existing resident to merge.");
            if (phone.matches("^0[17][0-9]{8}$")) phone = "+254" + phone.substring(1); else if (phone.matches("^254[17][0-9]{8}$")) phone = "+" + phone;
            TenantResident newResident = new TenantResident(); newResident.setOwner(owner); newResident.setFullName(name); newResident.setIdentificationType(idType); newResident.setIdentificationNumber(idNumber); newResident.setPhoneNumber(phone);
            newResident.setEmail(clean(data.get("email"))); newResident.setStatus(TenantResident.TenantStatus.ACTIVE); newResident.setRegistrationStatus(TenantRegistrationStatus.APPROVED); newResident.setApprovedAt(java.time.LocalDateTime.now()); newResident.setApprovedBy(owner);
            resident = residentRepository.saveAndFlush(newResident); row.setCreatedResidentId(resident.getId()); created[2]++;
            importedResidents.put(residentIdKey, resident);
            }
            if (resident != null) row.setCreatedResidentId(resident.getId());
        }
        if (hasLeaseDates) {
            if (startText.isBlank() || endText.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Both lease start date and lease end date are required.");
            if (resident == null || unit == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A lease requires an existing or newly created resident and unit.");
            java.time.LocalDate startDate = parseImportDate(startText), endDate = parseImportDate(endText); if (endDate.isBefore(startDate)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Lease end date cannot be before its start date.");
            if (leaseRepository.existsByUnit_IdAndStatusInAndStartDateLessThanEqualAndEndDateGreaterThanEqual(unit.getId(), java.util.List.of(TenantLease.LeaseStatus.DRAFT, TenantLease.LeaseStatus.ACTIVE), endDate, startDate)) throw new ResponseStatusException(HttpStatus.CONFLICT, "The imported lease dates overlap another draft or active lease for this unit.");
            String rentText = clean(data.get("monthly_rent")).replace(",",""); if (rentText.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Monthly rent is required for a lease.");
            String depositText = clean(data.get("deposit_amount")).replace(",",""); String dueText = clean(data.get("rent_due_day")); int dueDay = dueText.isBlank() ? 1 : Integer.parseInt(dueText); if (dueDay < 1 || dueDay > 28) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rent due day must be between 1 and 28.");
            TenantLease lease = new TenantLease(); lease.setLeaseCode("LEASE-IMP-" + UUID.randomUUID().toString().replace("-","").substring(0,16).toUpperCase(Locale.ROOT)); lease.setOwner(owner); lease.setTenant(resident); lease.setUnit(unit); lease.setStartDate(startDate); lease.setEndDate(endDate); lease.setMonthlyRent(new java.math.BigDecimal(rentText)); lease.setDepositAmount(depositText.isBlank() ? java.math.BigDecimal.ZERO : new java.math.BigDecimal(depositText)); lease.setRentDueDay(dueDay); lease.setStatus(TenantLease.LeaseStatus.DRAFT); lease.setActiveUnitId(null);
            lease = leaseRepository.saveAndFlush(lease); row.setCreatedLeaseId(lease.getId()); created[3]++;
        }
        return created;
    }
    private java.time.LocalDate parseImportDate(String value) {
        String date = clean(value);
        try { return java.time.LocalDate.parse(date); } catch (java.time.format.DateTimeParseException ignored) {}
        for (java.time.format.DateTimeFormatter format : java.util.List.of(java.time.format.DateTimeFormatter.ofPattern("d/M/uuuu"), java.time.format.DateTimeFormatter.ofPattern("d-M-uuuu"), java.time.format.DateTimeFormatter.ofPattern("M/d/uuuu"))) { try { return java.time.LocalDate.parse(date, format); } catch (java.time.format.DateTimeParseException ignored) {} }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid date: " + date + ". Use yyyy-MM-dd or dd/MM/yyyy.");
    }
    private TenantPortfolioImport findOwnedImport(String email, Long importId) {
        User owner = userRepository.findByEmail(email).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authenticated user was not found."));
        return importRepository.findByIdAndOwner_Id(importId, owner.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Portfolio import was not found."));
    }
    private void validateImportHeaders(List<String> headers) {
        Set<String> seen = new HashSet<>();
        for (String header : headers) {
            String value = clean(header);
            if (value.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Every column must have a non-empty header. Check for blank columns in the header row.");
            if (!seen.add(value.toLowerCase(Locale.ROOT))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Duplicate column header found: " + value);
        }
    }
    private List<Map<String,String>> readExcel(byte[] bytes, List<String> headers) throws Exception {
        List<Map<String,String>> rows = new ArrayList<>();
        try (InputStream in = new ByteArrayInputStream(bytes); Workbook workbook = WorkbookFactory.create(in)) {
            if (workbook.getNumberOfSheets() == 0) return rows;
            Sheet sheet = workbook.getSheetAt(0); DataFormatter formatter = new DataFormatter();
            Row headerRow = sheet.getRow(sheet.getFirstRowNum()); if (headerRow == null) return rows;
            for (int c = 0; c < headerRow.getLastCellNum(); c++) { Cell cell = headerRow.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL); headers.add(cell == null ? "" : clean(formatter.formatCellValue(cell))); }
            for (int r = headerRow.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row source = sheet.getRow(r); if (source == null) continue;
                Map<String,String> values = new LinkedHashMap<>(); boolean nonBlank = false;
                for (int c = 0; c < headers.size(); c++) { Cell cell = source.getCell(c); String value = cell == null ? "" : clean(formatter.formatCellValue(cell)); values.put(headers.get(c), value); if (!value.isBlank()) nonBlank = true; }
                if (nonBlank) rows.add(values);
            }
        }
        return rows;
    }
    private List<Map<String,String>> readCsv(byte[] bytes, List<String> headers) throws Exception {
        List<Map<String,String>> rows = new ArrayList<>();
        String content = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        if (!content.isEmpty() && content.charAt(0) == '\uFEFF') content = content.substring(1);
        try (CSVParser parser = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setTrim(true).build().parse(new StringReader(content))) {
            headers.addAll(parser.getHeaderNames());
            for (CSVRecord record : parser) { Map<String,String> values = new LinkedHashMap<>(); boolean nonBlank = false;
                for (String header : headers) { String value = clean(record.get(header)); values.put(header, value); if (!value.isBlank()) nonBlank = true; }
                if (nonBlank) rows.add(values);
            }
        }
        return rows;
    }
    private Map<String,String> suggestMapping(List<String> headers) {
        Map<String,String> aliases = new LinkedHashMap<>();
        add(aliases,"property_code","property code","property id","building code"); add(aliases,"property_name","property name","building name","estate name");
        add(aliases,"property_type","property type","building type"); add(aliases,"county","county"); add(aliases,"town","town","city"); add(aliases,"address","address","location");
        add(aliases,"unit_number","unit number","unit no","house number","door number","house no"); add(aliases,"floor","floor","level"); add(aliases,"unit_type","unit type","house type","unit category");
        add(aliases,"monthly_rent","monthly rent","rent","rental amount"); add(aliases,"deposit_amount","deposit","deposit amount","security deposit");
        add(aliases,"resident_name","resident name","tenant name","full name","name"); add(aliases,"identification_type","identification type","id type","document type"); add(aliases,"identification_number","identification number","id number","national id","passport number");
        add(aliases,"phone_number","phone","phone number","mobile","mobile number","telephone"); add(aliases,"email","email","email address");
        add(aliases,"lease_start_date","lease start date","start date","commencement date"); add(aliases,"lease_end_date","lease end date","end date","expiry date"); add(aliases,"rent_due_day","rent due day","due day");
        Map<String,String> result = new LinkedHashMap<>();
        for (String header : headers) { String key = normalizeHeader(header); for (Map.Entry<String,String> entry : aliases.entrySet()) if (entry.getKey().equals(key)) { result.put(entry.getValue(), header); break; } }
        return result;
    }
    private void add(Map<String,String> aliases, String field, String... names) { for (String name : names) aliases.put(normalizeHeader(name), field); }
    private String normalizeHeader(String value) { return clean(value).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]",""); }
    private Map<String,String> normalizeRecord(Map<String,String> record, Map<String,String> mapping) { Map<String,String> result = new LinkedHashMap<>(); mapping.forEach((field,header) -> result.put(field, record.getOrDefault(header,""))); return result; }
    @Transactional
    public TenantPortfolioImportResponse updateMapping(String email, Long importId, Map<String,String> mapping) {
        User owner = userRepository.findByEmail(email).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authenticated user was not found."));
        TenantPortfolioImport session = importRepository.findByIdAndOwner_IdForUpdate(importId, owner.getId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Portfolio import was not found."));
        if (session.getStatus() != TenantPortfolioImport.ImportStatus.UPLOADED && session.getStatus() != TenantPortfolioImport.ImportStatus.READY_FOR_REVIEW) throw new ResponseStatusException(HttpStatus.CONFLICT, "This import status does not allow column remapping.");
        try {
            List<String> headers = objectMapper.readValue(session.getHeadersJson(), new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {});
            Set<String> allowed = Set.of("property_code","property_name","property_type","county","town","address","unit_number","floor","unit_type","monthly_rent","deposit_amount","resident_name","identification_type","identification_number","phone_number","email","lease_start_date","lease_end_date","rent_due_day");
            Set<String> usedHeaders = new HashSet<>();
            for (Map.Entry<String,String> entry : mapping.entrySet()) {
                if (!allowed.contains(entry.getKey())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported mapping field: " + entry.getKey());
                String header = entry.getValue();
                if (header == null || !headers.contains(header)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A mapped column does not exist in the uploaded file.");
                if (!usedHeaders.add(header)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A source column cannot be assigned to more than one field: " + header);
            }
            session.setMappingJson(objectMapper.writeValueAsString(mapping));
            List<TenantPortfolioImportRow> rows = rowRepository.findByPortfolioImport_IdOrderByRowNumberAsc(session.getId());
            int valid = 0, warnings = 0, errors = 0;
            for (TenantPortfolioImportRow row : rows) {
                Map<String,String> raw = objectMapper.readValue(row.getRawDataJson(), new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String,String>>() {});
                Map<String,String> normalized = normalizeRecord(raw, mapping);
                row.setMatchedPropertyId(null); row.setMatchedUnitId(null); row.setMatchedResidentId(null); row.setMatchedLeaseId(null);
                row.setRowDecision(TenantPortfolioImportRow.RowDecision.REVIEW);
                List<String> issues = initialIssues(raw, mapping);
                analyseMatches(row, normalized, session.getOwner().getId(), issues);
                row.setNormalizedDataJson(objectMapper.writeValueAsString(normalized));
                row.setIssuesJson(objectMapper.writeValueAsString(issues));
                row.setStatus(issues.isEmpty() ? TenantPortfolioImportRow.RowStatus.VALID : TenantPortfolioImportRow.RowStatus.WARNING);
                if (issues.isEmpty()) valid++; else warnings++;
            }
            rowRepository.saveAll(rows);
            session.setTotalRows(rows.size()); session.setValidRows(valid); session.setWarningRows(warnings); session.setErrorRows(errors);
            session.setStatus(TenantPortfolioImport.ImportStatus.READY_FOR_REVIEW); session.setErrorMessage(null);
            return toResponse(importRepository.save(session));
        } catch (ResponseStatusException ex) { throw ex; }
        catch (Exception ex) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unable to update column mapping: " + ex.getMessage()); }
    }
    private void analyseMatches(TenantPortfolioImportRow row, Map<String,String> data, Long ownerId, List<String> issues) {
        List<TenantProperty> properties = propertyRepository.findByOwner_IdOrderByCreatedAtDesc(ownerId);
        String code = clean(data.get("property_code")); String name = clean(data.get("property_name")); String address = clean(data.get("address"));
        TenantProperty property = null;
        if (!code.isBlank()) property = properties.stream().filter(p -> p.getPropertyCode().equalsIgnoreCase(code)).findFirst().orElse(null);
        if (property != null) { row.setMatchedPropertyId(property.getId()); issues.add("Existing property matched by property code. Review before choosing whether to reuse it."); }
        else if (!name.isBlank()) {
            List<TenantProperty> possible = properties.stream().filter(p -> p.getName().trim().equalsIgnoreCase(name) || (!address.isBlank() && p.getAddress() != null && p.getAddress().trim().equalsIgnoreCase(address))).toList();
            if (!possible.isEmpty()) issues.add("Possible existing property match by name or address. Review before creating another property.");
        }
        String unitNumber = clean(data.get("unit_number"));
        if (property != null && !unitNumber.isBlank()) {
            TenantProperty matchedProperty = property;
            unitRepository.findByProperty_IdOrderByUnitNumberAsc(matchedProperty.getId()).stream().filter(u -> u.getUnitNumber().equalsIgnoreCase(unitNumber)).findFirst().ifPresent(u -> { row.setMatchedUnitId(u.getId()); issues.add("Existing unit matched within the matched property. Review before choosing whether to reuse it."); });
        }
        String idNumber = clean(data.get("identification_number")); String idType = clean(data.get("identification_type"));
        List<TenantResident> residents = residentRepository.findByOwner_IdOrderByCreatedAtDesc(ownerId);
        TenantResident resident = null;
        if (!idNumber.isBlank() && !idType.isBlank()) {
            try { TenantResident.IdentificationType type = TenantResident.IdentificationType.valueOf(idType.trim().toUpperCase(Locale.ROOT)); resident = residents.stream().filter(r -> r.getIdentificationType() == type && r.getIdentificationNumber().equalsIgnoreCase(idNumber)).findFirst().orElse(null); } catch (IllegalArgumentException ignored) { issues.add("Identification type must be NATIONAL_ID or PASSPORT."); }
        } else if (!idNumber.isBlank()) issues.add("Identification type is missing; confirm whether the document is a NATIONAL_ID or PASSPORT.");
        if (resident != null) { row.setMatchedResidentId(resident.getId()); issues.add("Existing resident matched by identification type and number. Review before choosing whether to reuse them."); }
        else if (!clean(data.get("resident_name")).isBlank()) {
            String residentName = clean(data.get("resident_name")); String phone = clean(data.get("phone_number")); String email = clean(data.get("email"));
            boolean possibleResident = residents.stream().anyMatch(r -> r.getFullName().equalsIgnoreCase(residentName) && ((!phone.isBlank() && r.getPhoneNumber().equalsIgnoreCase(phone)) || (!email.isBlank() && r.getEmail() != null && r.getEmail().equalsIgnoreCase(email))));
            if (possibleResident) issues.add("Possible existing resident match by name and contact details. Review before creating another resident.");
        }
    }
    private List<String> initialIssues(Map<String,String> record, Map<String,String> mapping) {
        List<String> issues = new ArrayList<>();
        Map<String,String> data = normalizeRecord(record, mapping);
        if (data.values().stream().allMatch(v -> v == null || v.isBlank())) { issues.add("No usable values were found in the mapped columns."); return issues; }
        boolean propertyMapped = mapping.containsKey("property_name") || mapping.containsKey("property_code") || mapping.containsKey("property_type");
        boolean unitMapped = mapping.containsKey("unit_number") || mapping.containsKey("unit_type") || mapping.containsKey("floor") || mapping.containsKey("monthly_rent") || mapping.containsKey("deposit_amount");
        boolean residentMapped = mapping.containsKey("resident_name") || mapping.containsKey("identification_type") || mapping.containsKey("identification_number") || mapping.containsKey("phone_number") || mapping.containsKey("email");
        boolean leaseMapped = mapping.containsKey("lease_start_date") || mapping.containsKey("lease_end_date");
        if (leaseMapped && (data.getOrDefault("lease_start_date","").isBlank() || data.getOrDefault("lease_end_date","").isBlank())) issues.add("Both lease start date and lease end date are required.");
        if (propertyMapped && data.getOrDefault("property_name","").isBlank() && data.getOrDefault("property_code","").isBlank()) issues.add("Provide a property name or property code.");
        if (unitMapped && data.getOrDefault("unit_number","").isBlank()) issues.add("Unit number is missing.");
        if (unitMapped && !propertyMapped) issues.add("Map a property name or property code to associate units with a property.");
        if (residentMapped && data.getOrDefault("resident_name","").isBlank()) issues.add("Resident name is missing.");
        String identificationType = clean(data.get("identification_type")).toUpperCase(Locale.ROOT);
        if (!identificationType.isBlank() && !identificationType.equals("NATIONAL_ID") && !identificationType.equals("PASSPORT")) issues.add("Identification type must be NATIONAL_ID or PASSPORT.");
        if (leaseMapped && !mapping.containsKey("resident_name") && !mapping.containsKey("identification_number")) issues.add("Map a resident name or identification number to associate lease records.");
        if (leaseMapped && !mapping.containsKey("unit_number")) issues.add("Map a unit number to associate lease records.");
        String rent = data.getOrDefault("monthly_rent","");
        if (!rent.isBlank()) { try { if (new java.math.BigDecimal(rent.replace(",","")).signum() <= 0) issues.add("Monthly rent must be greater than zero."); } catch (NumberFormatException ex) { issues.add("Monthly rent must be a valid number."); } }
        String deposit = data.getOrDefault("deposit_amount","");
        if (!deposit.isBlank()) { try { if (new java.math.BigDecimal(deposit.replace(",","")).signum() < 0) issues.add("Deposit amount cannot be negative."); } catch (NumberFormatException ex) { issues.add("Deposit amount must be a valid number."); } }
        String email = clean(data.get("email"));
        if (!email.isBlank() && !email.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) issues.add("Email address is not valid.");
        String phone = clean(data.get("phone_number"));
        if (!phone.isBlank() && !phone.matches("^(?:0[17][0-9]{8}|254[17][0-9]{8}|[+]254[17][0-9]{8})$")) issues.add("Phone number must be a valid Kenyan mobile number, e.g. 0712345678 or +254712345678.");
        String dueDay = data.getOrDefault("rent_due_day","");
        if (!dueDay.isBlank()) { try { int day = Integer.parseInt(dueDay); if (day < 1 || day > 28) issues.add("Rent due day must be between 1 and 28."); } catch (NumberFormatException ex) { issues.add("Rent due day must be a whole number."); } }
        String propertyType = data.getOrDefault("property_type","");
        if (!propertyType.isBlank()) { try { TenantProperty.PropertyType.valueOf(propertyType.trim().toUpperCase(Locale.ROOT).replace(" ","_").replace("-","_")); } catch (IllegalArgumentException ex) { issues.add("Property type must be RESIDENTIAL, COMMERCIAL, MIXED_USE or OTHER."); } }
        return issues;
    }
    private String clean(String value) { return value == null ? "" : value.replace("\0","").trim(); }
    private String sha256(byte[] bytes) throws Exception { byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes); StringBuilder result = new StringBuilder(); for (byte b : digest) result.append(String.format("%02x",b)); return result.toString(); }
    private TenantPortfolioImportResponse toResponse(TenantPortfolioImport s) { return new TenantPortfolioImportResponse(s.getId(),s.getOriginalFilename(),s.getFileType(),s.getStatus(),s.getTotalRows(),s.getValidRows(),s.getWarningRows(),s.getErrorRows(),s.getHeadersJson(),s.getMappingJson(),s.getErrorMessage(),s.getCreatedAt(),s.getApprovedAt(),s.getCompletedAt()); }

    private List<String> validateNormalizedData(
            Map<String, String> data,
            Set<String> mappedFields) {

        List<String> issues = new ArrayList<>();

        boolean hasAnyValue = data.values().stream()
                .anyMatch(value -> !clean(value).isBlank());

        if (!hasAnyValue) {
            issues.add("No usable values were found in the mapped columns.");
            return issues;
        }

        boolean propertyMapped =
                mappedFields.contains("property_name")
                        || mappedFields.contains("property_code")
                        || mappedFields.contains("property_type")
                        || !clean(data.get("property_name")).isBlank()
                        || !clean(data.get("property_code")).isBlank()
                        || !clean(data.get("property_type")).isBlank();

        boolean unitMapped =
                mappedFields.contains("unit_number")
                        || mappedFields.contains("unit_type")
                        || mappedFields.contains("floor")
                        || mappedFields.contains("monthly_rent")
                        || mappedFields.contains("deposit_amount")
                        || !clean(data.get("unit_number")).isBlank()
                        || !clean(data.get("unit_type")).isBlank()
                        || !clean(data.get("floor")).isBlank()
                        || !clean(data.get("monthly_rent")).isBlank()
                        || !clean(data.get("deposit_amount")).isBlank();

        boolean residentMapped =
                mappedFields.contains("resident_name")
                        || mappedFields.contains("identification_type")
                        || mappedFields.contains("identification_number")
                        || mappedFields.contains("phone_number")
                        || mappedFields.contains("email")
                        || !clean(data.get("resident_name")).isBlank()
                        || !clean(data.get("identification_type")).isBlank()
                        || !clean(data.get("identification_number")).isBlank()
                        || !clean(data.get("phone_number")).isBlank()
                        || !clean(data.get("email")).isBlank();

        boolean leaseMapped =
                mappedFields.contains("lease_start_date")
                        || mappedFields.contains("lease_end_date")
                        || !clean(data.get("lease_start_date")).isBlank()
                        || !clean(data.get("lease_end_date")).isBlank();

        String propertyName = clean(data.get("property_name"));
        String propertyCode = clean(data.get("property_code"));

        if (propertyMapped && propertyName.isBlank() && propertyCode.isBlank()) {
            issues.add("Provide a property name or property code.");
        }

        if (unitMapped && clean(data.get("unit_number")).isBlank()) {
            issues.add("Unit number is missing.");
        }

        if (unitMapped && !propertyMapped) {
            issues.add("Provide or map a property name or property code to associate units with a property.");
        }

        if (residentMapped && clean(data.get("resident_name")).isBlank()) {
            issues.add("Resident name is missing.");
        }

        String identificationType = clean(data.get("identification_type"))
                .toUpperCase(Locale.ROOT);

        if (!identificationType.isBlank()
                && !identificationType.equals("NATIONAL_ID")
                && !identificationType.equals("PASSPORT")) {
            issues.add("Identification type must be NATIONAL_ID or PASSPORT.");
        }

        if (leaseMapped) {

            String startText = clean(data.get("lease_start_date"));
            String endText = clean(data.get("lease_end_date"));

            if (startText.isBlank() || endText.isBlank()) {
                issues.add("Both lease start date and lease end date are required.");
            } else {
                try {
                    java.time.LocalDate startDate = parseImportDate(startText);
                    java.time.LocalDate endDate = parseImportDate(endText);

                    if (endDate.isBefore(startDate)) {
                        issues.add("Lease end date cannot be before its start date.");
                    }
                } catch (ResponseStatusException ex) {
                    issues.add("Lease dates must use a supported format: yyyy-MM-dd or dd/MM/yyyy.");
                }
            }

            boolean hasResidentIdentifier =
                    mappedFields.contains("resident_name")
                            || mappedFields.contains("identification_number")
                            || !clean(data.get("resident_name")).isBlank()
                            || !clean(data.get("identification_number")).isBlank();

            if (!hasResidentIdentifier) {
                issues.add("Provide or map a resident name or identification number to associate lease records.");
            }

            if (!mappedFields.contains("unit_number")
                    && clean(data.get("unit_number")).isBlank()) {
                issues.add("Provide or map a unit number to associate lease records.");
            }
        }

        String rent = clean(data.get("monthly_rent"));

        if (!rent.isBlank()) {
            try {
                if (new java.math.BigDecimal(rent.replace(",", "")).signum() <= 0) {
                    issues.add("Monthly rent must be greater than zero.");
                }
            } catch (NumberFormatException ex) {
                issues.add("Monthly rent must be a valid number.");
            }
        }

        String deposit = clean(data.get("deposit_amount"));

        if (!deposit.isBlank()) {
            try {
                if (new java.math.BigDecimal(deposit.replace(",", "")).signum() < 0) {
                    issues.add("Deposit amount cannot be negative.");
                }
            } catch (NumberFormatException ex) {
                issues.add("Deposit amount must be a valid number.");
            }
        }

        String email = clean(data.get("email"));

        if (!email.isBlank()
                && !email.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
            issues.add("Email address is not valid.");
        }

        String phone = clean(data.get("phone_number"));

        if (!phone.isBlank()
                && !phone.matches("^(?:0[17][0-9]{8}|254[17][0-9]{8}|[+]254[17][0-9]{8})$")) {
            issues.add("Phone number must be a valid Kenyan mobile number, e.g. 0712345678 or +254712345678.");
        }

        String dueDay = clean(data.get("rent_due_day"));

        if (!dueDay.isBlank()) {
            try {
                int day = Integer.parseInt(dueDay);

                if (day < 1 || day > 28) {
                    issues.add("Rent due day must be between 1 and 28.");
                }
            } catch (NumberFormatException ex) {
                issues.add("Rent due day must be a whole number.");
            }
        }

        String propertyType = clean(data.get("property_type"));

        if (!propertyType.isBlank()) {
            try {
                TenantProperty.PropertyType.valueOf(
                        propertyType.toUpperCase(Locale.ROOT)
                                .replace(" ", "_")
                                .replace("-", "_"));
            } catch (IllegalArgumentException ex) {
                issues.add("Property type must be RESIDENTIAL, COMMERCIAL, MIXED_USE or OTHER.");
            }
        }

        return issues;
    }


    private Set<String> portfolioImportFields() {
        return Set.of(
                "property_code",
                "property_name",
                "property_type",
                "county",
                "town",
                "address",
                "unit_number",
                "floor",
                "unit_type",
                "monthly_rent",
                "deposit_amount",
                "resident_name",
                "identification_type",
                "identification_number",
                "phone_number",
                "email",
                "lease_start_date",
                "lease_end_date",
                "rent_due_day"
        );
    }

    private void refreshImportCounts(TenantPortfolioImport session) {

        List<TenantPortfolioImportRow> rows =
                rowRepository.findByPortfolioImport_IdOrderByRowNumberAsc(session.getId());

        int valid = (int) rows.stream()
                .filter(row -> row.getStatus() == TenantPortfolioImportRow.RowStatus.VALID)
                .count();

        int warnings = (int) rows.stream()
                .filter(row -> row.getStatus() == TenantPortfolioImportRow.RowStatus.WARNING)
                .count();

        int errors = (int) rows.stream()
                .filter(row -> row.getStatus() == TenantPortfolioImportRow.RowStatus.ERROR)
                .count();

        session.setTotalRows(rows.size());
        session.setValidRows(valid);
        session.setWarningRows(warnings);
        session.setErrorRows(errors);

        importRepository.save(session);
    }

    private com.example.Credit.management.DTO.TenantPortfolioImportRowResponse toRowResponse(
            TenantPortfolioImportRow row) {

        return new com.example.Credit.management.DTO.TenantPortfolioImportRowResponse(
                row.getId(),
                row.getRowNumber(),
                row.getRawDataJson(),
                row.getNormalizedDataJson(),
                row.getStatus(),
                row.getRowDecision(),
                row.getIssuesJson(),
                row.getMatchedPropertyId(),
                row.getMatchedUnitId(),
                row.getMatchedResidentId(),
                row.getMatchedLeaseId(),
                row.getCreatedPropertyId(),
                row.getCreatedUnitId(),
                row.getCreatedResidentId(),
                row.getCreatedLeaseId()
        );
    }

}
