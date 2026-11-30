package com.tss.tssmanager_backend.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * TSS-008: lo que el modal del pago masivo muestra antes de confirmar.
 */
@Data
public class PagoMasivoResumenDTO {
    private String categoria;
    private String tarifa;
    private String etiquetaTarifa;
    /** Fecha de corte objetivo F: se incluyen CxP con fecha <= F. */
    private LocalDate fechaCorte;
    private long diasRestantes;
    /** true cuando faltan 5 días o menos para F. */
    private boolean visible;
    private int numSims;
    private int numCuentas;
    private List<LineaEstatus> porEstatus = new ArrayList<>();
    /** Suma de lo que se va a pagar (en las CxP "En proceso", solo su saldo pendiente). */
    private BigDecimal total = BigDecimal.ZERO;
    /** IDs de las CxP incluidas; el POST los manda de vuelta para validar que la selección no cambió. */
    private List<Integer> idsCuentas = new ArrayList<>();
    private boolean enCurso;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LineaEstatus {
        private String estatus;
        private int cantidad;
        private BigDecimal monto;
    }
}
