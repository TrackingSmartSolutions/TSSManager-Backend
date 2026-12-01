package com.tss.tssmanager_backend.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Estado del último pago masivo de una categoría; vive en memoria del backend. */
@Data
public class PagoMasivoEstadoDTO {

    public enum Estado { INACTIVO, EN_CURSO, COMPLETADO, FALLIDO }

    private String categoria;
    private Estado estado = Estado.INACTIVO;
    /** Permite al frontend distinguir un resultado nuevo de uno anterior. */
    private long idEjecucion;
    private LocalDate fechaCorte;
    private int total;
    private int procesadas;
    private BigDecimal montoTotal = BigDecimal.ZERO;
    /** CxP que generó la renovación del lote dentro del mismo periodo; no se pagan en ese lote. */
    private int generadasPendientesEnPeriodo;
    private LocalDateTime inicio;
    private LocalDateTime fin;

    // Detalle de la falla (solo si estado = FALLIDO)
    private Integer errorCuentaId;
    private String errorFolio;
    private String errorNumeroSim;
    private String errorMotivo;

    public PagoMasivoEstadoDTO copia() {
        PagoMasivoEstadoDTO c = new PagoMasivoEstadoDTO();
        c.categoria = categoria;
        c.estado = estado;
        c.idEjecucion = idEjecucion;
        c.fechaCorte = fechaCorte;
        c.total = total;
        c.procesadas = procesadas;
        c.montoTotal = montoTotal;
        c.generadasPendientesEnPeriodo = generadasPendientesEnPeriodo;
        c.inicio = inicio;
        c.fin = fin;
        c.errorCuentaId = errorCuentaId;
        c.errorFolio = errorFolio;
        c.errorNumeroSim = errorNumeroSim;
        c.errorMotivo = errorMotivo;
        return c;
    }
}
