package com.example.baget.calculation;

import com.example.baget.parts.CalculationMethod;
import com.example.baget.parts.Parts;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;

@Service
public class MaterialConsumptionService {
    private final ConsumptionCalculator calculator = new ConsumptionCalculator();

    public ConsumptionResult calculate(Parts part, CalculationContext context) {
        return calculate(part, context, null);
    }

    /**
     * The optional profile width is supplied by the selected baguette only for
     * customer-frame manufacturing work. Other methods keep using the part's own
     * legacy ProfilWidth value.
     */
    public ConsumptionResult calculate(Parts part, CalculationContext context,
                                       BigDecimal selectedProfileWidthMeters) {
        if (part == null || part.getPartKind() == null) {
            throw new IllegalArgumentException("Part is missing or not configured");
        }
        Double legacyWidth = part.getProfilWidth();
        if (legacyWidth != null && !Double.isFinite(legacyWidth)) {
            throw new IllegalArgumentException("Invalid profile width for part " + part.getPartNo());
        }
        BigDecimal widthMeters = legacyWidth == null ? null : BigDecimal.valueOf(legacyWidth);
        if (part.getCalculationMethod() == CalculationMethod.CUSTOMER_FRAME_MANUFACTURE) {
            widthMeters = selectedProfileWidthMeters;
        } else if (selectedProfileWidthMeters != null) {
            throw new IllegalArgumentException("Selected profile width is only valid for customer frame work");
        }
        return calculator.calculate(part.getCalculationMethod(), part.getUnitType(),
                widthMeters, part.getCalculationParams(), context);
    }
}
