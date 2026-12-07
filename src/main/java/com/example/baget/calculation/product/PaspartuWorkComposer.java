package com.example.baget.calculation.product;

import com.example.baget.calculation.preview.MaterialPreviewRequest;
import com.example.baget.calculation.preview.MaterialPreviewService;
import com.example.baget.calculation.preview.PreviewException;
import com.example.baget.parts.CalculationMethod;
import com.example.baget.parts.PartKind;
import com.example.baget.parts.Parts;
import com.example.baget.parts.PartsRepository;
import com.example.baget.parts.UnitType;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Adds separately priced cutting operations for all passepartout layers in one product. */
@Component
public class PaspartuWorkComposer {
    private static final Map<String, String> ROLES = Map.of(
            "STANDARD_CUT", "PASPARTU_STANDARD_CUT",
            "OVAL_CUT", "PASPARTU_OVAL_CUT");

    private final JdbcTemplate jdbc;
    private final PartsRepository parts;
    private final MaterialPreviewService materials;

    public PaspartuWorkComposer(JdbcTemplate jdbc, PartsRepository parts, MaterialPreviewService materials) {
        this.jdbc = jdbc;
        this.parts = parts;
        this.materials = materials;
    }

    public List<ProductPreviewResponse.Line> compose(ProductPreviewRequest request, Authentication auth) {
        int windows = request.matWindowCount() == null ? 0 : request.matWindowCount();
        int oval = request.ovalMatWindowCount() == null ? 0 : request.ovalMatWindowCount();
        if (windows == 0) return List.of();

        int layers = SheetComposition.mats(request).stream()
                .mapToInt(SheetSelection::quantityPerProduct).sum();
        if (layers == 0) return List.of();

        int standardUnits = Math.multiplyExact(windows - oval, layers);
        int ovalUnits = Math.multiplyExact(oval, layers);
        var lines = new ArrayList<ProductPreviewResponse.Line>(2);
        if (standardUnits > 0) lines.add(line("STANDARD_CUT", standardUnits, request, auth));
        if (ovalUnits > 0) lines.add(line("OVAL_CUT", ovalUnits, request, auth));
        return List.copyOf(lines);
    }

    /** Charges one dimension-based manufacturing operation for every customer-supplied physical frame. */
    public List<ProductPreviewResponse.Line> composeCustomerFrame(ProductPreviewRequest request, Authentication auth) {
        if (MaterialSource.effective(request.frameSource()) != MaterialSource.CUSTOMER) return List.of();
        Long partNo;
        try {
            partNo = jdbc.queryForObject(
                    "SELECT part_no FROM customer_material_work_operations WHERE operation_code = ?",
                    Long.class, "FRAME_MANUFACTURE");
        } catch (EmptyResultDataAccessException ex) {
            throw new PreviewException(HttpStatus.UNPROCESSABLE_ENTITY, "CUSTOMER_MATERIAL_WORK_NOT_CONFIGURED",
                    "Не налаштована робота «Виготовлення рами з матеріалу замовника»");
        }
        if (partNo == null) throw new PreviewException(HttpStatus.UNPROCESSABLE_ENTITY,
                "CUSTOMER_MATERIAL_WORK_NOT_CONFIGURED",
                "Не налаштована робота «Виготовлення рами з матеріалу замовника»");
        Parts work = parts.findById(partNo).orElseThrow(() -> new PreviewException(
                HttpStatus.UNPROCESSABLE_ENTITY, "CUSTOMER_MATERIAL_WORK_NOT_CONFIGURED",
                "Не знайдена робота «Виготовлення рами з матеріалу замовника»"));
        if (work.getPartKind() != PartKind.WORK || work.getUnitType() != UnitType.METER
                || work.getCalculationMethod() != CalculationMethod.CUSTOMER_FRAME_MANUFACTURE
                || work.getCalculationParams() == null || !work.getCalculationParams().isEmpty()) {
            throw new PreviewException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CUSTOMER_MATERIAL_WORK_SETTINGS",
                    "Перевірте налаштування роботи «Виготовлення рами з матеріалу замовника»");
        }

        Parts frame = parts.findById(request.framePartNo()).orElseThrow(() -> new PreviewException(
                HttpStatus.UNPROCESSABLE_ENTITY, "CUSTOMER_FRAME_PROFILE_NOT_FOUND",
                "Не знайдений вибраний профіль багету"));
        Double widthMeters = frame.getProfilWidth();
        if (frame.getPartKind() != PartKind.MATERIAL || frame.getCalculationMethod() != CalculationMethod.FRAME_PROFILE
                || widthMeters == null || !Double.isFinite(widthMeters) || widthMeters <= 0) {
            throw new PreviewException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CUSTOMER_FRAME_PROFILE_WIDTH",
                    "Для вибраного багету не налаштована коректна ширина профілю");
        }

        var calculation = materials.preview(new MaterialPreviewRequest(
                partNo, SheetComposition.width(request), SheetComposition.height(request),
                request.productQuantity(), 1), auth, BigDecimal.valueOf(widthMeters));
        return List.of(new ProductPreviewResponse.Line("CUSTOMER_FRAME_MANUFACTURE",
                "CUSTOMER_MATERIAL", calculation));
    }

    private ProductPreviewResponse.Line line(String operation, int units, ProductPreviewRequest request,
                                              Authentication auth) {
        Long partNo;
        try {
            partNo = jdbc.queryForObject(
                    "SELECT part_no FROM paspartu_work_operations WHERE operation_code = ?",
                    Long.class, operation);
        } catch (EmptyResultDataAccessException ex) {
            throw missingOperation(operation);
        }
        if (partNo == null) throw missingOperation(operation);
        Parts part = parts.findById(partNo).orElseThrow(() -> missingOperation(operation));
        if (part.getPartKind() != PartKind.WORK || part.getUnitType() != UnitType.PIECE
                || part.getCalculationMethod() != CalculationMethod.QUANTITY
                || part.getCalculationParams() == null || !part.getCalculationParams().isEmpty()) {
            throw new PreviewException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_PASPARTU_WORK_SETTINGS",
                    "Робота вирізання паспарту не налаштована коректно: " + operation);
        }
        var calculation = materials.preview(new MaterialPreviewRequest(
                partNo, null, null, request.productQuantity(), units), auth);
        return new ProductPreviewResponse.Line(ROLES.get(operation), "PASPARTU_WINDOW_COUNT", calculation);
    }

    private static PreviewException missingOperation(String operation) {
        return new PreviewException(HttpStatus.UNPROCESSABLE_ENTITY, "PASPARTU_WORK_NOT_CONFIGURED",
                "Не налаштована операція вирізання паспарту: " + operation);
    }
}
