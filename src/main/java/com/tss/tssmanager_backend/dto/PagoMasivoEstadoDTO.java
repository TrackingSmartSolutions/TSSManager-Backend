package com.tss.tssmanager_backend.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * TSS-008: estado del último pago masivo de una categoría. Vive en memoria del backend.
 */
@Data
public class PagoMasivoEstadoDTO {

    public enum Estado { INACTIVO, EN_CURSO, COMPLETADO, FALLIDO }

    private String categoria;
    private Estado estado = Estado.INACTIVO;
    /** Se incrementa en cada ejecución para que el frontend distinga un resultado nuevo de uno viejo. */
    private long idEjecucion;
    private LocalDate fechaCorte;
    private int total;
    private int procesadas;
    private BigDecimal montoTotal = BigDecimal.ZERO;
    /**
     * CxP generadas por la renovación durante el lote que quedaron con fecha <= fecha de corte
     * (p. ej. SIM con dos meses de atraso). No se pagan en el mismo lote.
     */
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
