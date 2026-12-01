package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.entity.CuentaPorPagar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class CuentaPorPagarSaldoTest {

    private static CuentaPorPagar cuenta(String monto, String pagado, String estatus) {
        CuentaPorPagar c = new CuentaPorPagar();
        c.setMonto(new BigDecimal(monto));
        c.setMontoPagado(new BigDecimal(pagado));
        c.setEstatus(estatus);
        return c;
    }

    @Test
    void recargaMenorQueLoAbonadoPasaAPagado() {
        CuentaPorPagar c = cuenta("50.00", "30.00", "En proceso");
        assertTrue(CuentaPorPagarService.aplicarNuevoMonto(c, new BigDecimal("20.00")));
        assertEquals("Pagado", c.getEstatus());
        assertEquals(0, new BigDecimal("-10.00").compareTo(c.getSaldoPendiente()));
        assertEquals(0, new BigDecimal("20.00").compareTo(c.getMonto()));
    }

    @Test
    void recargaIgualALoAbonadoPasaAPagado() {
        CuentaPorPagar c = cuenta("50.00", "30.00", "En proceso");
        assertTrue(CuentaPorPagarService.aplicarNuevoMonto(c, new BigDecimal("30.00")));
        assertEquals("Pagado", c.getEstatus());
    }

    @Test
    void recargaMayorConAbonoQuedaEnProceso() {
        CuentaPorPagar c = cuenta("50.00", "30.00", "En proceso");
        assertFalse(CuentaPorPagarService.aplicarNuevoMonto(c, new BigDecimal("80.00")));
        assertEquals("En proceso", c.getEstatus());
        assertEquals(0, new BigDecimal("50.00").compareTo(c.getSaldoPendiente()));
    }

    @Test
    void recargaMayorSinAbonoConservaEstatus() {
        CuentaPorPagar vencida = cuenta("50.00", "0.00", "Vencida");
        assertFalse(CuentaPorPagarService.aplicarNuevoMonto(vencida, new BigDecimal("80.00")));
        assertEquals("Vencida", vencida.getEstatus());

        CuentaPorPagar pendiente = cuenta("50.00", "0.00", "Pendiente");
        assertFalse(CuentaPorPagarService.aplicarNuevoMonto(pendiente, new BigDecimal("80.00")));
        assertEquals("Pendiente", pendiente.getEstatus());
    }

    @Test
    void cuentaYaPagadaNoCuentaComoNuevaTransicion() {
        CuentaPorPagar c = cuenta("50.00", "50.00", "Pagado");
        assertFalse(CuentaPorPagarService.aplicarNuevoMonto(c, new BigDecimal("40.00")));
        assertEquals("Pagado", c.getEstatus());
    }
}
