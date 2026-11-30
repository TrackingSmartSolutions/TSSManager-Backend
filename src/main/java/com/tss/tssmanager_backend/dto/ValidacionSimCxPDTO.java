package com.tss.tssmanager_backend.dto;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class ValidacionSimCxPDTO {
    private String numeroSim;
    private String tarifa;
    private String responsable;
    private BigDecimal recargaSim;
    private String vigenciaSim;

    private String equipoImei;
    private String equipoNombre;
    private String equipoEstatus;

    private String clienteRealEquipo;
    private Integer numCuentasPagar;
    private String cuentaEnCxP;
    private String foliosCxP;

    private String resultado;
    private String detalle;
}