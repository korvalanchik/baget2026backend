package com.example.baget.calculation.product;

import com.example.baget.calculation.preview.*;
import com.example.baget.parts.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaspartuWorkComposerTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PartsRepository parts = mock(PartsRepository.class);
    private final MaterialPreviewService materials = mock(MaterialPreviewService.class);
    private final PaspartuWorkComposer composer = new PaspartuWorkComposer(jdbc, parts, materials);
    private final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
            "test", "unused", List.of(new SimpleGrantedAuthority("ROLE_LEVEL2")));

    private Parts work(long id) {
        Parts p = mock(Parts.class);
        when(p.getPartKind()).thenReturn(PartKind.WORK);
        when(p.getUnitType()).thenReturn(UnitType.PIECE);
        when(p.getCalculationMethod()).thenReturn(CalculationMethod.QUANTITY);
        when(p.getCalculationParams()).thenReturn(Map.of());
        when(parts.findById(id)).thenReturn(Optional.of(p));
        return p;
    }

    private ProductPreviewRequest request(int windows, int oval, int layers, int quantity) {
        return request(windows, oval, layers, quantity, MaterialSource.STOCK);
    }

    private ProductPreviewRequest request(int windows, int oval, int layers, int quantity, MaterialSource source) {
        return new ProductPreviewRequest(ProductPreviewRequest.ProductType.FRAMED_ARTWORK,
                new BigDecimal("400"), new BigDecimal("600"), quantity, 29340L, null, null, null, null,
                null, null, null, null, null, null, null, null,
                List.of(new SheetSelection(5160L, layers, source)), false, false, false, false, windows, oval);
    }

    private MaterialPreviewResponse response(long partNo, int units, int quantity) {
        return new MaterialPreviewResponse(partNo, "cut", CalculationMethod.QUANTITY, UnitType.PIECE,
                BigDecimal.valueOf(units), quantity, BigDecimal.valueOf((long) units * quantity),
                BigDecimal.TEN, BigDecimal.valueOf((long) units * quantity * 10).setScale(2), "UAH");
    }

    @Test void mixedWindowsAreMultipliedByTotalLayers() {
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("STANDARD_CUT"))).thenReturn(70001L);
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("OVAL_CUT"))).thenReturn(70002L);
        work(70001L); work(70002L);
        when(materials.preview(any(), eq(auth))).thenAnswer(inv -> {
            MaterialPreviewRequest r = inv.getArgument(0);
            return response(r.partNo(), r.unitsPerProduct(), r.productQuantity());
        });
        var lines = composer.compose(request(3, 1, 2, 4), auth);
        assertEquals(List.of("PASPARTU_STANDARD_CUT", "PASPARTU_OVAL_CUT"),
                lines.stream().map(ProductPreviewResponse.Line::role).toList());
        assertEquals(new BigDecimal("16"), lines.get(0).calculation().totalConsumption());
        assertEquals(new BigDecimal("8"), lines.get(1).calculation().totalConsumption());
    }

    @Test void customerSuppliedPassepartoutStillAddsWindowCuttingWork() {
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("STANDARD_CUT"))).thenReturn(70001L);
        work(70001L);
        when(materials.preview(any(), eq(auth))).thenAnswer(inv -> {
            MaterialPreviewRequest r = inv.getArgument(0);
            return response(r.partNo(), r.unitsPerProduct(), r.productQuantity());
        });
        var lines = composer.compose(request(2, 0, 2, 1, MaterialSource.CUSTOMER), auth);
        assertEquals(List.of("PASPARTU_STANDARD_CUT"), lines.stream().map(ProductPreviewResponse.Line::role).toList());
        assertEquals(new BigDecimal("4"), lines.get(0).calculation().totalConsumption());
    }

    @Test void allOvalOrAllStandardAddsOnlyApplicableOperation() {
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("OVAL_CUT"))).thenReturn(70002L);
        work(70002L);
        when(materials.preview(any(), eq(auth))).thenReturn(response(70002L, 3, 1));
        var oval = composer.compose(request(3, 3, 1, 1), auth);
        assertEquals(1, oval.size());
        assertEquals("PASPARTU_OVAL_CUT", oval.get(0).role());
        assertEquals(new BigDecimal("3"), oval.get(0).calculation().totalConsumption());
    }

    @Test void customerFrameUsesDimensionFormulaAndSelectedProfileWidth() {
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("FRAME_MANUFACTURE"))).thenReturn(70003L);
        Parts work = mock(Parts.class);
        when(work.getPartKind()).thenReturn(PartKind.WORK);
        when(work.getUnitType()).thenReturn(UnitType.METER);
        when(work.getCalculationMethod()).thenReturn(CalculationMethod.CUSTOMER_FRAME_MANUFACTURE);
        when(work.getCalculationParams()).thenReturn(Map.of());
        when(parts.findById(70003L)).thenReturn(Optional.of(work));

        Parts frame = mock(Parts.class);
        when(frame.getPartKind()).thenReturn(PartKind.MATERIAL);
        when(frame.getCalculationMethod()).thenReturn(CalculationMethod.FRAME_PROFILE);
        when(frame.getProfilWidth()).thenReturn(0.02);
        when(parts.findById(29340L)).thenReturn(Optional.of(frame));

        when(materials.preview(any(), eq(auth), eq(new BigDecimal("0.02")))).thenReturn(
                new MaterialPreviewResponse(70003L, "Виготовлення рами з матеріалу замовника",
                        CalculationMethod.CUSTOMER_FRAME_MANUFACTURE, UnitType.METER,
                        new BigDecimal("2.2"), 3, new BigDecimal("6.6"),
                        new BigDecimal("80"), new BigDecimal("528.00"), "UAH"));

        var base = request(0, 0, 1, 3);
        var customerFrame = new ProductPreviewRequest(base.productType(), base.widthMm(), base.heightMm(),
                base.productQuantity(), base.framePartNo(), base.mirrorPartNo(), base.underframePartNo(),
                base.backingPartNo(), base.suspension(), base.glassPartNo(), base.glassLayers(),
                base.backingLayers(), base.matPartNo(), base.matLayers(), base.matMargins(),
                base.glass(), base.backings(), base.mats(), base.antiFrame(), base.includeUnderframeFasteners(),
                base.includeMirrorGlue(), base.mirrorProduct(), base.matWindowCount(), base.ovalMatWindowCount(),
                MaterialSource.CUSTOMER);
        var lines = composer.composeCustomerFrame(customerFrame, auth);
        assertEquals(1, lines.size());
        assertEquals("CUSTOMER_FRAME_MANUFACTURE", lines.get(0).role());
        assertEquals("CUSTOMER_MATERIAL", lines.get(0).source());
        assertEquals(new BigDecimal("6.6"), lines.get(0).calculation().totalConsumption());

        var captor = org.mockito.ArgumentCaptor.forClass(MaterialPreviewRequest.class);
        verify(materials).preview(captor.capture(), eq(auth), eq(new BigDecimal("0.02")));
        assertEquals(new BigDecimal("400"), captor.getValue().widthMm());
        assertEquals(new BigDecimal("600"), captor.getValue().heightMm());
        assertEquals(3, captor.getValue().productQuantity());
    }

    @Test void workshopFrameDoesNotAddCustomerManufacturingWork() {
        var request = request(0, 0, 1, 1);
        assertTrue(composer.composeCustomerFrame(request, auth).isEmpty());
        verifyNoInteractions(jdbc, parts, materials);
    }

    @Test void zeroWindowsDoesNotRequireConfiguredWorkOperations() {
        assertTrue(composer.compose(request(0, 0, 2, 1), auth).isEmpty());
        verifyNoInteractions(jdbc, parts, materials);
    }

    @Test void missingOperationFailsInsteadOfSilentlySkippingPaidWork() {
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("STANDARD_CUT"))).thenReturn(null);
        assertEquals("PASPARTU_WORK_NOT_CONFIGURED", assertThrows(PreviewException.class,
                () -> composer.compose(request(1, 0, 1, 1), auth)).getCode());
    }
}
