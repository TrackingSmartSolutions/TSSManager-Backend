package com.tss.tssmanager_backend.service;

import com.tss.tssmanager_backend.entity.CategoriaTransacciones;
import com.tss.tssmanager_backend.entity.CuentaPorPagar;
import com.tss.tssmanager_backend.entity.CuentasTransacciones;
import com.tss.tssmanager_backend.entity.Sim;
import com.tss.tssmanager_backend.entity.Transaccion;
import com.tss.tssmanager_backend.enums.EsquemaTransaccionEnum;
import com.tss.tssmanager_backend.enums.TarifaSimEnum;
import com.tss.tssmanager_backend.repository.CuentaPorPagarRepository;
import com.tss.tssmanager_backend.repository.SimRepository;
import com.tss.tssmanager_backend.repository.TransaccionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Regeneración cuando una CxP de SIM queda pagada por un ajuste de monto (sin pago). */
@ExtendWith(MockitoExtension.class)
class CuentaPorPagarServiceRegeneracionTest {

    @Mock private CuentaPorPagarRepository cuentasPorPagarRepository;
    @Mock private CreditoPlataformaService creditoPlataformaService;
    @Mock private TransaccionRepository transaccionRepository;
    @Mock private TransaccionService transaccionService;
    @Mock private SimRepository simRepository;
    @Mock private PlataformaService plataformaService;
    @Mock private ComisionService comisionService;
    @Mock private SimService simService;

    @InjectMocks private CuentaPorPagarService servicio;

    private static Sim sim(TarifaSimEnum tarifa, LocalDate vigencia, String recarga) {
        Sim s = new Sim();
        s.setId(312);
        s.setNumero("4771234567");
        s.setTarifa(tarifa);
        s.setVigencia(Date.valueOf(vigencia));
        s.setRecarga(new BigDecimal(recarga));
        return s;
    }

    private static CuentaPorPagar cuentaPagada(Sim sim, LocalDate fecha, EsquemaTransaccionEnum esquema) {
        CategoriaTransacciones categoria = new CategoriaTransacciones();
        categoria.setId(5);
        Transaccion t = new Transaccion();
        t.setId(900);
        t.setEsquema(esquema);
        t.setCategoria(categoria);
        t.setNumeroPagos(1);
        t.setNotas("Transacción automática para SIM");
        CuentaPorPagar c = new CuentaPorPagar();
        c.setId(3413);
        c.setSim(sim);
        c.setTransaccion(t);
        c.setFechaPago(fecha);
        c.setNumeroPago(1);
        c.setTotalPagos(1);
        c.setEstatus("Pagado");
        c.setFormaPago("28");
        return c;
    }

    private void prepararRegeneracion(CuentaPorPagar c) {
        when(cuentasPorPagarRepository.findByTransaccionId(900)).thenReturn(List.of(c));
        when(cuentasPorPagarRepository.countCuentasAbiertasPorSim(312)).thenReturn(0L);
        when(simService.resolverCuentaParaSim(any(), any())).thenReturn(new CuentasTransacciones());
    }

    private Transaccion transaccionGenerada() {
        ArgumentCaptor<Transaccion> captor = ArgumentCaptor.forClass(Transaccion.class);
        verify(transaccionService).agregarTransaccion(captor.capture());
        return captor.getValue();
    }

    @Test
    void m2mRenuevaVigenciaYGeneraLaSiguienteAlCorte() {
        Sim s = sim(TarifaSimEnum.M2M_GLOBAL_15, LocalDate.of(2026, 11, 10), "30.00");
        CuentaPorPagar c = cuentaPagada(s, LocalDate.of(2026, 11, 10), EsquemaTransaccionEnum.MENSUAL);
        prepararRegeneracion(c);

        servicio.completarCuentaPagadaSinPago(c);

        assertEquals(Date.valueOf(LocalDate.of(2026, 12, 10)), s.getVigencia());
        Transaccion nueva = transaccionGenerada();
        assertEquals(LocalDate.of(2026, 12, 10), nueva.getFechaPago());
        assertEquals(0, new BigDecimal("30.00").compareTo(nueva.getMonto()));
        verify(transaccionRepository, never()).save(any());
    }

    @Test
    void movistarGeneraLaSiguienteAlDia5() {
        Sim s = sim(TarifaSimEnum.MOVISTAR_PRO_16, LocalDate.of(2026, 11, 14), "122.85");
        CuentaPorPagar c = cuentaPagada(s, LocalDate.of(2026, 11, 14), EsquemaTransaccionEnum.MENSUAL);
        prepararRegeneracion(c);

        servicio.completarCuentaPagadaSinPago(c);

        assertEquals(Date.valueOf(LocalDate.of(2026, 12, 5)), s.getVigencia());
        assertEquals(LocalDate.of(2026, 12, 5), transaccionGenerada().getFechaPago());
    }

    @Test
    void telcelSuma30Dias() {
        Sim s = sim(TarifaSimEnum.POR_SEGUNDO, LocalDate.of(2026, 11, 10), "50.00");
        CuentaPorPagar c = cuentaPagada(s, LocalDate.of(2026, 11, 10), EsquemaTransaccionEnum.MENSUAL);
        prepararRegeneracion(c);

        servicio.completarCuentaPagadaSinPago(c);

        assertEquals(Date.valueOf(LocalDate.of(2026, 12, 10)), s.getVigencia());
        assertEquals(LocalDate.of(2026, 12, 10), transaccionGenerada().getFechaPago());
    }

    @Test
    void siYaHayOtraCuentaAbiertaNoDuplica() {
        Sim s = sim(TarifaSimEnum.M2M_GLOBAL_15, LocalDate.of(2026, 11, 10), "30.00");
        CuentaPorPagar c = cuentaPagada(s, LocalDate.of(2026, 11, 10), EsquemaTransaccionEnum.MENSUAL);
        when(cuentasPorPagarRepository.findByTransaccionId(900)).thenReturn(List.of(c));
        when(cuentasPorPagarRepository.countCuentasAbiertasPorSim(312)).thenReturn(1L);

        servicio.completarCuentaPagadaSinPago(c);

        verify(transaccionService, never()).agregarTransaccion(any());
        assertEquals(Date.valueOf(LocalDate.of(2026, 12, 10)), s.getVigencia());
    }

    @Test
    void esquemaUnicaRenuevaVigenciaPeroNoRegenera() {
        Sim s = sim(TarifaSimEnum.M2M_GLOBAL_15, LocalDate.of(2026, 11, 10), "30.00");
        CuentaPorPagar c = cuentaPagada(s, LocalDate.of(2026, 11, 10), EsquemaTransaccionEnum.UNICA);

        servicio.completarCuentaPagadaSinPago(c);

        verify(simRepository).save(s);
        verify(transaccionService, never()).agregarTransaccion(any());
    }

    @Test
    void cuentaSinSimNoHaceNada() {
        CuentaPorPagar c = cuentaPagada(null, LocalDate.of(2026, 11, 10), EsquemaTransaccionEnum.MENSUAL);

        servicio.completarCuentaPagadaSinPago(c);

        verifyNoInteractions(simRepository, transaccionService, cuentasPorPagarRepository);
    }

    @Test
    void cuentaNoPagadaNoHaceNada() {
        Sim s = sim(TarifaSimEnum.M2M_GLOBAL_15, LocalDate.of(2026, 11, 10), "30.00");
        CuentaPorPagar c = cuentaPagada(s, LocalDate.of(2026, 11, 10), EsquemaTransaccionEnum.MENSUAL);
        c.setEstatus("En proceso");

        servicio.completarCuentaPagadaSinPago(c);

        verifyNoInteractions(simRepository, transaccionService, cuentasPorPagarRepository);
    }
}
