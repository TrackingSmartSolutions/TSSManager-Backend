package com.tss.tssmanager_backend.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TSS-005: reglas de estatus de Fulltrack (sin red).
 */
class FulltrackServiceTest {

    /** 30/11/2026 20:00:00 UTC = 14:00 en la Ciudad de México (UTC-6). */
    private static final Instant AHORA = Instant.parse("2026-11-30T20:00:00Z");

    @Test
    void fechaDeFulltrackSeInterpretaComoUtc() {
        assertEquals(Instant.parse("2026-11-30T19:45:10Z"), FulltrackService.parsearFechaUtc("30/11/2026 19:45:10"));
        assertEquals(Instant.parse("2026-01-05T03:07:00Z"), FulltrackService.parsearFechaUtc(" 05/01/2026 03:07:00 "));
    }

    @Test
    void fechaVaciaOIlegibleEsNull() {
        assertNull(FulltrackService.parsearFechaUtc(null));
        assertNull(FulltrackService.parsearFechaUtc(""));
        assertNull(FulltrackService.parsearFechaUtc("2026-11-30 19:45:10"));
        assertNull(FulltrackService.parsearFechaUtc("31/02/2026 10:00:00"));
    }

    @Test
    void reportandoDentroDe25Minutos() {
        // 24 min 54 s antes
        Map<String, Object> r = FulltrackService.evaluar("123", "30/11/2026 19:35:06", null, true, AHORA);
        assertEquals(true, r.get("reportando"));
        assertEquals(FulltrackService.MOTIVO_REPORTANDO, r.get("motivoDetallado"));
        assertEquals("30/11/2026 13:35", r.get("ultimaConexion"), "se muestra en hora de México");
    }

    @Test
    void exactamente25MinutosSigueReportando() {
        Map<String, Object> r = FulltrackService.evaluar("123", "30/11/2026 19:35:00", null, true, AHORA);
        assertEquals(true, r.get("reportando"));
    }

    @Test
    void masDe25MinutosNoReporta() {
        // 25 min 6 s antes
        Map<String, Object> r = FulltrackService.evaluar("123", "30/11/2026 19:34:54", null, true, AHORA);
        assertEquals(false, r.get("reportando"));
        assertEquals("Sin comunicación hace 25 min (última: 30/11/2026 13:34)", r.get("motivoDetallado"));
    }

    @Test
    void motivoConHorasYDias() {
        Map<String, Object> horas = FulltrackService.evaluar("1", "30/11/2026 17:45:00", null, true, AHORA);
        assertEquals("Sin comunicación hace 2 h 15 min (última: 30/11/2026 11:45)", horas.get("motivoDetallado"));
        assertEquals(135L, horas.get("desfaseMinutos"));

        Map<String, Object> dias = FulltrackService.evaluar("1", "27/11/2026 15:00:00", null, true, AHORA);
        assertEquals("Sin comunicación hace 3 d 5 h (última: 27/11/2026 09:00)", dias.get("motivoDetallado"));
    }

    @Test
    void trackerSinEventoEsSinRespuesta() {
        Map<String, Object> r = FulltrackService.evaluar("123", null, null, false, AHORA);
        assertEquals(false, r.get("reportando"));
        assertEquals(FulltrackService.MOTIVO_SIN_RESPUESTA, r.get("motivoDetallado"));
        assertEquals("N/A", r.get("ultimaConexion"));
    }

    @Test
    void eventoConFechaIlegibleEsSinRespuesta() {
        Map<String, Object> r = FulltrackService.evaluar("123", "fecha rara", null, true, AHORA);
        assertEquals(FulltrackService.MOTIVO_SIN_RESPUESTA, r.get("motivoDetallado"));
    }

    @Test
    void fechaEnElFuturoCuentaComoReportando() {
        Map<String, Object> r = FulltrackService.evaluar("123", "30/11/2026 20:03:00", null, true, AHORA);
        assertEquals(true, r.get("reportando"));
        assertEquals(0L, r.get("desfaseMinutos"));
    }

    @Test
    void ultimoGpsSeMuestraEnHoraDeMexico() {
        Map<String, Object> r = FulltrackService.evaluar("123", "30/11/2026 19:50:00", "30/11/2026 19:48:00", true, AHORA);
        assertEquals("30/11/2026 13:48", r.get("ultimoFix"));
    }

    @Test
    void leeExpiracionDelJwt() {
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"iat\":1764532800,\"exp\":1764536400}".getBytes(StandardCharsets.UTF_8));
        assertEquals(Instant.ofEpochSecond(1764536400), FulltrackService.expiracionJwt("x." + payload + ".y"));
        assertNull(FulltrackService.expiracionJwt("no-es-jwt"));
    }
}
