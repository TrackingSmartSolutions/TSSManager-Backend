package com.tss.tssmanager_backend.enums;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Catálogo de tarifas de SIM.
 */
public enum TarifaSimEnum {

    POR_SEGUNDO("Por segundo", "Telcel", "TELCEL", Medicion.SALDO, null, new BigDecimal("50.00")),
    SIN_LIMITE("Sin límite", "Telcel", "TELCEL", Medicion.DATOS, null, new BigDecimal("50.00")),
    M2M_GLOBAL_15("M2M Global 15", "M2M", "M2M", Medicion.DATOS, 0, new BigDecimal("50.00")),
    MOVISTAR_PRO_16("Movistar PRO 16", "Movistar", "MOVISTAR", Medicion.DATOS, 98, new BigDecimal("249.00"));

    public enum Medicion { SALDO, DATOS }

    public static final int GRUPO_CLIENTES = 99;

    private final String etiqueta;
    private final String compania;
    private final String categoria;
    private final Medicion medicion;
    private final Integer grupoFijo;
    private final BigDecimal recargaDefault;

    TarifaSimEnum(String etiqueta, String compania, String categoria,
                  Medicion medicion, Integer grupoFijo, BigDecimal recargaDefault) {
        this.etiqueta = etiqueta;
        this.compania = compania;
        this.categoria = categoria;
        this.medicion = medicion;
        this.grupoFijo = grupoFijo;
        this.recargaDefault = recargaDefault;
    }

    public String getEtiqueta() { return etiqueta; }
    public String getCompania() { return compania; }
    public String getCategoria() { return categoria; }
    public Medicion getMedicion() { return medicion; }
    public Integer getGrupoFijo() { return grupoFijo; }
    public BigDecimal getRecargaDefault() { return recargaDefault; }

    public boolean tieneGrupoFijo() { return grupoFijo != null; }
    public boolean usaDatos() { return medicion == Medicion.DATOS; }
    public boolean usaSaldo() { return medicion == Medicion.SALDO; }


    public static Set<Integer> gruposReservados() {
        Set<Integer> reservados = Arrays.stream(values())
                .map(TarifaSimEnum::getGrupoFijo)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        reservados.add(GRUPO_CLIENTES);
        return reservados;
    }
}