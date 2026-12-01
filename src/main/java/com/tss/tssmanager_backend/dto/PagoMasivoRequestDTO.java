package com.tss.tssmanager_backend.dto;

import lombok.Data;

import java.time.LocalDate;
import java.util.List;

@Data
public class PagoMasivoRequestDTO {
    private String categoria;
    /** Fecha con la que se registran las transacciones de pago. */
    private LocalDate fechaPago;
    private String formaPago;
    /** IDs que mostró el modal; si la selección actual es distinta se rechaza el pago. */
    private List<Integer> idsCuentas;
}
