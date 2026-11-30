package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.service.CalculadoraImpuestosService.Desglose;
import com.tss.tssmanager_backend.service.CalculadoraImpuestosService.TipoPersona;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static com.tss.tssmanager_backend.enums.TipoDocumentoSolicitudEnum.NOTA;
import static com.tss.tssmanager_backend.enums.TipoDocumentoSolicitudEnum.SOLICITUD_DE_FACTURA;
import static org.junit.jupiter.api.Assertions.*;

/**
 * TSS-006: cálculo de impuestos según el régimen del emisor.
 */
class CalculadoraImpuestosServiceTest {

    private final CalculadoraImpuestosService calc = new CalculadoraImpuestosService();

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static void assertMonto(String esperado, BigDecimal real) {
        assertEquals(0, bd(esperado).compareTo(real), "esperado " + esperado + " pero fue " + real);
    }

    // ---------------- Casos reales de las facturas ----------------

    @Test
    void casoReal1_emisorMoral_receptorMoral601Guanajuato_soloIva() {
        Desglose d = calc.calcular(bd("57401.10"), SOLICITUD_DE_FACTURA, "601", "IT Smart Geo Solutions",
                "601", "Av. Ejemplo 100, León, Gto. C.P. 37355");
        assertEquals(TipoPersona.MORAL, d.tipoPersonaEmisor());
        assertMonto("57401.10", d.subtotal());
        assertMonto("9184.18", d.iva());
        assertMonto("0.00", d.isrRetenido());
        assertMonto("0.00", d.impuestoEstatal());
        assertMonto("66585.28", d.total());
    }

    @Test
    void casoReal2_emisorFisica626_receptorResicoMoralGuanajuato_conRetenciones() {
        Desglose d = calc.calcular(bd("1500.00"), SOLICITUD_DE_FACTURA, "626", "Nayely Campos Medina",
                "627", "Calle Ejemplo 10, C.P. 37288, León");
        assertEquals(TipoPersona.FISICA, d.tipoPersonaEmisor());
        assertTrue(d.esGuanajuato());
        assertMonto("1500.00", d.subtotal());
        assertMonto("240.00", d.iva());
        assertMonto("18.75", d.isrRetenido());
        assertMonto("30.00", d.impuestoEstatal());
        assertMonto("1691.25", d.total());
    }

    // ---------------- Regla de persona física ----------------

    @Test
    void emisorFisica_receptor601FueraDeGuanajuato_soloIsr() {
        Desglose d = calc.calcular(bd("1000.00"), SOLICITUD_DE_FACTURA, "626", "PF",
                "601", "Calle 380, Col. Centro, Monterrey, N.L. 64000");
        assertFalse(d.esGuanajuato());
        assertMonto("160.00", d.iva());
        assertMonto("12.50", d.isrRetenido());
        assertMonto("0.00", d.impuestoEstatal());
        assertMonto("1147.50", d.total());
    }

    @Test
    void emisorFisica_receptorQueNoRetiene_soloIva() {
        Desglose d = calc.calcular(bd("1000.00"), SOLICITUD_DE_FACTURA, "626", "PF",
                "612", "León, Gto. 37000");
        assertMonto("160.00", d.iva());
        assertMonto("0.00", d.retenciones());
        assertMonto("1160.00", d.total());
    }

    @Test
    void emisorMoral_nuncaRetiene() {
        Desglose d = calc.calcular(bd("1000.00"), SOLICITUD_DE_FACTURA, "601", "PM",
                "627", "Guanajuato, Gto.");
        assertMonto("0.00", d.retenciones());
        assertMonto("1160.00", d.total());
    }

    @Test
    void nota_sinImpuestos() {
        Desglose d = calc.calcular(bd("1500.00"), NOTA, "626", "PF", "627", "C.P. 37288");
        assertMonto("0.00", d.iva());
        assertMonto("0.00", d.retenciones());
        assertMonto("1500.00", d.total());
    }

    @Test
    void notaConEmisorSinRegimen_noFalla() {
        Desglose d = calc.calcular(bd("100.00"), NOTA, null, "Sin régimen", "601", null);
        assertMonto("100.00", d.total());
    }

    // ---------------- Casos borde ----------------

    @Test
    void emisorSinRegimen_lanzaError() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> calc.calcular(bd("100.00"), SOLICITUD_DE_FACTURA, null, "Emisor X", "601", "Gto."));
        assertTrue(e.getMessage().contains("Emisor X"));
        assertThrows(IllegalStateException.class,
                () -> calc.calcular(bd("100.00"), SOLICITUD_DE_FACTURA, "  ", "Emisor X", "601", "Gto."));
    }

    @Test
    void domicilioNulo_isrSinEstatal_sinNullPointer() {
        Desglose d = calc.calcular(bd("1000.00"), SOLICITUD_DE_FACTURA, "626", "PF", "601", null);
        assertFalse(d.esGuanajuato());
        assertMonto("12.50", d.isrRetenido());
        assertMonto("0.00", d.impuestoEstatal());
        assertMonto("1147.50", d.total());
    }

    @Test
    void receptorSinRegimen_soloIva() {
        Desglose d = calc.calcular(bd("1000.00"), SOLICITUD_DE_FACTURA, "626", "PF", null, "Gto.");
        assertMonto("0.00", d.retenciones());
        assertMonto("1160.00", d.total());
    }

    @Test
    void redondeoHalfUp_porImpuesto_yTotalComoSuma() {
        // 0.05 × 0.16 = 0.008 → 0.01; ISR 0.000625 → 0.00; estatal 0.001 → 0.00
        Desglose d = calc.calcular(bd("0.05"), SOLICITUD_DE_FACTURA, "626", "PF", "601", "Gto.");
        assertMonto("0.01", d.iva());
        assertMonto("0.00", d.isrRetenido());
        assertMonto("0.00", d.impuestoEstatal());
        assertMonto("0.06", d.total());
        assertEquals(2, d.total().scale());
    }

    // ---------------- Guanajuato ----------------

    @Test
    void guanajuato_porCpOTexto() {
        assertTrue(CalculadoraImpuestosService.esGuanajuato("C.P. 37355"));
        assertTrue(CalculadoraImpuestosService.esGuanajuato("Irapuato 36000"));
        assertTrue(CalculadoraImpuestosService.esGuanajuato("Celaya, Gto."));
        assertTrue(CalculadoraImpuestosService.esGuanajuato("GUANAJUATO"));
        assertTrue(CalculadoraImpuestosService.esGuanajuato("CP 38999"));
    }

    @Test
    void guanajuato_falsosPositivosDeLaReglaAnterior() {
        assertFalse(CalculadoraImpuestosService.esGuanajuato("Calle 380, Monterrey, N.L. 64000"));
        assertFalse(CalculadoraImpuestosService.esGuanajuato("Lote 380001"));
        assertFalse(CalculadoraImpuestosService.esGuanajuato("CP 39000"));
        assertFalse(CalculadoraImpuestosService.esGuanajuato(null));
        assertFalse(CalculadoraImpuestosService.esGuanajuato(""));
    }

    // ---------------- Régimen y RFC del emisor ----------------

    @Test
    void clasificacionDeRegimenes() {
        for (String moral : new String[]{"601", "603", "609", "620", "622", "623", "624", "627", "628"}) {
            assertEquals(TipoPersona.MORAL, CalculadoraImpuestosService.tipoPersonaDeRegimen(moral, "x"), moral);
        }
        for (String fisica : new String[]{"612", "616", "626", "605", "621"}) {
            assertEquals(TipoPersona.FISICA, CalculadoraImpuestosService.tipoPersonaDeRegimen(fisica, "x"), fisica);
        }
    }

    @Test
    void validarRegimenContraRfc() {
        // Consistentes
        assertDoesNotThrow(() -> CalculadoraImpuestosService.validarRegimenEmisor("601", "ABC010101AB1"));   // 12 = moral
        assertDoesNotThrow(() -> CalculadoraImpuestosService.validarRegimenEmisor("626", "ABCD010101AB1"));  // 13 = física
        // RFC genéricos exentos
        assertDoesNotThrow(() -> CalculadoraImpuestosService.validarRegimenEmisor("616", "XAXX010101000"));
        assertDoesNotThrow(() -> CalculadoraImpuestosService.validarRegimenEmisor("601", "XEXX010101000"));
        // Inconsistentes
        assertThrows(IllegalArgumentException.class,
                () -> CalculadoraImpuestosService.validarRegimenEmisor("626", "ABC010101AB1"));
        assertThrows(IllegalArgumentException.class,
                () -> CalculadoraImpuestosService.validarRegimenEmisor("601", "ABCD010101AB1"));
        // Sin régimen
        assertThrows(IllegalArgumentException.class,
                () -> CalculadoraImpuestosService.validarRegimenEmisor(null, "ABCD010101AB1"));
    }
}
