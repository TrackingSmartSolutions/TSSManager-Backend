package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.entity.Transaccion;
import com.tss.tssmanager_backend.enums.TipoTransaccionEnum;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TransaccionComprobanteTest {

    private static final String URL = "http://res.cloudinary.com/raw/upload/v1/c.pdf";

    private static Transaccion transaccion(TipoTransaccionEnum tipo, Integer cxcId, Integer cxpId, String url) {
        Transaccion t = new Transaccion();
        t.setTipo(tipo);
        t.setCuentaPorCobrarId(cxcId);
        t.setCuentaPorPagarId(cxpId);
        t.setComprobantePagoUrl(url);
        return t;
    }

    @Test
    void ingresoDeCxCConComprobanteUsaOrigenCxC() {
        Transaccion t = transaccion(TipoTransaccionEnum.INGRESO, 7, null, null);
        TransaccionService.marcarComprobante(t, Set.of(7));
        assertTrue(t.getTieneComprobante());
        assertEquals("CXC", t.getOrigenComprobante());
    }

    @Test
    void ingresoDeCxCSinComprobanteNoMuestraIcono() {
        Transaccion t = transaccion(TipoTransaccionEnum.INGRESO, 7, null, null);
        TransaccionService.marcarComprobante(t, Set.of(8));
        assertFalse(t.getTieneComprobante());
        assertNull(t.getOrigenComprobante());
    }

    @Test
    void gastoDeCxPConComprobanteUsaOrigenCxP() {
        Transaccion t = transaccion(TipoTransaccionEnum.GASTO, null, 15, URL);
        TransaccionService.marcarComprobante(t, Set.of());
        assertTrue(t.getTieneComprobante());
        assertEquals("CXP", t.getOrigenComprobante());
    }

    @Test
    void gastoDeCxPSinComprobanteNoMuestraIcono() {
        Transaccion t = transaccion(TipoTransaccionEnum.GASTO, null, 15, null);
        TransaccionService.marcarComprobante(t, Set.of());
        assertFalse(t.getTieneComprobante());
        assertNull(t.getOrigenComprobante());
    }

    @Test
    void gastoSinCxPNoMuestraIconoAunqueTengaUrl() {
        Transaccion t = transaccion(TipoTransaccionEnum.GASTO, null, null, URL);
        TransaccionService.marcarComprobante(t, Set.of());
        assertFalse(t.getTieneComprobante());
    }

    @Test
    void ingresoConUrlPropiaNoSeTomaComoCxP() {
        Transaccion t = transaccion(TipoTransaccionEnum.INGRESO, null, 15, URL);
        TransaccionService.marcarComprobante(t, Set.of());
        assertFalse(t.getTieneComprobante());
    }
}
