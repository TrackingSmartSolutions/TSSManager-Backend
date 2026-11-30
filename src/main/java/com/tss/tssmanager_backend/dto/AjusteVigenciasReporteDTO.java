package com.tss.tssmanager_backend.dto;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * TSS-001: resultado del ajuste único de vigencias (simulación o aplicación).
 */
@Data
public class AjusteVigenciasReporteDTO {

    public enum Accion { MOVER, SIN_CAMBIO, CONSERVA, REVISAR }

    private boolean dryRun;
    private LocalDateTime fechaEjecucion;
    private List<ResumenTarifa> resumen = new ArrayList<>();
    private List<Fila> filas = new ArrayList<>();

    @Data
    public static class ResumenTarifa {
        private String tarifa;
        private LocalDate fechaCorte;
        private int sims;
        private int mover;
        private int sinCambio;
        private int conserva;
        private int revisar;
    }

    @Data
    public static class Fila {
        private String numeroSim;
        private String tarifa;
        private LocalDate vigenciaActual;
        private LocalDate vigenciaNueva;
        private Integer cuentaId;
        private String folio;
        private String estatus;
        private LocalDate fechaActual;
        private LocalDate fechaNueva;
        private Accion accion;
        private String motivo;
    }
}
