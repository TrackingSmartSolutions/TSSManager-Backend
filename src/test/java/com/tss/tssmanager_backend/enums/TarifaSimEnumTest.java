package com.tss.tssmanager_backend.enums;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TSS-001: reglas de día de corte de las tarifas M2M y Movistar.
 */
class TarifaSimEnumTest {

    private static final TarifaSimEnum M2M = TarifaSimEnum.M2M_GLOBAL_15;
    private static final TarifaSimEnum MOVISTAR = TarifaSimEnum.MOVISTAR_PRO_16;

    @Test
    void diasDeCortePorTarifa() {
        assertEquals(10, M2M.getDiaCorte());
        assertEquals(5, MOVISTAR.getDiaCorte());
        assertFalse(TarifaSimEnum.POR_SEGUNDO.tieneDiaCorte());
        assertFalse(TarifaSimEnum.SIN_LIMITE.tieneDiaCorte());
    }

    @Test
    void corteMesSiguiente() {
        assertEquals(LocalDate.of(2027, 2, 10), M2M.corteMesSiguiente(LocalDate.of(2027, 1, 10)));
        assertEquals(LocalDate.of(2027, 2, 10), M2M.corteMesSiguiente(LocalDate.of(2027, 1, 31)));
        assertEquals(LocalDate.of(2027, 1, 10), M2M.corteMesSiguiente(LocalDate.of(2026, 12, 3)));
        assertEquals(LocalDate.of(2027, 3, 5), MOVISTAR.corteMesSiguiente(LocalDate.of(2027, 2, 28)));
        // Alta el 30-nov → vigencia 10-dic (M2M) y 5-dic (Movistar)
        assertEquals(LocalDate.of(2026, 12, 10), M2M.corteMesSiguiente(LocalDate.of(2026, 11, 30)));
        assertEquals(LocalDate.of(2026, 12, 5), MOVISTAR.corteMesSiguiente(LocalDate.of(2026, 11, 30)));
    }

    @Test
    void proximoCorteDesde() {
        assertEquals(LocalDate.of(2026, 12, 10), M2M.proximoCorteDesde(LocalDate.of(2026, 11, 30)));
        assertEquals(LocalDate.of(2026, 12, 10), M2M.proximoCorteDesde(LocalDate.of(2026, 12, 10)));
        assertEquals(LocalDate.of(2027, 1, 10), M2M.proximoCorteDesde(LocalDate.of(2026, 12, 11)));
        assertEquals(LocalDate.of(2026, 12, 5), MOVISTAR.proximoCorteDesde(LocalDate.of(2026, 12, 1)));
        assertEquals(LocalDate.of(2027, 1, 5), MOVISTAR.proximoCorteDesde(LocalDate.of(2026, 12, 6)));
    }

    @Test
    void renovacionNoDependeDeLaFechaRealDePago() {
        // CxP del 10-ene: se pague el 3-ene o el 3-feb, la siguiente vigencia es el 10-feb
        LocalDate fechaCxP = LocalDate.of(2027, 1, 10);
        assertEquals(LocalDate.of(2027, 2, 10), M2M.vigenciaRenovada(LocalDate.of(2027, 1, 10), fechaCxP));
    }

    @Test
    void vigenciaSoloAvanza() {
        LocalDate fechaCxP = LocalDate.of(2027, 1, 10);
        // La vigencia actual ya está más adelante: no retrocede
        assertEquals(LocalDate.of(2027, 4, 10), M2M.vigenciaRenovada(LocalDate.of(2027, 4, 10), fechaCxP));
        // Sin vigencia previa: la calculada
        assertEquals(LocalDate.of(2027, 2, 10), M2M.vigenciaRenovada(null, fechaCxP));
        // Repetir el cálculo da lo mismo (idempotente)
        LocalDate primera = M2M.vigenciaRenovada(LocalDate.of(2027, 1, 10), fechaCxP);
        assertEquals(primera, M2M.vigenciaRenovada(primera, fechaCxP));
    }

    @Test
    void gruposFijosPorTarifa() {
        // TSS-003: Telcel en un solo grupo (97)
        assertEquals(97, TarifaSimEnum.POR_SEGUNDO.getGrupoFijo());
        assertEquals(97, TarifaSimEnum.SIN_LIMITE.getGrupoFijo());
        assertEquals(0, M2M.getGrupoFijo());
        assertEquals(98, MOVISTAR.getGrupoFijo());
        assertTrue(TarifaSimEnum.gruposReservados().containsAll(java.util.Set.of(0, 97, 98, 99)));
    }

    @Test
    void grupoParaSegunResponsable() {
        assertEquals(97, TarifaSimEnum.grupoPara(ResponsableSimEnum.TSS, TarifaSimEnum.POR_SEGUNDO));
        assertEquals(97, TarifaSimEnum.grupoPara(ResponsableSimEnum.TSS, TarifaSimEnum.SIN_LIMITE));
        assertEquals(0, TarifaSimEnum.grupoPara(ResponsableSimEnum.TSS, M2M));
        assertEquals(98, TarifaSimEnum.grupoPara(ResponsableSimEnum.TSS, MOVISTAR));
        assertEquals(99, TarifaSimEnum.grupoPara(ResponsableSimEnum.CLIENTE, TarifaSimEnum.SIN_LIMITE));
    }

    @Test
    void telcelNoTieneCorte() {
        assertThrows(IllegalStateException.class,
                () -> TarifaSimEnum.POR_SEGUNDO.corteMesSiguiente(LocalDate.of(2027, 1, 1)));
        assertThrows(IllegalStateException.class,
                () -> TarifaSimEnum.SIN_LIMITE.proximoCorteDesde(LocalDate.of(2027, 1, 1)));
    }
}
